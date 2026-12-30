package com.polychroma.untilthen;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Executable integration tests; all fixtures are synthetic, never game assets. */
public final class InstallerTests {
  static File root;
  static int tests;

  static void check(boolean yes, String message) {
    if (!yes) throw new AssertionError(message);
  }

  interface Checked {
    void run() throws Exception;
  }

  static void fails(Checked call) throws Exception {
    boolean failed = false;
    try {
      call.run();
    } catch (IOException ex) {
      failed = true;
    }
    check(failed, "Expected a rejected operation");
  }

  static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  static File fixture(String name, boolean large) throws Exception {
    File pack = new File(root, name);
    for (String suffix :
        new String[] {
          ".android.json", ".transaction", ".publish", ".previous", ".previous.android.json"
        }) new File(pack + suffix).delete();
    try (RandomAccessFile out = new RandomAccessFile(pack, "rw")) {
      out.setLength(0);
      out.write(bytes("GDPC"));
      for (int n : new int[] {2, 4, 1, 4, 0}) out.writeInt(Integer.reverseBytes(n));
      out.writeLong(Long.reverseBytes(4096));
      out.write(new byte[64]);
      out.writeInt(Integer.reverseBytes(2));
      String[] names = {"res://one.gd", "res://two.gd"};
      long[] offsets = {large ? 3000000000L : 4096, large ? 3000000032L : 4128};
      for (int i = 0; i < 2; i++) {
        byte[] path = bytes(names[i]), data = bytes("line " + i + "\n");
        out.writeInt(Integer.reverseBytes(path.length));
        out.write(path);
        out.writeLong(Long.reverseBytes(offsets[i] - 4096));
        out.writeLong(Long.reverseBytes(data.length));
        out.write(PckPatcher.digest("MD5", data));
        out.writeInt(0);
      }
      for (int i = 0; i < 2; i++) {
        out.seek(offsets[i]);
        out.write(bytes("line " + i + "\n"));
      }
    }
    return pack;
  }

  static File bundle(String name, String revision, String text, boolean bad) throws Exception {
    JSONObject patch =
        new JSONObject()
            .put(
                "hunks",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("line", 0)
                            .put("del", 1)
                            .put("ins", new JSONArray().put(text))));
    JSONArray targets = new JSONArray();
    for (int i = 0; i < 2; i++) {
      String original = "line " + i + "\n", result = text + "\n";
      JSONObject source =
          new JSONObject()
              .put("sha256", bad && i == 1 ? "bad" : PckPatcher.sha(bytes(original)))
              .put("result_sha256", PckPatcher.sha(bytes(result)))
              .put("patch", "hunks/" + i + ".json");
      targets.put(
          new JSONObject()
              .put("path", "res://" + (i == 0 ? "one" : "two") + ".gd")
              .put("kind", "hunks")
              .put("sources", new JSONArray().put(source)));
    }
    JSONObject manifest =
        new JSONObject()
            .put("schema", 1)
            .put("revision", revision)
            .put(
                "profile",
                new JSONObject()
                    .put("id", "synthetic")
                    .put("entry_count", 2)
                    .put("file_base", 4096))
            .put("targets", targets);
    File zip = new File(root, name);
    try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
      entry(out, "manifest.json", bytes(manifest.toString()));
      entry(out, "hunks/0.json", bytes(patch.toString()));
      entry(out, "hunks/1.json", bytes(patch.toString()));
    }
    return zip;
  }

  static void entry(ZipOutputStream z, String name, byte[] bytes) throws Exception {
    z.putNextEntry(new ZipEntry(name));
    z.write(bytes);
    z.closeEntry();
  }

  static String read(File pack, String path) throws Exception {
    try (PckPatcher p = new PckPatcher(pack)) {
      return new String(p.readBytes(path), StandardCharsets.UTF_8);
    }
  }

  static void passed(String name) {
    tests++;
    System.out.println("PASS " + name);
  }

  public static void main(String[] args) throws Exception {
    root = new File(args[0]);
    root.mkdirs();
    if (args.length > 1 && args[1].startsWith("crash")) {
      File p = fixture("crash.pck", false), b = bundle("crash.zip", "v1", "new", false);
      final String mode = args[1];
      PatchApplier.install(
          p,
          b,
          null,
          new PckPatcher.Progress() {
            public boolean isCancelled() {
              return false;
            }

            public void onProgress(int n, int total, String name) {
              if (mode.equals("crash") && !name.startsWith("Checking")
                  || mode.equals("crash-index") && name.startsWith("Index")
                  || mode.equals("crash-commit") && name.equals("Installed"))
                Runtime.getRuntime().halt(77);
            }
          });
      throw new AssertionError("Crash hook did not run");
    }
    if (args.length > 1 && args[1].equals("recover")) {
      File p = new File(root, "crash.pck");
      PckPatcher.recover(p, PatchApplier.stateFile(p));
      boolean committed = args.length > 2;
      check(
          read(p, "res://one.gd").equals(committed ? "new\n" : "line 0\n"),
          "Crash recovery content");
      if (!committed) check(p.length() == 4135, "Crash recovery length");
      passed(
          "process death recovery: "
              + (committed ? "preserved committed pack" : "restored original pack"));
      return;
    }
    File p = fixture("normal.pck", false), b = bundle("v1.zip", "v1", "new { \"quoted\" }", false);
    check(PatchApplier.install(p, b, null, null) == 2, "Install count");
    check(read(p, "res://one.gd").equals("new { \"quoted\" }\n"), "Real JSON parsing");
    passed("complete installation and quoted JSON strings");
    long length = p.length();
    byte[] state = PckPatcher.readFile(PatchApplier.stateFile(p), 1 << 20);
    check(PatchApplier.install(p, b, null, null) == 0, "Idempotent install");
    check(
        p.length() == length
            && Arrays.equals(state, PckPatcher.readFile(PatchApplier.stateFile(p), 1 << 20)),
        "No duplicate append/state rewrite");
    passed("same revision is idempotent");
    File next = bundle("v2.zip", "v2", "next", false);
    PatchApplier.install(p, next, null, null);
    check(read(p, "res://one.gd").equals("next\n"), "Upgrade from pristine baseline");
    passed("APK revision upgrade uses original script baseline");
    long updatedLength = p.length();
    File metadata = bundle("v3.zip", "v3", "next", false);
    check(PatchApplier.install(p, metadata, null, null) == 0, "Identical outputs");
    check(p.length() == updatedLength, "Metadata upgrade must not grow PCK");
    String updated = new String(PckPatcher.readFile(PatchApplier.stateFile(p), 1 << 20),
        StandardCharsets.UTF_8);
    check(new JSONObject(updated).getString("revision").equals("v3"), "Metadata committed");
    passed("revision with identical outputs commits without appending");
    File limited = fixture("limited.pck", false);
    try (PckPatcher filtered = new PckPatcher(limited, java.util.Collections.singleton("res://one.gd"))) {
      check(filtered.count == 2 && !filtered.hasEntry("res://two.gd"), "Only retain targets");
      check(Arrays.equals(filtered.readBytes("res://one.gd"), bytes("line 0\n")), "Buffered index");
    }
    try (RandomAccessFile broken = new RandomAccessFile(limited, "rw")) {
      broken.setLength(4103);
    }
    fails(() -> {
      try (PckPatcher ignored = new PckPatcher(limited, java.util.Collections.singleton("res://one.gd"))) {}
    });
    passed("filtered index still rejects out-of-bounds non-targets");
    File bad = fixture("bad.pck", false), badZip = bundle("bad.zip", "bad", "bad", true);
    byte[] before = PckPatcher.readFile(bad, 1 << 20);
    fails(() -> PatchApplier.install(bad, badZip, null, null));
    check(
        Arrays.equals(before, PckPatcher.readFile(bad, 1 << 20))
            && !PatchApplier.stateFile(bad).exists(),
        "Preflight made no writes");
    passed("late incompatible target rejected before any write");
    File cancel = fixture("cancel.pck", false);
    byte[] original = PckPatcher.readFile(cancel, 1 << 20);
    final boolean[] stop = {false};
    fails(
        () ->
            PatchApplier.install(
                cancel,
                b,
                null,
                new PckPatcher.Progress() {
                  public boolean isCancelled() {
                    return stop[0];
                  }

                  public void onProgress(int n, int total, String name) {
                    if (!name.startsWith("Checking")) stop[0] = true;
                  }
                }));
    check(Arrays.equals(original, PckPatcher.readFile(cancel, 1 << 20)), "Cancellation rollback");
    passed("cancellation during appending rolls back all bytes");
    File sparse = fixture("large.pck", true);
    PatchApplier.install(sparse, b, null, null);
    check(read(sparse, "res://two.gd").startsWith("new"), "64-bit offsets");
    passed("PCK offsets beyond 2 GiB");
    fails(
        () ->
            PatchApplier.applyHunks(
                "x", new JSONObject("{\"hunks\":[{\"line\":5,\"del\":1,\"ins\":[]}]}")));
    fails(
        () ->
            PatchApplier.applyBinary(
                bytes("x"), new JSONObject("{\"ops\":[{\"o\":5,\"d\":1,\"i\":\"\"}]}")));
    passed("invalid text and binary ranges are errors");
    byte[] a = new byte[3000000], other = new byte[a.length];
    Arrays.fill(a, (byte) 65);
    Arrays.fill(other, (byte) 66);
    for (byte[] data : new byte[][] {a, other}) System.arraycopy(bytes("GDPC"), 0, data, 0, 4);
    File part = new File(root, "copy.part");
    final byte[][] source = {a};
    final String[] identity = {"first"};
    PackImporter.Source input =
        new PackImporter.Source() {
          public InputStream open() {
            return new ByteArrayInputStream(source[0]);
          }

          public String identity() {
            return identity[0];
          }

          public long size() {
            return -1;
          }
        };
    final boolean[] cancelled = {false};
    fails(
        () ->
            PackImporter.copy(
                input,
                part,
                new PackImporter.Progress() {
                  public boolean cancelled() {
                    return cancelled[0];
                  }

                  public void update(long done, long total, boolean verifying) {
                    cancelled[0] = true;
                  }
                }));
    check(part.length() > 0 && part.length() < a.length, "Partial copy retained");
    cancelled[0] = false;
    PackImporter.copy(input, part, null);
    check(Arrays.equals(a, PckPatcher.readFile(part, 4 << 20)), "Resume bytes");
    passed("unknown-size provider, cancellation and resumption");
    source[0] = other;
    identity[0] = "second";
    PackImporter.copy(input, part, null);
    check(Arrays.equals(other, PckPatcher.readFile(part, 4 << 20)), "Mixed source prevented");
    passed("selecting another URI starts a fresh copy");
    byte[] changed = other.clone();
    changed[1500000] = 67;
    source[0] = changed;
    PackImporter.copy(input, part, null);
    check(Arrays.equals(changed, PckPatcher.readFile(part, 4 << 20)), "Changed middle detected");
    passed("same URI and size with changed middle cannot mix files");
    File finalPack = fixture("publish.pck", false), incoming = fixture("publish.pck.part", false);
    PatchApplier.install(incoming, b, null, null);
    PackFiles.publish(incoming, finalPack);
    check(read(finalPack, "res://one.gd").startsWith("new"), "Publishing installed incoming");
    check(
        !incoming.exists() && !new File(finalPack + ".publish").exists(), "Publication finalized");
    passed("installed pack and state publish together");
    for (int phase = 0; phase < 4; phase++) {
      File main = fixture("recover-" + phase + ".pck", false),
          partPack = fixture("recover-" + phase + ".pck.part", false);
      PatchApplier.install(main, b, null, null);
      PatchApplier.install(partPack, next, null, null);
      PckPatcher.atomicWrite(
          new File(main + ".publish"),
          PckPatcher.readFile(PatchApplier.stateFile(partPack), 1 << 20));
      if (phase >= 1) check(main.renameTo(new File(main + ".previous")), "Simulated pack rename");
      if (phase >= 2)
        check(
            PatchApplier.stateFile(main).renameTo(new File(main + ".previous.android.json")),
            "Simulated state rename");
      if (phase >= 3) check(partPack.renameTo(main), "Simulated incoming rename");
      PackFiles.recover(partPack, main);
      check(read(main, "res://one.gd").equals("next\n"), "Recovered publication phase " + phase);
      check(!new File(main + ".previous").exists(), "No stranded backup");
    }
    passed("interrupted publication recovers at all four rename phases");
    File psDir = new File(root, "port-settings-mali");
    psDir.mkdirs();
    PortSettings ps = new PortSettings();
    check(ps.disableOcclusionCulling, "Occlusion culling disabled by default");
    check(PortSettings.MALI_AUTO.equals(ps.maliSafeMode), "Mali safe mode auto by default");
    ps.renderer = PortSettings.RENDERER_COMPATIBILITY;
    ps.maliSafeMode = PortSettings.MALI_ON;
    ps.disableOcclusionCulling = false;
    ps.save(psDir);
    PortSettings psReload = PortSettings.load(psDir);
    check(PortSettings.RENDERER_COMPATIBILITY.equals(psReload.renderer), "GLES3 renderer persisted");
    check(PortSettings.MALI_ON.equals(psReload.maliSafeMode), "Mali safe mode persisted");
    check(!psReload.disableOcclusionCulling, "Occlusion culling toggle persisted");
    String cfgText = psReload.toGodotConfig();
    check(cfgText.contains("renderer=\"gl_compatibility\""), "GLES3 written to cfg");
    check(cfgText.contains("mali_safe_mode=\"on\""), "mali_safe_mode written to cfg");
    check(cfgText.contains("disable_occlusion_culling=false"), "disable_occlusion_culling written to cfg");
    check(psReload.summaryLine().contains("GLES3"), "GLES3 shown in summary");
    File ovFile = new File(psDir, PortSettings.OVERRIDE_CFG_NAME);
    check(ovFile.isFile(), "override.cfg written for GLES3");
    String ovText = new String(PckPatcher.readFile(ovFile, 4096), StandardCharsets.UTF_8);
    check(ovText.contains("gl_compatibility"), "override.cfg sets gl_compatibility");
    psReload.renderer = PortSettings.RENDERER_MOBILE;
    psReload.save(psDir);
    check(!ovFile.exists(), "override.cfg removed when switching back to Vulkan Mobile");
    passed("Mali/MediaTek Safe Mode & GLES3 settings + override.cfg persistence");
    System.out.println("Completed " + tests + " Java integration checks.");
  }
}
