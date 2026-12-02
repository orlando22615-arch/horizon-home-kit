package com.horizon.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.Calendar;
import java.util.Locale;

/**
 * Car: the speed limit of the road you're on, from OpenStreetMap (Overpass API, no key), drawn as a
 * Dutch round traffic sign. Not every road has its limit filled in; then the sign is hidden.
 * Asked at most every 12 seconds and only after moving 60 m, one request at a time.
 */
final class SpeedLimit extends View {
    private static final String UA = "HorizonHome-car/3.22 (personal Android launcher)";
    private int limit = -1;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    SpeedLimit(Context c) {
        super(c);
        setVisibility(GONE);
    }

    int limit() { return limit; }

    void set(int kmh) {
        limit = kmh;
        setVisibility(kmh > 0 ? VISIBLE : GONE);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (limit <= 0) return;
        float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f, cx = w / 2f, cy = h / 2f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(cx, cy, r, p);
        p.setColor(0xFFD32F2F);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(r * 0.2f);
        c.drawCircle(cx, cy, r * 0.9f, p);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF111111);
        p.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        p.setTextAlign(Paint.Align.CENTER);
        String t = String.valueOf(limit);
        p.setTextSize(r * (t.length() >= 3 ? 0.78f : 0.95f));
        Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(t, cx, cy - (fm.ascent + fm.descent) / 2f, p);
    }

    // ------------------------------------------------------------------ lookup

    private static double lastLat = Double.NaN, lastLon;
    private static long lastAt;
    private static volatile boolean busy;

    /** Looks the limit up for this position when due; calls back on the main thread with km/h, or -1. */
    static void lookup(final double lat, final double lon, final float bearing, final java.util.function.IntConsumer done) {
        long now = System.currentTimeMillis();
        if (busy || now - lastAt < 12000) return;
        if (!Double.isNaN(lastLat)) {
            float[] d = new float[1];
            android.location.Location.distanceBetween(lastLat, lastLon, lat, lon, d);
            if (d[0] < 60 && now - lastAt < 60000) return;
        }
        busy = true;
        lastAt = now;
        lastLat = lat;
        lastLon = lon;
        U.IO.execute(() -> {
            int got = -2;   // -2: failed, keep the old sign
            try {
                String q = String.format(Locale.ROOT,
                        "[out:json][timeout:10];way(around:30,%.6f,%.6f)[highway][maxspeed];out tags geom;", lat, lon);
                JSONObject o = new JSONObject(Http.get("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"), UA));
                JSONArray els = o.optJSONArray("elements");
                double best = Double.MAX_VALUE;
                got = -1;
                if (els != null) for (int i = 0; i < els.length(); i++) {
                    JSONObject e = els.getJSONObject(i);
                    JSONObject tags = e.optJSONObject("tags");
                    JSONArray g = e.optJSONArray("geometry");
                    if (tags == null || g == null || g.length() < 2) continue;
                    double[] pts = new double[g.length() * 2];
                    for (int k = 0; k < g.length(); k++) {
                        pts[k * 2] = g.getJSONObject(k).optDouble("lat");
                        pts[k * 2 + 1] = g.getJSONObject(k).optDouble("lon");
                    }
                    double dist = RouteNav.distanceTo(pts, lat, lon);
                    if (dist < best) {
                        int v = parse(tags);
                        if (v > 0) { best = dist; got = v; }
                    }
                }
            } catch (Throwable ignored) {}
            final int res = got;
            U.MAIN.post(() -> { busy = false; if (res != -2) done.accept(res); });
        });
    }

    /** maxspeed tag to km/h, honouring a time-of-day condition such as "100 @ (06:00-19:00)". */
    static int parse(JSONObject tags) {
        String cond = tags.optString("maxspeed:conditional", "");
        if (!cond.isEmpty()) {
            for (String part : cond.split(";")) {
                String[] vw = part.split("@");
                if (vw.length != 2) continue;
                int v = num(vw[0].trim());
                String when = vw[1].replace("(", "").replace(")", "").trim();
                if (v > 0 && inTime(when)) return v;
            }
        }
        return num(tags.optString("maxspeed", ""));
    }

    private static int num(String s) {
        s = s.trim().toLowerCase(Locale.ROOT);
        switch (s) {
            case "nl:urban": return 50;
            case "nl:rural": return 80;
            case "nl:motorway": return 130;
            case "nl:living_street": case "walk": return 15;
        }
        try {
            if (s.endsWith("mph")) return (int) Math.round(Integer.parseInt(s.replace("mph", "").trim()) * 1.609);
            return Integer.parseInt(s.split("[^0-9]")[0]);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static boolean inTime(String when) {
        try {
            Calendar c = Calendar.getInstance();
            int now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d{1,2}:\\d{2})\\s*-\\s*(\\d{1,2}:\\d{2})").matcher(when);
            boolean any = false;
            while (m.find()) {
                any = true;
                int a = mins(m.group(1)), b = mins(m.group(2));
                if (a <= b ? (now >= a && now < b) : (now >= a || now < b)) return true;
            }
            return false;
        } catch (Throwable ignored) {}
        return false;
    }

    private static int mins(String hm) {
        String[] p = hm.trim().split(":");
        return Integer.parseInt(p[0]) * 60 + Integer.parseInt(p[1]);
    }
}
