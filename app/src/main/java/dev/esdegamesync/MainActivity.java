package dev.esdegamesync;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/** Setup, status, and a switch per app. */
public class MainActivity extends Activity {
    private LinearLayout page;
    private Library lib;
    private final SharedPreferences.OnSharedPreferenceChangeListener onChange =
            (p, k) -> { if ("status".equals(k)) runOnUiThread(this::draw); };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        lib = new Library(this);
        ScrollView sv = new ScrollView(this);
        page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24); page.setPadding(pad, pad, pad, pad);
        sv.setFitsSystemWindows(true); sv.addView(page); setContentView(sv);
    }
    @Override protected void onResume() { super.onResume(); lib.store.p.registerOnSharedPreferenceChangeListener(onChange); draw(); }
    @Override protected void onPause() { lib.store.p.unregisterOnSharedPreferenceChangeListener(onChange); super.onPause(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private void text(String s, int size) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setPadding(0, dp(6), 0, dp(6)); page.addView(t);
    }
    private void button(String s, Runnable r) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setOnClickListener(v -> r.run());
        page.addView(b, new LinearLayout.LayoutParams(-2, -2));
    }
    private void step(boolean done, String name, String why, Runnable r) {
        if (done) text("✓ " + name, 15); else { text(name + ": " + why, 15); button("Allow " + name.toLowerCase(Locale.ROOT), r); }
    }
    private void open(String action, boolean withPackage) {
        Intent i = new Intent(action);
        if (withPackage) i.setData(Uri.parse("package:" + getPackageName()));
        try { startActivity(i); } catch (ActivityNotFoundException e) {
            if (withPackage) open(action, false); else Toast.makeText(this, "Not available on this device", Toast.LENGTH_LONG).show();
        }
    }

    private void draw() {
        page.removeAllViews();
        Store st = lib.store;
        text("ES-DE Game Sync", 24);
        boolean files = Environment.isExternalStorageManager();
        step(files, "File access", "needed to write game entries to your ROMs folder",
                () -> open(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, true));
        step(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || Build.VERSION.SDK_INT < 33,
                "Notification", "shows that the sync is running", () -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1));
        step(getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()), "Background running",
                "stops Android from closing the sync", () -> open(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true));
        step(Esde.hasUsageAccess(this), "Usage access", "tells when ES-DE is on screen, so it is never restarted behind a game",
                () -> open(Settings.ACTION_USAGE_ACCESS_SETTINGS, true));
        step(Esde.canOpen(this), "Display over other apps", "reopens ES-DE after restarting it. Without it ES-DE is not restarted",
                () -> open(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true));
        if (files) text(Esde.scriptsEnabled() ? "✓ ES-DE custom event scripts"
                : "ES-DE custom event scripts: turn on Main menu > Other settings > Enable custom event scripts in ES-DE, then restart ES-DE once. Without it changes appear only after you restart ES-DE", 15);
        if (!files) return;

        File root = lib.root();
        text("ROMs folder: " + (root != null ? root : st.root() != null ? st.root() + " (not available now)" : "not chosen"), 15);
        button("Choose ROMs folder", this::chooseRoot);
        if (root == null) return;
        Library.State s;
        try { synchronized (Library.LOCK) { s = lib.read(root); } } catch (Exception e) { text("Cannot read: " + e.getMessage(), 15); return; }

        if (!st.enabled()) {
            text("First sync will add: " + (s.plan.add.isEmpty() ? "nothing" : String.join(", ", s.plan.add.keySet())), 15);
            text("First sync will remove: " + (s.plan.delete.isEmpty() ? "nothing" : String.join(", ", s.plan.delete)), 15);
            button("Start automatic sync", () -> { st.setEnabled(true); SyncService.start(this); draw(); });
        } else {
            text("Automatic sync is on. Last sync " + st.status(), 15);
            button("Sync now", () -> SyncService.start(this));
            button("Stop automatic sync", () -> { st.setEnabled(false); stopService(new Intent(this, SyncService.class)); draw(); });
        }

        text("Apps shown in Android Games", 20);
        Set<String> on = new HashSet<>(s.in.entries.values()); on.addAll(s.plan.add.values());
        List<Planner.App> apps = new ArrayList<>(s.in.apps);
        apps.sort(Comparator.comparing((Planner.App a) -> !on.contains(a.pkg)).thenComparing(a -> a.label.toLowerCase(Locale.ROOT)));
        for (Planner.App a : apps) {
            Switch w = new Switch(this);
            w.setText(a.label); w.setTextSize(16); w.setPadding(0, dp(10), 0, dp(10)); w.setChecked(on.contains(a.pkg));
            w.setOnCheckedChangeListener((v, checked) -> toggle(a.pkg, checked));
            page.addView(w);
        }
    }

    private void toggle(String pkg, boolean checked) {
        try {
            synchronized (Library.LOCK) {
                lib.store.choose(pkg, checked);
                if (!checked && lib.store.enabled() && lib.removeEntry(pkg)) lib.store.setChangedAt(System.currentTimeMillis());
            }
            SyncService.start(this);
        } catch (Exception e) { Toast.makeText(this, e.getMessage(), Toast.LENGTH_LONG).show(); }
    }

    private void chooseRoot() {
        List<String> items = new ArrayList<>(lib.detectRoots());
        items.add("Other folder…");
        new AlertDialog.Builder(this).setTitle("ROMs folder").setItems(items.toArray(new String[0]), (d, i) -> {
            if (i == items.size() - 1) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 2);
            else setRoot(items.get(i));
        }).show();
    }
    private void setRoot(String path) { lib.store.setRoot(path); SyncService.start(this); draw(); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req != 2 || res != RESULT_OK || data == null) return;
        String[] id = DocumentsContract.getTreeDocumentId(data.getData()).split(":", 2);
        String base = id[0].equals("primary") ? Environment.getExternalStorageDirectory().getPath() : "/storage/" + id[0];
        String path = id.length > 1 && !id[1].isEmpty() ? base + "/" + id[1] : base;
        if (new File(path).isDirectory()) setRoot(path); else Toast.makeText(this, "That folder cannot be used", Toast.LENGTH_LONG).show();
    }
}
