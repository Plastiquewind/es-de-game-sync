package dev.esdegamesync;

import android.content.Context;
import android.content.Intent;
import android.content.pm.*;
import android.os.Environment;
import android.os.storage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Reads installed apps and ES-DE entries, and applies a plan to the androidgames folder. */
final class Library {
    static final String ESDE = "org.es_de.frontend";
    static final Object LOCK = new Object();
    final Context c; final Store store;
    Library(Context c) { this.c = c.getApplicationContext(); store = new Store(c); }

    /** ROMs folders on every mounted volume; those already holding androidgames come first. */
    List<String> detectRoots() {
        List<String> with = new ArrayList<>(), without = new ArrayList<>();
        for (StorageVolume v : c.getSystemService(StorageManager.class).getStorageVolumes()) {
            File d = v.getDirectory();
            if (d == null) continue;
            File roms = new File(d, "ROMs");
            if (!roms.isDirectory()) continue;
            (new File(roms, "androidgames").isDirectory() ? with : without).add(roms.getPath());
        }
        if (with.size() != 1) with.addAll(without);
        return with;
    }

    /** The ROMs folder, or null while it is unavailable. */
    File root() {
        String r = store.root();
        if (r == null) {
            List<String> found = detectRoots();
            if (found.size() != 1) return null;
            store.setRoot(r = found.get(0));
        }
        File f = new File(r);
        return Environment.isExternalStorageManager() && f.isDirectory()
                && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f)) ? f : null;
    }

    static final class State {
        File games; Planner.Input in; Planner.Plan plan;
        /** Games and emulators: anything ES-DE may be counting play time for. */
        final Set<String> playable = new HashSet<>();
    }

    State read(File root) throws IOException {
        State s = new State();
        s.games = new File(root, "androidgames");
        Planner.Input in = s.in = new Planner.Input();
        PackageManager pm = c.getPackageManager();
        for (ApplicationInfo a : pm.getInstalledApplications(PackageManager.MATCH_UNINSTALLED_PACKAGES)) {
            // An app on an unplugged storage device still counts as installed.
            if ((a.flags & (ApplicationInfo.FLAG_INSTALLED | ApplicationInfo.FLAG_EXTERNAL_STORAGE)) != 0) in.installed.add(a.packageName);
        }
        Set<String> seen = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            ApplicationInfo a = r.activityInfo.applicationInfo;
            if (a.packageName.equals(ESDE) || a.packageName.equals(c.getPackageName()) || !seen.add(a.packageName)) continue;
            boolean game = a.category == ApplicationInfo.CATEGORY_GAME || (a.flags & ApplicationInfo.FLAG_IS_GAME) != 0
                    || Planner.looksLikeGame(a.packageName, r.activityInfo.name, installer(pm, a.packageName));
            in.apps.add(new Planner.App(a.packageName, a.loadLabel(pm).toString(), game));
        }
        if (in.installed.size() < 10) throw new IOException("Android returned an incomplete app list");

        File[] systems = root.listFiles(File::isDirectory);
        if (systems == null) throw new IOException("Cannot read " + root);
        for (File d : systems) {
            boolean own = d.getName().equals("androidgames");
            File[] files = d.listFiles((x, n) -> n.toLowerCase(Locale.ROOT).endsWith(".app"));
            if (files == null) { if (own) throw new IOException("Cannot read " + d); else continue; }
            for (File f : files) {
                if (own) in.fileNames.add(f.getName());
                if (!f.isFile() || f.length() > 1024) continue;
                String pkg = Planner.packageOf(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                if (pkg == null) continue;
                if (own) in.entries.put(f.getName(), pkg); else in.elsewhere.add(pkg);
                if (!d.getName().equals("androidapps")) s.playable.add(pkg);
            }
        }
        in.elsewhere.addAll(emulators());
        s.playable.addAll(emulators());
        for (Planner.App a : in.apps) if (a.game) s.playable.add(a.pkg);
        // An entry that was just removed may belong to an app that is still running.
        for (String r : store.set("recent")) s.playable.add(r.substring(1, r.indexOf('/')));
        s.playable.remove(c.getPackageName());
        in.include = store.set("include"); in.exclude = store.set("exclude");
        in.previouslyListed = store.set("listed"); in.names = store.names();
        s.plan = Planner.plan(in);
        return s;
    }

    /** The store an app came from, or null if unknown. */
    private static String installer(PackageManager pm, String pkg) {
        try { return pm.getInstallSourceInfo(pkg).getInstallingPackageName(); }
        catch (PackageManager.NameNotFoundException e) { return null; } // Uninstalled meanwhile.
    }

    private Set<String> emulators() throws IOException {
        Set<String> out = new HashSet<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getResources().openRawResource(R.raw.emulators)))) {
            for (String l; (l = r.readLine()) != null; ) if (!l.isBlank()) out.add(l.trim());
        }
        return out;
    }

    /** Applies the plan. Returns true if any file changed. */
    boolean apply(State s) throws IOException {
        if (!s.games.isDirectory() && !s.plan.add.isEmpty() && !s.games.mkdir()) throw new IOException("Cannot create " + s.games);
        Map<String, String> names = store.names();
        for (Map.Entry<String, String> e : s.in.entries.entrySet()) names.put(e.getValue(), e.getKey());
        Set<String> listed = new HashSet<>();
        boolean changed = false;
        for (Map.Entry<String, String> e : s.in.entries.entrySet()) {
            if (s.plan.delete.contains(e.getKey())) {
                Files.deleteIfExists(new File(s.games, e.getKey()).toPath());
                store.addRecent(false, e.getValue(), Artwork.baseName(e.getKey()));
                changed = true;
            } else listed.add(e.getValue());
        }
        for (Map.Entry<String, String> e : s.plan.add.entrySet()) {
            File tmp = new File(s.games, e.getKey() + ".tmp");
            Files.write(tmp.toPath(), e.getValue().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(s.games, e.getKey()).toPath(), StandardCopyOption.REPLACE_EXISTING);
            names.put(e.getValue(), e.getKey());
            listed.add(e.getValue());
            store.addRecent(true, e.getValue(), Artwork.baseName(e.getKey()));
            changed = true;
        }
        if (!s.plan.newlyExcluded.isEmpty()) {
            Set<String> exc = store.set("exclude"), inc = store.set("include");
            exc.addAll(s.plan.newlyExcluded); inc.removeAll(s.plan.newlyExcluded);
            store.setSet("exclude", exc); store.setSet("include", inc);
        }
        store.setNames(names);
        store.setSet("listed", listed);
        return changed;
    }

    /** Removes an installed app's entry after the user switched it off. */
    boolean removeEntry(String pkg) throws IOException {
        File root = root();
        if (root == null) return false;
        State s = read(root);
        boolean changed = false;
        for (Map.Entry<String, String> e : s.in.entries.entrySet())
            if (e.getValue().equals(pkg) && Files.deleteIfExists(new File(s.games, e.getKey()).toPath())) {
                store.addRecent(false, pkg, Artwork.baseName(e.getKey()));
                changed = true;
            }
        return changed;
    }
}
