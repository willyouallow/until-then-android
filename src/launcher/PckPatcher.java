package com.polychroma.untilthen;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * In-place patcher for Godot 4 .pck archives.
 *
 * Replaces entries that already exist in the pack: new bytes are appended,
 * 16-byte aligned, and the directory records (offset/size/md5) are rewritten.
 * The directory keeps its size, so paths and header stay valid.
 */
public class PckPatcher {

    private static final int ALIGN = 16;

    public interface Progress {
        void onProgress(int done, int total, String name);
        boolean isCancelled();
    }

    private static final class Entry {
        long recPos;
        long offset;
        long size;
        int flags;
    }

    private final RandomAccessFile raf;
    private final Map<String, Entry> entries = new HashMap<>();
    private long fileBase;

    public PckPatcher(File pck) throws IOException {
        raf = new RandomAccessFile(pck, "rw");
        readIndex();
    }

    public void close() {
        try {
            raf.close();
        } catch (IOException ignored) {
        }
    }

    private int u32() throws IOException {
        byte[] b = new byte[4];
        raf.readFully(b);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private long u64() throws IOException {
        byte[] b = new byte[8];
        raf.readFully(b);
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong();
    }

    private void readIndex() throws IOException {
        raf.seek(0);
        byte[] magic = new byte[4];
        raf.readFully(magic);
        if (magic[0] != 'G' || magic[1] != 'D' || magic[2] != 'P' || magic[3] != 'C') {
            throw new IOException("это не Godot .pck");
        }
        u32(); // version
        u32(); // major
        u32(); // minor
        u32(); // patch
        u32(); // flags
        fileBase = u64();
        raf.skipBytes(64);
        int count = u32();

        for (int i = 0; i < count; i++) {
            int plen = u32();
            byte[] raw = new byte[plen];
            raf.readFully(raw);
            int end = raw.length;
            while (end > 0 && raw[end - 1] == 0) {
                end--;
            }
            String path = new String(raw, 0, end, java.nio.charset.StandardCharsets.UTF_8);

            Entry e = new Entry();
            e.recPos = raf.getFilePointer();
            e.offset = u64();
            e.size = u64();
            raf.skipBytes(16); // md5, recomputed for replaced files
            e.flags = u32();
            entries.put(path, e);
        }
    }

    /**
     * Replaces every file from the zip that exists in the pack.
     *
     * @return number of replaced entries
     */
    public int patchFromZip(File zipFile, Progress progress) throws IOException {
        int total;
        try (ZipFile zip = new ZipFile(zipFile)) {
            total = zip.size();
            java.util.Enumeration<? extends ZipEntry> en = zip.entries();
            java.util.List<ZipEntry> work = new java.util.ArrayList<>();
            while (en.hasMoreElements()) {
                ZipEntry ze = en.nextElement();
                if (!ze.isDirectory()) {
                    work.add(ze);
                }
            }

            FileChannel out = raf.getChannel();
            long end = out.size();
            long misalign = end % ALIGN;
            long pos = misalign == 0 ? end : end + (ALIGN - misalign);
            if (pos != end) {
                raf.seek(end);
                raf.write(new byte[(int) (pos - end)]);
            }

            MessageDigest md5 = newMd5();
            byte[] buf = new byte[1 << 20];
            int done = 0;

            for (ZipEntry ze : work) {
                if (progress != null && progress.isCancelled()) {
                    break;
                }
                String path = "res://" + ze.getName().replace('\\', '/');
                Entry target = entries.get(path);
                if (target == null) {
                    continue;
                }

                md5.reset();
                long written = 0;
                long start = pos;
                try (java.io.InputStream in = zip.getInputStream(ze)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        md5.update(buf, 0, n);
                        raf.seek(pos);
                        raf.write(buf, 0, n);
                        pos += n;
                        written += n;
                    }
                }
                int pad = (int) ((-written) % ALIGN);
                if (pad < 0) {
                    pad += ALIGN;
                }
                if (pad > 0) {
                    raf.seek(pos);
                    raf.write(new byte[pad]);
                    pos += pad;
                }

                // rewrite the directory record
                raf.seek(target.recPos);
                raf.write(longLE(start - fileBase));
                raf.write(longLE(written));
                raf.write(md5.digest());
                raf.write(intLE(target.flags));

                done++;
                if (progress != null) {
                    progress.onProgress(done, work.size(), ze.getName());
                }
            }
            return done;
        }
    }

    // ------------------------------------------------------------ entry api

    public boolean hasEntry(String path) {
        return entries.containsKey(path);
    }

    public byte[] readBytes(String path) throws IOException {
        Entry e = entries.get(path);
        if (e == null) {
            return null;
        }
        byte[] data = new byte[(int) e.size];
        raf.seek(fileBase + e.offset);
        raf.readFully(data);
        return data;
    }

    public String readText(String path) throws IOException {
        byte[] data = readBytes(path);
        return data == null ? null
                : new String(data, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Appends data and rewrites the directory record for an existing entry. */
    public void replaceEntry(String path, byte[] data) throws IOException {
        Entry target = entries.get(path);
        if (target == null) {
            throw new IOException("нет записи в pck: " + path);
        }
        FileChannel ch = raf.getChannel();
        long end = ch.size();
        long misalign = end % ALIGN;
        long pos = misalign == 0 ? end : end + (ALIGN - misalign);
        if (pos != end) {
            raf.seek(end);
            raf.write(new byte[(int) (pos - end)]);
        }
        raf.seek(pos);
        raf.write(data);
        int pad = (int) (((long) data.length % ALIGN == 0)
                ? 0 : ALIGN - ((long) data.length % ALIGN));
        if (pad > 0) {
            raf.seek(pos + data.length);
            raf.write(new byte[pad]);
        }

        byte[] md5 = newMd5().digest(data);
        raf.seek(target.recPos);
        raf.write(longLE(pos - fileBase));
        raf.write(longLE(data.length));
        raf.write(md5);
        raf.write(intLE(target.flags));
        target.offset = pos - fileBase;
        target.size = data.length;
    }

    private MessageDigest newMd5() throws IOException {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (Exception e) {
            throw new IOException("MD5 недоступен", e);
        }
    }

    private static byte[] longLE(long v) {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array();
    }

    private static byte[] intLE(int v) {
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array();
    }
}
