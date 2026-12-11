package com.polychroma.untilthen;

import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/** Streaming import; resumption verifies every byte of the existing prefix. */
public final class PackImporter {
  public interface Source {
    InputStream open() throws IOException;

    String identity();

    long size();
  }

  public interface Progress {
    void update(long done, long total, boolean verifying);

    boolean cancelled();
  }

  private PackImporter() {}

  public static void copy(Source source, File part, Progress p) throws IOException {
    File meta = new File(part.getPath() + ".source.json");
    boolean resume = false;
    try {
      if (part.isFile() && meta.isFile()) {
        JSONObject saved =
            new JSONObject(new String(PckPatcher.readFile(meta, 65536), StandardCharsets.UTF_8));
        resume =
            source.identity().equals(saved.getString("identity"))
                && source.size() == saved.getLong("size")
                && (source.size() < 0 || part.length() <= source.size());
      }
    } catch (JSONException ignored) {
    }
    InputStream stream = source.open();
    long done = 0;
    try {
      if (resume)
        try (InputStream old = new FileInputStream(part)) {
          byte[] a = new byte[65536], b = new byte[65536];
          int n;
          while ((n = old.read(a)) != -1) {
            check(p);
            if (fill(stream, b, n) != n || !equal(a, b, n)) {
              resume = false;
              break;
            }
            done += n;
            if (p != null) p.update(done, source.size(), true);
          }
        }
      if (!resume) {
        stream.close();
        stream = source.open();
        done = 0;
      }
      try {
        PckPatcher.atomicWrite(
            meta,
            new JSONObject()
                .put("identity", source.identity())
                .put("size", source.size())
                .toString()
                .getBytes(StandardCharsets.UTF_8));
      } catch (JSONException ex) {
        throw new IOException(ex);
      }
      try (FileOutputStream out = new FileOutputStream(part, resume)) {
        byte[] buffer = new byte[1 << 20];
        long synced = done;
        int n;
        InputStream in = stream;
        while ((n = in.read(buffer)) != -1) {
          check(p);
          out.write(buffer, 0, n);
          done += n;
          if (done - synced >= (16L << 20)) {
            out.getFD().sync();
            synced = done;
          }
          if (p != null) p.update(done, source.size(), false);
        }
        out.getFD().sync();
      }
    } finally {
      stream.close();
    }
    if (source.size() >= 0 && done != source.size())
      throw new IOException("Source size changed during copying.");
    try (RandomAccessFile f = new RandomAccessFile(part, "r")) {
      if (f.length() < 100 || Integer.reverseBytes(f.readInt()) != 0x43504447)
        throw new IOException("Select a Godot UntilThen.pck file.");
    }
    try {
      PckPatcher.atomicWrite(
          meta,
          new JSONObject()
              .put("identity", source.identity())
              .put("size", source.size())
              .put("complete", true)
              .put("length", done)
              .toString()
              .getBytes(StandardCharsets.UTF_8));
    } catch (JSONException ex) {
      throw new IOException(ex);
    }
  }

  public static boolean complete(File part) {
    try {
      JSONObject m =
          new JSONObject(
              new String(
                  PckPatcher.readFile(new File(part.getPath() + ".source.json"), 65536),
                  StandardCharsets.UTF_8));
      return m.optBoolean("complete") && part.isFile() && part.length() == m.getLong("length");
    } catch (Exception ex) {
      return false;
    }
  }

  private static int fill(InputStream in, byte[] bytes, int count) throws IOException {
    int got = 0, n;
    while (got < count && (n = in.read(bytes, got, count - got)) != -1) got += n;
    return got;
  }

  private static boolean equal(byte[] a, byte[] b, int count) {
    for (int i = 0; i < count; i++) if (a[i] != b[i]) return false;
    return true;
  }

  private static void check(Progress p) throws InterruptedIOException {
    if (p != null && p.cancelled())
      throw new InterruptedIOException("Copy cancelled. It can be resumed.");
  }
}
