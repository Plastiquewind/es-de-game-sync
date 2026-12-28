package dev.esdegamesync;

import android.content.Context;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Gives entries without any picture their app icon, where ES-DE's own importer puts it by default. */
final class Artwork {
    private static final int SIZE = 288;

    /** File name without its extension, which is how ES-DE matches pictures to entries. */
    static String baseName(String file) { int i = file.lastIndexOf('.'); return i > 0 ? file.substring(0, i) : file; }

    /** Entries (file name to package) that have no media of any type. */
    static Map<String, String> missing(Map<String, String> entries, Collection<String> mediaFiles) {
        Set<String> have = new HashSet<>();
        for (String f : mediaFiles) have.add(baseName(f).toLowerCase(Locale.ROOT));
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, String> e : entries.entrySet())
            if (!have.contains(baseName(e.getKey()).toLowerCase(Locale.ROOT))) out.put(e.getKey(), e.getValue());
        return out;
    }

    /** Returns how many icons were saved. Never replaces a file. */
    static int saveMissing(Context c, Map<String, String> entries) throws IOException {
        File media = Esde.mediaDirectory();
        if (media == null) return 0;
        File system = new File(media, "androidgames"), dir = new File(system, "screenshots");
        List<String> files = new ArrayList<>();
        File[] types = system.listFiles(File::isDirectory);
        if (types != null) for (File t : types) {
            String[] names = t.list();
            if (names == null) throw new IOException("Cannot read " + t);
            files.addAll(Arrays.asList(names));
        }
        int saved = 0;
        for (Map.Entry<String, String> e : missing(entries, files).entrySet()) {
            File out = new File(dir, baseName(e.getKey()) + ".png"), tmp = new File(dir, out.getName() + ".tmp");
            try {
                Bitmap b = icon(c, e.getValue());
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
                try (OutputStream os = new FileOutputStream(tmp)) {
                    if (!b.compress(Bitmap.CompressFormat.PNG, 100, os)) throw new IOException("Cannot encode icon");
                }
                Files.move(tmp.toPath(), out.toPath());
                saved++;
                Log.i(SyncService.TAG, "Saved icon " + out.getName());
            } catch (PackageManager.NameNotFoundException x) {
                Log.w(SyncService.TAG, "No icon for " + e.getValue());
            } finally { tmp.delete(); }
        }
        return saved;
    }

    /** The app's icon, or once it is uninstalled the picture ES-DE still has. Null if there is neither. */
    static Bitmap iconOrPicture(Context c, String pkg, String name) {
        try { return icon(c, pkg); } catch (PackageManager.NameNotFoundException ignored) { }
        try {
            File f = new File(Esde.mediaDirectory(), "androidgames/screenshots/" + name + ".png");
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / SIZE);
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (IOException e) { return null; }
    }

    static Bitmap icon(Context c, String pkg) throws PackageManager.NameNotFoundException {
        PackageManager pm = c.getPackageManager();
        ApplicationInfo a = pm.getApplicationInfo(pkg, 0);
        Drawable d = null;
        try {
            if (a.icon != 0) d = pm.getResourcesForApplication(a).getDrawableForDensity(a.icon, DisplayMetrics.DENSITY_XXXHIGH, null);
        } catch (RuntimeException ignored) { }
        if (d == null) d = a.loadIcon(pm);
        int w = SIZE, h = SIZE;
        if (d instanceof BitmapDrawable && d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0) {
            float s = Math.min(1f, 512f / Math.max(d.getIntrinsicWidth(), d.getIntrinsicHeight()));
            w = Math.max(1, Math.round(d.getIntrinsicWidth() * s)); h = Math.max(1, Math.round(d.getIntrinsicHeight() * s));
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, w, h);
        d.draw(new Canvas(b));
        return b;
    }
}
