package com.square_enix.android_googleplay.ffl_gp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Takes the merged mod file from the manager app into the game's own folder, which other apps cannot write to.
 * Started by FFLModSaveActivity for fflmod.intent.action.APPLY_MODS. Runs even when the game itself crashes at start,
 * because the native part is only loaded with the game's main screen.
 *
 * Any app may start this screen, so nothing in the intent is trusted for content: the file always comes from the
 * manager's own provider, by its fixed name.
 *
 * Source of src/smali/FFLModMods.smali. After a change run tools/java2smali.sh.
 */
public final class FFLModMods implements Runnable {
    static final String AUTHORITY = "io.github.fflmod.fflmod.mods";
    private final Activity activity;

    private FFLModMods(Activity a) { activity = a; }

    public static void start(Activity a) {
        String text = a.getIntent().getStringExtra("fflmod.text");
        new AlertDialog.Builder(a).setMessage(text == null ? "..." : text).setCancelable(false).show();
        new Thread(new FFLModMods(a)).start();
    }

    private static Uri uri(String path) { return Uri.parse("content://" + AUTHORITY + "/" + path); }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        try {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            out.flush();
        } finally {
            in.close();
            out.close();
        }
    }

    @Override
    public void run() {
        Bundle result = new Bundle();
        ContentResolver r = activity.getContentResolver();
        try {
            if (activity.getIntent().getBooleanExtra("fflmod.backup", false)) {
                File save = new File(activity.getFilesDir(), "save.bin");
                if (save.isFile()) copy(new FileInputStream(save), r.openOutputStream(uri("save")));
            }
            File dir = activity.getExternalFilesDir(null);
            if (dir == null) throw new IOException("no storage");
            File tmp = new File(dir, "fflmod_mods.tmp");
            copy(r.openInputStream(uri("pak")), new FileOutputStream(tmp));
            if (!tmp.renameTo(new File(dir, "fflmod_mods.pak"))) throw new IOException("rename failed");
            new File(dir, "fflmod_boot.txt").delete();
        } catch (Throwable t) {
            result.putString("error", t.toString());
        }
        try {
            r.call(uri(""), "applied", null, result);
        } catch (Throwable t) {
            // the manager is gone; the file is in place all the same
        }
        activity.finish();
        // The game may still be running behind this screen with the old settings.
        Process.killProcess(Process.myPid());
    }
}
