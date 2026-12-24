package io.github.fflmod.fflmod.core;

import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Reads files from the installed game's main.obb, which is an asset in one of its APKs. Nothing is written. */
public final class Obb implements Closeable, Content.Original {
    private final ZipFile zip;
    private final ZipEntry entry;
    private final Map<String, long[]> files = new HashMap<>();

    private Obb(ZipFile zip, ZipEntry entry) throws IOException {
        this.zip = zip; this.entry = entry;
        int n = le32(read(8, 4), 0);
        if (n < 1 || n > 1 << 16) throw new IOException("main.obb: unexpected layout");
        byte[] c = read(12, 4 * n + 4);
        long at = le32(c, 0) & 0xffffffffL, end = le32(c, 4) & 0xffffffffL;
        if (end <= at || end - at > 16 << 20 || end > entry.getSize()) throw new IOException("main.obb: unexpected layout");
        byte[] f = read(at, (int) (end - at));
        int names = le32(f, 8), count = le32(f, 16);
        if (count < 1 || count > 1 << 16 || 20L + 24L * count > f.length) throw new IOException("main.obb: unexpected layout");
        for (int i = 0; i < count; i++) {
            int r = 20 + 24 * i, s = names + le32(f, r) + 1, chunk = le32(f, r + 12), e = s;
            if (s < 0 || s >= f.length || chunk < 0 || chunk > n) throw new IOException("main.obb: unexpected layout");
            while (e < f.length && f[e] != 0) e++;
            String name = new String(f, s, e - s, "US-ASCII");
            int dot = name.lastIndexOf('.');
            files.put(dot > 0 ? name.substring(0, dot) : name,
                    new long[] { (le32(c, 4 * chunk) & 0xffffffffL) + (le32(f, r + 16) & 0xffffffffL), le32(f, r + 4) & 0xffffffffL });
        }
    }

    /** Looks through the APKs of the game. */
    public static Obb open(List<File> apks) throws IOException {
        for (File a : apks) {
            ZipFile z = new ZipFile(a);
            ZipEntry e = z.getEntry("assets/main.obb");
            if (e != null) {
                try { return new Obb(z, e); } catch (IOException x) { z.close(); throw x; }
            }
            z.close();
        }
        throw new IOException("main.obb was not found in the installed game");
    }

    @Override public byte[] get(String stem) throws IOException {
        long[] r = files.get(stem);
        if (r == null) return null;
        if (r[1] > 64 << 20) throw new IOException(stem + ": too large");
        return read(r[0], (int) r[1]);
    }

    /** Every byte from the fifth on is stored as x ^ 0x14. */
    private byte[] read(long at, int n) throws IOException {
        byte[] b = new byte[n];
        try (InputStream in = zip.getInputStream(entry)) {
            for (long left = at; left > 0; ) {
                long k = in.skip(left);
                if (k <= 0) { if (in.read() < 0) throw new EOFException("main.obb is cut short"); k = 1; }
                left -= k;
            }
            for (int p = 0, k; p < n; p += k) if ((k = in.read(b, p, n - p)) <= 0) throw new EOFException("main.obb is cut short");
        }
        for (int i = 0; i < n; i++) if (at + i >= 4) b[i] ^= 0x14;
        return b;
    }
    private static int le32(byte[] b, int o) { return b[o] & 255 | (b[o + 1] & 255) << 8 | (b[o + 2] & 255) << 16 | (b[o + 3] & 255) << 24; }

    @Override public void close() throws IOException { zip.close(); }
}
