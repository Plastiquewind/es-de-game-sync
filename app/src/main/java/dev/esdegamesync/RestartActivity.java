package dev.esdegamesync;

import android.app.Activity;
import android.graphics.Color;
import android.os.*;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;
import java.io.IOException;

/** Covers the screen while ES-DE restarts, so that no other app shows up in between. */
public class RestartActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private long started;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView t = new TextView(this);
        t.setText("Updating Android games…"); t.setTextSize(22); t.setGravity(Gravity.CENTER);
        t.setTextColor(Color.WHITE); t.setBackgroundColor(Color.BLACK);
        setContentView(t);
        started = SystemClock.elapsedRealtime();
        h.postDelayed(this::ask, 300);
    }

    private void ask() {
        try {
            Esde.RELOAD.createNewFile();
            h.postDelayed(this::waitForScript, 100);
        } catch (IOException e) {
            Log.w(SyncService.TAG, "Cannot ask ES-DE to restart", e);
            reopen();
        }
    }

    private void waitForScript() {
        if (!Esde.RELOAD.exists()) { h.postDelayed(this::reopen, 300); return; }
        if (SystemClock.elapsedRealtime() - started > 4000) {
            Log.w(SyncService.TAG, "ES-DE did not run the restart script");
            Esde.RELOAD.delete();
            reopen();
        } else h.postDelayed(this::waitForScript, 100);
    }

    private void reopen() { Esde.open(this); h.postDelayed(this::finishAndRemoveTask, 1000); }
    @Override public void onBackPressed() { }
}
