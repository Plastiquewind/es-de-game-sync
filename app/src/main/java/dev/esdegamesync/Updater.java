package dev.esdegamesync;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.*;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.concurrent.*;
import org.json.JSONException;

/**
 * Finds a newer version on GitHub, downloads it and hands it to Android's installer. Lives as long as the process, so
 * a download survives a redrawn screen. State changes on the main thread only.
 */
final class Updater {
    enum State { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING }

    private static final long CHECK_EVERY = 24 * 3600_000L;
    private static Updater instance;

    private final Context c;
    private final SharedPreferences p;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final File apk;
    final String installed;

    State state = State.IDLE;
    /** The newer version, or null if none is known. */
    Release release;
    /** Why the last thing the user asked for did not work, or null. */
    String error;
    int percent;
    /** Told about every change. */
    Runnable listener;

    static Updater get(Context c) {
        if (instance == null) instance = new Updater(c.getApplicationContext());
        return instance;
    }
    private Updater(Context c) {
        this.c = c;
        p = new Store(c).p;
        apk = new File(c.getCacheDir(), "update.apk");
        String v = "";
        try { v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException ignored) { }
        installed = v;
        try { // Found by an earlier check, not installed yet.
            String known = p.getString("release", null);
            if (known != null) found(Release.parse(known));
        } catch (JSONException e) { Log.w(SyncService.TAG, "Saved release not readable", e); }
        if (release == null) { state = State.IDLE; apk.delete(); } // Left behind by the update to this version.
    }

    private void found(Release r) {
        release = Release.newer(r.version, installed) ? r : null;
        state = release != null ? State.AVAILABLE : State.CURRENT;
    }
    private void set(State s, String problem) {
        state = s; error = problem;
        if (listener != null) listener.run();
    }
    private void post(State s, String problem) { main.post(() -> set(s, problem)); }

    /** Whether something is going on that a press must not interrupt. */
    boolean busy() { return state == State.CHECKING || state == State.DOWNLOADING || state == State.INSTALLING; }

    /** Checks once a day. Says nothing if that fails. */
    void checkIfDue() {
        long ago = System.currentTimeMillis() - p.getLong("updateCheckedAt", 0);
        if (!busy() && state != State.READY && (ago < 0 || ago > CHECK_EVERY)) check(false);
    }

    void check(boolean asked) {
        if (busy()) return;
        State before = state;
        set(State.CHECKING, null);
        io.execute(() -> {
            String problem;
            try {
                HttpURLConnection h = connect("https://api.github.com/repos/" + Release.REPO + "/releases/latest");
                try {
                    h.setRequestProperty("Accept", "application/vnd.github+json");
                    int code = h.getResponseCode();
                    p.edit().putLong("updateCheckedAt", System.currentTimeMillis()).apply();
                    if (code == 200) {
                        String json;
                        try (InputStream in = h.getInputStream()) { json = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
                        Release r = Release.parse(json);
                        p.edit().putString("release", json).apply();
                        main.post(() -> { found(r); set(state, null); });
                        return;
                    }
                    problem = code == 404 ? "No version has been published yet" : "GitHub answered with error " + code;
                } finally { h.disconnect(); }
            } catch (IOException e) {
                Log.w(SyncService.TAG, "Update check failed", e);
                problem = "Cannot reach GitHub";
            } catch (JSONException e) {
                Log.w(SyncService.TAG, "Release not usable", e);
                problem = "The latest release cannot be used";
            }
            post(before, asked ? problem : null);
        });
    }

    private static HttpURLConnection connect(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15_000); h.setReadTimeout(30_000);
        h.setRequestProperty("User-Agent", "es-de-game-sync");
        return h;
    }

    /** Ends in READY, or back in AVAILABLE with an error. */
    void download() {
        if (busy() || release == null) return;
        Release r = release;
        percent = 0;
        set(State.DOWNLOADING, null);
        io.execute(() -> {
            try {
                if (!complete(r)) fetch(r);
                PackageManager pm = c.getPackageManager();
                PackageInfo i = pm.getPackageArchiveInfo(apk.getPath(), 0);
                if (i == null || !c.getPackageName().equals(i.packageName)
                        || i.getLongVersionCode() <= pm.getPackageInfo(c.getPackageName(), 0).getLongVersionCode()) {
                    apk.delete();
                    Log.w(SyncService.TAG, "Release APK is not a newer Game Sync");
                    post(State.AVAILABLE, "The published file is not a newer version");
                } else post(State.READY, null);
            } catch (Exception e) {
                Log.w(SyncService.TAG, "Download failed", e);
                apk.delete();
                post(State.AVAILABLE, "Download failed");
            }
        });
    }

    private void fetch(Release r) throws Exception {
        HttpURLConnection h = connect(r.url);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                byte[] b = new byte[1 << 16];
                long done = 0;
                int shown = 0;
                for (int n; (n = in.read(b)) > 0; ) {
                    out.write(b, 0, n);
                    done += n;
                    if (done > r.size) throw new IOException("Larger than announced");
                    int now = (int) (done * 100 / r.size);
                    if (now == shown) continue;
                    shown = now;
                    main.post(() -> { percent = now; if (listener != null) listener.run(); });
                }
            }
        } finally { h.disconnect(); }
        if (!complete(r)) throw new IOException("Not what was announced");
    }

    /** Whether the file on disk is this release. */
    private boolean complete(Release r) throws Exception {
        if (!apk.isFile() || apk.length() != r.size) return false;
        if (r.sha256 == null) return true; // Android still checks that it is signed with our key.
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(apk)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n);
        }
        StringBuilder s = new StringBuilder();
        for (byte x : d.digest()) s.append(String.format("%02x", x));
        return s.toString().equalsIgnoreCase(r.sha256);
    }

    /** Asks Android to install the download, which asks the user. Call only while our screen is in front. */
    void install() {
        if (state != State.READY) return;
        set(State.INSTALLING, null);
        io.execute(() -> {
            try {
                PackageInstaller pi = c.getPackageManager().getPackageInstaller();
                for (PackageInstaller.SessionInfo s : pi.getMySessions())
                    try { pi.abandonSession(s.getSessionId()); } catch (RuntimeException ignored) { } // Already ending.
                PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                sp.setAppPackageName(c.getPackageName()); sp.setSize(apk.length());
                int id = pi.createSession(sp);
                try (PackageInstaller.Session s = pi.openSession(id)) {
                    try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("app", 0, apk.length())) {
                        in.transferTo(out);
                        s.fsync(out);
                    }
                    int mutable = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0; // Android adds the outcome.
                    s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, UpdateReceiver.class),
                            PendingIntent.FLAG_UPDATE_CURRENT | mutable).getIntentSender());
                }
            } catch (Exception e) {
                Log.w(SyncService.TAG, "Install failed", e);
                post(State.READY, "Android could not start the installation");
            }
        });
    }

    /** The user is back without the app having been replaced. Android does not always report a dismissed question. */
    void returned() { if (state == State.INSTALLING) set(State.READY, null); }

    /** What Android said about the installation. After success this process is gone. */
    void installFailed(int status, String message) {
        Log.w(SyncService.TAG, "Not installed: " + status + " " + message);
        if (state != State.INSTALLING && state != State.READY) return; // Not from this run.
        set(State.READY, status == PackageInstaller.STATUS_FAILURE_ABORTED ? null
                : status == PackageInstaller.STATUS_FAILURE_STORAGE ? "Not enough storage"
                : status == PackageInstaller.STATUS_FAILURE_CONFLICT ? "Signed with another key. Uninstall Game Sync, then install the new version by hand"
                : "Android refused the installation");
    }
}
