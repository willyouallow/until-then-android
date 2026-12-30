package com.polychroma.untilthen;

import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Preflight every required source and result before the first PCK write. */
public final class PatchApplier {
  private PatchApplier() {}

  public static File stateFile(File pack) {
    return new File(pack.getPath() + ".android.json");
  }

  public static int install(File pack, File bundle, File translation, PckPatcher.Progress progress)
      throws IOException {
    try (RandomAccessFile guard = new RandomAccessFile(pack.getPath() + ".lock", "rw");
        FileLock lock = guard.getChannel().tryLock()) {
      if (lock == null) throw new IOException("Another installation is running.");
      File stateFile = stateFile(pack);
      PckPatcher.recover(pack, stateFile);
      try (ZipFile zip = new ZipFile(bundle)) {
        JSONObject manifest = json(read(zip, "manifest.json"));
        if (manifest.getInt("schema") != 1) throw new IOException("Unsupported patch manifest.");
        String revision = manifest.getString("revision");
        JSONObject profile = manifest.getJSONObject("profile");
        JSONArray targets = manifest.getJSONArray("targets");
        if (targets.length() == 0) throw new IOException("Empty patch set.");
        Set<String> names = new HashSet<>();
        for (int i = 0; i < targets.length(); i++)
          if (!names.add(targets.getJSONObject(i).getString("path")))
            throw new IOException("Duplicate patch target.");
        try (PckPatcher pck = new PckPatcher(pack, translation == null ? names : null)) {
          if (pck.count != profile.getInt("entry_count")
              || pck.fileBase != profile.getLong("file_base")) throw unsupported("PCK layout");
          JSONObject old = stateFile.isFile() ? json(PckPatcher.readFile(stateFile, 16 << 20)) : null;
          if (old != null && !profile.getString("id").equals(old.optString("profile")))
            throw unsupported("installation profile");
          if (translation == null && old != null && revision.equals(old.optString("revision"))) {
            for (int i = 0; i < targets.length(); i++) {
              PckPatcher.checkCancelled(progress);
              String name = targets.getJSONObject(i).getString("path");
              if (!PckPatcher.sha(pck.readBytes(name))
                  .equals(old.getJSONObject("outputs").getString(name)))
                throw new IOException("Installed file damaged: " + name);
              if (progress != null) progress.onProgress(i + 1, targets.length(), name);
            }
            return 0;
          }
          Map<String, byte[]> changes = new LinkedHashMap<>();
          if (translation != null) {
            try (ZipFile ru = new ZipFile(translation)) {
              Enumeration<? extends ZipEntry> files = ru.entries();
              long total = 0;
              while (files.hasMoreElements()) {
                PckPatcher.checkCancelled(progress);
                ZipEntry e = files.nextElement();
                if (e.isDirectory()) continue;
                String name = "res://" + e.getName().replace('\\', '/');
                if (!pck.hasEntry(name)) continue;
                if (e.getSize() < 0
                    || e.getSize() > 128L * 1024 * 1024
                    || total + e.getSize() > 128L * 1024 * 1024)
                  throw new IOException("Translation too large.");
                byte[] bytes;
                // Allocate the known ZIP size once: a large scene must not cause
                // ByteArrayOutputStream to double the launcher's peak memory.
                try (DataInputStream in = new DataInputStream(ru.getInputStream(e))) {
                  bytes = new byte[(int) e.getSize()];
                  in.readFully(bytes);
                  if (in.read() != -1) throw new IOException("Translation size mismatch.");
                }
                total += bytes.length;
                changes.put(name, bytes);
              }
            }
            if (changes.isEmpty()) throw unsupported("translation pack");
          }
          JSONObject bases = new JSONObject(), outputs = new JSONObject();
          for (int i = 0; i < targets.length(); i++) {
            PckPatcher.checkCancelled(progress);
            JSONObject target = targets.getJSONObject(i);
            String name = target.getString("path");
            byte[] current = pck.readBytes(name), base = current;
            if (old != null && old.getJSONObject("baselines").has(name)) {
              if (!PckPatcher.sha(current).equals(old.getJSONObject("outputs").getString(name)))
                throw new IOException("Installed file modified: " + name);
              base = PckPatcher.unhex(old.getJSONObject("baselines").getString(name));
            } else if (target.has("legacy_sha256")
                && target.getString("legacy_sha256").equals(PckPatcher.sha(current)))
              base = pck.readAt(target.getLong("original_offset"), target.getLong("original_size"));
            if (changes.containsKey(name)) base = changes.get(name);
            JSONArray sources = target.getJSONArray("sources");
            JSONObject source = null;
            String hash = PckPatcher.sha(base);
            for (int j = 0; j < sources.length(); j++)
              if (hash.equals(sources.getJSONObject(j).getString("sha256")))
                source = sources.getJSONObject(j);
            if (source == null) throw unsupported(name);
            String kind = target.getString("kind");
            byte[] result;
            if (kind.equals("hunks"))
              result =
                  applyHunks(
                          new String(base, StandardCharsets.UTF_8),
                          json(read(zip, source.getString("patch"))))
                      .getBytes(StandardCharsets.UTF_8);
            else if (kind.equals("file")) result = read(zip, source.getString("patch"));
            else if (kind.equals("binary"))
              result = applyBinary(base, json(read(zip, source.getString("patch"))));
            else throw new IOException("Unknown patch kind.");
            if (!PckPatcher.sha(result).equals(source.getString("result_sha256")))
              throw new IOException("Invalid patch result: " + name);
            bases.put(name, PckPatcher.hex(base));
            outputs.put(name, PckPatcher.sha(result));
            // A new revision may change only one script. Commit its state even
            // when every output is identical, without appending duplicate data.
            if (Arrays.equals(current, result)) changes.remove(name);
            else changes.put(name, result);
            if (progress != null) progress.onProgress(i + 1, targets.length(), "Checking " + name);
          }
          PckPatcher.checkCancelled(progress);
          JSONObject state =
              new JSONObject()
                  .put("schema", 1)
                  .put("profile", profile.getString("id"))
                  .put("revision", revision)
                  .put("baselines", bases)
                  .put("outputs", outputs);
          if (old != null && translation == null) {
            if (old.has("active_localization_id")) {
              state.put("active_localization_id", old.optString("active_localization_id", ""));
            }
            JSONObject prevLocOrig = old.optJSONObject("loc_originals");
            if (prevLocOrig != null) {
              state.put("loc_originals", prevLocOrig);
            }
          }
          pck.commit(changes, stateFile, state, progress);
          return changes.size();
        }
      } catch (JSONException ex) {
        throw new IOException("Invalid patch manifest or installation state.", ex);
      }
    } catch (OverlappingFileLockException ex) {
      throw new IOException("Another installation is running.", ex);
    }
  }

  public static String activeLocalizationId(File pack) {
    File sf = stateFile(pack);
    if (!sf.isFile()) return "";
    try {
      JSONObject j = json(PckPatcher.readFile(sf, 16 << 20));
      return j.optString("active_localization_id", "");
    } catch (Exception ex) {
      return "";
    }
  }

  public static final class LocalizationResult {
    public int appliedPck;
    public int extraOverlay;
    public int preservedAndroid;
    public int restoredVanilla;
  }

  /** Reversibly switch, apply, or disable a user localization pack (.zip or .pck), or repair damaged targets. */
  public static LocalizationResult applyLocalization(
      File pack,
      File bundle,
      File locPack,
      String locFormat,
      String locId,
      File extraOverlayZip,
      boolean repairMode,
      PckPatcher.Progress progress)
      throws IOException {
    try (RandomAccessFile guard = new RandomAccessFile(pack.getPath() + ".lock", "rw");
        FileLock lock = guard.getChannel().tryLock()) {
      if (lock == null) throw new IOException("Another installation is running.");
      File stateFile = stateFile(pack);
      PckPatcher.recover(pack, stateFile);
      try (ZipFile zip = new ZipFile(bundle)) {
        JSONObject manifest = json(read(zip, "manifest.json"));
        if (manifest.getInt("schema") != 1) throw new IOException("Unsupported patch manifest.");
        String revision = manifest.getString("revision");
        JSONObject profile = manifest.getJSONObject("profile");
        JSONArray targets = manifest.getJSONArray("targets");
        if (targets.length() == 0) throw new IOException("Empty patch set.");
        Set<String> targetNames = new HashSet<>();
        for (int i = 0; i < targets.length(); i++) {
          if (!targetNames.add(targets.getJSONObject(i).getString("path")))
            throw new IOException("Duplicate patch target.");
        }

        try (PckPatcher pck = new PckPatcher(pack, null)) {
          if (pck.count != profile.getInt("entry_count")
              || pck.fileBase != profile.getLong("file_base")) throw unsupported("PCK layout");
          JSONObject old = stateFile.isFile() ? json(PckPatcher.readFile(stateFile, 16 << 20)) : null;
          if (old != null && !profile.getString("id").equals(old.optString("profile")))
            throw unsupported("installation profile");

          JSONObject oldLocOriginals =
              old != null && old.optJSONObject("loc_originals") != null
                  ? old.optJSONObject("loc_originals")
                  : new JSONObject();

          Map<String, byte[]> locPckEntries = new LinkedHashMap<>();
          Map<String, byte[]> locExtraEntries = new LinkedHashMap<>();
          if (locPack != null) {
            if (progress != null) progress.onProgress(0, 100, "Reading localization pack…");
            LocalizationManager.visitPack(
                locPack,
                locFormat,
                (resPath, data) -> {
                  if (pck.hasEntry(resPath)) {
                    locPckEntries.put(resPath, data);
                  } else {
                    locExtraEntries.put(resPath, data);
                  }
                },
                progress);
            if (locPckEntries.isEmpty() && locExtraEntries.isEmpty()) {
              throw new IOException("Localization pack contains no usable game files.");
            }
          }

          LocalizationResult res = new LocalizationResult();
          Map<String, byte[]> changes = new LinkedHashMap<>();
          Map<String, byte[]> restoreRecords = new LinkedHashMap<>();
          JSONObject newLocOriginals = new JSONObject();

          // Restore any non-target paths previously overwritten by an older localization.
          Iterator<String> prevKeys = oldLocOriginals.keys();
          while (prevKeys.hasNext()) {
            String path = prevKeys.next();
            String origHex = oldLocOriginals.getString(path);
            if (targetNames.contains(path)) continue;
            if (locPckEntries.containsKey(path)) {
              newLocOriginals.put(path, origHex);
            } else {
              restoreRecords.put(path, PckPatcher.unhex(origHex));
              res.restoredVanilla++;
            }
          }

          // Stage non-target localized entries and preserve their vanilla PCK index records.
          for (Map.Entry<String, byte[]> item : locPckEntries.entrySet()) {
            String path = item.getKey();
            if (targetNames.contains(path)) continue;
            if (!newLocOriginals.has(path)) {
              newLocOriginals.put(path, PckPatcher.hex(pck.readRawRecord(path)));
            }
            changes.put(path, item.getValue());
            res.appliedPck++;
          }

          // Re-verify and apply all Android compatibility targets cleanly.
          JSONObject bases = new JSONObject(), outputs = new JSONObject();
          for (int i = 0; i < targets.length(); i++) {
            PckPatcher.checkCancelled(progress);
            JSONObject target = targets.getJSONObject(i);
            String name = target.getString("path");
            byte[] current = pck.readBytes(name);
            byte[] vanillaBase = current;

            if (old != null && old.getJSONObject("baselines").has(name)) {
              if (!repairMode
                  && !PckPatcher.sha(current).equals(old.getJSONObject("outputs").getString(name))) {
                throw new IOException("Installed file modified: " + name);
              }
              vanillaBase = PckPatcher.unhex(old.getJSONObject("baselines").getString(name));
              // In repair mode or when switching localizations, always fall back to verified original_offset
              // if the stored baseline itself came from a previous localization variant.
              if (locPack == null || repairMode) {
                byte[] origDisk =
                    pck.readAt(target.getLong("original_offset"), target.getLong("original_size"));
                if (findSource(target, PckPatcher.sha(origDisk)) != null) {
                  vanillaBase = origDisk;
                }
              }
            } else if (target.has("legacy_sha256")
                && target.getString("legacy_sha256").equals(PckPatcher.sha(current))) {
              vanillaBase =
                  pck.readAt(target.getLong("original_offset"), target.getLong("original_size"));
            } else if (repairMode) {
              byte[] origDisk =
                  pck.readAt(target.getLong("original_offset"), target.getLong("original_size"));
              if (findSource(target, PckPatcher.sha(origDisk)) != null) {
                vanillaBase = origDisk;
              }
            }

            byte[] base = vanillaBase;
            if (locPckEntries.containsKey(name)) {
              byte[] locBytes = locPckEntries.get(name);
              if (findSource(target, PckPatcher.sha(locBytes)) != null) {
                base = locBytes;
                res.appliedPck++;
              } else {
                // Unknown community modification to an Android-patched script:
                // keep the verified Android-compatible baseline so the game never breaks.
                res.preservedAndroid++;
              }
            }

            JSONObject source = findSource(target, PckPatcher.sha(base));
            if (source == null) {
              // Final fallback to verified pristine original on disk.
              byte[] origDisk =
                  pck.readAt(target.getLong("original_offset"), target.getLong("original_size"));
              source = findSource(target, PckPatcher.sha(origDisk));
              if (source == null) throw unsupported(name);
              base = origDisk;
            }

            String kind = target.getString("kind");
            byte[] result;
            if (kind.equals("hunks"))
              result =
                  applyHunks(
                          new String(base, StandardCharsets.UTF_8),
                          json(read(zip, source.getString("patch"))))
                      .getBytes(StandardCharsets.UTF_8);
            else if (kind.equals("file")) result = read(zip, source.getString("patch"));
            else if (kind.equals("binary"))
              result = applyBinary(base, json(read(zip, source.getString("patch"))));
            else throw new IOException("Unknown patch kind.");
            if (!PckPatcher.sha(result).equals(source.getString("result_sha256")))
              throw new IOException("Invalid patch result: " + name);
            bases.put(name, PckPatcher.hex(base));
            outputs.put(name, PckPatcher.sha(result));
            if (!Arrays.equals(current, result)) changes.put(name, result);
            if (progress != null) progress.onProgress(i + 1, targets.length(), "Checking " + name);
          }

          PckPatcher.checkCancelled(progress);
          if (extraOverlayZip != null) {
            if (locExtraEntries.isEmpty()) {
              if (extraOverlayZip.exists()) extraOverlayZip.delete();
            } else {
              writeExtraOverlayZip(extraOverlayZip, locExtraEntries);
              res.extraOverlay = locExtraEntries.size();
            }
          }

          JSONObject state =
              new JSONObject()
                  .put("schema", 1)
                  .put("profile", profile.getString("id"))
                  .put("revision", revision)
                  .put("baselines", bases)
                  .put("outputs", outputs)
                  .put("active_localization_id", locPack != null && locId != null ? locId : "")
                  .put("loc_originals", newLocOriginals);

          pck.commitWithRestores(changes, restoreRecords, stateFile, state, progress);
          return res;
        }
      } catch (JSONException ex) {
        throw new IOException("Invalid patch manifest or installation state.", ex);
      }
    } catch (OverlappingFileLockException ex) {
      throw new IOException("Another installation is running.", ex);
    }
  }

  private static JSONObject findSource(JSONObject target, String sha) throws JSONException {
    JSONArray sources = target.getJSONArray("sources");
    for (int j = 0; j < sources.length(); j++) {
      JSONObject s = sources.getJSONObject(j);
      if (sha.equals(s.getString("sha256"))) return s;
    }
    return null;
  }

  private static void writeExtraOverlayZip(File dest, Map<String, byte[]> entries)
      throws IOException {
    File parent = dest.getParentFile();
    if (parent != null && !parent.isDirectory()) parent.mkdirs();
    File tmp = new File(dest.getPath() + ".tmp");
    try (FileOutputStream fos = new FileOutputStream(tmp);
        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(fos))) {
      for (Map.Entry<String, byte[]> e : entries.entrySet()) {
        String name = e.getKey();
        if (name.startsWith("res://")) name = name.substring(6);
        ZipEntry ze = new ZipEntry(name);
        ze.setTime(0);
        zos.putNextEntry(ze);
        zos.write(e.getValue());
        zos.closeEntry();
      }
      zos.finish();
      fos.getFD().sync();
    }
    if (!tmp.renameTo(dest)) {
      tmp.delete();
      throw new IOException("Cannot save extra localization overlay.");
    }
  }

  private static IOException unsupported(String detail) {
    return new IOException(
        "Unsupported game build ("
            + detail
            + "). Select an original UntilThen.pck from a supported PC release.");
  }

  private static JSONObject json(byte[] data) throws IOException {
    try {
      return new JSONObject(new String(data, StandardCharsets.UTF_8));
    } catch (JSONException ex) {
      throw new IOException("Invalid JSON patch.", ex);
    }
  }

  private static byte[] read(ZipFile zip, String name) throws IOException {
    ZipEntry e = zip.getEntry(name);
    if (e == null || e.isDirectory()) throw new IOException("Missing patch: " + name);
    try (InputStream in = zip.getInputStream(e)) {
      return PckPatcher.readAll(in, 64 << 20);
    }
  }

  public static String applyHunks(String source, JSONObject patch) throws IOException {
    try {
      List<String> lines = new ArrayList<>(Arrays.asList(source.split("\n", -1)));
      JSONArray hunks = patch.getJSONArray("hunks");
      int end = 0;
      for (int i = 0; i < hunks.length(); i++) {
        JSONObject h = hunks.getJSONObject(i);
        int line = h.getInt("line"), del = h.getInt("del");
        if (line < end || del < 0 || line > lines.size() - del)
          throw new IOException("Invalid/overlapping hunk range.");
        end = line + del;
      }
      for (int i = hunks.length() - 1; i >= 0; i--) {
        JSONObject h = hunks.getJSONObject(i);
        int line = h.getInt("line");
        lines.subList(line, line + h.getInt("del")).clear();
        JSONArray ins = h.getJSONArray("ins");
        for (int j = 0; j < ins.length(); j++) lines.add(line + j, ins.getString(j));
      }
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < lines.size(); i++) {
        if (i > 0) out.append('\n');
        out.append(lines.get(i));
      }
      return out.toString();
    } catch (JSONException ex) {
      throw new IOException("Invalid text patch.", ex);
    }
  }

  public static byte[] applyBinary(byte[] original, JSONObject delta) throws IOException {
    try {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      JSONArray ops = delta.getJSONArray("ops");
      int cursor = 0;
      for (int i = 0; i < ops.length(); i++) {
        JSONObject op = ops.getJSONObject(i);
        int offset = op.getInt("o"), del = op.getInt("d");
        if (offset < cursor || del < 0 || offset > original.length - del)
          throw new IOException("Invalid binary delta range.");
        out.write(original, cursor, offset - cursor);
        out.write(PckPatcher.unhex(op.getString("i")));
        cursor = offset + del;
      }
      out.write(original, cursor, original.length - cursor);
      return out.toByteArray();
    } catch (JSONException ex) {
      throw new IOException("Invalid binary patch.", ex);
    }
  }
}
