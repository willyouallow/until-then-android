package com.polychroma.untilthen;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** Format-2 PCK editor with a durable undo journal. Never adds archive paths. */
public final class PckPatcher implements Closeable {
  public interface Progress {
    void onProgress(int done, int total, String name);

    boolean isCancelled();
  }

  public static final class Entry {
    public long record, offset, size;
    public int flags;
    public byte[] md5;
  }

  private final RandomAccessFile file;
  private final File path;
  private final Map<String, Entry> entries = new HashMap<>();
  public final long fileBase;
  public final int count;

  public PckPatcher(File path) throws IOException {
    this(path, null);
  }

  // Keep the entire index only for callers that need arbitrary archive paths.
  PckPatcher(File path, Set<String> targets) throws IOException {
    this.path = path;
    file = new RandomAccessFile(path, "rw");
    try (DataInputStream index =
        new DataInputStream(new BufferedInputStream(new FileInputStream(path), 128 << 10))) {
      long length = file.length();
      if (length < 100 || u32(index) != 0x43504447 || u32(index) != 2)
        throw new IOException("Expected a Godot format-2 PCK.");
      int major = u32(index), minor = u32(index);
      u32(index);
      if (major != 4 || minor != 1 || u32(index) != 0)
        throw new IOException("Expected an unencrypted Godot 4.1 PCK.");
      fileBase = u64(index);
      index.readFully(new byte[64]);
      count = u32(index);
      if (count < 1 || count > 1000000 || fileBase < 100 || fileBase > length)
        throw new IOException("Invalid PCK index.");
      Set<String> seen = targets == null ? null : new HashSet<>();
      long position = 100;
      byte[] raw = new byte[256], md5 = new byte[16];
      for (int i = 0; i < count; i++) {
        int n = u32(index);
        if (n < 1 || n > 65536) throw new IOException("Invalid PCK path.");
        position += 4 + n;
        if (position > fileBase - 36) throw new IOException("Overlapping PCK index.");
        if (raw.length < n) raw = new byte[n];
        index.readFully(raw, 0, n);
        while (n > 0 && raw[n - 1] == 0) n--;
        String name = new String(raw, 0, n, StandardCharsets.UTF_8);
        long offset = u64(index) + fileBase, size = u64(index);
        index.readFully(md5);
        int flags = u32(index);
        if (offset < fileBase || size < 0 || offset > length - size)
          throw new IOException("Entry outside PCK: " + name);
        if (seen != null ? !seen.add(name) : entries.containsKey(name))
          throw new IOException("Duplicate PCK entry: " + name);
        if (targets == null || targets.contains(name)) {
          Entry e = new Entry();
          e.record = position;
          e.offset = offset;
          e.size = size;
          e.md5 = md5.clone();
          e.flags = flags;
          entries.put(name, e);
        }
        position += 36;
      }
    } catch (Throwable ex) {
      file.close();
      if (ex instanceof IOException) throw (IOException) ex;
      throw new IOException("Invalid PCK index.", ex);
    }
  }

  private static int u32(DataInputStream index) throws IOException {
    return Integer.reverseBytes(index.readInt());
  }

  private static long u64(DataInputStream index) throws IOException {
    return Long.reverseBytes(index.readLong());
  }

  public boolean hasEntry(String name) {
    return entries.containsKey(name);
  }

  public Entry entry(String name) throws IOException {
    Entry e = entries.get(name);
    if (e == null) throw new IOException("Required file missing: " + name);
    if (e.flags != 0) throw new IOException("Encrypted target: " + name);
    return e;
  }

  public byte[] readAt(long offset, long size) throws IOException {
    if (size < 0 || size > 64L * 1024 * 1024 || offset < fileBase || offset > file.length() - size)
      throw new IOException("Invalid patch target size/offset.");
    byte[] bytes = new byte[(int) size];
    file.seek(offset);
    file.readFully(bytes);
    return bytes;
  }

  public byte[] readBytes(String name) throws IOException {
    Entry e = entry(name);
    byte[] b = readAt(e.offset, e.size);
    if (!Arrays.equals(e.md5, digest("MD5", b)))
      throw new IOException("Damaged game file: " + name);
    return b;
  }

  public byte[] readRawRecord(String name) throws IOException {
    Entry e = entry(name);
    byte[] b = new byte[36];
    file.seek(e.record);
    file.readFully(b);
    return b;
  }

  public void commit(
      Map<String, byte[]> changes, File stateFile, JSONObject state, Progress progress)
      throws IOException {
    commitWithRestores(changes, Collections.emptyMap(), stateFile, state, progress);
  }

  public void commitWithRestores(
      Map<String, byte[]> changes,
      Map<String, byte[]> restoreRecords,
      File stateFile,
      JSONObject state,
      Progress progress)
      throws IOException {
    File journal = journal(path);
    String id = UUID.randomUUID().toString();
    try {
      JSONObject undo = new JSONObject().put("transaction", id).put("length", file.length());
      undo.put(
          "state",
          stateFile.isFile()
              ? new String(readFile(stateFile, 16 << 20), StandardCharsets.UTF_8)
              : JSONObject.NULL);
      JSONArray records = new JSONArray();
      Set<String> allTouched = new LinkedHashSet<>(changes.keySet());
      allTouched.addAll(restoreRecords.keySet());
      for (String name : allTouched) {
        Entry e = entry(name);
        file.seek(e.record);
        byte[] b = new byte[36];
        file.readFully(b);
        records.put(new JSONObject().put("position", e.record).put("data", hex(b)));
      }
      undo.put("records", records);
      String payload = undo.toString();
      atomicWrite(
          journal,
          new JSONObject()
              .put("payload", payload)
              .put("sha256", sha(payload.getBytes(StandardCharsets.UTF_8)))
              .toString()
              .getBytes(StandardCharsets.UTF_8));
      Map<String, byte[]> next = new LinkedHashMap<>();
      int done = 0;
      for (Map.Entry<String, byte[]> item : changes.entrySet()) {
        checkCancelled(progress);
        byte[] data = item.getValue();
        long end = file.length(), start = (end + 15) & ~15L;
        file.seek(end);
        for (long p = end; p < start; p++) file.write(0);
        file.write(data);
        while ((file.getFilePointer() & 15) != 0) file.write(0);
        ByteBuffer record = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        record.putLong(start - fileBase).putLong(data.length).put(digest("MD5", data)).putInt(0);
        next.put(item.getKey(), record.array());
        if (progress != null) progress.onProgress(++done, changes.size(), item.getKey());
      }
      for (Map.Entry<String, byte[]> item : restoreRecords.entrySet()) {
        if (!next.containsKey(item.getKey())) {
          byte[] rawRec = item.getValue();
          if (rawRec == null || rawRec.length != 36)
            throw new IOException("Invalid restore record: " + item.getKey());
          next.put(item.getKey(), rawRec);
        }
      }
      file.getFD().sync();
      done = 0;
      for (Map.Entry<String, byte[]> item : next.entrySet()) {
        checkCancelled(progress);
        file.seek(entry(item.getKey()).record);
        file.write(item.getValue());
        if (progress != null) progress.onProgress(++done, next.size(), "Index " + item.getKey());
      }
      file.getFD().sync();
      state.put("transaction", id);
      atomicWrite(stateFile, state.toString().getBytes(StandardCharsets.UTF_8));
      if (progress != null) progress.onProgress(next.size(), Math.max(1, next.size()), "Installed");
      if (!journal.delete()) throw new IOException("Cannot finalize patch journal.");
    } catch (Throwable ex) {
      try {
        recover(path, stateFile);
      } catch (Throwable recovery) {
        ex.addSuppressed(recovery);
      }
      if (ex instanceof IOException) throw (IOException) ex;
      throw new IOException("Patch transaction failed.", ex);
    }
  }

  public static void recover(File pack, File stateFile) throws IOException {
    File journal = journal(pack);
    if (!journal.isFile()) return;
    try {
      JSONObject envelope =
          new JSONObject(new String(readFile(journal, 16 << 20), StandardCharsets.UTF_8));
      String payload = envelope.getString("payload");
      if (!sha(payload.getBytes(StandardCharsets.UTF_8)).equals(envelope.getString("sha256")))
        throw new IOException("Damaged recovery journal; game not started.");
      JSONObject undo = new JSONObject(payload), current = null;
      if (stateFile.isFile())
        try {
          current =
              new JSONObject(new String(readFile(stateFile, 16 << 20), StandardCharsets.UTF_8));
        } catch (JSONException ignored) {
        }
      boolean committed =
          current != null && undo.getString("transaction").equals(current.optString("transaction"));
      if (!committed) {
        try (RandomAccessFile f = new RandomAccessFile(pack, "rw")) {
          long length = undo.getLong("length");
          if (length < 100 || length > f.length())
            throw new IOException("Invalid recovery length.");
          JSONArray records = undo.getJSONArray("records");
          for (int i = 0; i < records.length(); i++) {
            JSONObject record = records.getJSONObject(i);
            long pos = record.getLong("position");
            byte[] bytes = unhex(record.getString("data"));
            if (pos < 100 || pos > length - 36 || bytes.length != 36)
              throw new IOException("Invalid recovery record.");
            f.seek(pos);
            f.write(bytes);
          }
          f.setLength(length);
          f.getFD().sync();
        }
        if (undo.isNull("state")) {
          if (stateFile.exists() && !stateFile.delete())
            throw new IOException("Cannot restore installation state.");
        } else atomicWrite(stateFile, undo.getString("state").getBytes(StandardCharsets.UTF_8));
      }
      if (!journal.delete()) throw new IOException("Cannot remove recovery journal.");
    } catch (JSONException ex) {
      throw new IOException("Invalid recovery journal.", ex);
    }
  }

  private static File journal(File pack) {
    return new File(pack.getPath() + ".transaction");
  }

  public static void atomicWrite(File path, byte[] bytes) throws IOException {
    File tmp = new File(path.getPath() + ".tmp");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(bytes);
      out.getFD().sync();
    }
    if (!tmp.renameTo(path)) throw new IOException("Cannot save " + path.getName());
  }

  public static byte[] readFile(File path, int limit) throws IOException {
    try (InputStream in = new FileInputStream(path)) {
      return readAll(in, limit);
    }
  }

  public static byte[] readAll(InputStream in, int limit) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] buffer = new byte[65536];
    int n;
    while ((n = in.read(buffer)) != -1) {
      if (out.size() > limit - n) throw new IOException("Patch target too large.");
      out.write(buffer, 0, n);
    }
    return out.toByteArray();
  }

  public static void checkCancelled(Progress p) throws InterruptedIOException {
    if (p != null && p.isCancelled())
      throw new InterruptedIOException("Installation cancelled; it can be resumed.");
  }

  public static byte[] digest(String name, byte[] data) throws IOException {
    try {
      return MessageDigest.getInstance(name).digest(data);
    } catch (Exception ex) {
      throw new IOException(ex);
    }
  }

  public static String sha(byte[] data) throws IOException {
    return hex(digest("SHA-256", data));
  }

  public static String hex(byte[] data) {
    char[] chars = "0123456789abcdef".toCharArray(), out = new char[data.length * 2];
    for (int i = 0; i < data.length; i++) {
      out[i * 2] = chars[(data[i] & 255) >>> 4];
      out[i * 2 + 1] = chars[data[i] & 15];
    }
    return new String(out);
  }

  public static byte[] unhex(String text) throws IOException {
    if ((text.length() & 1) != 0) throw new IOException("Invalid hex.");
    byte[] out = new byte[text.length() / 2];
    for (int i = 0; i < out.length; i++) {
      int a = Character.digit(text.charAt(i * 2), 16),
          b = Character.digit(text.charAt(i * 2 + 1), 16);
      if (a < 0 || b < 0) throw new IOException("Invalid hex.");
      out[i] = (byte) (a * 16 + b);
    }
    return out;
  }

  public void close() throws IOException {
    file.close();
  }
}
