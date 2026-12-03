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

    // ---- Flitsmeister (speed camera and section control alerts)

    /** What Flitsmeister shows in its notifications. */
    static final class Fm {
        boolean active;                 // its ongoing "running" notification is there
        String status = "";             // text of that ongoing notification
        String alert = "";              // latest alert (title + text) and when it came
        long alertAt;
        Notification.Action[] actions;  // buttons Flitsmeister offers on its notification (e.g. stop / mute)
        String pkg;
    }

    private static Fm fm = new Fm();
    private static Runnable fmListener;
    static Fm fm() { return fm; }
    static void listenFm(Runnable r) { fmListener = r; }
    /** The alert was handled here (button tapped): hide it straight away. */
    static void clearFmAlert() {
        Fm f = new Fm();
        f.active = fm.active; f.status = fm.status; f.pkg = fm.pkg;
        fm = f;
        Runnable r = fmListener;
        if (r != null) r.run();
    }

    static boolean isFm(String pkg) { return pkg != null && pkg.toLowerCase(java.util.Locale.ROOT).contains("flitsmeister"); }

    private void readFm(StatusBarNotification n, boolean removed) {
        Notification no = n.getNotification();
        boolean ongoing = (no.flags & Notification.FLAG_ONGOING_EVENT) != 0 || (no.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0;
        Bundle e = no.extras;
        String t = e == null ? "" : str(e.getCharSequence(Notification.EXTRA_TITLE));
        String x = e == null ? "" : str(e.getCharSequence(Notification.EXTRA_TEXT));
        String all = t.isEmpty() ? x : x.isEmpty() || x.equals(t) ? t : t + " \u00b7 " + x;
        final Fm f = new Fm();
        f.active = fm.active; f.status = fm.status; f.alert = fm.alert; f.alertAt = fm.alertAt; f.actions = fm.actions; f.pkg = n.getPackageName();
        if (ongoing) {
            f.active = !removed;
            f.status = removed ? "" : all;
            f.actions = removed ? null : no.actions;
        } else if (removed) {
            f.alert = "";      // Flitsmeister took its alert away (passed, or confirmed in the app)
            f.alertAt = 0;
            f.actions = null;
        } else if (!all.isEmpty()) {
            f.alert = all;
            f.alertAt = System.currentTimeMillis();
            if (no.actions != null && no.actions.length > 0) f.actions = no.actions;
        }
        U.MAIN.post(() -> { fm = f; Runnable r = fmListener; if (r != null) r.run(); });
    }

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
            if (all != null) for (StatusBarNotification n : all) {
                if (isFm(n.getPackageName())) { readFm(n, false); continue; }
                Step s = read(n);
                if (s != null) found = s;
            }
            set(found);
        } catch (Throwable ignored) {}
    }

    @Override public void onListenerDisconnected() {
        connected = false;
        set(null);
    }

    @Override public void onNotificationPosted(StatusBarNotification n) {
        if (isFm(n.getPackageName())) { readFm(n, false); return; }
        if (!MAPS.equals(n.getPackageName())) return;
        Step s = read(n);
        if (s != null) set(s);
    }

    @Override public void onNotificationRemoved(StatusBarNotification n) {
        if (isFm(n.getPackageName())) {
            Notification no = n.getNotification();
            readFm(n, true);   // ongoing gone: not running; an alert gone: Flitsmeister dismissed it
            return;
        }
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
