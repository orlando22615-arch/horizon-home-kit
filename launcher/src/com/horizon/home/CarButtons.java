package com.horizon.home;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Car screens without keys: two round buttons that float above every app, "←" (Back, like the
 * Back key) and "⌂" (back to Horizon). Drag them anywhere with a finger; the place is remembered.
 *
 * Accessibility is needed for this: only an accessibility service may press Back for another app.
 * It is a separate service from HomeButtonService (that one takes over the TV remote's Home key,
 * which must never happen in a car). This one reads no screen content and handles no keys. It only
 * runs when the user switches it on (Settings > Accessibility > Horizon terugknop).
 */
public class CarButtons extends AccessibilityService {
    static volatile boolean running;
    private static volatile CarButtons self;

    /** Back / Recents / Home for the whole system, when this service is switched on. */
    static boolean global(int action) {
        CarButtons s = self;
        return s != null && s.performGlobalAction(action);
    }
    private View box;

    @Override protected void onServiceConnected() {
        running = true;
        self = this;
        // The floating buttons are optional now: Horizon's own buttons at the top use this service
        // for Back / Home / Recents. Shown only when switched on in Horizon > AUTO.
        if (floatingOn(this)) {
            try { show(); } catch (Throwable t) { android.util.Log.w("HorizonCarButtons", "overlay", t); }
        }
    }

    /** Show or hide the floating buttons while the service runs (setting changed). */
    static void setFloating(boolean on) {
        CarButtons s = self;
        if (s == null) return;
        if (on) { try { s.show(); } catch (Throwable ignored) {} } else s.hide();
    }

    @Override public boolean onUnbind(Intent i) {
        running = false;
        self = null;
        hide();
        return super.onUnbind(i);
    }

    @Override public void onDestroy() {
        running = false;
        self = null;
        hide();
        super.onDestroy();
    }

    /** The app on screen now (package name only; no screen content is read). */
    private static volatile String front = "";

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || e.getPackageName() == null) return;
        String p = e.getPackageName().toString();
        if (p.equals("com.android.systemui") || p.equals("android")) return;
        front = p;
    }

    /**
     * Apps that close completely on Back (Flitsmeister stops its trip and is then started again).
     * For those Back goes to the home screen instead, so the app keeps running like any other.
     */
    static boolean keepOpen(String pkg) {
        return pkg != null && pkg.contains("flitsmeister");
    }

    /** Back for Horizon's buttons: like the Back key, but Home for an app that would close on Back. */
    static boolean back() {
        CarButtons s = self;
        if (s == null) return false;
        return s.performGlobalAction(keepOpen(front) ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_BACK);
    }

    /** The car's own Back key or button: the same rule, only while such an app is on screen. */
    @Override protected boolean onKeyEvent(android.view.KeyEvent e) {
        if (e.getKeyCode() != android.view.KeyEvent.KEYCODE_BACK || !keepOpen(front)) return false;
        if (e.getAction() == android.view.KeyEvent.ACTION_UP && !e.isCanceled()) performGlobalAction(GLOBAL_ACTION_HOME);
        return true;
    }
    @Override public void onInterrupt() {}

    /** Horizon has its own buttons next to the name: the floating bar hides while Horizon is on screen. */
    private static volatile boolean horizonFront;

    static void horizonOnScreen(boolean front) {
        horizonFront = front;
        CarButtons s = self;
        if (s != null) U.MAIN.post(s::applyVisibility);
    }

    private void applyVisibility() {
        if (box != null) box.setVisibility(horizonFront ? View.GONE : View.VISIBLE);
    }

    static boolean floatingOn(android.content.Context c) {
        return U.prefs(c).getBoolean("carbtn_float", true);
    }

    // ---- actions shared with Horizon's own buttons

    static void mediaKey(android.content.Context c, int code) {
        try {
            android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code));
            am.dispatchMediaKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code));
        } catch (Throwable ignored) {}
    }

    /** dir: ADJUST_LOWER, ADJUST_RAISE or ADJUST_TOGGLE_MUTE. The car's own volume bar shows the level. */
    static void volume(android.content.Context c, int dir) {
        try {
            android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI);
        } catch (Throwable ignored) {}
    }

    static boolean muted(android.content.Context c) {
        try {
            return c.getSystemService(android.media.AudioManager.class).isStreamMute(android.media.AudioManager.STREAM_MUSIC);
        } catch (Throwable t) { return false; }
    }

    private TextView muteView;

    /**
     * One row of buttons that floats above every app: Back, Home, Recent apps, then previous,
     * play/pause, next, volume down, volume up and mute. Drag it by the grip (or any button) to move
     * it; the place is remembered.
     */
    private void show() {
        if (box != null) return;
        V.init(this);
        final WindowManager wm = getSystemService(WindowManager.class);
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = V.dp(5);
        bar.setPadding(pad, pad, pad, pad);
        bar.setBackground(V.shape(0xD015171C, 26, 0x40FFFFFF));
        final int size = V.dp(42);

        TextView grip = new TextView(this);
        grip.setText("⋮⋮");
        grip.setTextColor(0x99FFFFFF);
        grip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, V.dpf(16));
        grip.setGravity(Gravity.CENTER);
        grip.setContentDescription("Verplaatsen");
        bar.addView(grip, new LinearLayout.LayoutParams(V.dp(24), size));

        add(bar, size, 2, button("\u2190", "Terug", CarButtons::back));
        add(bar, size, 6, button("\u2302", "Home", () -> performGlobalAction(GLOBAL_ACTION_HOME)));
        add(bar, size, 6, button("\u2750", "Recente apps", () -> performGlobalAction(GLOBAL_ACTION_RECENTS)));
        add(bar, size, 14, button("\u23ee\ufe0e", "Vorige", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)));
        add(bar, size, 6, button("\u23ef\ufe0e", "Afspelen/pauze", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)));
        add(bar, size, 6, button("\u23ed\ufe0e", "Volgende", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)));
        add(bar, size, 14, button("\ud83d\udd09\ufe0e", "Zachter", () -> volume(this, android.media.AudioManager.ADJUST_LOWER)));
        add(bar, size, 6, button("\ud83d\udd0a\ufe0e", "Harder", () -> volume(this, android.media.AudioManager.ADJUST_RAISE)));
        muteView = button("\ud83d\udd07\ufe0e", "Dempen", () -> {
            volume(this, android.media.AudioManager.ADJUST_TOGGLE_MUTE);
            U.MAIN.postDelayed(this::paintMute, 150);
        });
        add(bar, size, 6, muteView);
        paintMute();

        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        android.content.SharedPreferences p = U.prefs(this);
        int sw = getResources().getDisplayMetrics().widthPixels;
        bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        // New key: the old vertical buttons remembered a place at the right edge that no longer fits.
        lp.x = p.getInt("carbar_x", Math.max(0, (sw - bar.getMeasuredWidth()) / 2));
        lp.y = p.getInt("carbar_y", V.dp(56));
        box = bar;
        wm.addView(bar, lp);
        applyVisibility();

        // Drag: a move of more than a few pixels drags the bar instead of pressing a button.
        View.OnTouchListener drag = new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = lp.x; oy = lp.y; moved = false;
                        v.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - sx) + Math.abs(e.getRawY() - sy) > V.dp(12)) moved = true;
                        if (moved) {
                            lp.x = Math.max(0, Math.round(ox + e.getRawX() - sx));
                            lp.y = Math.max(0, Math.round(oy + e.getRawY() - sy));
                            try { wm.updateViewLayout(box, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setPressed(false);
                        if (moved) U.prefs(CarButtons.this).edit().putInt("carbar_x", lp.x).putInt("carbar_y", lp.y).apply();
                        else v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        return true;
                }
                return false;
            }
        };
        for (int i = 0; i < bar.getChildCount(); i++) bar.getChildAt(i).setOnTouchListener(drag);
    }

    private void paintMute() {
        if (muteView == null) return;
        boolean m = muted(this);
        muteView.setBackground(V.shape(m ? 0xE0C0392B : 0x33FFFFFF, 21, 0x40FFFFFF));
    }

    private static void add(LinearLayout bar, int size, int gapDp, View b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.leftMargin = V.dp(gapDp);
        bar.addView(b, lp);
    }

    private TextView button(String label, String description, final Runnable action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, V.dpf(19));
        b.setTextColor(0xFFFFFFFF);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(V.shape(0x33FFFFFF, 21, 0x40FFFFFF));
        b.setContentDescription(description);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void openHorizon() {
        try {
            startActivity(new Intent(this, HomeActivity.class).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP));
        } catch (Throwable ignored) {}
    }

    private void hide() {
        if (box == null) return;
        try { getSystemService(WindowManager.class).removeView(box); } catch (Throwable ignored) {}
        box = null;
    }
}
