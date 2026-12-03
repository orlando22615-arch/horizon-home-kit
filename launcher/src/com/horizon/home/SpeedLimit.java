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
    private static final String UA = "HorizonHome-car/3.37 (personal Android launcher)";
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

    // The roads around the car are fetched once for a wide area and kept here. Every GPS fix is then
    // matched against them on the phone itself, so the sign changes the moment you turn into a street
    // instead of waiting for a server round trip.
    private static final class Way { double[] pts; int limit; }
    private static volatile java.util.List<Way> ways = new java.util.ArrayList<>();
    private static double areaLat = Double.NaN, areaLon;
    private static long areaAt, triedAt;
    private static volatile boolean busy;
    private static final int RADIUS = 700;          // metres fetched around the point ahead
    private static int shown = -1, pending = -1, pendingHits;

    /** Called for each GPS fix; calls back on the main thread with km/h, or -1 when the road has no known limit. */
    static void lookup(final double lat, final double lon, final float bearing, final java.util.function.IntConsumer done) {
        long now = System.currentTimeMillis();
        // fetch a new area when the car gets near the edge of the current one (or it is old)
        boolean need = Double.isNaN(areaLat) || now - areaAt > 15 * 60000 || metres(areaLat, areaLon, lat, lon) > RADIUS - 300;
        if (need && !busy && now - triedAt > 8000) fetch(lat, lon, bearing);
        if (ways.isEmpty()) return;
        int v = match(lat, lon, bearing);
        // two fixes in a row must agree before the sign changes, so a crossing street doesn't flash up
        if (v == shown) { pending = -1; pendingHits = 0; return; }
        if (v == pending) pendingHits++; else { pending = v; pendingHits = 1; }
        if (pendingHits >= 2 || shown == -1) { shown = v; pending = -1; pendingHits = 0; done.accept(v); }
    }

    private static void fetch(double lat, double lon, float bearing) {
        busy = true;
        triedAt = System.currentTimeMillis();
        // centre the area a little ahead of the car when it is driving
        double cLat = lat, cLon = lon;
        if (!Float.isNaN(bearing) && bearing != 0) {
            double d = 250, br = Math.toRadians(bearing);
            cLat = lat + d * Math.cos(br) / 111320.0;
            cLon = lon + d * Math.sin(br) / (111320.0 * Math.cos(Math.toRadians(lat)));
        }
        final double fLat = cLat, fLon = cLon;
        U.IO.execute(() -> {
            java.util.List<Way> got = null;
            try {
                String q = String.format(Locale.ROOT,
                        "[out:json][timeout:15];way(around:%d,%.6f,%.6f)[highway][maxspeed];out tags geom;", RADIUS, fLat, fLon);
                JSONObject o = new JSONObject(Http.get("https://overpass-api.de/api/interpreter?data=" + URLEncoder.encode(q, "UTF-8"), UA));
                JSONArray els = o.optJSONArray("elements");
                got = new java.util.ArrayList<>();
                if (els != null) for (int i = 0; i < els.length(); i++) {
                    JSONObject e = els.getJSONObject(i);
                    JSONObject tags = e.optJSONObject("tags");
                    JSONArray g = e.optJSONArray("geometry");
                    if (tags == null || g == null || g.length() < 2) continue;
                    Way w = new Way();
                    w.limit = parse(tags);
                    if (w.limit <= 0) continue;
                    w.pts = new double[g.length() * 2];
                    for (int k = 0; k < g.length(); k++) {
                        w.pts[k * 2] = g.getJSONObject(k).optDouble("lat");
                        w.pts[k * 2 + 1] = g.getJSONObject(k).optDouble("lon");
                    }
                    got.add(w);
                }
            } catch (Throwable ignored) {}
            final java.util.List<Way> res = got;
            U.MAIN.post(() -> {
                busy = false;
                if (res != null) { ways = res; areaLat = fLat; areaLon = fLon; areaAt = System.currentTimeMillis(); }
            });
        });
    }

    /** The limit of the nearest road, preferring roads that run in the driving direction. */
    private static int match(double lat, double lon, float bearing) {
        double kx = 111320.0 * Math.cos(Math.toRadians(lat)), ky = 110540.0;
        double best = Double.MAX_VALUE;
        int got = -1;
        boolean dir = !Float.isNaN(bearing) && bearing != 0;
        for (Way w : ways) {
            double[] p = w.pts;
            for (int i = 0; i + 3 < p.length; i += 2) {
                double ax = (p[i + 1] - lon) * kx, ay = (p[i] - lat) * ky;
                double bx = (p[i + 3] - lon) * kx, by = (p[i + 2] - lat) * ky;
                double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
                double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
                double px = ax + t * dx, py = ay + t * dy;
                double dist = Math.sqrt(px * px + py * py);
                if (dist > 30) continue;
                double score = dist;
                if (dir && len2 > 0) {
                    double segDeg = Math.toDegrees(Math.atan2(dx, dy));   // 0 = north
                    double diff = Math.abs(((segDeg - bearing) % 180 + 180) % 180);
                    diff = Math.min(diff, 180 - diff);                    // either direction of travel
                    score += diff > 40 ? 25 : diff / 4;                  // crossing roads lose
                }
                if (score < best) { best = score; got = w.limit; }
            }
        }
        return got;
    }

    private static double metres(double la1, double lo1, double la2, double lo2) {
        float[] d = new float[1];
        android.location.Location.distanceBetween(la1, lo1, la2, lo2, d);
        return d[0];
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
