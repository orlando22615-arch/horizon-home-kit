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
    private View box;

    @Override protected void onServiceConnected() {
        running = true;
        try { show(); } catch (Throwable t) { android.util.Log.w("HorizonCarButtons", "overlay", t); }
    }

    @Override public boolean onUnbind(Intent i) {
        running = false;
        hide();
        return super.onUnbind(i);
    }

    @Override public void onDestroy() {
        running = false;
        hide();
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    private void show() {
        V.init(this);
        final WindowManager wm = getSystemService(WindowManager.class);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int size = V.dp(54);
        col.addView(button("←", "Terug", () -> performGlobalAction(GLOBAL_ACTION_BACK)), new LinearLayout.LayoutParams(size, size));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(size, size);
        gap.topMargin = V.dp(12);
        col.addView(button("⌂", "Horizon", this::openHorizon), gap);

        final WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        android.content.SharedPreferences p = U.prefs(this);
        int sw = getResources().getDisplayMetrics().widthPixels, sh = getResources().getDisplayMetrics().heightPixels;
        lp.x = p.getInt("carbtn_x", sw - size - V.dp(16));
        lp.y = p.getInt("carbtn_y", sh / 2 - size);
        box = col;
        wm.addView(col, lp);

        // Drag: a move of more than a few pixels drags the buttons instead of pressing them.
        View.OnTouchListener drag = new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = lp.x; oy = lp.y; moved = false;
                        v.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.abs(e.getRawX() - sx) + Math.abs(e.getRawY() - sy) > V.dp(10)) moved = true;
                        if (moved) {
                            lp.x = Math.round(ox + e.getRawX() - sx);
                            lp.y = Math.round(oy + e.getRawY() - sy);
                            try { wm.updateViewLayout(box, lp); } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setPressed(false);
                        if (moved) U.prefs(CarButtons.this).edit().putInt("carbtn_x", lp.x).putInt("carbtn_y", lp.y).apply();
                        else v.performClick();
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        return true;
                }
                return false;
            }
        };
        for (int i = 0; i < col.getChildCount(); i++) col.getChildAt(i).setOnTouchListener(drag);
    }

    private View button(String label, String description, final Runnable action) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, V.dpf(24));
        b.setTextColor(0xFFFFFFFF);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(V.shape(0xC015171C, 27, 0x50FFFFFF));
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
