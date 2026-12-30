package com.polychroma.untilthen;

import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Manages custom AdrenoTools / Mesa Turnip Vulkan drivers without root. */
public final class DriverManager {
  private static final String TAG = "UntilThenDriver";
  public static final String DRIVERS_DIR = "drivers";
  private static final String META_FILE = "driver_meta.json";
  private static final String LAST_STATUS_FILE = "last_status.txt";
  public static final String LAST_GPU_INFO_FILE = "last_gpu_info.txt";
  private static final long MAX_DRIVER_BYTES = 128L << 20;

  private DriverManager() {}

  public static final class DriverInfo {
    public String id;
    public String name;
    public String version;
    public String author;
    public String libraryName;
    public String description;
    public File dir;

    public String displayTitle() {
      if (version != null && !version.isEmpty() && !name.contains(version)) {
        return name + " (" + version + ")";
      }
      return name;
    }
  }

  public static File driversRoot(File filesDir) {
    return new File(filesDir, DRIVERS_DIR);
  }

  public static List<DriverInfo> list(File filesDir) {
    List<DriverInfo> out = new ArrayList<>();
    File root = driversRoot(filesDir);
    File[] dirs = root.listFiles();
    if (dirs == null) return out;
    for (File d : dirs) {
      if (!d.isDirectory()) continue;
      DriverInfo info = readInfo(d);
      if (info != null) out.add(info);
    }
    Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
    return out;
  }

  public static DriverInfo find(File filesDir, String id) {
    if (id == null || id.isEmpty()) return null;
    if (id.contains("/") || id.contains("\\") || id.contains("..")) return null;
    File dir = new File(driversRoot(filesDir), id);
    if (!dir.isDirectory()) return null;
    return readInfo(dir);
  }

  private static DriverInfo readInfo(File dir) {
    File meta = new File(dir, META_FILE);
    if (!meta.isFile()) return null;
    try {
      JSONObject j =
          new JSONObject(new String(PckPatcher.readFile(meta, 1 << 20), StandardCharsets.UTF_8));
      String lib = j.optString("libraryName", "");
      if (lib.isEmpty() || !new File(dir, lib).isFile()) return null;
      DriverInfo info = new DriverInfo();
      info.id = dir.getName();
      info.name = j.optString("name", dir.getName());
      info.version = j.optString("driverVersion", "");
      info.author = j.optString("author", "");
      info.libraryName = lib;
      info.description = j.optString("description", "");
      info.dir = dir;
      return info;
    } catch (Exception ex) {
      return null;
    }
  }

  public static DriverInfo importDriver(File filesDir, InputStream source, String displayName)
      throws IOException {
    File root = driversRoot(filesDir);
    if (!root.isDirectory() && !root.mkdirs()) {
      throw new IOException("Cannot create drivers directory.");
    }
    File tmpInput = new File(root, ".import_" + System.currentTimeMillis() + ".tmp");
    long total = 0;
    try {
      try (FileOutputStream out = new FileOutputStream(tmpInput)) {
        byte[] buf = new byte[65536];
        int n;
        while ((n = source.read(buf)) != -1) {
          total += n;
          if (total > MAX_DRIVER_BYTES) throw new IOException("Driver package is too large (>128 MB).");
          out.write(buf, 0, n);
        }
        out.getFD().sync();
      }

      if (tmpInput.length() < 64) {
        throw new IOException("Selected file is too small to be a Vulkan driver.");
      }

      String baseName = cleanBaseName(displayName);
      String id = sanitizeId(baseName) + "_" + (System.currentTimeMillis() % 100000);
      File targetDir = new File(root, id);
      if (!targetDir.mkdirs()) throw new IOException("Cannot create driver folder.");

      try {
        byte[] magic = new byte[4];
        try (FileInputStream in = new FileInputStream(tmpInput)) {
          if (in.read(magic) != 4) throw new IOException("Cannot read driver header.");
        }

        if (magic[0] == 0x7f && magic[1] == 'E' && magic[2] == 'L' && magic[3] == 'F') {
          validateArm64Elf(tmpInput);
          String soName =
              (displayName != null && displayName.toLowerCase(Locale.US).endsWith(".so"))
                  ? safeFileName(displayName)
                  : "libvulkan_custom.so";
          File destSo = new File(targetDir, soName);
          copyFile(tmpInput, destSo);
          destSo.setReadable(true, false);
          destSo.setExecutable(true, false);
          writeMeta(targetDir, baseName, "", "", soName, "Direct Vulkan driver (.so)");
        } else if (magic[0] == 'P' && magic[1] == 'K') {
          extractDriverZip(tmpInput, targetDir, baseName);
        } else {
          throw new IOException("Unsupported driver format. Select an AdrenoTools/Turnip .zip or ARM64 .so.");
        }
        DriverInfo info = readInfo(targetDir);
        if (info == null) throw new IOException("Imported driver failed validation.");
        return info;
      } catch (Throwable ex) {
        PortSettings.deleteRecursive(targetDir);
        if (ex instanceof IOException) throw (IOException) ex;
        throw new IOException("Driver import failed: " + ex.getMessage(), ex);
      }
    } finally {
      tmpInput.delete();
    }
  }

  private static void extractDriverZip(File zipFile, File targetDir, String fallbackName)
      throws IOException {
    String metaName = fallbackName;
    String metaVersion = "";
    String metaAuthor = "";
    String metaDesc = "";
    String metaLibrary = "";
    List<String> extractedSos = new ArrayList<>();
    long extractedTotal = 0;

    try (ZipFile zip = new ZipFile(zipFile)) {
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        ZipEntry e = entries.nextElement();
        if (e.isDirectory()) continue;
        String rawName = e.getName().replace('\\', '/');
        String base = rawName.contains("/") ? rawName.substring(rawName.lastIndexOf('/') + 1) : rawName;
        if (base.isEmpty() || base.equals(".") || base.equals("..")) continue;

        if (base.equalsIgnoreCase("meta.json")) {
          try (InputStream in = zip.getInputStream(e)) {
            byte[] bytes = PckPatcher.readAll(in, 256 << 10);
            JSONObject m = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            String n = m.optString("name", "").trim();
            if (!n.isEmpty()) metaName = n;
            metaVersion = m.optString("driverVersion", "").trim();
            metaAuthor = m.optString("author", "").trim();
            metaDesc = m.optString("description", "").trim();
            metaLibrary = safeFileName(m.optString("libraryName", "").trim());
          } catch (JSONException ignored) {
          }
          continue;
        }

        if (base.toLowerCase(Locale.US).endsWith(".so")) {
          String safe = safeFileName(base);
          File outFile = new File(targetDir, safe);
          try (InputStream in = zip.getInputStream(e);
              FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
              extractedTotal += n;
              if (extractedTotal > MAX_DRIVER_BYTES) {
                throw new IOException("Extracted driver exceeds 128 MB limit.");
              }
              out.write(buf, 0, n);
            }
            out.getFD().sync();
          }
          outFile.setReadable(true, false);
          outFile.setExecutable(true, false);
          extractedSos.add(safe);
        }
      }
    }

    if (extractedSos.isEmpty()) {
      throw new IOException("No ARM64 .so Vulkan driver found inside this ZIP archive.");
    }

    String chosen = "";
    if (!metaLibrary.isEmpty() && new File(targetDir, metaLibrary).isFile()) {
      chosen = metaLibrary;
    } else {
      for (String s : extractedSos) {
        String low = s.toLowerCase(Locale.US);
        if (low.contains("vulkan")) {
          chosen = s;
          break;
        }
      }
      if (chosen.isEmpty()) chosen = extractedSos.get(0);
    }

    validateArm64Elf(new File(targetDir, chosen));
    writeMeta(targetDir, metaName, metaVersion, metaAuthor, chosen, metaDesc);
  }

  private static void validateArm64Elf(File file) throws IOException {
    byte[] hdr = new byte[20];
    try (FileInputStream in = new FileInputStream(file)) {
      if (in.read(hdr) != 20) throw new IOException("Invalid ELF file: " + file.getName());
    }
    if (hdr[0] != 0x7f || hdr[1] != 'E' || hdr[2] != 'L' || hdr[3] != 'F') {
      throw new IOException("File is not a valid ELF library: " + file.getName());
    }
    if (hdr[4] != 2 || hdr[5] != 1) {
      throw new IOException("Driver must be 64-bit little-endian ARM64: " + file.getName());
    }
    int machine = (hdr[18] & 0xFF) | ((hdr[19] & 0xFF) << 8);
    if (machine != 183) { // EM_AARCH64
      throw new IOException("Driver architecture is not ARM64 (e_machine=" + machine + ").");
    }
  }

  private static void writeMeta(
      File dir, String name, String version, String author, String lib, String desc)
      throws IOException {
    try {
      JSONObject j = new JSONObject();
      j.put("name", name);
      j.put("driverVersion", version);
      j.put("author", author);
      j.put("libraryName", lib);
      j.put("description", desc);
      PckPatcher.atomicWrite(
          new File(dir, META_FILE), j.toString(2).getBytes(StandardCharsets.UTF_8));
    } catch (JSONException ex) {
      throw new IOException(ex);
    }
  }

  public static void deleteDriver(File filesDir, String id) {
    DriverInfo info = find(filesDir, id);
    if (info != null) PortSettings.deleteRecursive(info.dir);
  }

  public static String readLastStatus(File filesDir) {
    File f = new File(driversRoot(filesDir), LAST_STATUS_FILE);
    if (!f.isFile()) return "";
    try {
      return new String(PckPatcher.readFile(f, 8192), StandardCharsets.UTF_8).trim();
    } catch (Exception ex) {
      return "";
    }
  }

  public static String readLastGpuInfo(File filesDir) {
    File f = new File(filesDir, LAST_GPU_INFO_FILE);
    if (!f.isFile()) return "";
    try {
      return new String(PckPatcher.readFile(f, 8192), StandardCharsets.UTF_8).trim();
    } catch (Exception ex) {
      return "";
    }
  }

  private static void writeLastStatus(File filesDir, String text) {
    try {
      File root = driversRoot(filesDir);
      root.mkdirs();
      PckPatcher.atomicWrite(
          new File(root, LAST_STATUS_FILE), text.getBytes(StandardCharsets.UTF_8));
    } catch (Exception ignored) {
    }
  }

  public static void recordCompatibilityMode(File filesDir) {
    writeLastStatus(filesDir, "OpenGL ES 3 (Compatibility)");
  }

  /** Heuristic check for MediaTek / Mali / Immortalis / PowerVR devices where Turnip is N/A. */
  public static boolean isMediaTekOrMaliDevice(File filesDir) {
    String gpu = readLastGpuInfo(filesDir).toLowerCase(Locale.US);
    if (gpu.contains("mali") || gpu.contains("immortalis") || gpu.contains("powervr") || gpu.contains("rogue")) {
      return true;
    }
    if (gpu.contains("adreno") || gpu.contains("turnip") || gpu.contains("qualcomm")) {
      return false;
    }
    String hw = (Build.HARDWARE + " " + Build.BOARD + " " + Build.PRODUCT).toLowerCase(Locale.US);
    if (hw.contains("mt6") || hw.contains("mt8") || hw.contains("mediatek")
        || hw.contains("dimensity") || hw.contains("helio") || hw.contains("exynos")
        || hw.contains("s5e")) {
      return true;
    }
    try {
      String soc = String.valueOf(Build.class.getField("SOC_MANUFACTURER").get(null)).toLowerCase(Locale.US);
      if (soc.contains("mediatek") || soc.contains("samsung") || soc.contains("unisoc")) return true;
    } catch (Throwable ignored) {
    }
    return false;
  }

  /** Called in the Godot process inside PortHost.onCreate() BEFORE Godot initializes Vulkan. */
  public static void applyForEngine(Context context, PortSettings settings) {
    File filesDir = context.getFilesDir();
    DriverInfo active = find(filesDir, settings.activeDriverId);
    if (active == null && !settings.adrenoTurbo) {
      writeLastStatus(filesDir, "System Vulkan");
      return;
    }

    try {
      if (active != null) {
        // Load libgodot_android.so first so libvkhook.so can patch its dlopen GOT slot
        // before Godot calls volkInitialize().
        System.loadLibrary("godot_android");
      }
      System.loadLibrary("vkhook");
    } catch (Throwable ex) {
      String msg = "Hook library unavailable (using system Vulkan): " + ex.getMessage();
      Log.e(TAG, msg, ex);
      writeLastStatus(filesDir, msg);
      return;
    }

    if (active == null) {
      try {
        nativeSetTurbo(true);
        writeLastStatus(filesDir, "System Vulkan + Adreno Turbo");
      } catch (Throwable ex) {
        writeLastStatus(filesDir, "System Vulkan (Turbo failed: " + ex.getMessage() + ")");
      }
      return;
    }

    if (Build.VERSION.SDK_INT < 28) {
      writeLastStatus(filesDir, "Custom Vulkan drivers require Android 9+ (fallback to system)");
      return;
    }

    File tmpDir = null;
    if (Build.VERSION.SDK_INT < 29) {
      tmpDir = new File(context.getCacheDir(), "adrenotools_tmp");
      tmpDir.mkdirs();
    }

    String hookLibDir = context.getApplicationInfo().nativeLibraryDir;
    try {
      String res =
          nativeInstallVulkanDriver(
              hookLibDir,
              active.dir.getAbsolutePath(),
              active.libraryName,
              tmpDir != null ? tmpDir.getAbsolutePath() : null,
              settings.adrenoTurbo);
      if ("OK".equals(res)) {
        String label = "Active: " + active.displayTitle()
            + (settings.adrenoTurbo ? " + Turbo" : "");
        Log.i(TAG, label);
        writeLastStatus(filesDir, label);
      } else {
        Log.w(TAG, "Custom driver fallback: " + res);
        writeLastStatus(filesDir, res);
      }
    } catch (Throwable ex) {
      String msg = "Driver init exception (fallback to system): " + ex.getMessage();
      Log.e(TAG, msg, ex);
      writeLastStatus(filesDir, msg);
    }
  }

  private static native void nativeSetTurbo(boolean turbo);

  private static native String nativeInstallVulkanDriver(
      String hookLibDir,
      String driverDir,
      String driverName,
      String tmpLibDir,
      boolean turbo);

  private static void copyFile(File src, File dst) throws IOException {
    try (InputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst)) {
      byte[] buf = new byte[65536];
      int n;
      while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
      out.getFD().sync();
    }
  }

  private static String cleanBaseName(String name) {
    if (name == null || name.trim().isEmpty()) return "Custom Driver";
    String n = name.trim();
    if (n.contains("/")) n = n.substring(n.lastIndexOf('/') + 1);
    if (n.toLowerCase(Locale.US).endsWith(".zip")) n = n.substring(0, n.length() - 4);
    else if (n.toLowerCase(Locale.US).endsWith(".so")) n = n.substring(0, n.length() - 3);
    return n.isEmpty() ? "Custom Driver" : n;
  }

  private static String safeFileName(String name) {
    if (name == null) return "";
    String n = name.replace('\\', '/');
    if (n.contains("/")) n = n.substring(n.lastIndexOf('/') + 1);
    return n.replaceAll("[^A-Za-z0-9._-]", "_");
  }

  private static String sanitizeId(String name) {
    String s = name.toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
    while (s.contains("__")) s = s.replace("__", "_");
    if (s.length() > 32) s = s.substring(0, 32);
    if (s.isEmpty() || s.equals("_")) s = "driver";
    return s;
  }
}
