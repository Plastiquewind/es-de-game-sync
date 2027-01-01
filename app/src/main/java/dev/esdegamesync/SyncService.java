package dev.esdegamesync;

import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.File;
import java.util.*;

/** Stays running to hear about installs and uninstalls, syncs the files, then reloads ES-DE. */
public class SyncService extends Service {
    static final String TAG = "EsdeGameSync";
    private static final String ADD = "dev.esdegamesync.ADD";
    private static final int ASK_ID = 2; // The notification's tag is the package.
    private HandlerThread thread;
    private Handler h;
    private Library lib;
    private int onScreen;
    private int attempts;
    private Set<String> playable = new HashSet<>(); // Empty until the first sync.
    /** Wall clock times for the restart in the background: asked, done, and the change it did not work for. */
    private long askedAt, closedAt, failedFor;
    /** Installed since the last successful sync. */
    private final Set<String> justInstalled = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Runnable syncTask = this::sync, reloadTask = this::reload;

    static void start(Context c) {
        if (!new Store(c).enabled()) return;
        try { c.startForegroundService(new Intent(c, SyncService.class)); }
        catch (RuntimeException e) { Log.w(TAG, "Service start refused", e); }
    }

    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            Log.i(TAG, "Event " + a + " " + i.getDataString());
            if (Intent.ACTION_SCREEN_ON.equals(a)) { if (lib.store.changedAt() != 0) scheduleReload(500); return; }
            if (Intent.ACTION_PACKAGE_REMOVED.equals(a) && i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return;
            if (Intent.ACTION_PACKAGE_ADDED.equals(a) && !i.getBooleanExtra(Intent.EXTRA_REPLACING, false) && i.getData() != null)
                justInstalled.add(i.getData().getSchemeSpecificPart());
            // Short wait: groups bursts, yet finishes before the user is back in ES-DE.
            scheduleSync(Intent.ACTION_MEDIA_MOUNTED.equals(a) ? 4000 : 1200);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        lib = new Library(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("sync", "Background sync", NotificationManager.IMPORTANCE_MIN));
        nm.createNotificationChannel(new NotificationChannel("ask", "New apps that may be games", NotificationManager.IMPORTANCE_DEFAULT));
        startForeground(1, new Notification.Builder(this, "sync").setSmallIcon(R.drawable.ic_sync)
                .setContentTitle("Watching for installed and removed games")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
        thread = new HandlerThread("sync"); thread.start();
        h = new Handler(thread.getLooper());
        h.post(Esde.RELOAD::delete); // Left behind if we were stopped while waiting for ES-DE to close.
        IntentFilter pk = new IntentFilter();
        pk.addAction(Intent.ACTION_PACKAGE_ADDED); pk.addAction(Intent.ACTION_PACKAGE_REMOVED); pk.addDataScheme("package");
        registerReceiver(events, pk);
        IntentFilter media = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED); media.addDataScheme("file");
        registerReceiver(events, media);
        registerReceiver(events, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (!lib.store.enabled()) { stopSelf(); return START_NOT_STICKY; }
        if (i != null && ADD.equals(i.getAction()) && i.getData() != null) {
            String pkg = i.getData().getSchemeSpecificPart();
            getSystemService(NotificationManager.class).cancel(pkg, ASK_ID);
            h.post(() -> { synchronized (Library.LOCK) { lib.store.choose(pkg, true); } });
        }
        scheduleSync(300);
        return START_STICKY;
    }
    @Override public void onDestroy() {
        unregisterReceiver(events);
        h.removeCallbacksAndMessages(null);
        h.post(() -> { if (askedAt != 0) Esde.RELOAD.delete(); }); // Nobody would open ES-DE again.
        thread.quitSafely();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent i) { return null; }

    private void scheduleSync(long ms) { h.removeCallbacks(syncTask); h.postDelayed(syncTask, ms); }
    private void scheduleReload(long ms) { h.removeCallbacks(reloadTask); h.postDelayed(reloadTask, ms); }

    private void sync() {
        Store store = lib.store;
        if (!store.enabled()) return;
        try {
            synchronized (Library.LOCK) {
                File root = lib.root();
                if (root == null) { store.setResult("ROMs folder not available", false); Log.i(TAG, "No ROMs folder"); return; }
                Library.State s = lib.read(root);
                if (!s.plan.delete.isEmpty()) { SystemClock.sleep(1500); s = lib.read(root); } // Confirm before deleting.
                boolean changed = lib.apply(s);
                playable = s.playable;
                Esde.installScript(this);
                Map<String, String> entries = new TreeMap<>(s.in.entries);
                entries.keySet().removeAll(s.plan.delete);
                entries.putAll(s.plan.add);
                try { changed |= Artwork.saveMissing(this, entries) > 0; }
                catch (Exception e) { Log.w(TAG, "Icons not saved", e); } // Entries matter more than pictures.
                Log.i(TAG, "Synced, added " + s.plan.add + ", removed " + s.plan.delete);
                store.setResult(null, !s.plan.isEmpty());
                if (changed) { store.setChangedAt(System.currentTimeMillis()); attempts = 0; }
                try { askAboutNewApps(s.in); }
                catch (RuntimeException e) { Log.w(TAG, "Cannot ask about new apps", e); }
            }
        } catch (Exception e) {
            Log.e(TAG, "Sync failed", e);
            store.setResult("Sync failed: " + e.getMessage(), false);
        }
        if (store.changedAt() != 0) scheduleReload(300);
    }

    /** Offers to add new apps that are not recognised as games, and withdraws offers that no longer apply. */
    private void askAboutNewApps(Planner.Input in) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        Map<String, Planner.App> undecided = new HashMap<>();
        for (Planner.App a : Planner.undecided(in)) undecided.put(a.pkg, a);
        for (android.service.notification.StatusBarNotification n : nm.getActiveNotifications())
            if (n.getId() == ASK_ID && !undecided.containsKey(n.getTag())) nm.cancel(n.getTag(), ASK_ID);
        for (String pkg : new ArrayList<>(justInstalled)) {
            // Not in the list yet if it was installed while we were reading; its own sync follows.
            if (!in.installed.contains(pkg)) continue;
            justInstalled.remove(pkg);
            Planner.App a = undecided.get(pkg);
            if (a == null) continue;
            Log.i(TAG, "Not recognised as a game, asking about " + pkg);
            PendingIntent add = PendingIntent.getForegroundService(this, 0,
                    new Intent(ADD, android.net.Uri.fromParts("package", pkg, null), this, SyncService.class), PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = new Notification.Builder(this, "ask").setSmallIcon(R.drawable.ic_sync)
                    .setContentTitle("Add " + a.label + " to ES-DE?")
                    .setContentText("It was not recognised as a game, so it was not added automatically.")
                    .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                    .setAutoCancel(true)
                    .addAction(new Notification.Action.Builder(null, "Add", add).build());
            try { b.setLargeIcon(Artwork.icon(this, pkg)); } catch (Exception ignored) { } // Fine without.
            nm.notify(pkg, ASK_ID, b.build());
        }
    }

    /**
     * Gets ES-DE to load the new list. While the user is in Game Sync, ES-DE is closed out of sight and starts anew
     * when they return. Otherwise it is restarted once it has been on screen for a few seconds. Never behind a game.
     */
    private void reload() {
        long changedAt = lib.store.changedAt();
        if (changedAt == 0) return;
        if (Esde.STARTED.lastModified() > changedAt) { // It has loaded the new list, whoever restarted it.
            Log.i(TAG, "ES-DE has restarted with the new list");
            lib.store.setChangedAt(0);
            attempts = 0; onScreen = 0; askedAt = 0; closedAt = 0;
            return;
        }
        if (!Esde.hasUsageAccess(this) || !Esde.canOpen(this) || !Esde.scriptsEnabled()) return;
        if (!getSystemService(PowerManager.class).isInteractive()) { onScreen = 0; return; } // Continues on screen-on.
        String front = Esde.foreground(this);
        if (askedAt != 0) { waitUntilClosed(changedAt, front); return; }
        boolean closed = closedAt > Esde.STARTED.lastModified();
        if (!closed && failedFor != changedAt && Esde.gameSyncInFront() && !Esde.isVisible() && !gameMayRun()) {
            onScreen = 0;
            if (System.currentTimeMillis() - changedAt >= 1000) { // The user may be switching several games.
                try {
                    Esde.RELOAD.createNewFile();
                    askedAt = System.currentTimeMillis();
                    Log.i(TAG, "Closing ES-DE in the background");
                } catch (java.io.IOException e) { Log.w(TAG, "Cannot ask ES-DE to close", e); failedFor = changedAt; }
            }
            scheduleReload(250);
            return;
        }
        // After it was closed it loads the new list by itself; give it time to run the script.
        boolean starting = closed && System.currentTimeMillis() - Esde.shownAt() < 30_000;
        onScreen = front.equals(Library.ESDE) && !starting ? onScreen + 1 : 0;
        if (onScreen >= 3) {
            onScreen = 0;
            if (++attempts > 2) { Log.w(TAG, "Giving up until the next change or ES-DE start"); attempts = 0; lib.store.setChangedAt(0); return; }
            Log.i(TAG, "Restarting ES-DE");
            startActivity(new Intent(this, RestartActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            scheduleReload(8000);
            return;
        }
        scheduleReload(onScreen > 0 ? 700 : 2500);
    }

    /** Whether a game may be running. Also true before the first sync, when we cannot tell. */
    private boolean gameMayRun() { return playable.isEmpty() || Esde.openedSinceEsde(playable); }

    private void waitUntilClosed(long changedAt, String front) {
        long now = System.currentTimeMillis();
        boolean stillHidden = !Esde.isVisible() && !gameMayRun(); // If not, withdraw the request.
        if (stillHidden && Esde.RELOAD.exists() && now - askedAt < 4000) { scheduleReload(250); return; }
        if (Esde.RELOAD.delete()) {
            Log.w(TAG, stillHidden ? "ES-DE did not close in the background" : "No longer closing ES-DE, it or a game was opened");
            failedFor = changedAt; // It will be restarted once it is on screen.
        } else {
            Log.i(TAG, "ES-DE closed in the background");
            closedAt = now;
            // If the user went back to ES-DE just then, it closed in front of them, and what was behind it may show.
            // Never cover a game or another app that they opened since.
            boolean nothingElse = front.equals(Library.ESDE) || front.equals(getPackageName()) || front.equals(Esde.home(this));
            if (Esde.shownAt() >= askedAt && nothingElse && !gameMayRun()) Esde.open(this);
        }
        askedAt = 0;
        scheduleReload(500);
    }
}
