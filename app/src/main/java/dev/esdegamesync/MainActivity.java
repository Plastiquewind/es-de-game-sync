package dev.esdegamesync;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.text.format.DateUtils;
import android.util.LruCache;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** The app's three screens: games, settings and setup. */
public class MainActivity extends Activity {
    private enum Screen { GAMES, SETTINGS, SETUP }

    /** Everything the screens show, read in the background. */
    private static final class Data { File root; Library.State state; String error; }

    private final ExecutorService io = Executors.newSingleThreadExecutor(), icons = Executors.newFixedThreadPool(2);
    private final LruCache<String, Bitmap> cache = new LruCache<>(200);
    private final Map<String, Boolean> sections = new HashMap<>(); // Tiles stay put while the user switches them.
    private Ui ui;
    private Library lib;
    private Updater updater;
    private View versionRow; // Only while the settings are shown.
    private boolean installWanted; // Pressed Update; continue to Android's installer when possible.
    private boolean resumed;
    private Data data;
    private Screen screen;
    private LinearLayout page;
    private ScrollView scroll;
    private TextView status, count;
    private ViewTreeObserver.OnPreDrawListener restore; // Waiting to put back the two below after a redraw.
    private Object restoreTag;
    private int restoreY;
    private final Map<String, Ui.Tile> tiles = new HashMap<>();
    private String layout = ""; // What the games screen is made of, apart from each tile's state.
    private int edits; // Counts show/hide presses, to ignore a read that began before one.
    private final SharedPreferences.OnSharedPreferenceChangeListener onChange = (p, k) -> { if ("checkedAt".equals(k)) load(); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Ui(this); lib = new Library(this); updater = Updater.get(this);
        page = ui.box(LinearLayout.VERTICAL);
        page.setClipChildren(true); // Scrolled tiles must not show through the header.
        setContentView(page);
        getWindow().setDecorFitsSystemWindows(false);
        page.setOnApplyWindowInsetsListener((v, i) -> {
            android.graphics.Insets s = i.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(s.left, s.top, s.right, s.bottom);
            return i;
        });
    }
    @Override public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        WindowInsetsController c = getWindow().getInsetsController();
        if (on && c != null) {
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        }
    }
    @Override protected void onResume() {
        super.onResume();
        sections.clear();
        layout = ""; // Switched tiles move to their section now.
        SyncService.start(this); // Does nothing while sync is off. Android may have stopped it.
        lib.store.p.registerOnSharedPreferenceChangeListener(onChange);
        load();
        resumed = true;
        updater.listener = this::updaterChanged;
        updater.returned();
        updater.checkIfDue();
        updaterChanged(); // It may have moved on while we were away.
    }
    @Override protected void onPause() { resumed = false; updater.listener = null; lib.store.p.unregisterOnSharedPreferenceChangeListener(onChange); super.onPause(); }
    @Override protected void onDestroy() { io.shutdown(); icons.shutdownNow(); super.onDestroy(); }

    private void load() {
        int before = edits;
        io.execute(() -> {
            Data d = new Data();
            try {
                synchronized (Library.LOCK) {
                    d.root = lib.root();
                    if (d.root != null) d.state = lib.read(d.root);
                }
            } catch (Exception e) { d.error = e.getMessage(); }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (before != edits) { load(); return; }
                data = d;
                if (screen == null) screen = lib.store.setUp() && allAllowed() ? Screen.GAMES : Screen.SETUP;
                if (!updateGames()) draw();
            });
        });
    }

    // Screens

    private void go(Screen s) { screen = s; scroll = null; page.removeAllViews(); draw(); }

    /** Refreshes the games screen in place. False if it has to be drawn anew. */
    private boolean updateGames() {
        if (screen != Screen.GAMES || tiles.isEmpty() || data.state == null || !layout.equals(layoutOf(sorted()))) return false;
        Set<String> on = shown();
        for (Map.Entry<String, Ui.Tile> t : tiles.entrySet()) t.getValue().setShown(on.contains(t.getKey()));
        status.setText(statusText());
        updateCount(on);
        return true;
    }

    /** Apps with the names used in ES-DE, in display order. */
    private List<Planner.App> sorted() {
        Map<String, String> names = new HashMap<>();
        for (Map.Entry<String, String> e : data.state.in.entries.entrySet()) names.put(e.getValue(), Artwork.baseName(e.getKey()));
        List<Planner.App> all = new ArrayList<>();
        for (Planner.App a : data.state.in.apps) {
            // Hiding a game deletes its entry; keep calling it what the tile already says.
            String name = names.containsKey(a.pkg) ? names.get(a.pkg) : Artwork.baseName(data.state.in.names.getOrDefault(a.pkg, a.label + ".app"));
            all.add(new Planner.App(a.pkg, name, a.game));
        }
        all.sort(Comparator.comparing((Planner.App a) -> a.label.toLowerCase(Locale.ROOT)).thenComparing(a -> a.pkg));
        return all;
    }
    private String layoutOf(List<Planner.App> all) {
        StringBuilder b = new StringBuilder().append(lib.store.enabled()).append(updater.release != null ? updater.release.version : "");
        for (Planner.App a : all) b.append('\n').append(a.pkg).append(' ').append(a.label);
        return b.toString();
    }

    private void draw() {
        if (data == null) return;
        tiles.clear();
        versionRow = null;
        View f = getCurrentFocus();
        boolean waiting = restore != null && scroll != null; // Redrawn before the last one was shown.
        Object tag = waiting ? restoreTag : f != null ? f.getTag() : null;
        int y = waiting ? restoreY : scroll != null ? scroll.getScrollY() : 0;
        page.removeAllViews();
        LinearLayout header = ui.box(LinearLayout.HORIZONTAL), body = ui.box(LinearLayout.VERTICAL);
        header.setGravity(Gravity.CENTER_VERTICAL); header.setPadding(ui.dp(28), ui.dp(12), ui.dp(28), ui.dp(8)); header.setMinimumHeight(ui.dp(60));
        body.setPadding(ui.dp(28), ui.dp(4), ui.dp(28), ui.dp(16));
        page.addView(header);
        scroll = new ScrollView(this); scroll.setFocusable(false); scroll.setVerticalScrollBarEnabled(false); scroll.addView(body);
        scroll.setVerticalFadingEdgeEnabled(true); scroll.setFadingEdgeLength(ui.dp(28)); // Also keeps a margin around the selected tile.
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        View first = screen == Screen.GAMES ? games(header, body) : screen == Screen.SETTINGS ? settings(header, body) : setup(header, body);
        ScrollView sv = scroll;
        // Restore position and selection once laid out but before the first frame, so nothing jumps.
        // Registered through the page, which stays attached: a replaced scroll view could not remove its listener.
        if (restore != null) page.getViewTreeObserver().removeOnPreDrawListener(restore);
        restoreTag = tag; restoreY = y;
        restore = new ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                page.getViewTreeObserver().removeOnPreDrawListener(this);
                restore = null;
                sv.scrollTo(0, y); // Before focusing, which scrolls on if the selected tile has moved.
                View again = tag != null ? page.findViewWithTag(tag) : null;
                if (again != null) again.requestFocus(); else if (first != null) first.requestFocus();
                return false;
            }
        };
        page.getViewTreeObserver().addOnPreDrawListener(restore);
    }

    private void title(LinearLayout header, String s, CharSequence detail) {
        header.addView(ui.bold(ui.text(s, 20, R.color.text)));
        status = ui.text(detail, 13, R.color.muted); status.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        header.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
    }
    private void headerButton(LinearLayout header, String s, Runnable r) {
        TextView b = ui.button(s, r); b.setTag("header:" + s);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2); p.leftMargin = ui.dp(12);
        header.addView(b, p);
    }

    private CharSequence statusText() {
        Store st = lib.store;
        String problem = data.error != null ? data.error : data.root == null ? "ROMs folder not available" : st.enabled() ? st.problem() : null;
        long t = st.lastChange();
        String s = problem != null ? problem : !st.enabled() ? "Sync off" : t == 0 ? "Sync on"
                : "Sync on, last change " + (DateUtils.isToday(t) ? DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_TIME)
                : DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH));
        android.text.SpannableString dot = new android.text.SpannableString("●  " + s);
        dot.setSpan(new android.text.style.ForegroundColorSpan(ui.color(problem != null ? R.color.accent : st.enabled() ? R.color.ok : R.color.muted)), 0, 1, 0);
        return dot;
    }

    private View games(LinearLayout header, LinearLayout body) {
        Store st = lib.store;
        title(header, "ES-DE Game Sync", statusText());
        if (st.enabled()) headerButton(header, "Sync now", this::syncNow); else headerButton(header, "Turn on sync", this::startSync);
        headerButton(header, "Settings", () -> go(Screen.SETTINGS));
        page.addView(ui.hints("A", updater.release != null ? "Select" : "Show or hide", null, "Y", st.enabled() ? "Sync now" : "Turn on sync", (Runnable) this::syncNow,
                "X", "Settings", (Runnable) () -> go(Screen.SETTINGS), "B", "Exit", (Runnable) this::finish));
        View update = updater.release == null ? null : add(body, "update", ui.row("Version " + updater.release.version + " is available",
                "You have " + updater.installed, "Update", false, this::pressedUpdate));
        if (data.state == null) return update;

        Set<String> on = shown();
        List<Planner.App> in = new ArrayList<>(), out = new ArrayList<>();
        List<Planner.App> all = sorted();
        layout = layoutOf(all);
        for (Planner.App a : all) {
            sections.putIfAbsent(a.pkg, on.contains(a.pkg));
            (sections.get(a.pkg) ? in : out).add(a);
        }
        count = heading(body, "In Android Games", "", update != null ? 8 : 0);
        View first = grid(body, in, on);
        heading(body, "Other apps", "not shown in ES-DE", 16);
        View other = grid(body, out, on);
        updateCount(on);
        return update != null ? update : first != null ? first : other;
    }

    /** Packages that have an entry, or will after the next sync. */
    private Set<String> shown() {
        Set<String> on = new HashSet<>();
        for (Map.Entry<String, String> e : data.state.in.entries.entrySet())
            if (!data.state.plan.delete.contains(e.getKey())) on.add(e.getValue());
        on.addAll(data.state.plan.add.values());
        return on;
    }
    private void updateCount(Set<String> on) {
        int n = 0;
        for (Planner.App a : data.state.in.apps) if (on.contains(a.pkg)) n++;
        count.setText(String.valueOf(n));
    }
    private TextView heading(LinearLayout body, String s, String detail, int top) {
        LinearLayout l = ui.box(LinearLayout.HORIZONTAL); l.setPadding(0, ui.dp(top), 0, ui.dp(8));
        l.addView(ui.bold(ui.text(s, 14, R.color.text)));
        TextView d = ui.text(detail, 14, R.color.muted); d.setPadding(ui.dp(6), 0, 0, 0); l.addView(d);
        body.addView(l);
        return d;
    }

    private View grid(LinearLayout body, List<Planner.App> apps, Set<String> on) {
        int gap = ui.dp(10), width = getResources().getDisplayMetrics().widthPixels - ui.dp(56);
        int columns = Math.max(3, (width + gap) / (ui.dp(104) + gap));
        View first = null;
        LinearLayout row = null;
        for (int i = 0; i < apps.size(); i++) {
            Planner.App a = apps.get(i);
            if (i % columns == 0) {
                row = ui.box(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, ui.dp(112)); p.bottomMargin = gap;
                body.addView(row, p);
            }
            Ui.Tile[] t = new Ui.Tile[1];
            t[0] = ui.new Tile(a.label, sections.get(a.pkg), () -> toggle(a, t[0]));
            t[0].setShown(on.contains(a.pkg));
            t[0].view.setTag(a.pkg);
            tiles.put(a.pkg, t[0]);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1); if (i % columns > 0) p.leftMargin = gap;
            row.addView(t[0].view, p);
            if (first == null) first = t[0].view;
            loadIcon(a.pkg, t[0]);
        }
        for (int i = apps.size() % columns; row != null && i > 0 && i < columns; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1); p.leftMargin = gap;
            row.addView(new Space(this), p);
        }
        return first;
    }
    private void loadIcon(String pkg, Ui.Tile t) {
        Bitmap b = cache.get(pkg);
        if (b != null) { t.setIcon(b); return; }
        icons.execute(() -> {
            try {
                Bitmap i = Artwork.icon(this, pkg);
                cache.put(pkg, i);
                runOnUiThread(() -> t.setIcon(i));
            } catch (Exception ignored) { } // Uninstalled meanwhile.
        });
    }

    private void toggle(Planner.App a, Ui.Tile t) {
        edits++;
        Set<String> on = shown();
        boolean show = !on.contains(a.pkg);
        t.setShown(show);
        // Update what we hold, so quick repeated presses behave until the next read.
        if (show) { data.state.plan.add.put("pending:" + a.pkg, a.pkg); on.add(a.pkg); }
        else {
            data.state.plan.add.values().removeIf(a.pkg::equals); on.remove(a.pkg);
            for (Map.Entry<String, String> e : data.state.in.entries.entrySet()) if (e.getValue().equals(a.pkg)) data.state.plan.delete.add(e.getKey());
        }
        updateCount(on);
        io.execute(() -> {
            try {
                synchronized (Library.LOCK) {
                    lib.store.choose(a.pkg, show);
                    if (!show && lib.store.enabled() && lib.removeEntry(a.pkg)) {
                        lib.store.setChangedAt(System.currentTimeMillis());
                        lib.store.setResult(null, true);
                    }
                }
                SyncService.start(this);
            } catch (Exception e) { runOnUiThread(() -> { toast(e.getMessage()); load(); }); }
        });
    }

    private View settings(LinearLayout header, LinearLayout body) {
        Store st = lib.store;
        title(header, "Settings", "");
        View first = add(body, "sync", ui.row("Automatic sync", "Updates the list when you install or uninstall a game", st.enabled() ? "On" : "Off", st.enabled(), () -> {
            if (!st.enabled()) { startSync(); return; }
            st.setEnabled(false); stopService(new Intent(this, SyncService.class)); draw();
        }));
        add(body, "root", ui.row("ROMs folder", rootText(), "Change", false, this::chooseRoot));
        add(body, "perm", ui.row("Permissions", "Everything Game Sync needs", allAllowed() ? "All allowed" : "Needs attention", allAllowed(), () -> go(Screen.SETUP)));
        versionRow = add(body, "version", ui.row("Version", "", "", false, this::pressedUpdate));
        showVersion();
        page.addView(ui.hints("A", "Select", null, "B", "Back", (Runnable) this::onBackPressed));
        return first;
    }

    private View setup(LinearLayout header, LinearLayout body) {
        List<Step> steps = steps();
        int done = 0;
        for (Step s : steps) if (s.done) done++;
        title(header, lib.store.setUp() ? "Permissions" : "Set up Game Sync", done + " of " + steps.size() + " done");
        if (!lib.store.enabled() && data.state != null) headerButton(header, "Start sync", this::startSync);
        View first = null;
        for (Step s : steps) {
            View v = add(body, "step:" + s.name, ui.row(s.name, s.why, s.done ? s.doneText : s.todo, s.done, s.action));
            if (first == null && !s.done) first = v;
        }
        if (first == null) first = page.findViewWithTag("header:Start sync");
        if (first == null) first = body.getChildAt(0);
        page.addView(ui.hints("A", "Select", null, "B", lib.store.setUp() ? "Back" : "Exit", (Runnable) this::onBackPressed));
        return first;
    }
    private View add(LinearLayout body, String tag, View v) { v.setTag(tag); body.addView(v); return v; }

    // Setup steps

    private static final class Step {
        final String name, why, todo, doneText; final boolean done; final Runnable action;
        Step(String name, String why, boolean done, String todo, String doneText, Runnable action) {
            this.name = name; this.why = why; this.done = done; this.todo = todo; this.doneText = doneText; this.action = action;
        }
    }
    private List<Step> steps() {
        List<Step> l = new ArrayList<>();
        l.add(new Step("File access", "Writes game entries to your ROMs folder", Environment.isExternalStorageManager(), "Allow", "✓ Done",
                () -> open(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true)));
        l.add(new Step("ROMs folder", rootText(), data.root != null, "Choose", "✓ Found", this::chooseRoot));
        l.add(new Step("Notification", "Shows that sync is running",
                Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, "Allow", "✓ Done", this::askNotification));
        l.add(new Step("Run in background", "Stops Android from closing sync",
                getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()), "Allow", "✓ Done",
                () -> open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)));
        l.add(new Step("Usage access", "Never restarts ES-DE behind a game", Esde.hasUsageAccess(this), "Allow", "✓ Done",
                () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, true)));
        l.add(new Step("Display over other apps", "Reopens ES-DE after a change", Esde.canOpen(this), "Allow", "✓ Done",
                () -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)));
        l.add(new Step("ES-DE event scripts", "In ES-DE: Main menu > Other settings > Enable custom event scripts. Restart ES-DE once after sync has started",
                Esde.scriptsEnabled(), "Check again", "✓ On", this::load));
        return l;
    }
    private boolean allAllowed() {
        // A missing ROMs folder is not a permission: the SD card may just be out.
        for (Step s : steps()) if (!s.done && !s.name.equals("ROMs folder")) return false;
        return true;
    }
    private void askNotification() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) || !lib.store.p.getBoolean("askedNotification", false)) {
            lib.store.p.edit().putBoolean("askedNotification", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }
    private void open(String action, boolean withPackage) {
        Intent i = new Intent(action);
        if (withPackage) i.setData(Uri.parse("package:" + getPackageName()));
        try { startActivity(i); } catch (ActivityNotFoundException e) {
            if (withPackage) open(action, false); else toast("Not available on this device");
        }
    }

    // Actions

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void syncNow() {
        if (!lib.store.enabled()) { startSync(); return; }
        toast("Checking for changes");
        SyncService.start(this);
    }

    /** Turns sync on, after showing what the first sync will change. */
    private void startSync() {
        if (data.state == null) { toast("Choose your ROMs folder first"); return; }
        Planner.Plan p = data.state.plan;
        Runnable start = () -> { lib.store.setEnabled(true); SyncService.start(this); go(Screen.GAMES); };
        if (p.isEmpty()) { start.run(); return; }
        List<String> add = new ArrayList<>(), remove = new ArrayList<>();
        Map<String, String> labels = new HashMap<>();
        for (Planner.App a : data.state.in.apps) labels.put(a.pkg, a.label);
        for (Map.Entry<String, String> e : p.add.entrySet()) add.add(labels.getOrDefault(e.getValue(), e.getValue()));
        for (String f : p.delete) if (!labels.containsKey(data.state.in.entries.get(f))) remove.add(Artwork.baseName(f));
        StringBuilder m = new StringBuilder();
        if (!add.isEmpty()) m.append("Will add: ").append(String.join(", ", add));
        if (!remove.isEmpty()) m.append(m.length() > 0 ? "\n\n" : "").append("Will remove, no longer installed: ").append(String.join(", ", remove));
        if (m.length() == 0) { start.run(); return; }
        new AlertDialog.Builder(this).setTitle("Start sync").setMessage(m).setPositiveButton("Start", (d, i) -> start.run()).setNegativeButton("Cancel", null).show();
    }

    // Updates of this app

    private void updaterChanged() {
        if (installWanted && resumed && updater.state == Updater.State.READY && updater.error == null
                && getPackageManager().canRequestPackageInstalls()) {
            installWanted = false;
            updater.install(); // Reports back here.
            return;
        }
        if (versionRow != null) showVersion();
        else if (screen == Screen.GAMES && data != null && !updater.busy() && !updateGames()) draw();
    }
    private void showVersion() {
        boolean failed = updater.error != null;
        String detail = updater.installed + (failed ? ". " + updater.error
                : updater.release != null ? ". Version " + updater.release.version + " is available" : "");
        String value;
        switch (updater.state) {
            case CHECKING: value = "Checking…"; break;
            case CURRENT: value = failed ? "Try again" : "Up to date"; break;
            case AVAILABLE: value = failed ? "Try again" : "Update"; break;
            case DOWNLOADING: value = "Downloading " + updater.percent + "%"; break;
            case READY: value = "Install"; break;
            case INSTALLING: value = "Installing…"; break;
            default: value = failed ? "Try again" : "Check for update";
        }
        ui.setRow(versionRow, detail, value, updater.state == Updater.State.CURRENT && !failed);
    }

    /** Checks for a new version, or offers the one that was found. */
    private void pressedUpdate() {
        if (updater.busy()) { if (screen != Screen.SETTINGS) go(Screen.SETTINGS); return; }
        Release r = updater.release;
        if (r == null) { updater.check(true); return; }
        new AlertDialog.Builder(this).setTitle("Update to " + r.version).setMessage(r.notes.isEmpty() ? "Installed now: " + updater.installed : r.notes)
                .setPositiveButton("Update", (d, i) -> startUpdate()).setNegativeButton("Cancel", null).show();
    }
    private void startUpdate() {
        if (screen != Screen.SETTINGS) go(Screen.SETTINGS); // Shows the progress.
        installWanted = true;
        if (!getPackageManager().canRequestPackageInstalls()) {
            toast("Allow Game Sync to install its update");
            open(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true);
        }
        if (updater.state != Updater.State.READY) updater.download();
        else { updater.error = null; updaterChanged(); }
    }

    private String rootText() {
        String r = data.root != null ? data.root.getPath() : lib.store.root();
        return r == null ? "Where your ES-DE games are" : data.root == null ? r + " is not available now" : r;
    }
    private void chooseRoot() {
        List<String> items = new ArrayList<>(lib.detectRoots());
        items.add("Other folder…");
        new AlertDialog.Builder(this).setTitle("ROMs folder").setItems(items.toArray(new String[0]), (d, i) -> {
            if (i == items.size() - 1) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 2); else setRoot(items.get(i));
        }).show();
    }
    private void setRoot(String path) { sections.clear(); lib.store.setRoot(path); SyncService.start(this); load(); }

    @Override protected void onActivityResult(int req, int res, Intent result) {
        if (req != 2 || res != RESULT_OK || result == null) return;
        String[] id = DocumentsContract.getTreeDocumentId(result.getData()).split(":", 2);
        String base = id[0].equals("primary") ? Environment.getExternalStorageDirectory().getPath() : "/storage/" + id[0];
        String path = id.length > 1 && !id[1].isEmpty() ? base + "/" + id[1] : base;
        if (new File(path).isDirectory()) setRoot(path); else toast("That folder cannot be used");
    }

    // Gamepad

    @Override public boolean onKeyDown(int key, KeyEvent e) {
        if (key == KeyEvent.KEYCODE_BUTTON_X || key == KeyEvent.KEYCODE_BUTTON_Y) {
            if (screen == Screen.GAMES && e.getRepeatCount() == 0) {
                if (key == KeyEvent.KEYCODE_BUTTON_Y) syncNow(); else go(Screen.SETTINGS);
            }
            return true; // Otherwise Android may turn it into a key that presses the selected item.
        }
        return super.onKeyDown(key, e);
    }
    @Override public void onBackPressed() {
        if (screen == Screen.SETTINGS) go(Screen.GAMES);
        else if (screen == Screen.SETUP && lib.store.setUp()) go(Screen.SETTINGS);
        else super.onBackPressed();
    }
}
