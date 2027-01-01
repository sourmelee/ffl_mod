package io.github.fflmod.fflmod.core;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Checks mod packs and merges them into the one file that the game reads (docs/MOD_PACKS.md, src/mods.h).
 * No Android classes here, so tests/PakTest.java can run it on a PC.
 */
public final class PakBuilder {
    private PakBuilder() {}

    public static final long MAX_FILE = 64L << 20, MAX_TOTAL = 1500L << 20;
    static final int HEAD = 28;

    /** What is wrong with one file of a pack */
    public static final class Problem {
        /** "size" (args: wanted W, H, or drawn W, H), "type", "big", "twice", "broken", "map" (text says what is wrong) */
        public final String code, path, text;
        public final int[] args;
        Problem(String code, String path, int... args) { this.code = code; this.path = path; this.args = args; text = ""; }
        private Problem(String path, IOException x) { code = "map"; this.path = path; text = String.valueOf(x.getMessage()); args = new int[0]; }
        @Override public String toString() { return code + " " + path + java.util.Arrays.toString(args) + text; }
    }

    /** The result of checking a pack */
    public static final class Scan {
        /** game name to path in the zip */
        public final TreeMap<String, String> files = new TreeMap<>();
        /** files that are not part of the game (readme, preview, typing errors) */
        public final List<String> unknown = new ArrayList<>();
        public final List<Problem> problems = new ArrayList<>();
        public int images, sounds, data;
        /** those of "files" that the game does not have itself */
        public final java.util.Set<String> added = new java.util.HashSet<>();
        /** new maps and additions to maps */
        public final List<Content.MapDef> maps = new ArrayList<>();
        /** path of pack.json, or null */
        public String json;
    }

    public static Scan scan(File zip, FileTable table) throws IOException {
        Scan s = new Scan();
        TreeMap<String, ZipEntry> texts = new TreeMap<>();
        long total = 0;
        try (ZipFile z = new ZipFile(zip)) {
            for (Enumeration<? extends ZipEntry> en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String path = e.getName();
                if (e.isDirectory() || path.startsWith("__MACOSX/")) continue;
                String base = path.substring(path.lastIndexOf('/') + 1);
                if (base.equalsIgnoreCase("pack.json")) {
                    if (s.json == null || path.length() < s.json.length()) s.json = path;
                    continue;
                }
                String low = base.toLowerCase(java.util.Locale.ROOT);
                if (low.equals("game.json") && text(z, e).contains("\"ffgame/"))
                    throw new IOException("FFGame patches need reconstruction. Export an Android pack from FFArchitect.");
                if (low.endsWith(".json") || low.endsWith(".tmj")) { texts.put(path, e); continue; }
                if (low.endsWith(".tsx") || low.endsWith(".tsj")) { s.unknown.add(path); continue; }   // Tiled's notes about a tileset
                String stem = table.stemOf(path);
                boolean added = stem == null && (stem = table.newStem(path)) != null;
                if (stem == null) { s.unknown.add(path); continue; }
                long size = e.getSize();
                total += Math.max(size, 0);
                if (size < 0 || size > MAX_FILE || total > MAX_TOTAL) { s.problems.add(new Problem("big", path)); continue; }
                if (s.files.containsKey(stem)) { s.problems.add(new Problem("twice", path)); continue; }
                FileTable.Info info = added ? table.newInfo(stem) : table.get(stem);
                Problem p = check(path, head(z, e), info, size);
                if (p != null) { s.problems.add(p); continue; }
                s.files.put(stem, path);
                if (added) s.added.add(stem);
                if (info.image()) s.images++; else if (info.sound()) s.sounds++; else s.data++;
            }
            maps(z, texts, s);
        }
        return s;
    }

    /** Reads the map descriptions of a pack. A Tiled map is used only when a description names it. */
    private static void maps(ZipFile z, TreeMap<String, ZipEntry> texts, Scan s) throws IOException {
        java.util.Set<String> used = new java.util.HashSet<>();
        java.util.Set<String> numbers = new java.util.HashSet<>();
        for (Map.Entry<String, ZipEntry> t : texts.entrySet()) {
            String path = t.getKey();
            if (path.toLowerCase(java.util.Locale.ROOT).endsWith(".tmj")) continue;
            try {
                Object j;
                try { j = Json.parse(text(z, t.getValue())); }
                catch (IOException x) { throw new IOException(path.substring(path.lastIndexOf('/') + 1) + ": " + x.getMessage()); }
                if (!Content.isMap(j)) continue;
                used.add(path);
                List<?> several = j instanceof List ? (List<?>) j : java.util.Collections.singletonList(j);
                List<Content.MapDef> found = new ArrayList<>();
                for (Object one : several) {
                    Content.MapDef d = Content.read(several.size() > 1 ? path + " (" + (found.size() + 1) + ")" : path, one);
                    found.add(d);
                    if (!d.isNew()) continue;
                    String file = path.substring(0, path.lastIndexOf('/') + 1) + d.tiles;
                    ZipEntry e = texts.get(file);
                    if (e == null) throw new IOException("the Tiled map " + d.tiles + " is not next to it (.tmj)");
                    used.add(file);
                    try { d.grid = Content.tiled(file, Json.parse(text(z, e))); }
                    catch (IOException x) { throw new IOException(x.getMessage().startsWith("line ") ? d.tiles + ": " + x.getMessage() : x.getMessage()); }
                    for (String k : d.keys()) if (!numbers.add(k)) throw new IOException("the pack has map " + d.map + " twice");
                }
                s.maps.addAll(found);
            } catch (IOException x) { s.problems.add(new Problem(path, x)); }
        }
        for (String p : texts.keySet()) if (!used.contains(p)) s.unknown.add(p);
    }
    private static String text(ZipFile z, ZipEntry e) throws IOException {
        if (e.getSize() < 0 || e.getSize() > 8 << 20) throw new IOException("too large");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copy(z, e.getName(), o);
        return o.toString("UTF-8");
    }

    private static byte[] head(ZipFile z, ZipEntry e) throws IOException {
        byte[] b = new byte[32];
        int n = 0;
        try (InputStream in = z.getInputStream(e)) {
            for (int r; n < b.length && (r = in.read(b, n, b.length - n)) > 0; ) n += r;
        }
        return java.util.Arrays.copyOf(b, n);
    }

    private static boolean starts(byte[] b, String magic) {
        if (b.length < magic.length()) return false;
        for (int i = 0; i < magic.length(); i++) if ((b[i] & 255) != magic.charAt(i)) return false;
        return true;
    }
    static boolean png(byte[] h) { return starts(h, "\u0089PNG\r\n\u001a\n"); }
    static boolean ogg(byte[] h) { return starts(h, "OggS"); }
    private static int be32(byte[] b, int o) { return (b[o] & 255) << 24 | (b[o + 1] & 255) << 16 | (b[o + 2] & 255) << 8 | b[o + 3] & 255; }
    private static int pow2(int v) { int p = 1; while (p < v) p <<= 1; return p; }

    /** An image keeps the size of the original: the game cuts it up by fixed positions. */
    private static Problem check(String path, byte[] h, FileTable.Info info, long size) {
        if (size == 0) return new Problem("broken", path);
        if (info.image()) {
            if (png(h)) {
                if (h.length < 24) return new Problem("broken", path);
                int w = be32(h, 16), ht = be32(h, 20);
                boolean stored = w == info.w && ht == info.h;
                boolean drawn = w == info.drawnW && ht == info.drawnH && pow2(w) == info.w && pow2(ht) == info.h;
                return stored || drawn ? null : new Problem("size", path, info.w, info.h, w, ht);
            }
            boolean same = info.kind != 'p' && (starts(h, "ICP") || starts(h, "INP") || starts(h, "INM"));
            return same ? null : new Problem("type", path);
        }
        if (info.sound()) return ogg(h) || starts(h, "mtxs") || starts(h, "RIFF") ? null : new Problem("type", path);
        // Text tables, maps and other data are taken as they are, but a picture or a song cannot stand in for them.
        return png(h) || ogg(h) ? new Problem("type", path) : null;
    }

    /** Loop points of songs, in samples: game name to {start, end} */
    public interface Loops { int[] get(String stem); }

    /** One pack in the order of use. Later packs win over earlier ones. */
    public static final class Source {
        public final File zip;
        public final Loops loops;
        public Source(File zip, Loops loops) { this.zip = zip; this.loops = loops; }
    }

    private static final class Pick {
        Source src; String path; FileTable.Info info; long size; byte[] before = {}, after = {};
        /** made by Content, instead of a file in a zip */
        byte[] made;
    }

    /** Opens the game's files, for packs with maps */
    public interface Game { Obb open() throws IOException; }

    /** Writes the pak. Returns the number of files in it. switchOff: bits of the features that are off. */
    public static int build(List<Source> packs, FileTable table, int switchOff, File out, Game game) throws IOException {
        TreeMap<String, Pick> picks = new TreeMap<>();              // String order = strcmp order for these ASCII names
        List<Content.MapDef> maps = new ArrayList<>();
        java.util.Set<String> added = new java.util.HashSet<>();
        for (Source src : packs) {
            Scan s = scan(src.zip, table);
            for (Map.Entry<String, String> f : s.files.entrySet()) {
                Pick p = new Pick();
                boolean isNew = s.added.contains(f.getKey());
                p.src = src; p.path = f.getValue(); p.info = isNew ? table.newInfo(f.getKey()) : table.get(f.getKey());
                picks.put(f.getKey(), p);
                if (isNew) added.add(f.getKey());
            }
            maps.addAll(s.maps);
        }
        if (!maps.isEmpty()) addMaps(maps, picks, table, added, game);
        ByteArrayOutputStream names = new ByteArrayOutputStream(), index = new ByteArrayOutputStream();
        int nameBytes = 0;
        for (String n : picks.keySet()) nameBytes += n.length() + 1;
        long at = HEAD + 12L * picks.size() + nameBytes;
        java.util.HashMap<File, ZipFile> open = new java.util.HashMap<>();
        try {
            for (Map.Entry<String, Pick> e : picks.entrySet()) {
                Pick p = e.getValue();
                if (p.made != null) p.size = p.made.length;
                else {
                    ZipFile z = open.get(p.src.zip);
                    if (z == null) open.put(p.src.zip, z = new ZipFile(p.src.zip));
                    wrap(z, e.getKey(), p);
                }
                if (at + p.size > MAX_TOTAL + (64 << 20)) throw new IOException("the packs are too large together");
                le32(index, names.size()); le32(index, (int) at); le32(index, (int) p.size);
                names.write(e.getKey().getBytes("US-ASCII")); names.write(0);
                at += p.size;
            }
            ByteArrayOutputStream mid = new ByteArrayOutputStream();
            le32(mid, switchOff); le32(mid, picks.size()); le32(mid, nameBytes); le32(mid, (int) at);
            int sum = fnv(fnv(fnv(0x811c9dc5, mid.toByteArray()), index.toByteArray()), names.toByteArray());
            try (FileOutputStream fo = new FileOutputStream(out)) {
                OutputStream o = new BufferedOutputStream(fo, 1 << 16);
                ByteArrayOutputStream head = new ByteArrayOutputStream();
                head.write("FFLP".getBytes("US-ASCII")); le32(head, 1); mid.writeTo(head); le32(head, sum);
                head.writeTo(o); index.writeTo(o); names.writeTo(o);
                for (Pick p : picks.values()) {
                    if (p.made != null) { o.write(p.made); continue; }
                    o.write(p.before);
                    long n = copy(open.get(p.src.zip), p.path, o);
                    o.write(p.after);
                    if (n + p.before.length + p.after.length != p.size) throw new IOException("size of " + p.path + " differs from the zip's list");
                }
                o.flush();
                fo.getFD().sync();
            }
        } finally {
            for (ZipFile z : open.values()) z.close();
        }
        if (out.length() != at) throw new IOException("pak is " + out.length() + " bytes, not " + at);
        return picks.size();
    }

    private static void addMaps(List<Content.MapDef> maps, final TreeMap<String, Pick> picks, FileTable table, java.util.Set<String> added, Game game) throws IOException {
        try (final Obb obb = game.open()) {
            final java.util.HashMap<String, byte[]> seen = new java.util.HashMap<>();
            TreeMap<String, byte[]> made = Content.build(maps, new Content.Original() {
                @Override public byte[] get(String stem) throws IOException {
                    byte[] b = seen.get(stem);
                    if (b != null) return b;
                    Pick p = picks.get(stem);                                   // a pack may bring its own version of the file
                    if (p == null) b = obb.get(stem);
                    else try (ZipFile z = new ZipFile(p.src.zip)) {
                        ByteArrayOutputStream o = new ByteArrayOutputStream();
                        copy(z, p.path, o);
                        b = o.toByteArray();
                    }
                    seen.put(stem, b);
                    return b;
                }
            }, table, added);
            for (Map.Entry<String, byte[]> m : made.entrySet()) {
                Pick p = new Pick();
                p.made = m.getValue();
                picks.put(m.getKey(), p);
            }
        }
    }

    /** Puts a PNG or Ogg into the form that the game expects under this name. */
    private static void wrap(ZipFile z, String stem, Pick p) throws IOException {
        ZipEntry e = z.getEntry(p.path);
        byte[] h = head(z, e);
        FileTable.Info i = p.info;
        if (png(h) && (i.kind == 'i' || i.kind == 'n')) {
            int w = be32(h, 16), ht = be32(h, 20);
            boolean mark = w != i.drawnW || ht != i.drawnH;         // stored size: tell the game how much of it is drawn
            p.before = new byte[] { 'I', 'N', (byte) (mark ? 'M' : 'P'), (byte) i.flag };
            if (mark) p.after = new byte[] { 'F', 'L', 'G', 'S', (byte) i.drawnW, (byte) (i.drawnW >> 8), (byte) i.drawnH, (byte) (i.drawnH >> 8) };
        } else if (ogg(h) && i.kind == 'm') {
            int total = oggSamples(z, e);
            int[] loop = p.src.loops == null ? null : p.src.loops.get(stem);
            int a = 0, b = total;
            if (loop != null && loop.length == 2 && loop[0] >= 0 && loop[0] < loop[1] && loop[1] <= total) { a = loop[0]; b = loop[1]; }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write("mtxs".getBytes("US-ASCII")); le32(o, total); le32(o, a); le32(o, b);
            p.before = o.toByteArray();
        }
        p.size = e.getSize() + p.before.length + p.after.length;
    }

    /** Length of an Ogg file in samples: the position in its last page. */
    static int oggSamples(ZipFile z, ZipEntry e) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        copy(z, e.getName(), o);
        byte[] b = o.toByteArray();
        for (int i = b.length - 27; i >= 0; i--)
            if (b[i] == 'O' && b[i + 1] == 'g' && b[i + 2] == 'g' && b[i + 3] == 'S' && b[i + 4] == 0) {
                long v = 0;
                for (int k = 7; k >= 0; k--) v = v << 8 | b[i + 6 + k] & 255;
                if (v > 0 && v < Integer.MAX_VALUE) return (int) v;
            }
        throw new IOException("no length in " + e.getName());
    }

    private static long copy(ZipFile z, String path, OutputStream o) throws IOException {
        ZipEntry e = z.getEntry(path);
        if (e == null) throw new IOException(path + " is gone");
        byte[] buf = new byte[1 << 16];
        long n = 0;
        try (InputStream in = z.getInputStream(e)) {
            for (int r; (r = in.read(buf)) > 0; ) {
                n += r;
                if (n > MAX_FILE) throw new IOException(path + " is too large");
                o.write(buf, 0, r);
            }
        }
        return n;
    }

    private static void le32(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
    private static int fnv(int h, byte[] b) { for (byte x : b) h = (h ^ x & 255) * 0x01000193; return h; }
}
