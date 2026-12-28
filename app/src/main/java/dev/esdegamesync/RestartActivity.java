package dev.esdegamesync;

import android.app.Activity;
import android.os.*;
import android.util.Log;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.util.*;

/** Covers the screen while ES-DE restarts, so that no other app shows up in between. */
public class RestartActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private long started;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(content());
        WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) bars.hide(WindowInsets.Type.systemBars());
        started = SystemClock.elapsedRealtime();
        h.postDelayed(this::ask, 900); // Long enough to see what changed.
    }

    /** The games that changed, each with its icon, over a progress line. */
    private View content() {
        Ui ui = new Ui(this);
        LinearLayout page = ui.box(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER); page.setBackgroundColor(ui.color(R.color.bg));
        List<String> recent = new ArrayList<>(new Store(this).set("recent"));
        recent.sort(Comparator.comparing((String s) -> s.charAt(0) != '+').thenComparing(s -> s.substring(s.indexOf('/')).toLowerCase(Locale.ROOT)));
        int max = 5, shown = Math.min(max, recent.size());
        LinearLayout row = ui.box(LinearLayout.HORIZONTAL);
        for (String s : recent.subList(0, shown)) {
            boolean added = s.charAt(0) == '+';
            int slash = s.indexOf('/');
            row.addView(game(ui, s.substring(1, slash), s.substring(slash + 1), added), new LinearLayout.LayoutParams(ui.dp(132), -2));
        }
        page.addView(row, new LinearLayout.LayoutParams(-2, -2));
        if (recent.size() > max) page.addView(ui.text("and " + (recent.size() - max) + " more", 13, R.color.muted), new LinearLayout.LayoutParams(-2, -2));
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(ui.color(R.color.accent)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ui.dp(200), -2); p.topMargin = ui.dp(28);
        page.addView(bar, p);
        TextView t = ui.text("Updating Android Games", 14, R.color.muted); t.setPadding(0, ui.dp(8), 0, 0);
        page.addView(t, new LinearLayout.LayoutParams(-2, -2));
        return page;
    }

    private View game(Ui ui, String pkg, String name, boolean added) {
        LinearLayout l = ui.box(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL); l.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        ImageView icon = new ImageView(this);
        if (!added) {
            ColorMatrix m = new ColorMatrix(); m.setSaturation(0);
            icon.setColorFilter(new ColorMatrixColorFilter(m)); icon.setImageAlpha(115);
        }
        l.addView(icon, new LinearLayout.LayoutParams(ui.dp(96), ui.dp(96)));
        TextView n = ui.bold(ui.text(name, 16, added ? R.color.text : R.color.muted));
        n.setSingleLine(); n.setEllipsize(TextUtils.TruncateAt.END); n.setGravity(Gravity.CENTER); n.setPadding(0, ui.dp(12), 0, 0);
        l.addView(n, new LinearLayout.LayoutParams(-1, -2));
        l.addView(ui.text(added ? "Added" : "Removed", 13, added ? R.color.ok : R.color.muted), new LinearLayout.LayoutParams(-2, -2));
        new Thread(() -> {
            Bitmap b = Artwork.iconOrPicture(this, pkg, name);
            if (b != null) runOnUiThread(() -> {
                icon.setImageBitmap(b);
                icon.setAlpha(0f); icon.setScaleX(.85f); icon.setScaleY(.85f);
                icon.animate().alpha(1).scaleX(1).scaleY(1).setDuration(180);
            });
        }).start();
        return l;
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
        if (SystemClock.elapsedRealtime() - started > 4600) {
            Log.w(SyncService.TAG, "ES-DE did not run the restart script");
            Esde.RELOAD.delete();
            reopen();
        } else h.postDelayed(this::waitForScript, 100);
    }

    private void reopen() { Esde.open(this); h.postDelayed(this::finishAndRemoveTask, 1000); }
    @Override public void onBackPressed() { }
}
