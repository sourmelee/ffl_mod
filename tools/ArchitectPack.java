import io.github.fflmod.fflmod.core.*;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.zip.*;

/** Desktop equivalent of Export enabled packs. Arguments: output.pak, main.obb or -, highest priority zip first. */
public class ArchitectPack {
    public static void main(String[] args) throws Exception {
        if (args.length < 3) throw new IOException("Supply output.pak, main.obb or -, and packs");
        Path out = Path.of(args[0]);
        if (Files.exists(out)) throw new IOException("Choose a new file");
        FileTable table = new FileTable(ArchitectPack.class.getResourceAsStream("/gamefiles.txt"));
        List<PakBuilder.Source> sources = new ArrayList<>();
        int off = 0;
        for (int i = args.length - 1; i >= 2; --i) {
            File pack = new File(args[i]);
            PakBuilder.Scan scan = PakBuilder.scan(pack, table);
            System.out.printf("%s: %d files, %d maps, %d ignored%n", pack.getName(), scan.files.size(), scan.maps.size(), scan.unknown.size());
            if (!scan.problems.isEmpty()) throw new IOException("Invalid files: " + scan.problems.subList(0, Math.min(5,scan.problems.size())));
            Map<String,int[]> loops = new HashMap<>();
            if (scan.json != null) try (ZipFile zip = new ZipFile(pack)) {
                ZipEntry entry = zip.getEntry(scan.json);
                if (entry.getSize() > 65536) throw new IOException("pack.json too large");
                Map<?,?> j = (Map<?,?>)Json.parse(new String(zip.getInputStream(entry).readAllBytes(), "UTF-8"));
                if (Boolean.TRUE.equals(j.get("ffarchitect")) && !scan.unknown.isEmpty())
                    throw new IOException("Unsupported: " + scan.unknown.get(0));
                if (j.get("fflmodOff") instanceof Number mask) off = mask.intValue();
                if (j.get("loops") instanceof Map<?,?> m)
                    for (var e : m.entrySet()) if (e.getValue() instanceof List<?> a && a.size() == 2)
                        loops.put((String)e.getKey(), new int[]{((Number)a.get(0)).intValue(), ((Number)a.get(1)).intValue()});
            }
            sources.add(new PakBuilder.Source(pack, loops::get));
        }
        Path apk = Files.createTempFile(out.getParent(), "base-", ".zip");
        Path tmp = Files.createTempFile(out.getParent(), "compiled-", ".pak");
        try {
            int n = PakBuilder.build(sources,table,off,tmp.toFile(),() -> {
                if (args[1].equals("-")) throw new IOException("Maps require your Android 1.2.0 main.obb");
                try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(apk))) {
                    zip.setLevel(0);
                    zip.putNextEntry(new ZipEntry("assets/main.obb"));
                    Files.copy(Path.of(args[1]),zip);
                }
                return Obb.open(List.of(apk.toFile()));
            });
            if (n==0 && off==0) throw new IOException("No supported files or switches");
            Files.move(tmp,out);
            System.out.println("Merged files: " + n);
        } finally {
            Files.deleteIfExists(apk);
            Files.deleteIfExists(tmp);
        }
    }
}
