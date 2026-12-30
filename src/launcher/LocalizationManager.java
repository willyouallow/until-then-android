package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Manages user-supplied localization packs (.zip and Godot .pck) for any language. */
public final class LocalizationManager {
  public static final String LOC_DIR = "localizations";
  public static final String ACTIVE_EXTRA_ZIP = "active_extra.zip";
  private static final String META_FILE = "loc_meta.json";
  private static final long MAX_PACK_BYTES = 512L << 20;
  private static final long MAX_ENTRY_BYTES = 128L << 20;

  private LocalizationManager() {}

  public static final class LocInfo {
    public String id;
    public String name;
    public String format; // "zip" or "pck"
    public String languageHint;
    public int fileCount;
    public long sizeBytes;
    public File packFile;
    public File dir;
  }

  public interface EntryVisitor {
    void onEntry(String resPath, byte[] data) throws IOException;
  }

  public static File root(File filesDir) {
    return new File(filesDir, LOC_DIR);
  }

  public static File activeExtraZip(File filesDir) {
    return new File(root(filesDir), ACTIVE_EXTRA_ZIP);
  }

  public static List<LocInfo> list(File filesDir) {
    List<LocInfo> out = new ArrayList<>();
    File dir = root(filesDir);
    File[] children = dir.listFiles();
    if (children == null) return out;
    for (File c : children) {
      if (!c.isDirectory()) continue;
      LocInfo info = readInfo(c);
      if (info != null) out.add(info);
    }
    Collections.sort(out, (a, b) -> a.name.compareToIgnoreCase(b.name));
    return out;
  }

  public static LocInfo find(File filesDir, String id) {
    if (id == null || id.isEmpty()) return null;
    if (id.contains("/") || id.contains("\\") || id.contains("..")) return null;
    File dir = new File(root(filesDir), id);
    if (!dir.isDirectory()) return null;
    return readInfo(dir);
  }

  private static LocInfo readInfo(File dir) {
    File meta = new File(dir, META_FILE);
    if (!meta.isFile()) return null;
    try {
      JSONObject j =
          new JSONObject(new String(PckPatcher.readFile(meta, 1 << 20), StandardCharsets.UTF_8));
      String format = j.optString("format", "zip");
      File pack = new File(dir, "pck".equals(format) ? "pack.pck" : "pack.zip");
      if (!pack.isFile()) return null;
      LocInfo info = new LocInfo();
      info.id = dir.getName();
      info.name = j.optString("name", dir.getName());
      info.format = format;
      info.languageHint = j.optString("languageHint", "");
      info.fileCount = j.optInt("fileCount", 0);
      info.sizeBytes = pack.length();
      info.packFile = pack;
      info.dir = dir;
      return info;
    } catch (Exception ex) {
      return null;
    }
  }

  public static LocInfo importPack(File filesDir, InputStream source, String displayName)
      throws IOException {
    File dir = root(filesDir);
    if (!dir.isDirectory() && !dir.mkdirs()) {
      throw new IOException("Cannot create localizations directory.");
    }
    File tmp = new File(dir, ".import_" + System.currentTimeMillis() + ".tmp");
    long total = 0;
    try {
      try (FileOutputStream out = new FileOutputStream(tmp)) {
        byte[] buf = new byte[65536];
        int n;
        while ((n = source.read(buf)) != -1) {
          total += n;
          if (total > MAX_PACK_BYTES) {
            throw new IOException("Localization pack exceeds 256 MB limit.");
          }
          out.write(buf, 0, n);
        }
        out.getFD().sync();
      }
      if (tmp.length() < 32) {
        throw new IOException("Selected file is too small to be a localization pack.");
      }

      byte[] magic = new byte[4];
      try (FileInputStream in = new FileInputStream(tmp)) {
        if (in.read(magic) != 4) throw new IOException("Cannot read localization header.");
      }

      String format;
      if (magic[0] == 'P' && magic[1] == 'K') {
        format = "zip";
      } else if (magic[0] == 'G' && magic[1] == 'D' && magic[2] == 'P' && magic[3] == 'C') {
        format = "pck";
      } else {
        throw new IOException("Unsupported localization format. Select a .zip or Godot .pck pack.");
      }

      String cleanName = cleanBaseName(displayName);
      String id = sanitizeId(cleanName) + "_" + (System.currentTimeMillis() % 100000);
      File targetDir = new File(dir, id);
      if (!targetDir.mkdirs()) throw new IOException("Cannot create localization folder.");

      try {
        File dest = new File(targetDir, "pck".equals(format) ? "pack.pck" : "pack.zip");
        if (!tmp.renameTo(dest)) {
          copyFile(tmp, dest);
          tmp.delete();
        }
        PackSummary summary = inspectPack(dest, format, cleanName);
        if (summary.fileCount == 0) {
          throw new IOException("No valid game localization files found inside this pack.");
        }
        JSONObject meta = new JSONObject();
        meta.put("name", summary.name);
        meta.put("format", format);
        meta.put("languageHint", summary.languageHint);
        meta.put("fileCount", summary.fileCount);
        PckPatcher.atomicWrite(
            new File(targetDir, META_FILE), meta.toString(2).getBytes(StandardCharsets.UTF_8));
        LocInfo info = readInfo(targetDir);
        if (info == null) throw new IOException("Imported localization failed validation.");
        return info;
      } catch (Throwable ex) {
        PortSettings.deleteRecursive(targetDir);
        if (ex instanceof IOException) throw (IOException) ex;
        throw new IOException("Localization import failed: " + ex.getMessage(), ex);
      }
    } finally {
      if (tmp.exists()) tmp.delete();
    }
  }

  public static void deletePack(File filesDir, String id) {
    LocInfo info = find(filesDir, id);
    if (info != null) PortSettings.deleteRecursive(info.dir);
  }

  /** Detect whether a ZIP wraps all game files inside one top-level folder (e.g. "ru_patch/assets/..."). */
  public static String detectZipPrefix(ZipFile zip) {
    List<String> names = new ArrayList<>();
    Enumeration<? extends ZipEntry> entries = zip.entries();
    while (entries.hasMoreElements()) {
      ZipEntry e = entries.nextElement();
      if (e.isDirectory()) continue;
      String n = normalizeRawPath(e.getName());
      if (n.isEmpty() || n.equals("loc_meta.json") || n.equals("meta.json")) continue;
      names.add(n);
    }
    if (names.isEmpty()) return "";
    // If any path already begins with known Until Then root segments, do not strip prefix.
    for (String n : names) {
      if (isKnownRootPath(n)) return "";
    }
    String firstTop = null;
    for (String n : names) {
      int slash = n.indexOf('/');
      if (slash <= 0) return "";
      String top = n.substring(0, slash + 1);
      if (firstTop == null) firstTop = top;
      else if (!firstTop.equals(top)) return "";
    }
    if (firstTop != null) {
      for (String n : names) {
        if (isKnownRootPath(n.substring(firstTop.length()))) return firstTop;
      }
    }
    return "";
  }

  private static boolean isKnownRootPath(String path) {
    return path.startsWith("assets/")
        || path.startsWith(".godot/")
        || path.startsWith("fonts/")
        || path.startsWith("scenes/")
        || path.startsWith("ui/")
        || path.startsWith("components/")
        || path.startsWith("data/")
        || path.startsWith("modules/")
        || path.equals("Constants.gd")
        || path.equals("Store.gd");
  }

  private static String normalizeRawPath(String raw) {
    if (raw == null) return "";
    String n = raw.replace('\\', '/').trim();
    if (n.startsWith("res://")) n = n.substring(6);
    while (n.startsWith("/")) n = n.substring(1);
    while (n.startsWith("./")) n = n.substring(2);
    return n;
  }

  public static String toResPath(String raw, String stripPrefix) {
    String n = normalizeRawPath(raw);
    if (!stripPrefix.isEmpty() && n.startsWith(stripPrefix)) {
      n = n.substring(stripPrefix.length());
    }
    if (n.isEmpty() || n.contains("..") || n.startsWith("/")) return null;
    if (n.equalsIgnoreCase("loc_meta.json")
        || n.equalsIgnoreCase("meta.json")
        || n.equalsIgnoreCase("readme.txt")
        || n.equalsIgnoreCase("readme.md")
        || n.startsWith("__MACOSX/")) {
      return null;
    }
    return "res://" + n;
  }

  public static void visitPack(File packFile, String format, EntryVisitor visitor, PckPatcher.Progress progress)
      throws IOException {
    if ("pck".equals(format)) {
      visitPck(packFile, visitor, progress);
    } else {
      visitZip(packFile, visitor, progress);
    }
  }

  private static void visitZip(File zipPath, EntryVisitor visitor, PckPatcher.Progress progress)
      throws IOException {
    try (ZipFile zip = new ZipFile(zipPath)) {
      String prefix = detectZipPrefix(zip);
      long total = 0;
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        PckPatcher.checkCancelled(progress);
        ZipEntry e = entries.nextElement();
        if (e.isDirectory()) continue;
        String resPath = toResPath(e.getName(), prefix);
        if (resPath == null) continue;
        long knownSize = e.getSize();
        if (knownSize > MAX_ENTRY_BYTES) {
          throw new IOException("Localization entry too large: " + resPath);
        }
        byte[] bytes;
        if (knownSize >= 0) {
          try (DataInputStream in = new DataInputStream(zip.getInputStream(e))) {
            bytes = new byte[(int) knownSize];
            in.readFully(bytes);
            if (in.read() != -1) throw new IOException("Localization size mismatch: " + resPath);
          }
        } else {
          try (InputStream in = zip.getInputStream(e)) {
            bytes = PckPatcher.readAll(in, (int) MAX_ENTRY_BYTES);
          }
        }
        total += bytes.length;
        if (total > MAX_PACK_BYTES) throw new IOException("Localization pack unpacked size too large.");
        visitor.onEntry(resPath, bytes);
      }
    }
  }

  private static void visitPck(File pckPath, EntryVisitor visitor, PckPatcher.Progress progress)
      throws IOException {
    try (RandomAccessFile raf = new RandomAccessFile(pckPath, "r");
        DataInputStream index =
            new DataInputStream(new BufferedInputStream(new FileInputStream(pckPath), 128 << 10))) {
      long length = raf.length();
      if (length < 100 || u32(index) != 0x43504447 || u32(index) != 2) {
        throw new IOException("Expected a Godot format-2 localization PCK.");
      }
      u32(index); // major
      u32(index); // minor
      u32(index); // patch
      int flags = u32(index);
      if (flags != 0) throw new IOException("Encrypted localization PCK is not supported.");
      long fileBase = u64(index);
      index.readFully(new byte[64]);
      int count = u32(index);
      if (count < 1 || count > 250000 || fileBase < 100 || fileBase > length) {
        throw new IOException("Invalid localization PCK index.");
      }
      byte[] raw = new byte[256];
      byte[] md5 = new byte[16];
      List<String> names = new ArrayList<>(count);
      long[] offsets = new long[count];
      long[] sizes = new long[count];
      for (int i = 0; i < count; i++) {
        int n = u32(index);
        if (n < 1 || n > 65536) throw new IOException("Invalid localization PCK path.");
        if (raw.length < n) raw = new byte[n];
        index.readFully(raw, 0, n);
        while (n > 0 && raw[n - 1] == 0) n--;
        String name = new String(raw, 0, n, StandardCharsets.UTF_8);
        long off = u64(index) + fileBase;
        long sz = u64(index);
        index.readFully(md5);
        int eflags = u32(index);
        if (eflags != 0 || off < fileBase || sz < 0 || sz > MAX_ENTRY_BYTES || off > length - sz) {
          throw new IOException("Invalid localization PCK entry: " + name);
        }
        names.add(name);
        offsets[i] = off;
        sizes[i] = sz;
      }
      long total = 0;
      for (int i = 0; i < count; i++) {
        PckPatcher.checkCancelled(progress);
        String resPath = toResPath(names.get(i), "");
        if (resPath == null) continue;
        byte[] data = new byte[(int) sizes[i]];
        raf.seek(offsets[i]);
        raf.readFully(data);
        total += data.length;
        if (total > MAX_PACK_BYTES) throw new IOException("Localization PCK data too large.");
        visitor.onEntry(resPath, data);
      }
    }
  }

  private static final class PackSummary {
    String name;
    String languageHint = "";
    int fileCount;
  }

  private static String detectLangFromConstants(byte[] data) {
    String text = new String(data, StandardCharsets.UTF_8);
    if (text.contains("Русский")) return "Русский (RU)";
    if (text.contains("Українська")) return "Українська (UK)";
    if (text.contains("Polski")) return "Polski (PL)";
    if (text.contains("Türkçe")) return "Türkçe (TR)";
    if (text.contains("Tiếng Việt")) return "Tiếng Việt (VI)";
    if (text.contains("العربية")) return "العربية (AR)";
    return "";
  }

  private static PackSummary inspectPack(File file, String format, String fallbackName)
      throws IOException {
    PackSummary s = new PackSummary();
    s.name = fallbackName;
    String detectedLang = "";
    if ("zip".equals(format)) {
      try (ZipFile zip = new ZipFile(file)) {
        ZipEntry meta = zip.getEntry("loc_meta.json");
        if (meta == null) meta = zip.getEntry("meta.json");
        if (meta != null && !meta.isDirectory()) {
          try (InputStream in = zip.getInputStream(meta)) {
            JSONObject j =
                new JSONObject(new String(PckPatcher.readAll(in, 65536), StandardCharsets.UTF_8));
            String n = j.optString("name", "").trim();
            if (!n.isEmpty()) s.name = n;
            String l = j.optString("language", "").trim();
            if (!l.isEmpty()) detectedLang = l;
          } catch (JSONException ignored) {
          }
        }
        String prefix = detectZipPrefix(zip);
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
          ZipEntry e = entries.nextElement();
          if (e.isDirectory()) continue;
          String resPath = toResPath(e.getName(), prefix);
          if (resPath == null) continue;
          if (e.getSize() > MAX_ENTRY_BYTES) {
            throw new IOException("Localization entry too large: " + resPath);
          }
          s.fileCount++;
          if (detectedLang.isEmpty()) {
            if (resPath.equals("res://Constants.gd")) {
              try (InputStream in = zip.getInputStream(e)) {
                detectedLang = detectLangFromConstants(PckPatcher.readAll(in, 256 << 10));
              }
            } else if (resPath.startsWith("res://assets/story/locales/")) {
              String rest = resPath.substring("res://assets/story/locales/".length());
              int slash = rest.indexOf('/');
              if (slash > 0) detectedLang = rest.substring(0, slash).toUpperCase(Locale.US);
            }
          }
        }
      }
      s.languageHint = detectedLang;
      return s;
    }

    // PCK inspection: validate index and only read Constants.gd if present
    try (RandomAccessFile raf = new RandomAccessFile(file, "r");
        DataInputStream index =
            new DataInputStream(new BufferedInputStream(new FileInputStream(file), 128 << 10))) {
      long length = raf.length();
      if (length < 100 || u32(index) != 0x43504447 || u32(index) != 2) {
        throw new IOException("Expected a Godot format-2 localization PCK.");
      }
      u32(index);
      u32(index);
      u32(index);
      if (u32(index) != 0) throw new IOException("Encrypted localization PCK is not supported.");
      long fileBase = u64(index);
      index.readFully(new byte[64]);
      int count = u32(index);
      if (count < 1 || count > 250000 || fileBase < 100 || fileBase > length) {
        throw new IOException("Invalid localization PCK index.");
      }
      byte[] raw = new byte[256];
      byte[] md5 = new byte[16];
      for (int i = 0; i < count; i++) {
        int n = u32(index);
        if (n < 1 || n > 65536) throw new IOException("Invalid localization PCK path.");
        if (raw.length < n) raw = new byte[n];
        index.readFully(raw, 0, n);
        while (n > 0 && raw[n - 1] == 0) n--;
        String name = new String(raw, 0, n, StandardCharsets.UTF_8);
        long off = u64(index) + fileBase;
        long sz = u64(index);
        index.readFully(md5);
        int eflags = u32(index);
        if (eflags != 0 || off < fileBase || sz < 0 || sz > MAX_ENTRY_BYTES || off > length - sz) {
          throw new IOException("Invalid localization PCK entry: " + name);
        }
        String resPath = toResPath(name, "");
        if (resPath == null) continue;
        s.fileCount++;
        if (detectedLang.isEmpty()) {
          if (resPath.equals("res://Constants.gd") && sz <= (256 << 10)) {
            byte[] cbuf = new byte[(int) sz];
            raf.seek(off);
            raf.readFully(cbuf);
            detectedLang = detectLangFromConstants(cbuf);
          } else if (resPath.startsWith("res://assets/story/locales/")) {
            String rest = resPath.substring("res://assets/story/locales/".length());
            int slash = rest.indexOf('/');
            if (slash > 0) detectedLang = rest.substring(0, slash).toUpperCase(Locale.US);
          }
        }
      }
    }
    s.languageHint = detectedLang;
    return s;
  }

  private static int u32(DataInputStream in) throws IOException {
    return Integer.reverseBytes(in.readInt());
  }

  private static long u64(DataInputStream in) throws IOException {
    return Long.reverseBytes(in.readLong());
  }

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
    if (name == null || name.trim().isEmpty()) return "Localization";
    String n = name.trim();
    if (n.contains("/")) n = n.substring(n.lastIndexOf('/') + 1);
    if (n.toLowerCase(Locale.US).endsWith(".zip")) n = n.substring(0, n.length() - 4);
    else if (n.toLowerCase(Locale.US).endsWith(".pck")) n = n.substring(0, n.length() - 4);
    return n.isEmpty() ? "Localization" : n;
  }

  private static String sanitizeId(String name) {
    String s = name.toLowerCase(Locale.US).replaceAll("[^a-z0-9_-]", "_");
    while (s.contains("__")) s = s.replace("__", "_");
    if (s.length() > 32) s = s.substring(0, 32);
    if (s.isEmpty() || s.equals("_")) s = "loc";
    return s;
  }
}
