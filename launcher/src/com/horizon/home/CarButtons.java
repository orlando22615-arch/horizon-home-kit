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
        applyVisibility();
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
        if (front && self != null && !U.prefs(self).getBoolean("bar_session", false))
            U.prefs(self).edit().putBoolean("bar_session", true).apply();
        CarButtons s = self;
        if (s != null) U.MAIN.post(s::applyVisibility);
    }

    private long homeCheckedAt;
    private boolean homeOk;

    /** Visible only while Horizon is the home screen (so not on a phone where it is just an app) and not on Horizon itself. */
    private void applyVisibility() {
        if (box == null) return;
        long now = System.currentTimeMillis();
        if (now - homeCheckedAt > 5000) { homeOk = Apps.isHome(this); homeCheckedAt = now; }
        // On the car Horizon is the home screen. On a phone the bar is there from the moment you open
        // Horizon on (the handle stays; there is no hide).
        boolean session = U.prefs(this).getBoolean("bar_session", false);
        // Horizon closed (swiped away from recents, or its process ended): the session is over.
        if (session && !homeOk && !horizonTaskAlive()) {
            session = false;
            U.prefs(this).edit().putBoolean("bar_session", false).apply();
        }
        boolean show = (homeOk || session) && !horizonFront;
        box.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && !expanded) keepOnScreen();
        if (!show && expanded) setExpanded(false);
    }

    /** True while Horizon still has a task (it is open, also when it is in the background). */
    private boolean horizonTaskAlive() {
        try {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            for (android.app.ActivityManager.AppTask t : am.getAppTasks()) {
                android.app.ActivityManager.RecentTaskInfo i = t.getTaskInfo();
                if (i != null && (i.baseIntent == null || i.baseIntent.getComponent() == null
                        || getPackageName().equals(i.baseIntent.getComponent().getPackageName()))) return true;
            }
            return false;
        } catch (Throwable e) { return true; }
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
            // No system volume bar: on the car it covered Horizon's buttons for seconds, so a second
            // tap didn't land. The level shows on Horizon's own mute button instead.
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, 0);
        } catch (Throwable ignored) {}
    }

    /** Current media volume as "7/15", for a moment on the mute button. */
    static String level(android.content.Context c) {
        try {
            android.media.AudioManager am = c.getSystemService(android.media.AudioManager.class);
            return am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) + "";
        } catch (Throwable t) { return ""; }
    }

    static boolean muted(android.content.Context c) {
        try {
            return c.getSystemService(android.media.AudioManager.class).isStreamMute(android.media.AudioManager.STREAM_MUSIC);
        } catch (Throwable t) { return false; }
    }

    private TextView muteView;
    private LinearLayout items;
    private WindowManager.LayoutParams wlp;
    private boolean expanded;
    private final Runnable collapse = () -> setExpanded(false);
    private static final String MUTE = "\ud83d\udd07\ufe0e";

    /**
     * A small "⋮⋮" handle floats above every app. Tap it and the full row opens in the middle of the
     * screen: Back, Home, Recent apps, previous, play/pause, next, volume down, volume up and mute.
     * It folds back after a few seconds, or with another tap on the handle. Drag the handle to move it.
     * Only while Horizon is the home screen, and not on Horizon itself (that has the same buttons).
     */
    private void show() {
        if (box != null) return;
        V.init(this);
        final WindowManager wm = getSystemService(WindowManager.class);
        final LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = V.dp(4);
        bar.setPadding(pad, pad, pad, pad);
        // minimal: no background and no border, only the white symbols with a soft shadow
        final int size = V.dp(44);

        TextView grip = new TextView(this);
        grip.setText("\u22ee\u22ee\u22ee");
        grip.setTextColor(0xE6FFFFFF);
        grip.setShadowLayer(V.dpf(3), 0, 0, 0xCC000000);
        grip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, V.dpf(16));
        grip.setGravity(Gravity.CENTER);
        grip.setContentDescription("Knoppen");
        bar.addView(grip, new LinearLayout.LayoutParams(V.dp(40), size));

        items = new LinearLayout(this);
        items.setOrientation(LinearLayout.HORIZONTAL);
        items.setGravity(Gravity.CENTER_VERTICAL);
        TextView backB = button("\u2190", "Terug", CarButtons::back);
        backB.setOnLongClickListener(v -> { performGlobalAction(GLOBAL_ACTION_HOME); return true; });
        add(items, size, 0, backB);
        add(items, size, 4, button("\u2302", "Home", () -> performGlobalAction(GLOBAL_ACTION_HOME)));
        add(items, size, 4, button("\u2750", "Recente apps", () -> performGlobalAction(GLOBAL_ACTION_RECENTS)));
        add(items, size, 4, button("\ud83c\udfa4\ufe0e", "Spraak", () -> {
            setExpanded(false);
            startActivity(new Intent(this, VoiceActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        add(items, size, 16, button("\u23ee\ufe0e", "Vorige", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)));
        add(items, size, 4, button("\u23ef\ufe0e", "Afspelen/pauze", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)));
        add(items, size, 4, button("\u23ed\ufe0e", "Volgende", () -> mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)));
        add(items, size, 16, button("\ud83d\udd09\ufe0e", "Zachter", () -> { volume(this, android.media.AudioManager.ADJUST_LOWER); flashLevel(); }));
        add(items, size, 4, button("\ud83d\udd0a\ufe0e", "Harder", () -> { volume(this, android.media.AudioManager.ADJUST_RAISE); flashLevel(); }));
        muteView = button(MUTE, "Dempen", () -> {
            volume(this, android.media.AudioManager.ADJUST_TOGGLE_MUTE);
            U.MAIN.postDelayed(this::paintMute, 150);
        });
        add(items, size, 4, muteView);
        paintMute();
        items.setVisibility(View.GONE);
        bar.addView(items, new LinearLayout.LayoutParams(U.WRAP, U.WRAP));

        wlp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        wlp.gravity = Gravity.TOP | Gravity.START;
        android.content.SharedPreferences p = U.prefs(this);
        int sw = getResources().getDisplayMetrics().widthPixels;
        wlp.x = p.getInt("carhandle_x", sw - V.dp(70));
        wlp.y = p.getInt("carhandle_y", V.dp(120));
        box = bar;
        wm.addView(bar, wlp);
        applyVisibility();

        // The handle: tap opens or folds the row, a drag moves the folded handle.
        grip.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = wlp.x; oy = wlp.y; moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!expanded && Math.abs(e.getRawX() - sx) + Math.abs(e.getRawY() - sy) > V.dp(12)) moved = true;
                        if (moved) {
                            wlp.x = Math.max(0, Math.round(ox + e.getRawX() - sx));
                            wlp.y = Math.max(0, Math.round(oy + e.getRawY() - sy));
                            try { wm.updateViewLayout(box, wlp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) U.prefs(CarButtons.this).edit().putInt("carhandle_x", wlp.x).putInt("carhandle_y", wlp.y).apply();
                        else setExpanded(!expanded);
                        return true;
                }
                return false;
            }
        });
    }

    /** Long press on the handle: away until Horizon is opened again. */
    private void hideUntilHorizon() {
        U.prefs(this).edit().putBoolean("bar_session", false).apply();
        homeCheckedAt = 0;
        if (Apps.isHome(this)) { setExpanded(false); return; }   // the car: always there
        android.widget.Toast.makeText(this, L.t(this, "Knoppen verborgen tot je Horizon weer opent"), android.widget.Toast.LENGTH_SHORT).show();
        applyVisibility();
    }

    /** Horizon was closed (swiped away): the bar goes too, unless Horizon is the home screen. */
    static void horizonClosed() {
        CarButtons s = self;
        if (s == null) return;
        U.prefs(s).edit().putBoolean("bar_session", false).apply();
        U.MAIN.post(s::applyVisibility);
    }

    /**
     * A place saved in portrait can lie below the bottom of a landscape screen (or past the right
     * edge the other way round): pull the folded handle back inside the screen.
     */
    private void keepOnScreen() {
        if (box == null || wlp == null) return;
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        int x = Math.max(0, Math.min(wlp.x, sw - V.dp(48))), y = Math.max(0, Math.min(wlp.y, sh - V.dp(56)));
        if (x == wlp.x && y == wlp.y) return;
        wlp.x = x; wlp.y = y;
        try { getSystemService(WindowManager.class).updateViewLayout(box, wlp); } catch (Throwable ignored) {}
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        U.MAIN.post(() -> { if (expanded) setExpanded(true); else keepOnScreen(); });
    }

    private void setExpanded(boolean on) {
        if (box == null || items == null) return;
        expanded = on;
        U.MAIN.removeCallbacks(collapse);
        WindowManager wm = getSystemService(WindowManager.class);
        items.setVisibility(on ? View.VISIBLE : View.GONE);
        android.content.SharedPreferences p = U.prefs(this);
        if (on) {
            box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
            wlp.x = Math.max(0, (sw - box.getMeasuredWidth()) / 2);   // open: always at the top, centred
            wlp.y = V.dp(6);
            U.MAIN.postDelayed(collapse, 8000);
        } else {
            wlp.x = p.getInt("carhandle_x", getResources().getDisplayMetrics().widthPixels - V.dp(70));
            wlp.y = p.getInt("carhandle_y", V.dp(120));
        }
        try { wm.updateViewLayout(box, wlp); } catch (Throwable ignored) {}
        if (!on) keepOnScreen();
    }

    /** Any tap on the open row keeps it open a little longer. */
    private void touched() {
        if (!expanded) return;
        U.MAIN.removeCallbacks(collapse);
        U.MAIN.postDelayed(collapse, 8000);
    }

    /** Shows the volume level on the floating bar (voice commands). */
    static void flash(android.content.Context c) {
        CarButtons s = self;
        if (s != null) U.MAIN.post(s::flashLevel);
    }

    private void flashLevel() {
        if (muteView == null) return;
        muteView.setText(level(this));
        U.MAIN.removeCallbacks(restoreMute);
        U.MAIN.postDelayed(restoreMute, 1500);
    }

    private final Runnable restoreMute = () -> { if (muteView != null) muteView.setText(MUTE); };

    private void paintMute() {
        if (muteView == null) return;
        muteView.setTextColor(muted(this) ? 0xFFFF4D4D : 0xFFFFFFFF);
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
        b.setShadowLayer(V.dpf(3), 0, 0, 0xCC000000);   // readable on light and dark maps without a fill
        b.setContentDescription(description);
        b.setOnClickListener(v -> { action.run(); touched(); });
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
