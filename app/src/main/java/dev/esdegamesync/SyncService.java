package dev.esdegamesync;

import android.app.*;
import android.content.*;
import android.os.*;
import android.util.Log;
import java.io.File;
import java.text.DateFormat;
import java.util.*;

/** Stays running to hear about installs and uninstalls, syncs the files, then reloads ES-DE. */
public class SyncService extends Service {
    static final String TAG = "EsdeGameSync";
    private HandlerThread thread;
    private Handler h;
    private Library lib;
    private int onScreen;
    private int attempts;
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
            // Short wait: groups bursts, yet finishes before the user is back in ES-DE.
            scheduleSync(Intent.ACTION_MEDIA_MOUNTED.equals(a) ? 4000 : 1200);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        lib = new Library(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("sync", "Background sync", NotificationManager.IMPORTANCE_MIN));
        startForeground(1, new Notification.Builder(this, "sync").setSmallIcon(R.drawable.ic_sync)
                .setContentTitle("Watching for installed and removed games")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
        thread = new HandlerThread("sync"); thread.start();
        h = new Handler(thread.getLooper());
        IntentFilter pk = new IntentFilter();
        pk.addAction(Intent.ACTION_PACKAGE_ADDED); pk.addAction(Intent.ACTION_PACKAGE_REMOVED); pk.addDataScheme("package");
        registerReceiver(events, pk);
        IntentFilter media = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED); media.addDataScheme("file");
        registerReceiver(events, media);
        registerReceiver(events, new IntentFilter(Intent.ACTION_SCREEN_ON));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (!lib.store.enabled()) { stopSelf(); return START_NOT_STICKY; }
        scheduleSync(300);
        return START_STICKY;
    }
    @Override public void onDestroy() { unregisterReceiver(events); thread.quitSafely(); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }

    private void scheduleSync(long ms) { h.removeCallbacks(syncTask); h.postDelayed(syncTask, ms); }
    private void scheduleReload(long ms) { h.removeCallbacks(reloadTask); h.postDelayed(reloadTask, ms); }

    private void sync() {
        Store store = lib.store;
        if (!store.enabled()) return;
        String now = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date());
        try {
            synchronized (Library.LOCK) {
                File root = lib.root();
                if (root == null) { store.setStatus(now + ": ROMs folder not available, nothing changed"); Log.i(TAG, "No ROMs folder"); return; }
                Library.State s = lib.read(root);
                if (!s.plan.delete.isEmpty()) { SystemClock.sleep(1500); s = lib.read(root); } // Confirm before deleting.
                boolean changed = lib.apply(s);
                Esde.installScript(this);
                Map<String, String> entries = new TreeMap<>(s.in.entries);
                entries.keySet().removeAll(s.plan.delete);
                entries.putAll(s.plan.add);
                try { changed |= Artwork.saveMissing(this, entries) > 0; }
                catch (Exception e) { Log.w(TAG, "Icons not saved", e); } // Entries matter more than pictures.
                Log.i(TAG, "Synced, added " + s.plan.add + ", removed " + s.plan.delete);
                store.setStatus(now + ": added " + s.plan.add.size() + ", removed " + s.plan.delete.size());
                if (changed) { store.setChangedAt(System.currentTimeMillis()); attempts = 0; }
            }
        } catch (Exception e) {
            Log.e(TAG, "Sync failed", e);
            store.setStatus(now + ": failed, " + e.getMessage());
        }
        if (store.changedAt() != 0) scheduleReload(300);
    }

    /** Restarts ES-DE once it has been on screen for a few seconds, so never behind a running game. */
    private void reload() {
        long changedAt = lib.store.changedAt();
        if (changedAt == 0) return;
        if (Esde.STARTED.lastModified() > changedAt) { // It has loaded the new list, whoever restarted it.
            Log.i(TAG, "ES-DE has restarted with the new list");
            lib.store.setChangedAt(0);
            attempts = 0; onScreen = 0;
            return;
        }
        if (!Esde.hasUsageAccess(this) || !Esde.canOpen(this) || !Esde.scriptsEnabled()) return;
        if (!getSystemService(PowerManager.class).isInteractive()) { onScreen = 0; return; } // Continues on screen-on.
        onScreen = Esde.foreground(this).equals(Library.ESDE) ? onScreen + 1 : 0;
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
}
