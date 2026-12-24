import io.github.fflmod.fflmod.core.FileTable;
import io.github.fflmod.fflmod.core.Obb;
import io.github.fflmod.fflmod.core.PakBuilder;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.zip.*;

/**
 * Checks new maps and additions to maps (docs/NEW_MAPS.md). Arguments: a folder for the results, and optionally your own
 * main.obb (1.2.0) and packs to merge with it into maps.pak. Without them it uses a small made-up game.
 */
public class MapTest {
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    static byte[] bytes(int... v) { byte[] b = new byte[v.length]; for (int i = 0; i < v.length; i++) b[i] = (byte) v[i]; return b; }
    static byte[] cat(byte[]... p) { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] b : p) o.write(b, 0, b.length); return o.toByteArray(); }
    static byte[] hex(String s) { s = s.replace(" ", ""); byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }

    /** main.obb: magic, 0, number of chunks, chunk starts (the last is the end), chunk 0 = file table, chunk 1 = data. */
    static byte[] obb(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream(), names = new ByteArrayOutputStream();
        names.write(0);
        int n = files.size(), i = 0;
        ByteBuffer fat = ByteBuffer.allocate(20 + 24 * n).order(ByteOrder.LITTLE_ENDIAN);
        fat.putInt(8, 20 + 24 * n).putInt(16, n);
        for (Map.Entry<String, byte[]> f : files.entrySet()) {
            int r = 20 + 24 * i++;
            fat.putInt(r, names.size() - 1).putInt(r + 4, f.getValue().length).putInt(r + 12, 1).putInt(r + 16, data.size());
            names.write(f.getKey().getBytes("US-ASCII")); names.write(0);
            data.write(f.getValue());
        }
        int start = 12 + 4 * 3, table = fat.capacity() + names.size();
        byte[] head = ByteBuffer.allocate(start).order(ByteOrder.LITTLE_ENDIAN).putInt(0x11223344).putInt(0).putInt(2)
                .putInt(start).putInt(start + table).putInt(start + table + data.size()).array();
        byte[] all = cat(head, fat.array(), names.toByteArray(), data.toByteArray());
        for (int k = 4; k < all.length; k++) all[k] ^= 0x14;
        return all;
    }
    static File zip(File f, Object... kv) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < kv.length; i += 2) {
                z.putNextEntry(new ZipEntry((String) kv[i]));
                z.write(kv[i + 1] instanceof String ? ((String) kv[i + 1]).getBytes("UTF-8") : (byte[]) kv[i + 1]);
                z.closeEntry();
            }
        }
        return f;
    }

    /** A 4x3 map with one event, number 7 */
    static byte[] oldMap() {
        byte[] head = cat(hex("02 00 0000 0004 0003 0000 ff000000 05 00 00 00 00 00 00 01  01 00 00 10 10 00 00"), new byte[24],
                hex("00 0001 0001 01  00 00 ff 00  00 00 00  00 00 00 0000 0000  00 00 00 00  00"));
        byte[] event = new byte[0x3f];
        event[1] = 7; event[4] = event[5] = 1; event[8] = 1;
        return cat(ByteBuffer.allocate(4).putInt(head.length).array(), head, bytes(1), event, hex("0001 01 57"));
    }
    static byte[] message(String s) throws IOException { byte[] u = s.getBytes("UTF-8"); return cat(bytes(u.length >> 8, u.length), u, bytes(0)); }
    static byte[] messages(int n) throws IOException {
        byte[] b = bytes(n >> 8, n);
        for (int i = 0; i < n * 12; i++) b = cat(b, message("old" + i));
        return cat(b, bytes(9, 9, 9));                                            // the game's files have leftovers behind the last line too
    }
    static String tiled(String layers) {
        return "{\"width\":3,\"height\":2,\"orientation\":\"orthogonal\",\"infinite\":false,\"tilesets\":[{\"firstgid\":1,\"source\":\"../mc0_1.tsx\"},"
                + "{\"firstgid\":257,\"image\":\"x/mc7_0.png\",\"name\":\"trees\"},{\"firstgid\":513,\"name\":\"marks\"}],\"layers\":[" + layers + "]}";
    }
    static String layer(String name, String data) { return "{\"type\":\"tilelayer\",\"name\":\"" + name + "\",\"data\":[" + data + "]}"; }

    static final String TILES = tiled(layer("ground", "1,2,0,258,1,1") + "," + layer("Above trees", "0,0,0,256,0,0") + "," + layer("walls", "0,513,0,0,0,0") + "," + layer("open", "0,0,0,0,0,513"));
    static final String ROOM = "{\"map\":4200,\"chapter\":[0,2],\"tiles\":\"room.tmj\",\"name\":\"Quiet Room\",\"music\":18,\"start\":[1,1],"
            + "\"people\":[{\"at\":[1,1],\"sprite\":900,\"facing\":\"left\",\"says\":[\"Hi!\",{\"speaker\":\"Ann\",\"text\":{\"en\":\"Bye\",\"ja\":\"じゃあ\"}}]},"
            + "{\"at\":[2,1],\"sprite\":1,\"walk\":\"area\",\"area\":[1,0,2,2],\"shop\":{\"items\":[1,300]}}],"
            + "\"signs\":[{\"at\":[0,0],\"says\":\"A sign\"}],\"doors\":[{\"at\":[0,1],\"to\":5,\"spot\":[3,2],\"facing\":\"up\"}]}";
    static final String ADD = "{\"map\":5,\"chapter\":0,\"doors\":[{\"at\":[2,1],\"size\":[2,1],\"to\":4200,\"spot\":[1,1]}]}";

    static Map<String, byte[]> build(File dir, File game, File... packs) throws IOException {
        List<PakBuilder.Source> l = new ArrayList<>();
        for (File p : packs) l.add(new PakBuilder.Source(p, null));
        File out = new File(dir, "maps.pak");
        PakBuilder.build(l, TABLE, 0, out, () -> Obb.open(Arrays.asList(game)));
        return PakTest.read(out);
    }
    static FileTable TABLE;
    static String fails(File dir, File game, String json, String tiles) throws IOException {
        File p = zip(new File(dir, "wrong.zip"), "m/a.json", json, "m/room.tmj", tiles, "fldchr900_0.png", PakTest.png(256, 512, 1));
        PakBuilder.Scan s = PakBuilder.scan(p, TABLE);
        if (!s.problems.isEmpty()) return s.problems.get(0).text;
        try { build(dir, game, p); } catch (IOException x) { return x.getMessage(); }
        return "accepted";
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]); dir.mkdirs();
        TABLE = new FileTable(new FileInputStream("manager/app/src/main/assets/gamefiles.txt"));
        if (a.length > 1) {
            File game = new File(dir, "game.apk");
            if (!game.exists()) try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(game)); InputStream in = new FileInputStream(a[1])) {
                z.setLevel(0); z.putNextEntry(new ZipEntry("assets/main.obb"));
                byte[] b = new byte[1 << 20];
                for (int n; (n = in.read(b)) > 0; ) z.write(b, 0, n);
                z.closeEntry();
            }
            File[] packs = new File[a.length - 2];
            for (int i = 2; i < a.length; i++) {
                packs[i - 2] = new File(a[i]);
                PakBuilder.Scan s = PakBuilder.scan(packs[i - 2], TABLE);
                System.out.println(a[i] + ": " + s.maps.size() + " map file(s), files " + s.files.keySet() + ", problems " + s.problems + ", ignored " + s.unknown);
            }
            for (Map.Entry<String, byte[]> e : build(dir, game, packs).entrySet()) System.out.println(e.getKey() + " " + e.getValue().length);
            return;
        }

        Map<String, byte[]> files = new LinkedHashMap<>();
        byte[] old = oldMap(), other = cat(old, new byte[0]);
        other[4 + 7] = 9;                                                         // map 6 is 9 high in the test, only its header is read
        for (int c : new int[] { 0, 2 }) {
            files.put("mpkh" + c + ".dat", cat(hex("00000000 02 02 02 08  0001 0005"), bytes(old.length >> 8, old.length), hex("0001 0006"), bytes(other.length >> 8, other.length), new byte[12]));
            files.put("mpk" + c + "_0.dat", old);
            files.put("mpk" + c + "_1.dat", other);
            files.put("msg" + c + ".dat", messages(3));
        }
        File game = zip(new File(dir, "made-up.apk"), "assets/main.obb", obb(files));
        try (Obb o = Obb.open(Arrays.asList(zip(new File(dir, "empty.apk"), "x", "y"), game))) {
            for (Map.Entry<String, byte[]> f : files.entrySet()) check(Arrays.equals(o.get(f.getKey().replace(".dat", "")), f.getValue()), "reading " + f.getKey());
            check(o.get("mpk9_9") == null, "a file that is not there");
        }

        byte[] sprite = PakTest.png(256, 512, 5);
        File pack = zip(new File(dir, "room.zip"), "pack.json", "{}", "m/room.json", ROOM, "m/room.tmj", TILES, "m/add.json", ADD, "fldchr900_0.png", sprite, "mc0_1.tsx", "<x/>");
        PakBuilder.Scan s = PakBuilder.scan(pack, TABLE);
        check(s.problems.isEmpty() && s.maps.size() == 2 && s.added.equals(Collections.singleton("fldchr900_0")), "scan " + s.problems + s.maps.size() + s.added);
        check(s.unknown.equals(Collections.singletonList("mc0_1.tsx")), "ignored " + s.unknown);
        Map<String, byte[]> m = build(dir, game, pack);
        check(m.keySet().equals(new HashSet<>(Arrays.asList("fldchr900_0", "fflmod_names", "mpkh0", "mpkh2", "mpk0_8", "mpk2_8", "msg0", "msg2"))), "files " + m.keySet());

        byte[] door5 = cat(hex("0008 02 01 02 01 00 01 06"), new byte[0x36], hex("0003 39 6b 02 09 0000 00001068 0001 00000000 0002 00000001 0003 00000001 0004 00000001"
                + "0005 00000000 0006 00000000 0007 00000001 0008 00000000 07 66 01 00 01 04 00 00 01 57"));
        byte[] five = cat(old, door5);
        five[old.length - 0x3f - 4 - 1] = 2;                                      // two events now
        byte[] pakFile = m.get("mpk0_8");
        check(Arrays.equals(Arrays.copyOf(pakFile, five.length), five), "a door on a map of the game: everything else stays");
        int size = pakFile.length - five.length;
        check(Arrays.equals(m.get("mpkh0"), cat(hex("00000000 02 02 04 09  0001 7ffe"), ByteBuffer.allocate(4).putInt(old.length).array(), hex("0001 0006"),
                ByteBuffer.allocate(4).putInt(other.length).array(), new byte[12], hex("0002 0005"), ByteBuffer.allocate(4).putInt(five.length).array(), hex("1068"),
                ByteBuffer.allocate(4).putInt(size).array())), "index");

        byte[] room = Arrays.copyOfRange(pakFile, five.length, pakFile.length);
        byte[] head = cat(hex("02 01 5e88 0003 0002 0000 ff000000 12 00 00 00 00 00 00 04"),
                hex("01 01 00 10 10 00 00  01 00 00 10 10 00 00  00 00 00 10 10 00 00  00 00 00 10 10 00 00"),
                hex("0000 0100 0000 0101 0000 0000"), hex("01 01 01 00 01 02"), hex("0000 0000 0000 ff00 0000 0000"),
                hex("00 0001 0001 01  00 01 07 00  00 00 00  00 00 00 0000 0000  00 00 00 00  00"));
        check(ByteBuffer.wrap(room).getInt() == head.length && Arrays.equals(Arrays.copyOfRange(room, 4, 4 + head.length), head), "the new map");
        check(room[4 + head.length] == 4, "four events");
        byte[] ann = cat(hex("0001 01 01 01 01 01 00 01"), new byte[0x1f], hex("01 03 03 0384 00 00"), new byte[4], hex("02 01 01 02 03 02 00 00 02 00 00 00"),
                hex("0003 08 00 0003 00 0000 72 00 08 00 0004 00 0000 72 00 01 57"));
        check(Arrays.equals(Arrays.copyOfRange(room, 5 + head.length, 5 + head.length + ann.length), ann), "a person");
        // Tile 0 of the first tileset is the game's "nothing": the ground there is not walkable
        byte[] msg = m.get("msg0");
        check(msg[1] == 3 + 4 && Arrays.equals(Arrays.copyOfRange(msg, msg.length - 3, msg.length), bytes(9, 9, 9)), "dialogue count");
        String text = new String(msg, "UTF-8");
        check(text.contains("old35\0") && text.contains("じゃあ\0\0\3Ann\0\0\3Bye\0\0\3Ann"), "dialogue text");
        check(Arrays.equals(m.get("fflmod_names"), cat(hex("5e88"), "Quiet Room\0".getBytes())), "map names");
        byte[] pic = m.get("fldchr900_0");
        check(pic.length == sprite.length + 12 && pic[2] == 'M' && (pic[pic.length - 4] & 255) == 250, "a new character is cut up like the game's");

        // A second pack adds to the same map of the game, and replaces the new one.
        File two = zip(new File(dir, "two.zip"), "add.json", "{\"map\":5,\"chapter\":0,\"signs\":[{\"at\":[0,0],\"says\":\"Me too\"}]}",
                "new.json", "{\"map\":4200,\"chapter\":0,\"tiles\":\"r.tmj\"}", "r.tmj", TILES);
        m = build(dir, game, pack, two);
        check(m.get("mpk0_8").length < pakFile.length + 80 && new String(m.get("msg0"), "UTF-8").contains("Me too") && !new String(m.get("msg0"), "UTF-8").contains("Quiet"), "two packs");
        int n = m.get("mpk0_8")[old.length - 0x3f - 4 - 1];
        check(n == 3, "both additions are on the map: " + n);

        File list = zip(new File(dir, "list.zip"), "l.json", "[" + ROOM.replaceAll("\"doors\".*", "\"signs\":[]}").replaceFirst("\"signs\":\\[\\{.*?\\}\\],", "")
                + ",{\"map\":4200,\"chapter\":2,\"doors\":[{\"at\":[1,1],\"to\":5,\"spot\":[0,0]}]}]", "room.tmj", TILES, "fldchr900_0.png", sprite);
        check(PakBuilder.scan(list, TABLE).problems.isEmpty(), "a list: " + PakBuilder.scan(list, TABLE).problems);
        m = build(dir, game, list);
        check(m.get("mpk2_8").length == m.get("mpk0_8").length + 0x41 + 58 + 8 + 2, "a door only in chapter 2");

        File guide = zip(new File(dir, "guide.zip"), "g.json", "{\"map\":5,\"chapter\":0,\"people\":[{\"at\":[0,0],\"sprite\":1,\"says\":\"a\",\"takes\":{\"to\":6,\"spot\":[2,1],\"ask\":\"Go?\"}}]}");
        byte[] g = build(dir, game, guide).get("mpk0_8");
        check(Arrays.equals(Arrays.copyOfRange(g, old.length + 0x3f, g.length), hex("0005 08 00 0003 00 0000 72 00 06 3b 0004 06 0004 39 6b 02 09 0000 00000006 0001 00000000 0002 00000002"
                + "0003 00000001 0004 00000001 0005 00000000 0006 00000000 0007 00000001 0008 00000000 07 66 01 00 01 04 00 00 01 57")), "a guide");

        String[][] wrong = {
            { ROOM.replace("4200", "120"), TILES, "needs a number" }, { ROOM.replace("\"music\"", "\"musik\""), TILES, "\"musik\" is not known" },
            { ROOM.replace("\"to\":5", "\"to\":9"), TILES, "which chapter 0 does not have" }, { ROOM.replace("[3,2]", "[4,2]"), TILES, "outside map 5 (4×3)" },
            { ROOM.replace("\"at\":[0,1]", "\"at\":[0,2]"), TILES, "outside map 4200 (3×2)" }, { ROOM.replace("\"sprite\":900", "\"sprite\":901"), TILES, "there is no fldchr901_0" },
            { ROOM, TILES.replace("258", "2147483906"), "mirrored" }, { ROOM, TILES.replace("mc0_1", "mc99_1"), "no tileset mc99_1" },
            { ROOM, TILES.replace("\"data\":[1,2", "\"data\":[513,2"), "is not one of the game's" }, { ROOM, tiled(""), "no tile layers" },
            { ROOM.replace("\"walk\":\"area\"", "\"takes\":{\"to\":5},\"walk\":\"area\""), TILES, "\"spot\" is missing" }, { ROOM.replace("\"signs\"", "\"signs"), TILES, "line 1" }, { "{\"map\":5,\"chapter\":1,\"signs\":[{\"at\":[0,0],\"says\":\"x\"}]}", TILES, "mpkh1" },
            { "{\"map\":8,\"chapter\":0,\"signs\":[{\"at\":[0,0],\"says\":\"x\"}]}", TILES, "chapter 0 has no map 8" }, { ROOM.replace("\"says\":\"A sign\"", "\"says\":7"), TILES, "must be a text" },
        };
        for (String[] w : wrong) { String r = fails(dir, game, w[0], w[1]); check(r.contains(w[2]), "expected “" + w[2] + "”, got “" + r + "”"); }
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 61; i++) many.append(i > 0 ? "," : "").append("{\"at\":[0,0],\"sprite\":1}");
        check(fails(dir, game, "{\"map\":5,\"chapter\":0,\"people\":[" + many + "]}", TILES).contains("room for 60"), "too many people");
        System.out.println("PASS: new maps, additions to maps, dialogue, map names, new characters, reading main.obb, error messages");
    }
}
