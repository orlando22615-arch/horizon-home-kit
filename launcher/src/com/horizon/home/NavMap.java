package com.horizon.home;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.Random;

/**
 * Car background: a dark, made-up street map in night-navigation style (not a real place, not a copy
 * of any map app). Streets, a few main roads glowing in the theme's accent colour, water and parks,
 * and a softly pulsing position marker on a route. The map is drawn once into a bitmap; only the
 * marker animates, a few frames per second, and only while the view is on screen.
 */
final class NavMap extends View {
    private Bitmap map;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint pulse = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float px, py;               // marker position
    private long t0 = System.currentTimeMillis();
    private boolean attached;

    NavMap(Context c) { super(c); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (w <= 0 || h <= 0) return;
        final int bw = Math.max(1, w / 2), bh = Math.max(1, h / 2);   // half resolution: soft, cheap
        final int accent = V.accent();
        U.IO.execute(() -> {
            final Bitmap b = draw(bw, bh, accent);
            post(() -> { map = b; invalidate(); });
        });
    }

    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); attached = true; tick(); }
    @Override protected void onDetachedFromWindow() { attached = false; super.onDetachedFromWindow(); }

    private void tick() {
        if (!attached) return;
        if (isShown()) invalidate();
        postDelayed(this::tick, 120);   // ~8 fps is plenty for a slow pulse
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF0B1018);
        if (map == null) return;
        c.save();
        c.scale(getWidth() / (float) map.getWidth(), getHeight() / (float) map.getHeight());
        c.drawBitmap(map, 0, 0, paint);
        c.restore();
        // position marker with a slow pulse
        float s = getWidth() / (float) map.getWidth();
        float x = px * s, y = py * s;
        float phase = ((System.currentTimeMillis() - t0) % 2400) / 2400f;
        int accent = V.accent();
        pulse.setStyle(Paint.Style.FILL);
        pulse.setColor(U.alpha(accent, 0.35f * (1f - phase)));
        c.drawCircle(x, y, V.dpf(10) + V.dpf(34) * phase, pulse);
        pulse.setColor(0xFFFFFFFF);
        c.drawCircle(x, y, V.dpf(9), pulse);
        pulse.setColor(accent);
        c.drawCircle(x, y, V.dpf(6.5f), pulse);
    }

    private Bitmap draw(int w, int h, int accent) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Random r = new Random(1965);
        c.drawColor(0xFF0B1018);
        float u = Math.max(w, h) / 100f;   // one "unit" = 1% of the long side

        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        // parks
        fill.setColor(0xFF0F1D19);
        for (int i = 0; i < 5; i++) {
            float x = r.nextFloat() * w, y = r.nextFloat() * h;
            c.drawRoundRect(x, y, x + (8 + r.nextFloat() * 14) * u, y + (5 + r.nextFloat() * 9) * u, 2 * u, 2 * u, fill);
        }
        // a river across the map
        Path river = new Path();
        river.moveTo(-5 * u, h * 0.78f);
        river.cubicTo(w * 0.25f, h * 0.62f, w * 0.45f, h * 0.98f, w * 0.7f, h * 0.8f);
        river.cubicTo(w * 0.85f, h * 0.7f, w * 0.95f, h * 0.55f, w + 5 * u, h * 0.5f);
        Paint water = new Paint(Paint.ANTI_ALIAS_FLAG);
        water.setStyle(Paint.Style.STROKE);
        water.setStrokeCap(Paint.Cap.ROUND);
        water.setColor(0xFF0E2233);
        water.setStrokeWidth(3.2f * u);
        c.drawPath(river, water);

        // street grid in a few rotated blocks
        Paint street = new Paint(Paint.ANTI_ALIAS_FLAG);
        street.setStyle(Paint.Style.STROKE);
        street.setColor(0xFF1C2532);
        street.setStrokeWidth(0.35f * u);
        for (int blk = 0; blk < 4; blk++) {
            c.save();
            c.rotate(-18 + r.nextFloat() * 36, r.nextFloat() * w, r.nextFloat() * h);
            float step = (3.2f + r.nextFloat() * 1.8f) * u;
            float ox = r.nextFloat() * w - w * 0.3f, oy = r.nextFloat() * h - h * 0.3f;
            float bw = w * 0.7f, bh = h * 0.7f;
            for (float x = ox; x < ox + bw; x += step + r.nextFloat() * step * 0.6f) c.drawLine(x, oy, x, oy + bh, street);
            for (float y = oy; y < oy + bh; y += step + r.nextFloat() * step * 0.6f) c.drawLine(ox, y, ox + bw, y, street);
            c.restore();
        }

        // main roads: grey, with a soft glow
        Paint road = new Paint(Paint.ANTI_ALIAS_FLAG);
        road.setStyle(Paint.Style.STROKE);
        road.setStrokeCap(Paint.Cap.ROUND);
        road.setStrokeJoin(Paint.Join.ROUND);
        for (int i = 0; i < 4; i++) {
            Path p = new Path();
            boolean horizontal = i % 2 == 0;
            if (horizontal) {
                float y = h * (0.2f + 0.5f * r.nextFloat());
                p.moveTo(-5 * u, y);
                p.cubicTo(w * 0.3f, y + (r.nextFloat() - 0.5f) * 30 * u, w * 0.6f, y + (r.nextFloat() - 0.5f) * 30 * u, w + 5 * u, y + (r.nextFloat() - 0.5f) * 20 * u);
            } else {
                float x = w * (0.15f + 0.7f * r.nextFloat());
                p.moveTo(x, -5 * u);
                p.cubicTo(x + (r.nextFloat() - 0.5f) * 30 * u, h * 0.4f, x + (r.nextFloat() - 0.5f) * 30 * u, h * 0.7f, x + (r.nextFloat() - 0.5f) * 20 * u, h + 5 * u);
            }
            road.setColor(0xFF2A3546);
            road.setStrokeWidth(1.1f * u);
            c.drawPath(p, road);
        }

        // the route: accent colour with glow, ending at the marker
        Path route = new Path();
        float sx = w * 0.08f, sy = h * 0.95f;
        px = w * 0.3f;
        py = h * 0.42f;
        route.moveTo(sx, sy);
        route.cubicTo(w * 0.12f, h * 0.7f, w * 0.22f, h * 0.62f, w * 0.24f, h * 0.52f);
        route.cubicTo(w * 0.26f, h * 0.46f, w * 0.28f, h * 0.44f, px, py);
        Path ahead = new Path();
        ahead.moveTo(px, py);
        ahead.cubicTo(w * 0.42f, h * 0.36f, w * 0.55f, h * 0.38f, w * 0.62f, h * 0.28f);
        ahead.cubicTo(w * 0.68f, h * 0.2f, w * 0.8f, h * 0.18f, w * 1.05f, h * 0.12f);
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeCap(Paint.Cap.ROUND);
        glow.setColor(U.alpha(accent, 0.35f));
        glow.setStrokeWidth(2.6f * u);
        glow.setMaskFilter(new BlurMaskFilter(1.6f * u, BlurMaskFilter.Blur.NORMAL));
        c.drawPath(ahead, glow);
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(accent);
        line.setStrokeWidth(0.9f * u);
        c.drawPath(ahead, line);
        line.setColor(U.alpha(accent, 0.35f));      // the part already driven: dimmer
        c.drawPath(route, line);

        // vignette so the tiles and the speedometer stay easy to read
        Paint vig = new Paint();
        vig.setShader(new RadialGradient(w * 0.35f, h * 0.4f, Math.max(w, h) * 0.85f,
                new int[] {Color.TRANSPARENT, 0x990B1018, 0xF00B1018}, new float[] {0f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, vig);
        return b;
    }
}
