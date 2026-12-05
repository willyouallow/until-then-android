package com.polychroma.untilthen;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Applies the Android patch set to a user's .pck.
 *
 * The patch bundle contains no game code: only line numbers with the lines this
 * project adds, our own small files (GDExtension manifests), and a binary delta
 * for project.binary. Everything else is read from the user's own archive.
 */
public final class PatchApplier {

    private PatchApplier() {
    }

    public static int apply(ZipFile bundle, PckPatcher pck,
                            PckPatcher.Progress progress) throws IOException {
        List<ZipEntry> work = new ArrayList<>();
        java.util.Enumeration<? extends ZipEntry> en = bundle.entries();
        while (en.hasMoreElements()) {
            ZipEntry ze = en.nextElement();
            if (!ze.isDirectory()) {
                work.add(ze);
            }
        }

        int done = 0;
        int total = work.size();
        for (ZipEntry ze : work) {
            if (progress != null && progress.isCancelled()) {
                break;
            }
            String name = ze.getName();
            if (name.startsWith("hunks/") && name.endsWith(".json")) {
                String target = "res://" + name.substring("hunks/".length(),
                        name.length() - ".json".length());
                String original = pck.readText(target);
                if (original == null) {
                    continue;
                }
                String patched = applyHunks(original, readAll(bundle, ze));
                pck.replaceEntry(target, patched.getBytes(StandardCharsets.UTF_8));
                done++;
            } else if (name.startsWith("files/")) {
                String target = "res://" + name.substring("files/".length());
                if (pck.hasEntry(target)) {
                    pck.replaceEntry(target, readAll(bundle, ze));
                    done++;
                }
            } else if (name.endsWith(".bdelta")) {
                String target = "res://" + name.substring(0, name.length() - ".bdelta".length());
                byte[] original = pck.readBytes(target);
                if (original == null) {
                    continue;
                }
                pck.replaceEntry(target, applyBinary(original,
                        new String(readAll(bundle, ze), StandardCharsets.UTF_8)));
                done++;
            }
            if (progress != null) {
                progress.onProgress(done, total, name);
            }
        }
        return done;
    }

    /** Minimal JSON reader for {"hunks":[{"line":N,"del":N,"ins":["..."]}]} */
    private static String applyHunks(String source, byte[] jsonBytes) throws IOException {
        String json = new String(jsonBytes, StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        int i = 0;
        int n = source.length();
        int start = 0;
        while (i < n) {
            char c = source.charAt(i);
            if (c == '\n') {
                lines.add(source.substring(start, i));
                start = i + 1;
            }
            i++;
        }
        lines.add(source.substring(start));

        int pos = json.indexOf("\"hunks\"");
        if (pos < 0) {
            return source;
        }
        pos = json.indexOf('[', pos);
        int depth = 0;
        int objStart = -1;
        // Collect hunks, apply from the end to keep indices valid.
        List<int[]> ranges = new ArrayList<>();
        List<String[]> inserts = new ArrayList<>();

        while (pos < json.length()) {
            char c = json.charAt(pos);
            if (c == '{') {
                if (depth == 0) {
                    objStart = pos;
                }
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && objStart >= 0) {
                    String obj = json.substring(objStart, pos + 1);
                    ranges.add(new int[]{
                            Integer.parseInt(field(obj, "line")),
                            Integer.parseInt(field(obj, "del"))
                    });
                    inserts.add(stringArray(obj));
                    objStart = -1;
                }
            } else if (c == ']' && depth == 0) {
                break;
            }
            pos++;
        }

        for (int h = ranges.size() - 1; h >= 0; h--) {
            int line = ranges.get(h)[0];
            int del = ranges.get(h)[1];
            if (line < 0 || line > lines.size()) {
                continue;
            }
            int end = Math.min(line + del, lines.size());
            List<String> repl = new ArrayList<>();
            java.util.Collections.addAll(repl, inserts.get(h));
            for (int k = end - 1; k >= line; k--) {
                lines.remove(k);
            }
            lines.addAll(line, repl);
        }

        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < lines.size(); k++) {
            sb.append(lines.get(k));
            if (k < lines.size() - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private static String field(String obj, String key) throws IOException {
        int k = obj.indexOf("\"" + key + "\"");
        if (k < 0) {
            throw new IOException("missing " + key);
        }
        int c = obj.indexOf(':', k);
        int e = c + 1;
        while (e < obj.length() && (obj.charAt(e) == ' ' || obj.charAt(e) == '\t')) {
            e++;
        }
        int s = e;
        while (e < obj.length() && (Character.isDigit(obj.charAt(e))
                || obj.charAt(e) == '-')) {
            e++;
        }
        return obj.substring(s, e);
    }

    private static String[] stringArray(String obj) throws IOException {
        int k = obj.indexOf("\"ins\"");
        if (k < 0) {
            return new String[0];
        }
        int open = obj.indexOf('[', k);
        int close = obj.lastIndexOf(']');
        if (open < 0 || close < open) {
            return new String[0];
        }
        List<String> out = new ArrayList<>();
        int i = open + 1;
        while (i < close) {
            char c = obj.charAt(i);
            if (c == '"') {
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < close) {
                    char d = obj.charAt(i);
                    if (d == '\\' && i + 1 < close) {
                        char nx = obj.charAt(i + 1);
                        switch (nx) {
                            case 'n': sb.append('\n'); i += 2; continue;
                            case 't': sb.append('\t'); i += 2; continue;
                            case 'r': sb.append('\r'); i += 2; continue;
                            case '"': sb.append('"'); i += 2; continue;
                            case '\\': sb.append('\\'); i += 2; continue;
                            case 'u':
                                sb.append((char) Integer.parseInt(
                                        obj.substring(i + 2, i + 6), 16));
                                i += 6;
                                continue;
                            default: sb.append(nx); i += 2; continue;
                        }
                    }
                    if (d == '"') {
                        i++;
                        break;
                    }
                    sb.append(d);
                    i++;
                }
                out.add(sb.toString());
            } else {
                i++;
            }
        }
        return out.toArray(new String[0]);
    }

    private static byte[] applyBinary(byte[] original, String delta) throws IOException {
        java.util.List<int[]> ranges = new ArrayList<>();
        java.util.List<byte[]> inserts = new ArrayList<>();

        int i = 0;
        while (true) {
            int k = delta.indexOf("{\"o\":", i);
            if (k < 0) {
                break;
            }
            int end = delta.indexOf('}', k);
            if (end < 0) {
                break;
            }
            String obj = delta.substring(k, end + 1);
            int o = Integer.parseInt(field(obj, "o"));
            int d = Integer.parseInt(field(obj, "d"));
            String hex = hexField(obj);
            ranges.add(new int[]{o, d});
            inserts.add(hex == null ? new byte[0] : fromHex(hex));
            i = end + 1;
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(original.length + 1024);
        int cursor = 0;
        for (int r = 0; r < ranges.size(); r++) {
            int o = ranges.get(r)[0];
            int d = ranges.get(r)[1];
            if (o > cursor) {
                out.write(original, cursor, o - cursor);
            }
            out.write(inserts.get(r));
            cursor = Math.min(o + d, original.length);
        }
        if (cursor < original.length) {
            out.write(original, cursor, original.length - cursor);
        }
        return out.toByteArray();
    }

    private static String hexField(String obj) {
        int k = obj.indexOf("\"i\":\"");
        if (k < 0) {
            return null;
        }
        int s = k + 5;
        int e = obj.indexOf('"', s);
        return e < 0 ? null : obj.substring(s, e);
    }

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] readAll(ZipFile zip, ZipEntry ze) throws IOException {
        try (InputStream in = zip.getInputStream(ze)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
