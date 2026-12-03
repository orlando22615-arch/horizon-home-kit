package com.horizon.home;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Remembers per stream (Xtream stream id) how well it really plays on this device: quick start is
 * good, buffering and errors are bad. A channel's variants (16K, 8K, 4K, HD terugkijken...) are
 * then tried best first, so the one that actually runs smoothly wins, whatever its resolution.
 */
final class StreamScore {
    private StreamScore() {}

    private static SharedPreferences p(Context c) { return c.getSharedPreferences("stream_score", Context.MODE_PRIVATE); }

    static int get(Context c, String id) { return id == null || id.isEmpty() ? 0 : p(c).getInt(id, 0); }

    static void add(Context c, String id, int d) {
        if (id == null || id.isEmpty()) return;
        int v = Math.max(-30, Math.min(30, get(c, id) + d));
        p(c).edit().putInt(id, v).apply();
    }

    /** The streams sorted best first; equal scores keep their order (HD before 4K/8K/16K, SD last). */
    static JSONArray order(Context c, JSONArray streams) {
        if (streams == null || streams.length() < 2) return streams;
        List<JSONObject> l = new ArrayList<>();
        for (int i = 0; i < streams.length(); i++) { JSONObject o = streams.optJSONObject(i); if (o != null) l.add(o); }
        boolean any = false;
        for (JSONObject o : l) if (o.has("id")) { any = true; break; }
        if (!any) return streams;
        final List<JSONObject> orig = new ArrayList<>(l);
        Collections.sort(l, (x, y) -> {
            int d = Integer.compare(get(c, y.optString("id")), get(c, x.optString("id")));
            return d != 0 ? d : Integer.compare(orig.indexOf(x), orig.indexOf(y));
        });
        JSONArray out = new JSONArray();
        for (JSONObject o : l) out.put(o);
        return out;
    }
}
