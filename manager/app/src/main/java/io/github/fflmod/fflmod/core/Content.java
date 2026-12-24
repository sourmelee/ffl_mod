package io.github.fflmod.fflmod.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * New maps, and people, signs, shops and doors on maps of the game (docs/NEW_MAPS.md).
 *
 * A pack describes them in JSON, with the tiles in a Tiled map. This class turns the descriptions into the game's own
 * formats and adds them to the player's own files, so a pack needs no game data and several packs can add to one map:
 *   mpkh{chapter}  index of the maps: gets one more map file
 *   mpk{chapter}_{next number}  that file: the new maps, and complete copies of the game's maps that packs add to
 *   msg{chapter}  dialogue: the new lines are put behind the game's
 * Layouts: FieldClass::LoadMapInfo, LoadEventData, InitEventDataOfChara, GameClass::InitMapDataInfo, ReadStoryMessageData.
 */
public final class Content {
    private Content() {}

    /** The game's files, or null for a name it does not have */
    public interface Original { byte[] get(String stem) throws IOException; }

    /** Numbers no map of version 1.2.0 uses in any chapter, 7777 aside */
    public static final int FIRST_MAP = 3200, LAST_MAP = 9899;
    /** GetMapName(NAME_BASE + map) is answered by the loader from NAMES (src/mods.h) */
    static final int NAME_BASE = 20000;
    static final String NAMES = "fflmod_names";
    static final int MAX_NAMES = 32768;

    private static final int LAYERS = 4, PLAYER = 125;
    /** The mod itself adds up to two events to some maps, and only below 255 */
    private static final int MAX_EVENT = 250;
    /** The game has room for 64 characters, the player and the mod's included */
    private static final int MAX_PEOPLE = 60;
    private static final String[] LANGUAGES = { "ja", "en", "fr", "zh-Hans", "zh-Hant", "ko" };
    private static final List<String> FACING = Arrays.asList("up", "down", "left", "right");

    // ---- what a pack says ----

    static final class Line { final String[] text = new String[6], speaker = new String[6]; }
    static final class Person {
        int x, y, layer, sprite, look, facing, move, ax, ay, aw = 1, ah = 1, speed = 2;
        List<Line> says = new ArrayList<>();
        int[] shop; int shopType; Line title;
        Door takes; Line ask;
    }
    static final class Sign { int x, y, w = 1, h = 1, layer; List<Line> says; }
    static final class Door { int x, y, w = 1, h = 1, layer, to, tx, ty, tlayer, facing; }

    /** One JSON file of a pack */
    public static final class MapDef {
        /** the JSON file; with its place there if it describes several maps */
        public final String path;
        public int map;
        public int[] chapters;
        /** path of the Tiled map in the zip; null: adds to a map of the game */
        public String tiles;
        Tiles grid;
        String name = "";
        int music = 255, battleMusic, background = 0xff000000, startX = -1, startY = -1;
        boolean teleport;
        final List<Person> people = new ArrayList<>();
        final List<Sign> signs = new ArrayList<>();
        final List<Door> doors = new ArrayList<>();
        MapDef(String path) { this.path = path; }
        public boolean isNew() { return tiles != null; }
        /** Names for the list of what a pack brings. Only new maps can clash with another pack. */
        public List<String> keys() {
            List<String> l = new ArrayList<>();
            for (int c : chapters) l.add((isNew() ? "map:" : "add:" + path + ":") + c + ":" + map);
            return l;
        }
    }

    /** The tiles of a new map in the game's form */
    static final class Tiles {
        int w, h, over;
        final int[] sheet = { -1, -1 }, look = { 0, 0 };
        final List<short[]> layers = new ArrayList<>();
        byte[] walls;
    }

    /** Is this JSON file a map description? (Tiled and other programs also write .json files.) */
    static boolean isMap(Object json) {
        if (json instanceof List) return !((List<?>) json).isEmpty() && isMap(((List<?>) json).get(0));
        return json instanceof Map && ((Map<?, ?>) json).containsKey("map") && !((Map<?, ?>) json).containsKey("tilesets");
    }

    // ---- reading the description ----

    /** A JSON object whose every entry must be known, so that typing errors are found. */
    private static final class Obj {
        final Map<?, ?> m; final String at; final Set<String> used = new HashSet<>();
        Obj(Object o, String at) throws IOException {
            if (!(o instanceof Map)) throw new IOException(at + ": expected { … }");
            m = (Map<?, ?>) o; this.at = at;
        }
        Object get(String k) { used.add(k); return m.get(k); }
        boolean has(String k) { return m.containsKey(k); }
        int num(String k, int def, int min, int max) throws IOException {
            Object v = get(k);
            if (v == null && def != Integer.MIN_VALUE) return def;
            return whole(v, at + ": \"" + k + "\"", min, max);
        }
        String str(String k, String def) throws IOException {
            Object v = get(k);
            if (v == null) return def;
            if (!(v instanceof String)) throw new IOException(at + ": \"" + k + "\" must be a text");
            return (String) v;
        }
        int[] nums(String k, int count, int min, int max) throws IOException {
            Object v = get(k);
            if (v == null) return null;
            if (!(v instanceof List) || count > 0 && ((List<?>) v).size() != count) throw new IOException(at + ": \"" + k + "\" must be a list of " + (count > 0 ? count + " " : "") + "numbers");
            int[] r = new int[((List<?>) v).size()];
            for (int i = 0; i < r.length; i++) r[i] = whole(((List<?>) v).get(i), at + ": \"" + k + "\"", min, max);
            return r;
        }
        int pick(String k, List<String> words, int def) throws IOException {
            String s = str(k, null);
            if (s == null) return def;
            int i = words.indexOf(s);
            if (i < 0) throw new IOException(at + ": \"" + k + "\" must be one of " + words.toString());
            return i;
        }
        List<?> list(String k) throws IOException {
            Object v = get(k);
            if (v == null) return Collections.emptyList();
            if (!(v instanceof List)) throw new IOException(at + ": \"" + k + "\" must be a list [ … ]");
            return (List<?>) v;
        }
        void done() throws IOException {
            for (Object k : m.keySet()) if (!used.contains(k) && !((String) k).startsWith("//")) throw new IOException(at + ": \"" + k + "\" is not known here");
        }
    }
    private static final int NEED = Integer.MIN_VALUE;
    private static int whole(Object v, String at, int min, int max) throws IOException {
        if (!(v instanceof Double) || (Double) v != Math.rint((Double) v) || (Double) v < min || (Double) v > max)
            throw new IOException(at + " must be a whole number from " + min + " to " + max);
        return ((Double) v).intValue();
    }

    static MapDef read(String path, Object json) throws IOException {
        MapDef d = new MapDef(path);
        Obj o = new Obj(json, path.substring(path.lastIndexOf('/') + 1));
        d.map = o.num("map", NEED, 0, 9999);
        Object ch = o.get("chapter");
        List<?> cl = ch instanceof List ? (List<?>) ch : Collections.singletonList(ch);
        TreeSet<Integer> cs = new TreeSet<>();
        for (Object c : cl) cs.add(whole(c, o.at + ": \"chapter\"", 0, 15));
        if (cs.isEmpty() || cs.contains(13)) throw new IOException(o.at + ": \"chapter\" must be 0 to 12, 14 or 15, or a list of these");
        d.chapters = new int[cs.size()];
        int n = 0;
        for (int c : cs) d.chapters[n++] = c;
        d.tiles = o.str("tiles", null);
        if (d.isNew()) {
            if (d.map < FIRST_MAP || d.map > LAST_MAP || d.map == 7777) throw new IOException(o.at + ": a new map needs a number from " + FIRST_MAP + " to " + LAST_MAP);
            d.name = o.str("name", "");
            if (d.name.length() > 60) throw new IOException(o.at + ": \"name\" is too long");
            d.music = o.num("music", 255, 0, 255);
            d.battleMusic = o.num("battleMusic", 0, 0, 255);
            d.teleport = Boolean.TRUE.equals(o.get("teleport"));
            String bg = o.str("background", "#000000");
            if (!bg.matches("#[0-9a-fA-F]{6}")) throw new IOException(o.at + ": \"background\" must look like #102030");
            d.background = 0xff000000 | Integer.parseInt(bg.substring(1), 16);
            int[] s = o.nums("start", 2, 0, 254);
            if (s != null) { d.startX = s[0]; d.startY = s[1]; }
        }
        int i = 0;
        for (Object p : o.list("people")) d.people.add(person(new Obj(p, o.at + ", people " + ++i)));
        i = 0;
        for (Object p : o.list("signs")) {
            Obj q = new Obj(p, o.at + ", signs " + ++i);
            Sign s = new Sign();
            int[] at = place(q), size = q.nums("size", 2, 1, 255);
            s.x = at[0]; s.y = at[1];
            if (size != null) { s.w = size[0]; s.h = size[1]; }
            s.layer = q.num("layer", 0, 0, LAYERS - 1);
            s.says = says(q);
            if (s.says.isEmpty()) throw new IOException(q.at + ": \"says\" is missing");
            q.done();
            d.signs.add(s);
        }
        i = 0;
        for (Object p : o.list("doors")) {
            Obj q = new Obj(p, o.at + ", doors " + ++i);
            Door s = target(q);
            int[] at = place(q), size = q.nums("size", 2, 1, 255);
            s.x = at[0]; s.y = at[1];
            if (size != null) { s.w = size[0]; s.h = size[1]; }
            s.layer = q.num("layer", 0, 0, LAYERS - 1);
            q.done();
            d.doors.add(s);
        }
        o.done();
        if (!d.isNew() && d.people.isEmpty() && d.signs.isEmpty() && d.doors.isEmpty()) throw new IOException(o.at + ": nothing to add. A new map needs \"tiles\".");
        return d;
    }
    /** Where a door or a guide leads */
    private static Door target(Obj q) throws IOException {
        Door s = new Door();
        s.to = q.num("to", NEED, 0, 9999);
        int[] spot = q.nums("spot", 2, 0, 254);
        if (spot == null) throw new IOException(q.at + ": \"spot\" is missing");
        s.tx = spot[0]; s.ty = spot[1];
        s.tlayer = q.num("spotLayer", 0, 0, LAYERS - 1);
        s.facing = q.pick("facing", FACING, 1);
        return s;
    }
    private static int[] place(Obj q) throws IOException {
        int[] at = q.nums("at", 2, 0, 254);
        if (at == null) throw new IOException(q.at + ": \"at\" is missing");
        return at;
    }

    private static Person person(Obj q) throws IOException {
        Person p = new Person();
        int[] at = place(q);
        p.x = p.ax = at[0]; p.y = p.ay = at[1];
        p.layer = q.num("layer", 0, 0, LAYERS - 1);
        p.sprite = q.num("sprite", NEED, 0, 32767);
        p.look = q.num("look", 0, 0, 255);
        p.facing = q.pick("facing", FACING, 1);
        p.move = q.pick("walk", Arrays.asList("no", "area", "free"), 0) + 1;
        p.speed = q.num("speed", 2, 0, 7);
        int[] a = q.nums("area", 4, 0, 255);
        if (p.move == 2) {
            if (a == null) throw new IOException(q.at + ": \"walk\": \"area\" needs \"area\": [x, y, width, height]");
            if (p.x < a[0] || p.y < a[1] || p.x >= a[0] + a[2] || p.y >= a[1] + a[3]) throw new IOException(q.at + ": \"at\" is outside \"area\"");
            p.ax = a[0]; p.ay = a[1]; p.aw = a[2]; p.ah = a[3];
        } else if (a != null) throw new IOException(q.at + ": \"area\" needs \"walk\": \"area\"");
        p.says = says(q);
        if (q.has("shop")) {
            Obj s = new Obj(q.get("shop"), q.at + ", shop");
            int[] items = s.nums("items", 0, 1, 639), magic = s.nums("magic", 0, 1, 511);
            if ((items == null) == (magic == null)) throw new IOException(s.at + ": needs either \"items\" or \"magic\"");
            p.shop = items != null ? items : magic;
            p.shopType = items != null ? 0 : 1;
            if (p.shop.length < 1 || p.shop.length > 64) throw new IOException(s.at + ": 1 to 64 things can be sold");
            p.title = new Line();
            words(s.has("title") ? s.get("title") : "Shop", p.title.text, s.at + ": \"title\"");
            s.done();
        }
        if (q.has("takes")) {
            Obj t = new Obj(q.get("takes"), q.at + ", takes");
            p.takes = target(t);
            if (t.has("ask")) words(t.get("ask"), (p.ask = new Line()).text, t.at + ": \"ask\"");
            t.done();
            if (p.shop != null) throw new IOException(q.at + ": either \"shop\" or \"takes\"");
        }
        q.done();
        return p;
    }

    /** "text", or { "text": …, "speaker": … }, or a list of these: one message box after the other */
    private static List<Line> says(Obj q) throws IOException {
        Object v = q.get("says");
        List<Line> out = new ArrayList<>();
        if (v == null) return out;
        for (Object e : v instanceof List ? (List<?>) v : Collections.singletonList(v)) {
            Line l = new Line();
            String at = q.at + ": \"says\"";
            if (e instanceof Map && ((Map<?, ?>) e).containsKey("text")) {
                Obj o = new Obj(e, at);
                words(o.get("text"), l.text, at);
                if (o.has("speaker")) words(o.get("speaker"), l.speaker, at + ", speaker");
                o.done();
            } else words(e, l.text, at);
            out.add(l);
        }
        if (out.size() > 50) throw new IOException(q.at + ": more than 50 messages");
        return out;
    }
    /** One text for every language, or { "en": …, "ja": … }. Languages without a text get the English one, or the first. */
    private static void words(Object v, String[] to, String at) throws IOException {
        if (v instanceof String) Arrays.fill(to, (String) v);
        else if (v instanceof Map && !((Map<?, ?>) v).isEmpty()) {
            Object any = ((Map<?, ?>) v).containsKey("en") ? ((Map<?, ?>) v).get("en") : ((Map<?, ?>) v).values().iterator().next();
            if (!(any instanceof String)) throw new IOException(at + " must be a text");
            Arrays.fill(to, (String) any);
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                int i = Arrays.asList(LANGUAGES).indexOf(e.getKey());
                if (i < 0 || !(e.getValue() instanceof String)) throw new IOException(at + ": languages are " + Arrays.toString(LANGUAGES));
                to[i] = (String) e.getValue();
            }
        } else throw new IOException(at + " must be a text");
        for (String s : to) {
            if (s.indexOf('\0') >= 0) throw new IOException(at + " has a character that cannot be shown");
            if (s.getBytes("UTF-8").length > 2000) throw new IOException(at + " is too long");
        }
    }

    // ---- reading a Tiled map ----

    private static final Pattern SHEET = Pattern.compile("(?:.*[/\\\\])?mc([0-9]{1,3})_([0-9]{1,3})(?:\\.[A-Za-z0-9]+)?", Pattern.CASE_INSENSITIVE);

    static Tiles tiled(String path, Object json) throws IOException {
        String f = path.substring(path.lastIndexOf('/') + 1);
        if (!(json instanceof Map)) throw new IOException(f + ": not a Tiled map");
        Map<?, ?> m = (Map<?, ?>) json;
        Tiles t = new Tiles();
        if (Boolean.TRUE.equals(m.get("infinite"))) throw new IOException(f + ": turn off \"Infinite\" in the map properties");
        if (m.get("orientation") != null && !"orthogonal".equals(m.get("orientation"))) throw new IOException(f + ": the map must be orthogonal");
        t.w = whole(m.get("width"), f + ": the width", 1, 255);
        t.h = whole(m.get("height"), f + ": the height", 1, 255);
        TreeMap<Integer, Integer> first = new TreeMap<>();                      // first tile number to sheet slot
        if (!(m.get("tilesets") instanceof List)) throw new IOException(f + ": no tilesets");
        for (Object o : (List<?>) m.get("tilesets")) {
            Map<?, ?> s = o instanceof Map ? (Map<?, ?>) o : Collections.emptyMap();
            Matcher found = null;
            for (String k : new String[] { "source", "image", "name" })
                if (found == null && s.get(k) instanceof String) { Matcher x = SHEET.matcher((String) s.get(k)); if (x.matches()) found = x; }
            int gid = whole(s.get("firstgid"), f + ": firstgid", 1, 1 << 24);
            // A tileset with another name may serve as a marker for "walls" and "open".
            first.put(gid, found == null ? -1 : sheet(t, Integer.parseInt(found.group(1)), Integer.parseInt(found.group(2))));
        }
        byte[] walls = new byte[t.w * t.h];
        if (!(m.get("layers") instanceof List)) throw new IOException(f + ": no layers");
        boolean over = false;
        int[] uses = { 0, 0 };
        for (Object o : (List<?>) m.get("layers")) {
            Map<?, ?> l = o instanceof Map ? (Map<?, ?>) o : Collections.emptyMap();
            if (!"tilelayer".equals(l.get("type"))) continue;
            String name = l.get("name") instanceof String ? (String) l.get("name") : "";
            if (!(l.get("data") instanceof List)) throw new IOException(f + ": set \"Tile Layer Format\" to CSV in the map properties");
            List<?> data = (List<?>) l.get("data");
            if (data.size() != walls.length) throw new IOException(f + ": layer " + name + " does not have the size of the map");
            boolean wall = name.equalsIgnoreCase("walls"), open = name.equalsIgnoreCase("open");
            short[] cells = new short[walls.length];
            for (int i = 0; i < cells.length; i++) {
                if (!(data.get(i) instanceof Double)) throw new IOException(f + ": layer " + name + " has something else than tiles");
                long g = ((Double) data.get(i)).longValue();
                if (g == 0) continue;
                if (wall || open) { walls[i] = (byte) (wall ? 1 : walls[i] == 1 ? 1 : 2); continue; }
                String at = f + ": layer " + name + ", tile " + i % t.w + "," + i / t.w;
                if (g < 0 || g >= 1L << 28) throw new IOException(at + " is mirrored or turned; the game cannot do that");
                Map.Entry<Integer, Integer> e = first.floorEntry((int) g);
                if (e == null || e.getValue() < 0) throw new IOException(at + ": its tileset is not one of the game's (mc0_0 …)");
                int k = (int) g - e.getKey();
                if (k > 255) throw new IOException(at + ": a tileset has 256 tiles of 32×32");
                uses[e.getValue()]++;
                cells[i] = (short) (e.getValue() << 8 | k);
            }
            if (wall || open) continue;
            boolean above = name.toLowerCase(java.util.Locale.ROOT).startsWith("above");
            if (over && !above) throw new IOException(f + ": layer " + name + " lies over an \"above\" layer; those must be on top");
            over |= above;
            if (above && t.layers.isEmpty()) throw new IOException(f + ": the lowest layer cannot be an \"above\" layer");
            if (!above) t.over = t.layers.size();                               // layers over this number cover people
            t.layers.add(cells);
        }
        if (t.layers.isEmpty()) throw new IOException(f + ": no tile layers");
        if (t.layers.size() > LAYERS) throw new IOException(f + ": more than " + LAYERS + " tile layers");
        // Nobody walks where there is no ground.
        for (int i = 0; i < walls.length; i++) {
            if (walls[i] != 0) continue;
            boolean ground = false;
            for (int l = 0; l <= t.over; l++) ground |= t.layers.get(l)[i] != 0;
            if (!ground) walls[i] = 1;
        }
        t.walls = walls;
        return t;
    }
    private static int sheet(Tiles t, int n, int look) throws IOException {
        for (int i = 0; i < 2; i++) {
            if (t.sheet[i] == n && t.look[i] == look) return i;
            if (t.sheet[i] < 0) {
                if (n > 127 || look > 255) throw new IOException("there is no tileset mc" + n + "_" + look);
                t.sheet[i] = n; t.look[i] = look;
                return i;
            }
        }
        throw new IOException("a map can use two of the game's tilesets, not more");
    }

    // ---- writing the game's formats ----

    private static final class Out extends ByteArrayOutputStream {
        void u8(int... v) { for (int x : v) write(x); }
        void u16(int... v) { for (int x : v) { write(x >> 8); write(x); } }
        void u32(int v) { u16(v >> 16, v); }
        void all(byte[] b) { write(b, 0, b.length); }
        void part(byte[] b, int from, int to) { write(b, from, to - from); }
    }
    private static int u16(byte[] b, int o) { return (b[o] & 255) << 8 | b[o + 1] & 255; }
    private static int be(byte[] b, int o, int n) { int v = n > 0 ? b[o] : 0; for (int i = 1; i < n; i++) v = v << 8 | b[o + i] & 255; return v; }

    /** The dialogue of one chapter with new lines behind the game's */
    private static final class Messages {
        final byte[] old; final int count, end; final Out add = new Out(); int added;
        Messages(byte[] b, String name) throws IOException {
            if (b == null || b.length < 2) throw new IOException(name + ": the game's dialogue is missing");
            old = b; count = u16(b, 0);
            int p = 2;
            for (int i = 0; i < count * 12; i++) {
                if (p + 3 > b.length) throw new IOException(name + ": unexpected layout");
                p += u16(b, p) + 3;
            }
            if (p > b.length) throw new IOException(name + ": unexpected layout");
            end = p;
        }
        int line(Line l) throws IOException {
            for (int i = 0; i < 6; i++)
                for (String s : new String[] { l.text[i], l.speaker[i] }) {
                    byte[] u = (s == null ? "" : s).getBytes("UTF-8");
                    add.u16(u.length); add.all(u); add.write(0);
                }
            int id = count + added++;
            if (id >= 0x7000) throw new IOException("too many lines of dialogue");   // the mod's own messages start at 0x7f00
            return id;
        }
        byte[] done() { Out o = new Out(); o.u16(count + added); o.part(old, 2, end); o.all(add.toByteArray()); o.part(old, end, old.length); return o.toByteArray(); }
    }

    private static void script(Out o, List<byte[]> lines) {
        o.u16(lines.size());
        for (byte[] l : lines) { o.write(l.length); o.all(l); }
    }
    private static byte[] cmd(int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < b.length; i++) b[i] = (byte) v[i]; return b; }
    /** Command 0x00: show a message, wait for a key, close */
    private static void say(List<byte[]> to, List<Line> says, Messages msg) throws IOException {
        for (Line l : says) { int id = msg.line(l); to.add(cmd(0, id >> 8, id, 0, 0, 0, 0x72, 0)); }
    }
    private static final byte[] END = cmd(0x57);
    /** The way the game's own exits do it: put the place into variables, then call common event 0x104, "move to a map". */
    private static void leave(List<byte[]> to, Door p) {
        int[] v = { p.to, p.tlayer, p.tx, p.ty, p.facing, 0, 0, 1, 0 };
        Out b = new Out();
        b.u8(0x6b, 2, v.length);
        for (int i = 0; i < v.length; i++) { b.u16(i); b.u32(v[i]); }
        to.add(b.toByteArray());
        to.add(cmd(0x66, 1, 0, 1, 4, 0, 0));
    }

    /** Every value here is what most of the game's own townspeople, signs and exits have. */
    private static void events(Out o, MapDef d, Ids ids, Messages msg) throws IOException {
        for (Person p : d.people) {
            int[] h = new int[0x3f];
            int id = ids.next();
            h[0] = id >> 8; h[1] = id;
            h[2] = p.ax; h[3] = p.ay; h[4] = p.aw; h[5] = p.ah;
            h[6] = 1; h[7] = 0; h[8] = 1;                                       // solid, a character, starts when spoken to
            h[0x28] = 1; h[0x29] = h[0x2a] = p.facing + 1;                      // field_anm record 1: walks in four directions
            h[0x2b] = p.sprite >> 8; h[0x2c] = p.sprite; h[0x2d] = p.look; h[0x2e] = p.layer;
            h[0x33] = 2; h[0x34] = 1; h[0x35] = p.move; h[0x36] = p.facing; h[0x37] = 3; h[0x38] = p.speed;
            h[0x39] = p.x - p.ax; h[0x3a] = p.y - p.ay; h[0x3b] = 2;
            o.all(cmd(h));
            List<byte[]> s = new ArrayList<>();
            say(s, p.says, msg);
            if (p.shop != null) {
                byte[] b = new byte[138];
                int title = msg.line(p.title);
                b[0] = 0x4f; b[1] = (byte) p.shopType; b[2] = (byte) (title >> 8); b[3] = (byte) title; b[8] = 1; b[9] = (byte) p.shop.length;
                for (int i = 0; i < p.shop.length; i++) { b[10 + 2 * i] = (byte) (p.shop[i] >> 8); b[11 + 2 * i] = (byte) p.shop[i]; }
                s.add(b);
            }
            if (p.takes != null) {
                if (p.ask != null) { int ask = msg.line(p.ask), no = s.size() + 3; s.add(cmd(0x3b, ask >> 8, ask, 6, no >> 8, no)); }   // yes or no; no: to the end
                leave(s, p.takes);
            }
            s.add(END);
            script(o, s);
        }
        for (Sign p : d.signs) {
            int[] h = new int[0x3f];
            int id = ids.next();
            h[0] = id >> 8; h[1] = id; h[2] = p.x; h[3] = p.y; h[4] = p.w; h[5] = p.h; h[6] = 1; h[7] = 1; h[8] = 1; h[0x2e] = p.layer;
            o.all(cmd(h));
            List<byte[]> s = new ArrayList<>();
            say(s, p.says, msg);
            s.add(END);
            script(o, s);
        }
        for (Door p : d.doors) {
            int[] h = new int[0x3f];
            int id = ids.next();
            h[0] = id >> 8; h[1] = id; h[2] = p.x; h[3] = p.y; h[4] = p.w; h[5] = p.h; h[7] = 1; h[8] = 6; h[0x2e] = p.layer;   // 6: when a step ends here
            o.all(cmd(h));
            List<byte[]> s = new ArrayList<>();
            leave(s, p);
            s.add(END);
            script(o, s);
        }
    }

    /** Numbers for new events of a map, next to those it has */
    private static final class Ids {
        final Set<Integer> used = new HashSet<>(); int n;
        final String at;
        Ids(String at) { this.at = at; }
        void taken(int id) { used.add(id); if (id < MAX_EVENT) n = Math.max(n, id); }
        int next() throws IOException {
            do n++; while (used.contains(n) || n == PLAYER);
            if (n > MAX_EVENT) {
                for (n = 1; used.contains(n) || n == PLAYER; ) n++;
                if (n > MAX_EVENT) throw new IOException(at + ": too many people, signs and doors on this map");
            }
            used.add(n);
            return n;
        }
    }

    private static byte[] newMap(MapDef d, Collection<MapDef> adds, Messages msg) throws IOException {
        Tiles t = d.grid;
        Out o = new Out();
        o.u8(2, d.name.isEmpty() ? 0 : 1); o.u16(d.name.isEmpty() ? 0 : NAME_BASE + d.map);
        o.u16(t.w, t.h, 0); o.u32(d.background);                                // 0: nothing is drawn outside the map
        o.u8(d.music, d.battleMusic, 0, 0, 0, 0, 0);
        o.u8(LAYERS);
        for (int i = 0; i < LAYERS; i++) o.u8(i < t.layers.size() ? 1 : 0, i == 0 ? 1 : 0, 0, 0x10, 0x10, 0, 0);
        for (int i = 0; i < t.layers.size(); i++) {
            for (short c : t.layers.get(i)) o.u8(c, c >> 8);                    // low byte first, unlike all else: the game copies these as they are
            if (i == 0) o.all(t.walls);
        }
        int sx = d.startX >= 0 ? d.startX : t.w / 2, sy = d.startY >= 0 ? d.startY : t.h / 2;
        if (sx >= t.w || sy >= t.h) throw new IOException(d.path + ": \"start\" is outside the map");
        o.u8(0); o.u16(sx, sy); o.u8(1);
        for (int i = 0; i < 2; i++) o.u8(t.sheet[i], t.look[i]);
        o.u8(0, 0, 0);                                                          // no far background
        o.u8(0, 0, 0, 0, 0, 0, 0);                                              // no moving background
        o.u8(t.over, d.teleport ? 1 : 0, 0, 0);
        o.u8(0);                                                                // no random battles
        byte[] head = o.toByteArray();
        Out all = new Out();
        all.u32(head.length); all.all(head);
        all.write(0);                                                           // no events yet
        return addTo(all.toByteArray(), "new map " + d.map, adds, msg, t.w, t.h);
    }

    /** Puts events behind those of a map. */
    private static byte[] addTo(byte[] b, String what, Collection<MapDef> adds, Messages msg, int w, int h) throws IOException {
        int at = be(b, 0, 4) + 4;
        if (at < 4 || at >= b.length) throw new IOException(what + ": unexpected layout");
        int n = b[at] & 255, p = at + 1, people = 0;
        Ids ids = new Ids(what);
        for (int i = 0; i < n; i++) {
            if (p + 0x41 > b.length) throw new IOException(what + ": unexpected layout");
            ids.taken(u16(b, p));
            if (b[p + 7] == 0) people++;
            int lines = u16(b, p + 0x3f);
            p += 0x41;
            for (int k = 0; k < lines; k++) { if (p >= b.length) throw new IOException(what + ": unexpected layout"); p += 1 + (b[p] & 255); }
            if (p > b.length) throw new IOException(what + ": unexpected layout");
        }
        Out add = new Out();
        for (MapDef d : adds) {
            for (Person x : d.people) inside(d, "people", x.ax, x.ay, x.aw, x.ah, w, h);
            for (Sign x : d.signs) inside(d, "signs", x.x, x.y, x.w, x.h, w, h);
            for (Door x : d.doors) inside(d, "doors", x.x, x.y, x.w, x.h, w, h);
            n += d.people.size() + d.signs.size() + d.doors.size();
            people += d.people.size();
            events(add, d, ids, msg);
        }
        if (people > MAX_PEOPLE) throw new IOException(what + ": " + people + " people, but the game has room for " + MAX_PEOPLE);
        if (n > MAX_EVENT) throw new IOException(what + ": too many people, signs and doors on this map");
        Out o = new Out();
        o.part(b, 0, at); o.write(n); o.part(b, at + 1, p); o.all(add.toByteArray()); o.part(b, p, b.length);
        return o.toByteArray();
    }
    private static void inside(MapDef d, String what, int x, int y, int w, int h, int mw, int mh) throws IOException {
        if (x + w > mw || y + h > mh) throw new IOException(d.path + ", " + what + ": " + x + "," + y + " is outside map " + d.map + " (" + mw + "×" + mh + ")");
    }

    /** The index of a chapter's maps: per map file, the number and size of each map */
    private static final class Index {
        final List<List<int[]>> packs = new ArrayList<>();
        final byte[] top;
        Index(byte[] b, String name) throws IOException {
            if (b == null) throw new IOException(name + ": the game's list of maps is missing");
            if (b.length < 8) throw new IOException(name + ": unexpected layout");
            top = Arrays.copyOf(b, 4);
            int c = b[4], i = b[5], z = b[6], p = 8;
            for (int x : new int[] { c, i, z }) if (x != 1 && x != 2 && x != 4) throw new IOException(name + ": unexpected layout");
            try {
                for (int k = 0; k < b[7]; k++) {
                    int n = be(b, p, c); p += c;
                    List<int[]> l = new ArrayList<>();
                    for (int off = 0; n-- > 0; p += i + z) {
                        int size = be(b, p + i, z);
                        l.add(new int[] { be(b, p, i), off, size });
                        off += size;
                    }
                    packs.add(l);
                }
            } catch (ArrayIndexOutOfBoundsException x) { throw new IOException(name + ": unexpected layout"); }
        }
        /** {file, place in its list} or null */
        int[] find(int map) {
            for (int k = 0; k < packs.size(); k++)
                for (int j = 0; j < packs.get(k).size(); j++) if (packs.get(k).get(j)[0] == map) return new int[] { k, j };
            return null;
        }
        byte[] done() throws IOException {
            if (packs.size() > 127) throw new IOException("too many map files");
            Out o = new Out();
            o.all(top); o.u8(2, 2, 4, packs.size());
            for (List<int[]> l : packs) {
                o.u16(l.size());
                for (int[] m : l) { o.u16(m[0]); o.u32(m[2]); }
            }
            return o.toByteArray();
        }
    }

    /**
     * Builds everything that the maps in "defs" need. Order: a new map that comes later replaces one of the same number.
     * "have" gives the game's files, or what a pack puts in their place.
     */
    static TreeMap<String, byte[]> build(List<MapDef> defs, Original have, FileTable table, Set<String> added) throws IOException {
        TreeMap<String, byte[]> out = new TreeMap<>();
        TreeMap<Integer, String> names = new TreeMap<>();
        TreeSet<Integer> chapters = new TreeSet<>();
        for (MapDef d : defs) for (int c : d.chapters) chapters.add(c);
        for (int c : chapters) {
            TreeMap<Integer, MapDef> fresh = new TreeMap<>();
            for (MapDef d : defs) if (d.isNew() && has(d, c)) fresh.put(d.map, d);
            TreeMap<Integer, List<MapDef>> adds = new TreeMap<>();
            for (MapDef d : defs) {
                if (!has(d, c) || d.isNew() && fresh.get(d.map) != d) continue;
                List<MapDef> l = adds.get(d.map);
                if (l == null) adds.put(d.map, l = new ArrayList<>());
                l.add(d);
            }
            Index index = new Index(have.get("mpkh" + c), "mpkh" + c);
            Messages msg = new Messages(have.get("msg" + c), "msg" + c);
            int file = index.packs.size();
            List<int[]> list = new ArrayList<>();
            Out maps = new Out();
            for (Map.Entry<Integer, List<MapDef>> e : adds.entrySet()) {
                int map = e.getKey();
                byte[] done;
                MapDef f = fresh.get(map);
                int[] at = index.find(map);
                if (f != null) {
                    if (at != null) throw new IOException(f.path + ": chapter " + c + " has a map " + map + " already");
                    for (int i = 0; i < 2; i++)
                        if (f.grid.sheet[i] >= 0) {
                            String s = "mc" + f.grid.sheet[i] + "_" + f.grid.look[i];
                            if (table.get(s) == null && !added.contains(s)) throw new IOException(f.path + ": there is no tileset " + s);
                        }
                    done = newMap(f, e.getValue(), msg);
                    if (!f.name.isEmpty()) names.put(NAME_BASE + map, f.name);
                } else {
                    if (at == null) throw new IOException(e.getValue().get(0).path + ": chapter " + c + " has no map " + map);
                    byte[] old = part(have, index, c, at);
                    done = addTo(old, "map " + map + " of chapter " + c, e.getValue(), msg, u16(old, 8), u16(old, 10));
                    index.packs.get(at[0]).get(at[1])[0] = 0x7ffe - list.size();        // the game takes the copy in the new file
                }
                for (MapDef d : e.getValue()) {
                    for (Person p : d.people)
                        if (table.get("fldchr" + p.sprite + "_0") == null && !added.contains("fldchr" + p.sprite + "_0")
                                && !added.contains("fldchr" + p.sprite + "_" + p.look)) throw new IOException(d.path + ": there is no fldchr" + p.sprite + "_" + p.look);
                    List<Door> ways = new ArrayList<>(d.doors);
                    for (Person p : d.people) if (p.takes != null) ways.add(p.takes);
                    for (Door p : ways) {
                        MapDef g = fresh.get(p.to);
                        int w, h;
                        if (g != null) { w = g.grid.w; h = g.grid.h; }
                        else {
                            int[] to = index.find(p.to);
                            if (to == null && !adds.containsKey(p.to)) throw new IOException(d.path + ": a way leads to map " + p.to + ", which chapter " + c + " does not have");
                            int[] size = size(have, c, p.to);
                            w = size[0]; h = size[1];
                        }
                        if (p.tx >= w || p.ty >= h) throw new IOException(d.path + ": a way leads to " + p.tx + "," + p.ty + ", which is outside map " + p.to + " (" + w + "×" + h + ")");
                    }
                }
                list.add(new int[] { map, 0, done.length });
                maps.all(done);
            }
            index.packs.add(list);
            if (table.get("mpk" + c + "_" + file) != null) throw new IOException("mpk" + c + "_" + file + " is in use");
            out.put("mpkh" + c, index.done());
            out.put("mpk" + c + "_" + file, maps.toByteArray());
            if (msg.added > 0) out.put("msg" + c, msg.done());
        }
        if (!names.isEmpty()) {
            Out o = new Out();
            for (Map.Entry<Integer, String> e : names.entrySet()) { o.u16(e.getKey()); o.all(e.getValue().getBytes("UTF-8")); o.write(0); }
            if (o.size() > MAX_NAMES) throw new IOException("the names of the maps are too long together");
            out.put(NAMES, o.toByteArray());
        }
        return out;
    }
    private static boolean has(MapDef d, int chapter) { for (int c : d.chapters) if (c == chapter) return true; return false; }

    private static byte[] part(Original have, Index index, int c, int[] at) throws IOException {
        byte[] f = have.get("mpk" + c + "_" + at[0]);
        int[] m = index.packs.get(at[0]).get(at[1]);
        if (f == null || m[2] < 40 || m[1] < 0 || (long) m[1] + m[2] > f.length) throw new IOException("mpk" + c + "_" + at[0] + ": unexpected layout");
        return Arrays.copyOfRange(f, m[1], m[1] + m[2]);
    }
    private static int[] size(Original have, int c, int map) throws IOException {
        Index index = new Index(have.get("mpkh" + c), "mpkh" + c);
        byte[] b = part(have, index, c, index.find(map));
        return new int[] { u16(b, 8), u16(b, 10) };
    }
}
