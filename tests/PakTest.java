import io.github.fflmod.fflmod.core.FileTable;
import io.github.fflmod.fflmod.core.PakBuilder;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

/** Checks the manager's pack merging. Run by tests/run.sh; needs only a JDK. Argument: a folder for the results. */
public class PakTest {
    static byte[] png(int w, int h, int seed) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        for (int y = 0; y < h; y++) { raw.write(0); for (int x = 0; x < w; x++) { raw.write(x * 3 + seed); raw.write(y * 5); raw.write(seed); raw.write(255); } }
        ByteArrayOutputStream z = new ByteArrayOutputStream();
        try (DeflaterOutputStream d = new DeflaterOutputStream(z)) { raw.writeTo(d); }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[] { (byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10 });
        chunk(o, "IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).put(new byte[] { 8, 6, 0, 0, 0 }).array());
        chunk(o, "IDAT", z.toByteArray());
        chunk(o, "IEND", new byte[0]);
        return o.toByteArray();
    }
    static void chunk(ByteArrayOutputStream o, String t, byte[] c) throws IOException {
        byte[] b = ByteBuffer.allocate(4 + c.length).put(t.getBytes("US-ASCII")).put(c).array();
        CRC32 crc = new CRC32(); crc.update(b);
        o.write(ByteBuffer.allocate(4).putInt(c.length).array()); o.write(b);
        o.write(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }
    static byte[] ogg(int samples) {
        ByteBuffer b = ByteBuffer.allocate(200).order(ByteOrder.LITTLE_ENDIAN);
        b.put("OggS".getBytes()); b.position(100); b.put("OggS".getBytes()).put((byte) 0).put((byte) 4).putLong(samples);
        return b.array();
    }
    static File zip(File dir, String name, Object... kv) throws IOException {
        File f = new File(dir, name);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (int i = 0; i < kv.length; i += 2) { z.putNextEntry(new ZipEntry((String) kv[i])); z.write((byte[]) kv[i + 1]); z.closeEntry(); }
        }
        return f;
    }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static Map<String, byte[]> read(File pak) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(Files.readAllBytes(pak.toPath())).order(ByteOrder.LITTLE_ENDIAN);
        int n = b.getInt(12), names = 28 + 12 * n;
        check(b.getInt(20) == b.capacity(), "length");
        Map<String, byte[]> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            int o = names + b.getInt(28 + 12 * i), e = o;
            while (b.get(e) != 0) e++;
            byte[] d = new byte[b.getInt(36 + 12 * i)];
            b.position(b.getInt(32 + 12 * i)); b.get(d);
            m.put(new String(b.array(), o, e - o, "US-ASCII"), d);
        }
        return m;
    }

    public static void main(String[] a) throws Exception {
        File dir = new File(a[0]); dir.mkdirs();
        FileTable t = new FileTable(new FileInputStream("manager/app/src/main/assets/gamefiles.txt"));
        byte[] mon = png(128, 128, 7), monDrawn = png(64, 64, 9), title = png(398, 274, 1), song = ogg(1000);
        File one = zip(dir, "one.zip", "pack.json", "{}".getBytes(), "files/mon0_0.png", mon, "files/fldchr100_0.png", monDrawn,
                "files/titlelogo.png", title, "music/snd0_1.ogg", song, "music/snd0_39.ogg", song, "msg1.msd", "one".getBytes(), "README.txt", "hi".getBytes());
        File two = zip(dir, "two.zip", "x/msg1.dat", "two".getBytes(), "x/msg2.dat", "second".getBytes());
        PakBuilder.Scan s = PakBuilder.scan(one, t);
        check(s.files.size() == 6 && s.problems.isEmpty(), "scan " + s.files + s.problems);
        check(s.images == 3 && s.sounds == 2 && s.data == 1 && "pack.json".equals(s.json), "counts");
        check(s.unknown.equals(Collections.singletonList("README.txt")), "unknown " + s.unknown);

        File bad = zip(dir, "bad.zip", "mon0_0.png", png(64, 64, 1), "mc0_0.png", "text".getBytes(), "snd0_1.ogg", mon, "msg1.png", mon,
                "a/msg2.dat", "1".getBytes(), "b/msg2.msd", "2".getBytes(), "msg3.dat", new byte[0]);
        s = PakBuilder.scan(bad, t);
        List<String> codes = new ArrayList<>();
        for (PakBuilder.Problem p : s.problems) codes.add(p.code);
        check(codes.equals(Arrays.asList("size", "type", "type", "type", "twice", "broken")), "problems " + s.problems);
        check(s.files.size() == 1, "bad files are left out");

        File game = zip(dir, "patch.zip", "game.json", "{\"format\":\"ffgame/1\"}".getBytes(),
                        "changes/boot_data.dat", "partial".getBytes());
        try {
            PakBuilder.scan(game, t);
            throw new AssertionError("FFGame delta accepted as a full file");
        } catch (IOException expected) {
            check(expected.getMessage().contains("reconstruction"), "explain the delta");
        }
        File snapshot = zip(dir, "copy.zip", "mpk0_7.dat", new byte[]{1},
                "fflmod_names.dat", new byte[]{2,0}, "fldchr1555_0.dat", "INM".getBytes(),
                "efcimg2_1001_0.dat", "ICP".getBytes());
        s = PakBuilder.scan(snapshot, t);
        check(s.files.size() == 4 && s.problems.isEmpty() && s.unknown.isEmpty(), "FFArchitect files");

        File out = new File(dir, "merged.pak");
        List<PakBuilder.Source> src = Arrays.asList(new PakBuilder.Source(one, stem -> stem.equals("snd0_1") ? new int[] { 100, 900 } : null), new PakBuilder.Source(two, null));
        check(PakBuilder.build(src, t, 0x5, out, null) == 7, "count");
        Map<String, byte[]> m = read(out);
        List<String> sorted = new ArrayList<>(m.keySet()), copy = new ArrayList<>(sorted);
        Collections.sort(copy); check(sorted.equals(copy), "sorted");
        check(new String(m.get("msg1")).equals("two") && new String(m.get("msg2")).equals("second"), "the later pack wins");
        byte[] x = m.get("mon0_0");
        check(x.length == mon.length + 12 && x[2] == 'M' && x[3] == 0 && x[x.length - 4] == 68 && x[x.length - 2] == 76, "drawn size");
        x = m.get("fldchr100_0");
        check(x.length == monDrawn.length + 4 && x[2] == 'P' && x[3] == 1, "no mark when the whole image is drawn");
        check(Arrays.equals(m.get("TitleLogo"), title), "plain PNG");
        ByteBuffer l = ByteBuffer.wrap(m.get("snd0_1")).order(ByteOrder.LITTLE_ENDIAN);
        check(l.getInt(0) == 0x7378746d && l.getInt(4) == 1000 && l.getInt(8) == 100 && l.getInt(12) == 900, "loop");
        check(Arrays.equals(m.get("snd0_39"), song), "plain Ogg");

        PakBuilder.build(Collections.<PakBuilder.Source>emptyList(), t, 0xfff, new File(dir, "switches.pak"), null);
        check(new File(dir, "switches.pak").length() == 28, "switches only");
        System.out.println("PASS: pack checks, merging, image and sound wrapping, switches");
    }
}
