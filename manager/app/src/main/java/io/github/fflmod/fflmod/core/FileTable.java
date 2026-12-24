package io.github.fflmod.fflmod.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Map;

/** The files of the game's main.obb (assets/gamefiles.txt, made by tools/make_file_table.py). */
public final class FileTable {
    public static final class Info {
        /** i indexed texture, n PNG behind a header, p PNG, m Ogg with loop header, o Ogg, d data */
        public final char kind;
        /** bit 0: drawn with hard pixel edges */
        public final int flag;
        public final int drawnW, drawnH, w, h;

        Info(char kind, int flag, int drawnW, int drawnH, int w, int h) {
            this.kind = kind; this.flag = flag;
            this.drawnW = drawnW; this.drawnH = drawnH; this.w = w; this.h = h;
        }
        public boolean image() { return kind == 'i' || kind == 'n' || kind == 'p'; }
        public boolean sound() { return kind == 'm' || kind == 'o'; }
    }

    private final Map<String, Info> files = new HashMap<>();
    /** lower-case name to the game's spelling: "titlelogo.png" is meant as TitleLogo */
    private final Map<String, String> spelling = new HashMap<>();

    public FileTable(InputStream in) throws IOException {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        for (String line; (line = r.readLine()) != null; ) {
            String[] p = line.trim().split(" ");
            if (p.length < 2) continue;
            int[] n = new int[5];
            for (int i = 2; i < p.length; i++) n[i - 2] = Integer.parseInt(p[i]);
            char k = p[1].charAt(0);
            Info info = k == 'i' ? new Info(k, n[0], n[1], n[2], n[3], n[4])
                    : k == 'n' ? new Info(k, n[0], n[1], n[2], n[1], n[2])
                    : k == 'p' ? new Info(k, 0, n[0], n[1], n[0], n[1])
                    : new Info(k, 0, 0, 0, 0, 0);
            files.put(p[0], info);
            spelling.put(p[0].toLowerCase(java.util.Locale.ROOT), p[0]);
        }
        if (files.isEmpty()) throw new IOException("empty file table");
    }

    public Info get(String stem) { return files.get(stem); }

    /** The game's name for a path in a pack ("files/MC0_0.png" to "mc0_0"), or null if the game has no such file. */
    public String stemOf(String path) {
        String n = path.substring(path.lastIndexOf('/') + 1);
        int dot = n.lastIndexOf('.');
        return dot <= 0 ? null : spelling.get(n.substring(0, dot).toLowerCase(java.util.Locale.ROOT));
    }
}
