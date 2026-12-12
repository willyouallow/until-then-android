package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Iterator;
import org.json.*;

/** Publishes a fully installed incoming pack while retaining a recoverable old pack. */
public final class PackFiles {
  private PackFiles() {}

  private static File sibling(File pack, String suffix) {
    return new File(pack.getPath() + suffix);
  }

  public static void publish(File incoming, File pack) throws IOException {
    File state = PatchApplier.stateFile(incoming);
    if (!state.isFile()) throw new IOException("Incoming pack has not been installed.");
    PckPatcher.atomicWrite(sibling(pack, ".publish"), PckPatcher.readFile(state, 16 << 20));
    recover(incoming, pack);
  }

  public static void recover(File incoming, File pack) throws IOException {
    File marker = sibling(pack, ".publish");
    if (!marker.isFile()) return;
    File backup = sibling(pack, ".previous"), backupState = sibling(pack, ".previous.android.json");
    File state = PatchApplier.stateFile(pack), nextState = PatchApplier.stateFile(incoming);
    try {
      JSONObject expected =
          new JSONObject(new String(PckPatcher.readFile(marker, 16 << 20), StandardCharsets.UTF_8));
      if (incoming.isFile()) {
        verify(incoming, expected);
        if (pack.exists()) {
          if (backup.exists()) throw new IOException("Ambiguous interrupted pack replacement.");
          move(pack, backup);
        }
        if (state.exists()) move(state, backupState);
        move(incoming, pack);
      }
      verify(pack, expected);
      PckPatcher.atomicWrite(state, expected.toString().getBytes(StandardCharsets.UTF_8));
      // Keep the marker until cleanup finishes, so a crash cannot strand a backup
      // which would prevent the next import.
      for (File obsolete :
          new File[] {
            backup,
            backupState,
            nextState,
            sibling(incoming, ".source.json"),
            sibling(incoming, ".lock")
          })
        if (obsolete.exists() && !obsolete.delete())
          throw new IOException("Cannot remove superseded import: " + obsolete.getName());
      if (!marker.delete()) throw new IOException("Cannot finalize imported pack.");
    } catch (JSONException ex) {
      throw new IOException("Invalid imported-pack state.", ex);
    }
  }

  private static void verify(File pack, JSONObject state) throws IOException, JSONException {
    if (!pack.isFile()) throw new IOException("Imported pack is missing.");
    JSONObject outputs = state.getJSONObject("outputs");
    HashSet<String> targets = new HashSet<>();
    Iterator<String> names = outputs.keys();
    while (names.hasNext()) targets.add(names.next());
    try (PckPatcher pck = new PckPatcher(pack, targets)) {
      for (String name : targets) {
        if (!PckPatcher.sha(pck.readBytes(name)).equals(outputs.getString(name)))
          throw new IOException("Imported pack verification failed: " + name);
      }
    }
  }

  private static void move(File from, File to) throws IOException {
    if (!from.renameTo(to)) throw new IOException("Cannot publish " + from.getName());
  }
}
