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

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    // Satellite: Esri World Imagery (no key; attribution required; light personal use). z/y/x order.
    private static final String SAT = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/%d/%d/%d";
    private boolean sat;
    private final android.graphics.ColorFilter night, satDim;

    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(64 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> loading = new HashSet<>();
    private final Map<String, Long> failed = new HashMap<>();
    // own small pool so map tiles don't queue behind artwork and weather downloads
    private static final ExecutorService NET = Executors.newFixedThreadPool(6);
    private static final long DISK_TTL = 30L * 24 * 3600 * 1000;
    private File dir;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private double lat = Double.NaN, lon;
    private float bearing = Float.NaN;
    private float focusX = 0.5f;
    private boolean headingUp;          // map turns with the car (like Google Maps' compass mode)
    private float rot;                  // current map rotation in degrees (smoothed)
    private float sensorHeading = Float.NaN;   // compass sensor, used while standing still
    private boolean moving;

    /** Heading from the device's compass sensor (degrees from north), or NaN when there is none. */
    void setSensorHeading(float deg) {
        sensorHeading = deg;
        if (headingUp && !moving) invalidate();
    }

    /** true: driving direction at the top, the map turns; false: north at the top. */
    void setHeadingUp(boolean on) { headingUp = on; invalidate(); }
    boolean headingUp() { return headingUp; }
    /** Current map rotation, for the compass needle (0 = north up). */
    float rotation() { return rot; }
    private Runnable onRotate;
    private float lastRot = -1;
    void onRotate(Runnable r) { onRotate = r; }
    private double[] route;            // lat, lon pairs of Horizon's own route, or null
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path routePath = new Path();

    /** Horizon's own route to the destination (lat, lon pairs), or null to remove it. */
    void setRoute(double[] pts) { route = pts; invalidate(); }

    /** Horizontal spot of the car on the map (0..1), e.g. left of an overlay on the right. */
    void setFocusX(float f) { focusX = f; invalidate(); }

    private float focusY = 0.62f;

    /** Vertical spot of the car (0..1), e.g. a little below the middle of the part above the app rows. */
    void setFocusY(float f) { if (Math.abs(f - focusY) > 0.001f) { focusY = f; invalidate(); } }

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
        night = new android.graphics.ColorMatrixColorFilter(m);
        android.graphics.ColorMatrix sd = new android.graphics.ColorMatrix();
        sd.setScale(0.78f, 0.78f, 0.82f, 1f);   // satellite: a bit darker for night driving
        satDim = new android.graphics.ColorMatrixColorFilter(sd);
        setSatellite("sat".equals(U.prefs(c).getString(U.P_MAP, "street")));
        text.setColor(0x99FFFFFF);
        text.setTextSize(V.dpf(8));
    }

    /** Switch between the night street map and satellite photos. */
    void setSatellite(boolean s) {
        if (dir != null && s == sat) return;
        sat = s;
        dir = new File(getContext().getCacheDir(), "maptiles/" + (sat ? "sat/" : "") + ZOOM);
        dir.mkdirs();
        cache.evictAll();
        loading.clear();
        failed.clear();
        paint.setColorFilter(sat ? satDim : night);
        invalidate();
    }

    void setLocation(Location l) {
        lat = l.getLatitude();
        lon = l.getLongitude();
        moving = l.hasSpeed() && l.getSpeed() > 1.5f;
        bearing = l.hasBearing() && moving ? l.getBearing() : bearing;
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
            c.drawText("Wachten op GPS…", w * focusX, h * focusY, text);
            text.setTextSize(V.dpf(8));
            return;
        }
        float tile = V.dpf(150);                     // on-screen size of one map tile
        double n = 1 << ZOOM;
        double wx = (lon + 180) / 360 * n;           // position in tiles
        double latR = Math.toRadians(lat);
        double wy = (1 - Math.log(Math.tan(latR) + 1 / Math.cos(latR)) / Math.PI) / 2 * n;
        // the car sits a little below the centre, so more of the road ahead is visible
        float cx = w * focusX, cy = h * focusY;
        // heading-up: turn the map so the driving direction points up; ease towards the target angle
        float head = !moving && !Float.isNaN(sensorHeading) ? sensorHeading : bearing;
        float target = headingUp && !Float.isNaN(head) ? -head : 0f;
        float diff = ((target - rot) % 360 + 540) % 360 - 180;
        if (Math.abs(diff) > 0.3f) { rot += diff * 0.25f; postInvalidateOnAnimation(); } else rot = target;
        rot = ((rot % 360) + 360) % 360;
        int x0, x1, y0, y1;
        if (rot == 0) {
            x0 = (int) Math.floor(wx - cx / tile); x1 = (int) Math.floor(wx + (w - cx) / tile);
            y0 = (int) Math.floor(wy - cy / tile); y1 = (int) Math.floor(wy + (h - cy) / tile);
        } else {
            // turned map: only the tiles under the turned screen rectangle (its corners turned back)
            double a = Math.toRadians(-rot), ca = Math.cos(a), sa = Math.sin(a);
            double mnx = 1e9, mxx = -1e9, mny = 1e9, mxy = -1e9;
            float[][] corners = {{-cx, -cy}, {w - cx, -cy}, {-cx, h - cy}, {w - cx, h - cy}};
            for (float[] k : corners) {
                double px = k[0] * ca - k[1] * sa, py = k[0] * sa + k[1] * ca;
                mnx = Math.min(mnx, px); mxx = Math.max(mxx, px); mny = Math.min(mny, py); mxy = Math.max(mxy, py);
            }
            x0 = (int) Math.floor(wx + mnx / tile); x1 = (int) Math.floor(wx + mxx / tile);
            y0 = (int) Math.floor(wy + mny / tile); y1 = (int) Math.floor(wy + mxy / tile);
        }
        if (rot != lastRot) { lastRot = rot; if (onRotate != null) onRotate.run(); }
        c.save();
        if (rot != 0) c.rotate(rot, cx, cy);
        // request the tiles nearest the car first, then one ring around the screen (prefetch)
        final double fx = wx, fy = wy;
        List<int[]> order = new ArrayList<>();
        for (int ty = y0 - 1; ty <= y1 + 1; ty++)
            for (int tx = x0 - 1; tx <= x1 + 1; tx++) order.add(new int[] {tx, ty});
        Collections.sort(order, (a, b) -> Double.compare(
                Math.hypot(a[0] + 0.5 - fx, a[1] + 0.5 - fy), Math.hypot(b[0] + 0.5 - fx, b[1] + 0.5 - fy)));
        for (int[] t : order) {
            int tx = t[0], ty = t[1];
            Bitmap b = tile(tx, ty);
            if (tx < x0 || tx > x1 || ty < y0 || ty > y1) continue;   // prefetch only
            float left = (float) (cx + (tx - wx) * tile), top = (float) (cy + (ty - wy) * tile);
            if (b != null) {
                src.set(0, 0, b.getWidth(), b.getHeight());
                dst.set(left, top, left + tile + 1, top + tile + 1);
                c.drawBitmap(b, src, dst, paint);
            }
        }
        // Horizon's route to the destination: a blue line with a dark edge, and a flag at the end
        if (route != null && route.length >= 4) {
            routePath.reset();
            for (int i = 0; i + 1 < route.length; i += 2) {
                double rx = (route[i + 1] + 180) / 360 * n;
                double rl = Math.toRadians(route[i]);
                double ry = (1 - Math.log(Math.tan(rl) + 1 / Math.cos(rl)) / Math.PI) / 2 * n;
                float px = (float) (cx + (rx - wx) * tile), py = (float) (cy + (ry - wy) * tile);
                if (i == 0) routePath.moveTo(px, py); else routePath.lineTo(px, py);
            }
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            line.setStrokeWidth(V.dpf(9));
            line.setColor(0xCC0B2A5C);
            c.drawPath(routePath, line);
            line.setStrokeWidth(V.dpf(5.5f));
            line.setColor(0xFF4C9BFF);
            c.drawPath(routePath, line);
            int last = route.length - 2;
            double ex = (route[last + 1] + 180) / 360 * n;
            double el = Math.toRadians(route[last]);
            double ey = (1 - Math.log(Math.tan(el) + 1 / Math.cos(el)) / Math.PI) / 2 * n;
            float dx = (float) (cx + (ex - wx) * tile), dy = (float) (cy + (ey - wy) * tile);
            line.setStyle(Paint.Style.FILL);
            line.setColor(0xFFFFFFFF);
            c.drawCircle(dx, dy, V.dpf(9), line);
            line.setColor(0xFFE53935);
            c.drawCircle(dx, dy, V.dpf(6.5f), line);
        }
        c.restore();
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
            c.rotate(bearing + rot, cx, cy);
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
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText(sat ? "© Esri, Maxar, Earthstar Geographics" : "© OpenStreetMap-bijdragers", V.dpf(10), h - V.dpf(6), text);
    }

    private Bitmap tile(final int x, final int y) {
        int max = 1 << ZOOM;
        if (y < 0 || y >= max) return null;
        final int xx = ((x % max) + max) % max;
        final boolean s = sat;
        final String key = (s ? "s" : "m") + xx + "/" + y;
        Bitmap b = cache.get(key);
        if (b != null || loading.contains(key) || loading.size() > 48) return b;
        Long f = failed.get(key);
        if (f != null && System.currentTimeMillis() - f < 4000) {
            postInvalidateDelayed(4000);   // try again shortly
            return null;
        }
        loading.add(key);
        final File file = new File(dir, xx + "_" + y + (s ? ".jpg" : ".png"));
        NET.execute(() -> {
            Bitmap got = null;
            boolean fresh = file.exists() && System.currentTimeMillis() - file.lastModified() < DISK_TTL;
            BitmapFactory.Options op = new BitmapFactory.Options();
            op.inPreferredConfig = Bitmap.Config.RGB_565;   // map tiles have no transparency: half the memory
            if (file.exists()) got = BitmapFactory.decodeFile(file.getPath(), op);
            if (got == null || !fresh) {
                try {
                    HttpURLConnection con = (HttpURLConnection) new URL(s ? String.format(java.util.Locale.ROOT, SAT, ZOOM, y, xx)
                            : String.format(java.util.Locale.ROOT, TILES, ZOOM, xx, y)).openConnection();
                    con.setConnectTimeout(6000);
                    con.setReadTimeout(8000);
                    con.setRequestProperty("User-Agent", "HorizonHome-car/3.32 (personal Android launcher)");
                    if (con.getResponseCode() == 200) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        try (InputStream in = con.getInputStream()) {
                            byte[] buf = new byte[16384];
                            for (int r; (r = in.read(buf)) > 0; ) out.write(buf, 0, r);
                        }
                        byte[] data = out.toByteArray();
                        Bitmap net = BitmapFactory.decodeByteArray(data, 0, data.length, op);
                        if (net != null) {
                            got = net;
                            try (FileOutputStream fo = new FileOutputStream(file)) { fo.write(data); } catch (Throwable ignored) {}
                        }
                    }
                    con.disconnect();
                } catch (Throwable ignored) {}
            }
            final Bitmap done = got;
            post(() -> {
                loading.remove(key);
                if (s != sat) return;   // style switched meanwhile
                if (done != null) { failed.remove(key); cache.put(key, done); }
                else failed.put(key, System.currentTimeMillis());
                invalidate();
            });
        });
        return null;
    }
}
