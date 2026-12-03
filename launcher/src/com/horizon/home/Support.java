package com.horizon.home;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONObject;

/**
 * The link behind "Hulp en uitleg" on the Live TV login. Empty for now: the button only appears once
 * a link is set. Two ways to set it, neither needs a new app:
 *  - Horizon > Settings > LIVE TV > Supportpagina (on this device), or
 *  - CONFIG: a small file {"support_url": "https://..."} at a fixed web address. Once that address is
 *    filled in here, every installed Horizon reads the file about once a day, so changing the link in
 *    that one file changes it for everybody.
 */
final class Support {
    private Support() {}

    /** Web address of the config file. Empty until the site is ready. */
    static final String CONFIG = "";
    static final String P_URL = "support_url", P_REMOTE = "support_url_remote", P_AT = "support_url_at";

    static String url(Context c) {
        String own = U.prefs(c).getString(P_URL, "").trim();
        if (!own.isEmpty()) return own;
        refresh(c);
        return U.prefs(c).getString(P_REMOTE, "").trim();
    }

    private static void refresh(final Context c) {
        if (CONFIG.isEmpty()) return;
        long at = U.prefs(c).getLong(P_AT, 0);
        if (System.currentTimeMillis() - at < 24 * 3600 * 1000L) return;
        U.prefs(c).edit().putLong(P_AT, System.currentTimeMillis()).apply();
        final Context app = c.getApplicationContext();
        U.IO.execute(() -> {
            try {
                String u = new JSONObject(Http.get(CONFIG, "Horizon")).optString("support_url", "").trim();
                if (u.isEmpty() || u.matches("(?i)^https?://.+")) U.prefs(app).edit().putString(P_REMOTE, u).apply();
            } catch (Throwable ignored) {}
        });
    }

    static void open(Context c) {
        String u = url(c);
        if (u.isEmpty()) return;
        Apps.start(c, new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
    }
}
