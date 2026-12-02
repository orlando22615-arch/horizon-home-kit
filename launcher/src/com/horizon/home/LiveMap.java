package com.horizon.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.location.Location;
import android.util.LruCache;
import android.view.View;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;

/**
 * Car home screen: a live map tile of where the car is, in a dark style. Map data and tiles
 * © OpenStreetMap contributors (tile.openstreetmap.org, no key), darkened with a colour filter.
 * Follows the GPS position and heading; tiles are cached in memory and fetched only when the car
 * reaches a new area. Tap opens Google Maps (set by HomeActivity).
 */
final class LiveMap extends View {
    private static final int ZOOM = 16;
    // Standard OpenStreetMap tiles (no key). Drawn dark with a colour filter below. Use within the
    // OSM tile policy: a real User-Agent, attribution, caching, light personal use.
    private static final String TILES = "https://tile.openstreetmap.org/%d/%d/%d.png";

    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> loading = new HashSet<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private double lat = Double.NaN, lon;
    private float bearing = Float.NaN;

    LiveMap(Context c) {
        super(c);
        // Night style: invert the light OSM map, then shift it towards dark blue-grey.
        android.graphics.ColorMatrix m = new android.graphics.ColorMatrix(new float[] {
                -0.85f, 0, 0, 0, 225,
                0, -0.85f, 0, 0, 230,
                0, 0, -0.80f, 0, 245,
                0, 0, 0, 1, 0});
        android.graphics.ColorMatrix sat = new android.graphics.ColorMatrix();
        sat.setSaturation(0.35f);
        m.postConcat(sat);
        android.graphics.ColorMatrix dim = new android.graphics.ColorMatrix();
        dim.setScale(0.62f, 0.70f, 0.82f, 1f);
        m.postConcat(dim);
        paint.setColorFilter(new android.graphics.ColorMatrixColorFilter(m));
        text.setColor(0x99FFFFFF);
        text.setTextSize(V.dpf(8));
    }

    void setLocation(Location l) {
        lat = l.getLatitude();
        lon = l.getLongitude();
        bearing = l.hasBearing() && l.hasSpeed() && l.getSpeed() > 1.5f ? l.getBearing() : bearing;
        invalidate();
    }

    void setLocation(double la, double lo) {
        if (Double.isNaN(la)) return;
        lat = la;
        lon = lo;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF0E1116);
        int w = getWidth(), h = getHeight();
        if (Double.isNaN(lat)) {
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(V.dpf(12));
            c.drawText("Wachten op GPS…", w / 2f, h / 2f, text);
            text.setTextSize(V.dpf(8));
            return;
        }
        float tile = V.dpf(150);                     // on-screen size of one map tile
        double n = 1 << ZOOM;
        double wx = (lon + 180) / 360 * n;           // position in tiles
        double latR = Math.toRadians(lat);
        double wy = (1 - Math.log(Math.tan(latR) + 1 / Math.cos(latR)) / Math.PI) / 2 * n;
        // the car sits a little below the centre, so more of the road ahead is visible
        float cx = w / 2f, cy = h * 0.62f;
        int x0 = (int) Math.floor(wx - cx / tile), x1 = (int) Math.floor(wx + (w - cx) / tile);
        int y0 = (int) Math.floor(wy - cy / tile), y1 = (int) Math.floor(wy + (h - cy) / tile);
        for (int ty = y0; ty <= y1; ty++) {
            for (int tx = x0; tx <= x1; tx++) {
                Bitmap b = tile(tx, ty);
                float left = (float) (cx + (tx - wx) * tile), top = (float) (cy + (ty - wy) * tile);
                if (b != null) {
                    src.set(0, 0, b.getWidth(), b.getHeight());
                    dst.set(left, top, left + tile + 1, top + tile + 1);
                    c.drawBitmap(b, src, dst, paint);
                }
            }
        }
        // the car: an arrow in the accent colour when moving, a dot when standing still
        int accent = V.accent();
        mark.setStyle(Paint.Style.FILL);
        mark.setColor(U.alpha(accent, 0.25f));
        c.drawCircle(cx, cy, V.dpf(22), mark);
        if (Float.isNaN(bearing)) {
            mark.setColor(0xFFFFFFFF);
            c.drawCircle(cx, cy, V.dpf(9), mark);
            mark.setColor(accent);
            c.drawCircle(cx, cy, V.dpf(6.5f), mark);
        } else {
            c.save();
            c.rotate(bearing, cx, cy);
            Path a = new Path();
            float s = V.dpf(13);
            a.moveTo(cx, cy - s);
            a.lineTo(cx + s * 0.75f, cy + s * 0.8f);
            a.lineTo(cx, cy + s * 0.35f);
            a.lineTo(cx - s * 0.75f, cy + s * 0.8f);
            a.close();
            mark.setColor(0xFFFFFFFF);
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(V.dpf(3));
            c.drawPath(a, mark);
            mark.setStyle(Paint.Style.FILL);
            mark.setColor(accent);
            c.drawPath(a, mark);
            c.restore();
        }
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("© OpenStreetMap-bijdragers", w - V.dpf(8), h - V.dpf(6), text);
    }

    private Bitmap tile(final int x, final int y) {
        int max = 1 << ZOOM;
        if (y < 0 || y >= max) return null;
        final int xx = ((x % max) + max) % max;
        final String key = xx + "/" + y;
        Bitmap b = cache.get(key);
        if (b != null || loading.contains(key) || loading.size() > 8) return b;
        loading.add(key);
        U.IO.execute(() -> {
            Bitmap got = null;
            try {
                HttpURLConnection con = (HttpURLConnection) new URL(String.format(java.util.Locale.ROOT, TILES, ZOOM, xx, y)).openConnection();
                con.setConnectTimeout(8000);
                con.setReadTimeout(10000);
                con.setRequestProperty("User-Agent", "HorizonHome-car/3.10 (personal Android launcher)");
                if (con.getResponseCode() == 200) try (InputStream in = con.getInputStream()) { got = BitmapFactory.decodeStream(in); }
                con.disconnect();
            } catch (Throwable ignored) {}
            final Bitmap done = got;
            post(() -> {
                loading.remove(key);
                if (done != null) { cache.put(key, done); invalidate(); }
            });
        });
        return null;
    }
}
