package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Portable user-data backups. Never imports packs, scripts, caches or launcher state. */
public final class SaveTransfer {
  public static final long FILE_LIMIT = 16L << 20, TOTAL_LIMIT = 128L << 20;
  public static final int COUNT_LIMIT = 4096;
  private static final String MANIFEST = "untilthen-backup.json";
  private static final String[] ROOT_FILES = {
    "savegame.res", "savegame.bak.res", "settings.res", "input.res", "touch_controls.cfg"
  };

  private SaveTransfer() {}

  public static boolean allowed(String name) {
    for (String root : ROOT_FILES) if (name.equals(root)) return true;
    return name.matches("store/(?:[A-Za-z0-9_.-]+/)+[A-Za-z0-9_.-]+\\.json")
        && !Arrays.asList(name.split("/")).contains("..")
        && !Arrays.asList(name.split("/")).contains(".");
  }

  private static File safe(File root, String name) throws IOException {
    root = root.getCanonicalFile();
    File result = new File(root, name);
    if (!result.getCanonicalFile().equals(result.getAbsoluteFile())
        || !result.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator))
      throw new IOException("Save path is not a regular local path: " + name);
    return result;
  }

  private static List<String> files(File root) throws IOException {
    root = root.getCanonicalFile();
    ArrayList<String> names = new ArrayList<>();
    for (String name : ROOT_FILES) {
      File f = safe(root, name);
      if (f.isFile()) names.add(name);
    }
    walk(root, new File(root, "store"), names, 0);
    Collections.sort(names);
    if (names.size() > COUNT_LIMIT) throw new IOException("Too many save files.");
    return names;
  }

  private static void walk(File root, File directory, List<String> names, int depth)
      throws IOException {
    if (!directory.exists()) return;
    String relative = root.toURI().relativize(directory.toURI()).getPath();
    safe(root, relative);
    if (!directory.isDirectory() || depth > 12) throw new IOException("Invalid save directory.");
    File[] children = directory.listFiles();
    if (children == null) throw new IOException("Cannot read saves.");
    for (File child : children) {
      String name = root.toURI().relativize(child.toURI()).getPath();
      safe(root, name);
      if (child.isDirectory()) walk(root, child, names, depth + 1);
      else if (allowed(name)) names.add(name);
      if (names.size() > COUNT_LIMIT) throw new IOException("Too many save files.");
    }
  }

  private static byte[] read(InputStream in, long max) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[32768];
    int n;
    while ((n = in.read(buffer)) != -1) {
      if ((long) out.size() + n > max) throw new IOException("Save backup exceeds its size limit.");
      out.write(buffer, 0, n);
    }
    return out.toByteArray();
  }

  private static byte[] read(File file) throws IOException {
    try (InputStream in = new FileInputStream(file)) {
      return read(in, FILE_LIMIT);
    }
  }

  private static byte[] readEntry(ZipFile zip, ZipEntry entry, long max) throws IOException {
    if (entry.getSize() < 0 || entry.getSize() > max)
      throw new IOException("Invalid backup entry size.");
    byte[] data;
    try (InputStream input = zip.getInputStream(entry)) {
      data = read(input, max);
    }
    CRC32 crc = new CRC32();
    crc.update(data);
    if (data.length != entry.getSize() || crc.getValue() != entry.getCrc())
      throw new IOException("Save backup CRC mismatch: " + entry.getName());
    return data;
  }

  public static int exportData(File root, OutputStream output) throws IOException {
    List<String> names = files(root);
    long total = 0;
    JSONObject entries = new JSONObject();
    try (ZipOutputStream zip = new ZipOutputStream(output)) {
      for (String name : names) {
        byte[] data = read(safe(root, name));
        total += data.length;
        if (total > TOTAL_LIMIT) throw new IOException("Save backup is too large.");
        zip.putNextEntry(new ZipEntry(name));
        zip.write(data);
        zip.closeEntry();
        entries.put(
            name, new JSONObject().put("size", data.length).put("sha256", PckPatcher.sha(data)));
      }
      JSONObject manifest =
          new JSONObject()
              .put("format", "untilthen-user-data")
              .put("schema", 1)
              .put("files", entries);
      zip.putNextEntry(new ZipEntry(MANIFEST));
      zip.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    } catch (JSONException ex) {
      throw new IOException("Cannot describe save backup.", ex);
    }
    return names.size();
  }

  private static File transaction(File root) {
    return new File(root, ".untilthen-transfer");
  }

  private static void remove(File file) throws IOException {
    if (!file.exists()) return;
    if (!file.getCanonicalFile().equals(file.getAbsoluteFile()))
      throw new IOException("Unexpected backup link.");
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children == null) throw new IOException("Cannot read backup directory.");
      for (File child : children) remove(child);
    }
    if (!file.delete()) throw new IOException("Cannot finish save transaction.");
  }

  private static void copyData(File source, File destination) throws IOException {
    for (String name : files(source)) {
      File target = safe(destination, name);
      if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs())
        throw new IOException("Cannot create save directory.");
      PckPatcher.atomicWrite(target, read(safe(source, name)));
    }
  }

  private static void clearData(File root) throws IOException {
    for (String name : files(root)) {
      File file = safe(root, name);
      if (!file.delete()) throw new IOException("Cannot replace save: " + name);
    }
    pruneEmpty(new File(root.getCanonicalFile(), "store"));
  }

  private static void pruneEmpty(File directory) throws IOException {
    if (!directory.exists()) return;
    if (!directory.getCanonicalFile().equals(directory.getAbsoluteFile()))
      throw new IOException("Unexpected save directory link.");
    File[] children = directory.listFiles();
    if (children == null) throw new IOException("Cannot read scene-state directory.");
    for (File child : children) if (child.isDirectory()) pruneEmpty(child);
    children = directory.listFiles();
    if (children == null) throw new IOException("Cannot read scene-state directory.");
    if (children.length == 0 && !directory.delete())
      throw new IOException("Cannot remove obsolete scene-state directory.");
  }

  /** Rolls back an interrupted import before Godot is allowed to start. */
  public static void recover(File root) throws IOException {
    root = root.getCanonicalFile();
    File dir = transaction(root);
    if (!dir.exists()) return;
    File active = new File(dir, "active");
    if (active.isFile() && !new File(dir, "committed").isFile()) {
      File previous = new File(dir, "old");
      if (!previous.isDirectory())
        throw new IOException("Previous saves are missing; backup retained.");
      clearData(root);
      copyData(previous, root);
    }
    // Disarm rollback before deleting either its old files or the commit marker.
    // A process death in cleanup must never turn a completed import/rollback
    // into an attempt to restore an already partially deleted old directory.
    if (active.exists() && !active.delete())
      throw new IOException("Cannot finalize save recovery.");
    remove(dir);
  }

  public static File latestBackup(File root) {
    File dir = new File(root, ".untilthen-backups");
    File[] archives = dir.listFiles((d, n) -> n.matches("before-import-[0-9]+-[0-9]+\\.zip"));
    if (archives == null || archives.length == 0) return null;
    Arrays.sort(
        archives, Comparator.comparingLong(File::lastModified).thenComparing(File::getName));
    return archives[archives.length - 1];
  }

  public static int importData(File root, InputStream input) throws IOException {
    return importData(root, input, () -> {});
  }

  interface CommitHook {
    void afterFirstWrite();

    default void afterCommit() {}
  }

  static int importData(File root, InputStream input, CommitHook hook) throws IOException {
    root = root.getCanonicalFile();
    recover(root);
    File dir = transaction(root), next = new File(dir, "next"), previous = new File(dir, "old");
    if (!next.mkdirs() || !previous.mkdirs()) throw new IOException("Cannot stage save backup.");
    Set<String> imported = new HashSet<>();
    JSONObject manifest = null;
    long total = 0;
    try {
      // Require a complete central directory, even for plain PC ZIPs. A streaming
      // ZIP reader alone accepts an archive truncated at a local-entry boundary.
      File archiveInput = new File(dir, "archive.zip");
      try (InputStream source = input;
          FileOutputStream stream = new FileOutputStream(archiveInput)) {
        byte[] buffer = new byte[32768];
        int n;
        long copied = 0;
        while ((n = source.read(buffer)) != -1) {
          copied += n;
          if (copied > TOTAL_LIMIT + (8L << 20)) throw new IOException("Backup ZIP is too large.");
          stream.write(buffer, 0, n);
        }
        stream.getFD().sync();
      }
      // Import our checksummed format or a plain ZIP of PC save-directory contents.
      try (ZipFile zip = new ZipFile(archiveInput)) {
        Enumeration<? extends ZipEntry> entries = zip.entries();
        Set<String> seen = new HashSet<>();
        while (entries.hasMoreElements()) {
          ZipEntry entry = entries.nextElement();
          String name = entry.getName();
          if (name.length() > 256 || !seen.add(name) || seen.size() > COUNT_LIMIT * 2 + 1)
            throw new IOException("Duplicate or excessive backup entries.");
          if (entry.isDirectory()) {
            if (!name.matches("store/(?:[A-Za-z0-9_.-]+/)*") || name.contains(".."))
              throw new IOException("Unsupported backup directory.");
            readEntry(zip, entry, 0);
            continue;
          }
          if (name.equals(MANIFEST)) {
            manifest =
                new JSONObject(new String(readEntry(zip, entry, 1 << 20), StandardCharsets.UTF_8));
          } else {
            if (!allowed(name)) throw new IOException("Unsupported backup file: " + name);
            byte[] data = readEntry(zip, entry, FILE_LIMIT);
            total += data.length;
            if (total > TOTAL_LIMIT) throw new IOException("Save backup is too large.");
            File target = safe(next, name);
            if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs())
              throw new IOException("Cannot stage save file.");
            PckPatcher.atomicWrite(target, data);
            imported.add(name);
            if (imported.size() > COUNT_LIMIT) throw new IOException("Too many save files.");
          }
        }
      }
      if (manifest != null) {
        if (!manifest.getString("format").equals("untilthen-user-data")
            || manifest.getInt("schema") != 1)
          throw new IOException("Unsupported save backup format.");
        JSONObject expected = manifest.getJSONObject("files");
        if (expected.length() != imported.size())
          throw new IOException("Save backup file list is incomplete.");
        for (String name : imported) {
          JSONObject info = expected.getJSONObject(name);
          byte[] data = read(safe(next, name));
          if (info.getLong("size") != data.length
              || !info.getString("sha256").equals(PckPatcher.sha(data)))
            throw new IOException("Save backup checksum mismatch: " + name);
        }
      } else if (!imported.contains("savegame.res")) {
        throw new IOException("Select a backup ZIP or a ZIP containing savegame.res at its root.");
      }
      // Retain a portable backup separately from the transaction journal.
      File backups = new File(root, ".untilthen-backups");
      if (!backups.isDirectory() && !backups.mkdirs())
        throw new IOException("Cannot back up current saves.");
      File temporary =
          File.createTempFile(
              "before-import-" + System.currentTimeMillis() + "-", ".zip.tmp", backups);
      File archive = new File(temporary.getPath().substring(0, temporary.getPath().length() - 4));
      try {
        try (FileOutputStream stream = new FileOutputStream(temporary)) {
          exportData(root, stream);
        }
        try (RandomAccessFile sync = new RandomAccessFile(temporary, "rw")) {
          sync.getFD().sync();
        }
        if (!temporary.renameTo(archive)) throw new IOException("Cannot finalize save backup.");
      } finally {
        if (temporary.exists()) temporary.delete();
      }
      copyData(root, previous);
      PckPatcher.atomicWrite(new File(dir, "active"), new byte[] {1});
      clearData(root);
      boolean first = true;
      for (String name : files(next)) {
        File target = safe(root, name);
        if (!target.getParentFile().isDirectory() && !target.getParentFile().mkdirs())
          throw new IOException("Cannot create save directory.");
        PckPatcher.atomicWrite(target, read(safe(next, name)));
        if (first) {
          first = false;
          hook.afterFirstWrite();
        }
      }
      PckPatcher.atomicWrite(new File(dir, "committed"), new byte[] {1});
      hook.afterCommit();
      recover(root);
      return imported.size();
    } catch (JSONException ex) {
      throw new IOException("Invalid save backup manifest.", ex);
    } finally {
      if (dir.exists()) recover(root);
    }
  }
}
