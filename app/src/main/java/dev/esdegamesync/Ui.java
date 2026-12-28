package dev.esdegamesync;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;

/** Building blocks for the screens. */
final class Ui {
    final Context c;
    Ui(Context c) { this.c = c; }

    int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }
    int color(int id) { return c.getColor(id); }

    TextView text(CharSequence s, float size, int color) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(size); t.setTextColor(color(color));
        return t;
    }
    TextView bold(TextView t) { t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t; }

    LinearLayout box(int orientation) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(orientation); l.setClipChildren(false); l.setClipToPadding(false);
        return l;
    }

    private Drawable shape(int fill, int radius, boolean ring) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color(fill)); g.setCornerRadius(dp(radius));
        if (ring) g.setStroke(dp(2), color(R.color.accent));
        return g;
    }

    /** Makes a view focusable by gamepad, with an orange frame while selected. */
    <T extends View> T selectable(T v, int fill, int radius, float scale, Runnable onClick) {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed}, shape(R.color.pressed, radius, true));
        d.addState(new int[]{android.R.attr.state_focused}, shape(R.color.focused, radius, true));
        d.addState(new int[0], shape(fill, radius, false));
        v.setBackground(d);
        v.setFocusable(true); v.setClickable(true);
        v.setOnClickListener(x -> onClick.run());
        if (scale != 1) v.setOnFocusChangeListener((x, on) -> {
            x.setTranslationZ(on ? 1 : 0);
            x.animate().scaleX(on ? scale : 1).scaleY(on ? scale : 1).setDuration(90);
        });
        return v;
    }

    TextView button(String s, Runnable r) {
        TextView t = bold(text(s, 13, R.color.text));
        t.setGravity(Gravity.CENTER); t.setMinHeight(dp(40)); t.setPadding(dp(16), 0, dp(16), 0);
        return selectable(t, R.color.button, 8, 1, r);
    }

    /** A settings row: title, explanation, and a value on the right. */
    View row(String title, String detail, String value, boolean ok, Runnable r) {
        LinearLayout l = box(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL); l.setPadding(dp(16), dp(8), dp(16), dp(8)); l.setMinimumHeight(dp(52));
        LinearLayout texts = box(LinearLayout.VERTICAL);
        texts.addView(text(title, 14, R.color.text)); texts.addView(text(detail, 12, R.color.muted));
        l.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
        if (value != null) {
            TextView v = text(value, 13, ok ? R.color.ok : R.color.accent);
            v.setPadding(dp(16), 0, 0, 0); l.addView(v);
        }
        selectable(l, R.color.tile, 10, 1, r);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(6); l.setLayoutParams(p);
        return l;
    }

    /** Changes what a row made with a value says, without touching the selection. */
    void setRow(View row, String detail, String value, boolean ok) {
        LinearLayout l = (LinearLayout) row;
        ((TextView) ((LinearLayout) l.getChildAt(0)).getChildAt(1)).setText(detail);
        TextView v = (TextView) l.getChildAt(1);
        v.setText(value); v.setTextColor(color(ok ? R.color.ok : R.color.accent));
    }

    /** Bottom bar with button hints, given as key and meaning in turn. They work as touch buttons too. */
    LinearLayout hints(Object... keysAndActions) {
        LinearLayout l = box(LinearLayout.HORIZONTAL);
        l.setBackgroundColor(color(R.color.bar)); l.setPadding(dp(28), 0, dp(28), 0); l.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < keysAndActions.length; i += 3) {
            LinearLayout h = box(LinearLayout.HORIZONTAL); h.setGravity(Gravity.CENTER_VERTICAL); h.setMinimumHeight(dp(38)); h.setPadding(0, 0, dp(20), 0);
            TextView k = bold(text((String) keysAndActions[i], 11, R.color.bg));
            k.setGravity(Gravity.CENTER); k.setIncludeFontPadding(false);
            GradientDrawable o = new GradientDrawable(); o.setShape(GradientDrawable.OVAL); o.setColor(color(R.color.text)); k.setBackground(o);
            h.addView(k, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView t = text((String) keysAndActions[i + 1], 12, R.color.muted); t.setPadding(dp(6), 0, 0, 0); h.addView(t);
            Runnable r = (Runnable) keysAndActions[i + 2];
            if (r != null) { h.setOnClickListener(v -> r.run()); h.setFocusable(false); }
            l.addView(h);
        }
        return l;
    }

    /** One app in the grid. */
    final class Tile {
        final FrameLayout view = new FrameLayout(c);
        private final ImageView icon = new ImageView(c);
        private final TextView name;
        private final ImageView eye = new ImageView(c);
        private final boolean inShownSection;
        private Boolean shown;

        /** The eye marks a tile that was switched and so no longer fits the section it is in. */
        Tile(String label, boolean inShownSection, Runnable onClick) {
            this.inShownSection = inShownSection;
            LinearLayout l = box(LinearLayout.VERTICAL);
            l.setGravity(Gravity.CENTER); l.setPadding(dp(8), dp(10), dp(8), dp(8));
            l.addView(icon, new LinearLayout.LayoutParams(dp(60), dp(60)));
            name = text(label, 12, R.color.text);
            name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.END); name.setGravity(Gravity.CENTER); name.setPadding(0, dp(8), 0, 0);
            l.addView(name, new LinearLayout.LayoutParams(-1, -2));
            view.addView(l, new FrameLayout.LayoutParams(-1, -1));
            eye.setPadding(dp(3), dp(3), dp(3), dp(3)); eye.setBackground(shape(R.color.badge, 11, false));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END); p.setMargins(0, dp(6), dp(6), 0);
            view.addView(eye, p);
            selectable(view, R.color.tile, 12, 1.06f, onClick);
        }
        void setIcon(Bitmap b) { icon.setImageBitmap(b); }
        void setShown(boolean on) {
            if (shown != null && shown == on) return;
            shown = on;
            ColorMatrix m = new ColorMatrix(); m.setSaturation(on ? 1 : 0);
            icon.setColorFilter(new ColorMatrixColorFilter(m)); icon.setImageAlpha(on ? 255 : 115);
            name.setTextColor(color(on ? R.color.text : R.color.muted));
            eye.setImageResource(on ? R.drawable.ic_eye : R.drawable.ic_eye_off);
            eye.setVisibility(on == inShownSection ? View.GONE : View.VISIBLE);
            view.setContentDescription(name.getText() + (on ? ", shown in ES-DE" : ", hidden"));
        }
    }
}
