package dev.esdegamesync;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.provider.Settings;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** Finds out what is on screen and restarts ES-DE through a script that ES-DE runs. */
final class Esde {
    private static String lastForeground = "";
    private static long lastQuery;

    private static final File DATA = new File(Environment.getExternalStorageDirectory(), "ES-DE");
    private static final File SCRIPTS = new File(DATA, "scripts");
    /** Created to ask the script inside ES-DE to restart it. */
    static final File RELOAD = new File(SCRIPTS, "esde-game-sync.reload");
    /** Touched by the script each time ES-DE starts. */
    static final File STARTED = new File(SCRIPTS, "esde-game-sync.started");

    /** Puts the restart script where ES-DE runs it at startup. */
    static void installScript(Context c) throws IOException {
        if (!DATA.isDirectory()) return;
        byte[] want;
        try (InputStream in = c.getResources().openRawResource(R.raw.esde_startup)) { want = in.readAllBytes(); }
        File dir = new File(SCRIPTS, "startup"), f = new File(dir, "esde-game-sync.sh");
        if (f.isFile() && Arrays.equals(Files.readAllBytes(f.toPath()), want)) return;
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        Files.write(f.toPath(), want);
    }

    /** ES-DE's media folder, or null if it is set to something we cannot resolve. */
    static File mediaDirectory() throws IOException {
        File settings = new File(DATA, "settings/es_settings.xml");
        if (!settings.isFile()) return null;
        String s = new String(Files.readAllBytes(settings.toPath()), StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"MediaDirectory\" value=\"([^\"]*)\"").matcher(s);
        String v = m.find() ? m.group(1) : "";
        if (v.isEmpty()) return new File(DATA, "downloaded_media");
        File f = new File(v);
        return f.isAbsolute() && f.isDirectory() ? f : null;
    }

    /** Whether ES-DE is set to run custom event scripts. */
    static boolean scriptsEnabled() {
        try {
            String s = new String(Files.readAllBytes(new File(DATA, "settings/es_settings.xml").toPath()), StandardCharsets.UTF_8);
            return s.contains("name=\"CustomEventScripts\" value=\"true\"");
        } catch (IOException e) { return false; }
    }
    static boolean hasUsageAccess(Context c) {
        return c.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), c.getPackageName()) == AppOpsManager.MODE_ALLOWED;
    }
    static boolean canOpen(Context c) { return Settings.canDrawOverlays(c); }

    /** Package on screen, or "" if unknown. */
    static synchronized String foreground(Context c) {
        long now = System.currentTimeMillis();
        long from = lastQuery == 0 ? now - 24 * 3600_000L : lastQuery - 5000;
        UsageEvents ev = c.getSystemService(UsageStatsManager.class).queryEvents(from, now);
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) lastForeground = e.getPackageName();
        }
        lastQuery = now;
        return lastForeground;
    }

    private static boolean isHome(Context c) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo r = c.getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && Library.ESDE.equals(r.activityInfo.packageName);
    }
    static void open(Context c) {
        Intent i = isHome(c) ? new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                : c.getPackageManager().getLaunchIntentForPackage(Library.ESDE);
        if (i != null) c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
