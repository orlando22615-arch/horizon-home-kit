package com.horizon.home;

import android.app.Notification;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Car screens: reads Google Maps' own turn-by-turn notification while you navigate, so the Horizon
 * home screen can show the next turn, the distance to it and the arrival time on its map.
 * Google Maps does not share its route line with other apps; this notification is the only thing it
 * makes available. Reads nothing from any other app. Only runs after the user allows it under
 * Settings > Notifications > Notification access (Horizon > AUTO > Navigatie-aanwijzingen).
 */
public class MapsNav extends NotificationListenerService {
    static final String MAPS = "com.google.android.apps.maps";

    /** The current instruction, or null when Maps is not navigating. */
    static final class Step {
        String title, text, sub;
        Drawable icon;
    }

    static volatile boolean connected;
    private static Step current;
    private static Runnable listener;

    static Step current() { return current; }

    /** Called on the main thread whenever the instruction changes. */
    static void listen(Runnable r) { listener = r; }

    static boolean allowed(Context c) {
        String s = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(c.getPackageName() + "/");
    }

    @Override public void onListenerConnected() {
        connected = true;
        try {
            Step found = null;
            StatusBarNotification[] all = getActiveNotifications();
            if (all != null) for (StatusBarNotification n : all) { Step s = read(n); if (s != null) found = s; }
            set(found);
        } catch (Throwable ignored) {}
    }

    @Override public void onListenerDisconnected() {
        connected = false;
        set(null);
    }

    @Override public void onNotificationPosted(StatusBarNotification n) {
        if (!MAPS.equals(n.getPackageName())) return;
        Step s = read(n);
        if (s != null) set(s);
    }

    @Override public void onNotificationRemoved(StatusBarNotification n) {
        if (!MAPS.equals(n.getPackageName())) return;
        if ((n.getNotification().flags & Notification.FLAG_ONGOING_EVENT) != 0) set(null);
    }

    private Step read(StatusBarNotification n) {
        if (n == null || !MAPS.equals(n.getPackageName())) return null;
        Notification no = n.getNotification();
        if ((no.flags & Notification.FLAG_ONGOING_EVENT) == 0) return null;   // only the live navigation one
        Bundle e = no.extras;
        if (e == null) return null;
        Step s = new Step();
        s.title = str(e.getCharSequence(Notification.EXTRA_TITLE));
        s.text = str(e.getCharSequence(Notification.EXTRA_TEXT));
        if (s.text.isEmpty()) s.text = str(e.getCharSequence(Notification.EXTRA_BIG_TEXT));
        s.sub = str(e.getCharSequence(Notification.EXTRA_SUB_TEXT));
        if (s.title.isEmpty() && s.text.isEmpty()) return null;
        try {
            android.graphics.drawable.Icon ic = no.getLargeIcon();
            if (ic != null) s.icon = ic.loadDrawable(this);
        } catch (Throwable ignored) {}
        return s;
    }

    private static String str(CharSequence c) { return c == null ? "" : c.toString().trim(); }

    private static void set(final Step s) {
        U.MAIN.post(() -> {
            current = s;
            Runnable r = listener;
            if (r != null) r.run();
        });
    }
}
