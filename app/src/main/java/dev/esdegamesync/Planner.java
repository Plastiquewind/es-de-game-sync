package dev.esdegamesync;

import java.util.*;
import java.util.regex.Pattern;

/** Decides what to add and remove. No Android classes, so it can be unit tested. */
final class Planner {
    static final class App {
        final String pkg, label; final boolean game;
        App(String pkg, String label, boolean game) { this.pkg = pkg; this.label = label; this.game = game; }
    }

    static final class Input {
        /** File name to package, for every readable entry in androidgames. */
        Map<String, String> entries = new TreeMap<>();
        /** Every .app file name in androidgames, readable or not. */
        Set<String> fileNames = new HashSet<>();
        /** Every installed package, launchable or not. */
        Set<String> installed = new HashSet<>();
        /** Launchable apps. */
        List<App> apps = new ArrayList<>();
        Set<String> include = new HashSet<>(), exclude = new HashSet<>();
        /** Packages listed in other ES-DE systems, and known emulators. */
        Set<String> elsewhere = new HashSet<>();
        /** Packages that had an entry after the previous sync. */
        Set<String> previouslyListed = new HashSet<>();
        /** Package to the file name it last had, so a reinstall keeps its ES-DE metadata. */
        Map<String, String> names = new HashMap<>();
    }

    static final class Plan {
        final Map<String, String> add = new LinkedHashMap<>();
        final Set<String> delete = new TreeSet<>();
        /** Games whose entry the user deleted by hand; they must not come back. */
        final Set<String> newlyExcluded = new TreeSet<>();
        boolean isEmpty() { return add.isEmpty() && delete.isEmpty(); }
    }

    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    /** Package from an entry's content ("package" or "package/activity"), or null if it is neither. */
    static String packageOf(String content) {
        String s = content.trim();
        int slash = s.indexOf('/');
        if (slash >= 0) s = s.substring(0, slash);
        return PACKAGE.matcher(s).matches() ? s : null;
    }

    static Plan plan(Input in) {
        Plan p = new Plan();
        Set<String> listed = new HashSet<>(in.entries.values());
        for (Map.Entry<String, String> e : in.entries.entrySet())
            if (!in.installed.contains(e.getValue())) p.delete.add(e.getKey());

        // An emptied or replaced folder is not the user removing every game one by one.
        boolean folderIntact = !Collections.disjoint(listed, in.previouslyListed);
        Set<String> used = new HashSet<>();
        for (String f : in.fileNames) if (!p.delete.contains(f)) used.add(f.toLowerCase(Locale.ROOT));

        List<App> apps = new ArrayList<>(in.apps);
        apps.sort(Comparator.comparing((App a) -> a.pkg));
        for (App a : apps) {
            if (listed.contains(a.pkg) || in.exclude.contains(a.pkg)) continue;
            boolean wanted = in.include.contains(a.pkg) || (a.game && !in.elsewhere.contains(a.pkg));
            if (!wanted) continue;
            if (folderIntact && in.previouslyListed.contains(a.pkg)) { p.newlyExcluded.add(a.pkg); continue; }
            String name = in.names.get(a.pkg);
            if (name == null || used.contains(name.toLowerCase(Locale.ROOT))) name = freeName(a, used);
            used.add(name.toLowerCase(Locale.ROOT));
            p.add.put(name, a.pkg);
        }
        return p;
    }

    private static final String EPIC_STORE = "com.epicgames.portal";
    /** Start screens that come with Unreal, Unity, Godot and Cocos. */
    private static final List<String> ENGINES = List.of("com.epicgames.unreal.", "com.epicgames.ue4.", "com.unity3d.player.",
            "com.godot.game.", "org.cocos2dx.");

    /** Whether an app without the game mark is a game anyway, judging by its store or engine. The installer may be null. */
    static boolean looksLikeGame(String pkg, String activity, String installer) {
        if (EPIC_STORE.equals(installer) && !EPIC_STORE.equals(pkg)) return true; // The store also installs itself.
        for (String e : ENGINES) if (activity.startsWith(e)) return true;
        return false;
    }

    /** Launchable apps not recognised as games that the user has not decided on. */
    static List<App> undecided(Input in) {
        List<App> out = new ArrayList<>();
        for (App a : in.apps)
            if (!a.game && !in.entries.containsValue(a.pkg) && !in.include.contains(a.pkg)
                    && !in.exclude.contains(a.pkg) && !in.elsewhere.contains(a.pkg)) out.add(a);
        return out;
    }

    private static String freeName(App a, Set<String> used) {
        String base = a.label.replaceAll("[:|\"/\\\\?*<>\\p{Cntrl}]", "").replaceAll("\\s+", " ").trim();
        base = base.replaceAll("^\\.+", "").replaceAll("[. ]+$", "");
        if (base.length() > 80) base = base.substring(0, 80).trim();
        if (base.isEmpty()) base = a.pkg;
        String name = base + ".app";
        for (int i = 1; used.contains(name.toLowerCase(Locale.ROOT)); i++) name = base + " (" + i + ").app";
        return name;
    }
}
