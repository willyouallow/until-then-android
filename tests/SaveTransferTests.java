package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Real archive/transaction tests with synthetic save data only. */
public final class SaveTransferTests {
  static File root;

  static void check(boolean value, String message) {
    if (!value) throw new AssertionError(message);
  }

  static byte[] bytes(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  static void put(File dir, String name, String value) throws Exception {
    File f = new File(dir, name);
    f.getParentFile().mkdirs();
    Files.write(f.toPath(), bytes(value));
  }

  static String get(File dir, String name) throws Exception {
    return new String(Files.readAllBytes(new File(dir, name).toPath()), StandardCharsets.UTF_8);
  }

  static byte[] zip(Map<String, byte[]> files) throws Exception {
    ByteArrayOutputStream data = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(data)) {
      for (Map.Entry<String, byte[]> e : files.entrySet()) {
        zip.putNextEntry(new ZipEntry(e.getKey()));
        zip.write(e.getValue());
        zip.closeEntry();
      }
    }
    return data.toByteArray();
  }

  static byte[] exported(File dir) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    SaveTransfer.exportData(dir, out);
    return out.toByteArray();
  }

  static Map<String, String> snapshot(byte[] archive) throws Exception {
    Map<String, String> result = new TreeMap<>();
    try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
      ZipEntry entry;
      byte[] buffer = new byte[32768];
      while ((entry = zip.getNextEntry()) != null) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int n;
        while ((n = zip.read(buffer)) != -1) data.write(buffer, 0, n);
        result.put(entry.getName(), PckPatcher.sha(data.toByteArray()));
      }
    }
    return result;
  }

  static void rejected(byte[] archive, File destination) throws Exception {
    Map<String, String> before = snapshot(exported(destination));
    boolean rejected = false;
    try {
      SaveTransfer.importData(destination, new ByteArrayInputStream(archive));
    } catch (IOException expected) {
      rejected = true;
    }
    check(rejected, "Invalid backup accepted");
    check(before.equals(snapshot(exported(destination))), "Failed import changed user data");
    check(get(destination, "savegame.res").equals("old"), "Failed import changed progress");
    check(get(destination, "UntilThen.pck").equals("pack unchanged"), "Import changed PCK");
  }

  public static void main(String[] args) throws Exception {
    root = new File(args[0]);
    root.mkdirs();
    File source = new File(root, "source"), target = new File(root, "target");
    if (args.length > 1 && args[1].startsWith("crash")) {
      final boolean committed = args[1].equals("crash-committed");
      put(target, "savegame.res", "old");
      put(target, "settings.res", "old settings");
      put(target, "store/2.5a/story.json", "old story");
      put(target, "UntilThen.pck", "pack unchanged");
      put(source, "savegame.res", "new");
      put(source, "settings.res", "new settings");
      put(source, "store/2.5a/story.json", "new story");
      SaveTransfer.importData(
          target,
          new ByteArrayInputStream(exported(source)),
          new SaveTransfer.CommitHook() {
            public void afterFirstWrite() {
              if (!committed) Runtime.getRuntime().halt(78);
            }

            public void afterCommit() {
              if (committed) Runtime.getRuntime().halt(79);
            }
          });
      throw new AssertionError("Crash hook did not run");
    }
    if (args.length > 1 && args[1].equals("recover")) {
      boolean committed = args.length > 2 && args[2].equals("committed");
      SaveTransfer.recover(target);
      check(
          get(target, "savegame.res").equals(committed ? "new" : "old"),
          "Crash recovery lost progress");
      check(
          get(target, "settings.res").equals(committed ? "new settings" : "old settings"),
          "Crash recovery lost settings");
      check(
          get(target, "store/2.5a/story.json").equals(committed ? "new story" : "old story"),
          "Crash recovery lost story state");
      check(get(target, "UntilThen.pck").equals("pack unchanged"), "Crash recovery changed PCK");
      check(SaveTransfer.latestBackup(target).isFile(), "Pre-import backup not retained");
      System.out.println(
          committed
              ? "PASS save import process-death preserves committed profile"
              : "PASS save import process-death rollback");
      return;
    }
    put(source, "savegame.res", "new");
    put(source, "savegame.bak.res", "previous scene");
    put(source, "settings.res", "new settings");
    put(source, "input.res", "controls");
    put(source, "touch_controls.cfg", "[touch]\nopacity=0.32\n");
    put(source, "store/2.5a/story.json", "new story");
    put(source, "UntilThen.pck", "never export game");
    put(source, "shader_cache/secret", "cache");
    put(target, "savegame.res", "old");
    put(target, "UntilThen.pck", "pack unchanged");
    put(target, "store/1.1a/stale.json", "stale");
    put(target, "shader_cache/keep", "keep");
    byte[] archive = exported(source);
    int count = SaveTransfer.importData(target, new ByteArrayInputStream(archive));
    check(count == 6, "Backup file count");
    for (String name :
        new String[] {
          "savegame.res",
          "savegame.bak.res",
          "settings.res",
          "input.res",
          "touch_controls.cfg",
          "store/2.5a/story.json"
        }) check(get(target, name).equals(get(source, name)), "Round trip mismatch: " + name);
    check(!new File(target, "store/1.1a/stale.json").exists(), "Old scene state not replaced");
    check(
        !new File(target, "store/1.1a").exists(),
        "Empty old scene could shadow restored story state");
    check(get(target, "UntilThen.pck").equals("pack unchanged"), "Pack overwritten");
    check(get(target, "shader_cache/keep").equals("keep"), "Cache overwritten");
    try (InputStream old = new FileInputStream(SaveTransfer.latestBackup(target))) {
      SaveTransfer.importData(target, old);
    }
    check(get(target, "savegame.res").equals("old"), "Pre-import backup not restorable");
    System.out.println(
        "PASS saves, settings, controls and story state round trip; prior backup restore");

    for (String name :
        new String[] {
          "../escape", "/savegame.res", "store/../savegame.res", "UntilThen.pck", "evil.gd"
        }) {
      Map<String, byte[]> bad = new LinkedHashMap<>();
      bad.put("savegame.res", bytes("new"));
      bad.put(name, bytes("bad"));
      rejected(zip(bad), target);
    }
    rejected(Arrays.copyOf(archive, archive.length - 22), target);
    rejected(Arrays.copyOf(archive, archive.length / 2), target);
    Map<String, byte[]> corrupt = new LinkedHashMap<>();
    corrupt.put("savegame.res", bytes("new"));
    corrupt.put(
        "untilthen-backup.json",
        bytes(
            new JSONObject()
                .put("format", "untilthen-user-data")
                .put("schema", 1)
                .put(
                    "files",
                    new JSONObject()
                        .put("savegame.res", new JSONObject().put("size", 3).put("sha256", "bad")))
                .toString()));
    rejected(zip(corrupt), target);
    Map<String, byte[]> duplicate = new LinkedHashMap<>();
    duplicate.put("savegame.res", bytes("one"));
    duplicate.put("settings.res", bytes("two"));
    byte[] dupe = zip(duplicate),
        beforeName = bytes("settings.res"),
        afterName = bytes("savegame.res");
    for (int i = 0; i <= dupe.length - beforeName.length; i++) {
      boolean match = true;
      for (int j = 0; j < beforeName.length; j++) if (dupe[i + j] != beforeName[j]) match = false;
      if (match) System.arraycopy(afterName, 0, dupe, i, afterName.length);
    }
    rejected(dupe, target);
    Map<String, byte[]> oversize = new LinkedHashMap<>();
    oversize.put("savegame.res", new byte[(int) SaveTransfer.FILE_LIMIT + 1]);
    rejected(zip(oversize), target);
    Map<String, byte[]> directoryData = new LinkedHashMap<>();
    directoryData.put("store/", new byte[65536]);
    rejected(zip(directoryData), target);
    ByteArrayOutputStream damaged = new ByteArrayOutputStream();
    try (ZipOutputStream zip = new ZipOutputStream(damaged)) {
      byte[] payload = bytes("damaged save");
      CRC32 crc = new CRC32();
      crc.update(payload);
      ZipEntry e = new ZipEntry("savegame.res");
      e.setMethod(ZipEntry.STORED);
      e.setSize(payload.length);
      e.setCrc(crc.getValue());
      zip.putNextEntry(e);
      zip.write(payload);
      zip.closeEntry();
    }
    byte[] badCrc = damaged.toByteArray();
    badCrc[30 + "savegame.res".length()] ^= 1;
    rejected(badCrc, target);
    System.out.println(
        "PASS rejected traversal, game files, checksum mismatch, duplicate entries and"
            + " decompression overflow without changing progress");

    Map<String, byte[]> pc = new LinkedHashMap<>();
    pc.put("savegame.res", bytes("PC progress"));
    pc.put("store/3.1a/chat.json", bytes("PC chat"));
    SaveTransfer.importData(target, new ByteArrayInputStream(zip(pc)));
    check(get(target, "savegame.res").equals("PC progress"), "Plain PC ZIP not imported");
    check(!new File(target, "input.res").exists(), "Previous controls not removed on full restore");
    System.out.println("PASS plain PC save-folder ZIP");

    File empty = new File(root, "empty");
    empty.mkdirs();
    SaveTransfer.importData(target, new ByteArrayInputStream(exported(empty)));
    check(!new File(target, "savegame.res").exists(), "Empty prior state could not be restored");
    check(get(target, "UntilThen.pck").equals("pack unchanged"), "Empty restore changed PCK");
    System.out.println("PASS restore an empty initial profile without touching the pack");

    put(target, "savegame.res", "committed profile");
    put(target, ".untilthen-transfer/active", "1");
    put(target, ".untilthen-transfer/committed", "1");
    SaveTransfer.recover(target);
    check(
        get(target, "savegame.res").equals("committed profile"),
        "Committed cleanup tried to restore missing old data");
    put(target, ".untilthen-transfer/old/settings.res", "partially removed old state");
    SaveTransfer.recover(target);
    check(
        get(target, "savegame.res").equals("committed profile"),
        "Disarmed cleanup changed live profile");
    System.out.println("PASS recovery during partial transaction cleanup");

    File outside = new File(root, "outside");
    outside.mkdirs();
    File linked = new File(root, "linked");
    linked.mkdirs();
    Files.createSymbolicLink(new File(linked, "store").toPath(), outside.toPath().toAbsolutePath());
    boolean blocked = false;
    try {
      SaveTransfer.importData(linked, new ByteArrayInputStream(archive));
    } catch (IOException expected) {
      blocked = true;
    }
    check(blocked && outside.list().length == 0, "Linked save directory followed");
    System.out.println("PASS refused linked save destination");
  }
}
