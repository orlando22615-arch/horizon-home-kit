package com.horizon.home;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Talks to an Xtream Codes provider straight from the TV (like TiviMate does) and returns the
 * same JSON the TV guide already reads: channels, now/next, categories and a channel's schedule.
 * The login is kept in the app's private settings on this TV only.
 */
final class Xt {
    static final String UA = "VLC/3.0.20 LibVLC/3.0.20";
    static final String P_HOST = "xt_host", P_USER = "xt_user", P_PASS = "xt_pass", P_CATS = "xt_cats", P_FMT = "xt_fmt";

    final String host, user, pass, fmt;
    final Set<String> cats;

    Xt(String host, String user, String pass, Set<String> cats, String fmt) {
        this.host = cleanHost(host);
        this.user = user;
        this.pass = pass;
        this.cats = cats != null ? cats : new HashSet<>();
        this.fmt = "ts".equals(fmt) ? "ts" : "m3u8";
    }

    /** The saved login, or null when this TV has none yet. */
    static Xt from(Context c) {
        SharedPreferences p = U.prefs(c);
        String h = p.getString(P_HOST, ""), u = p.getString(P_USER, ""), pw = p.getString(P_PASS, "");
        if (h.isEmpty() || u.isEmpty() || pw.isEmpty()) return null;
        return new Xt(h, u, pw, p.getStringSet(P_CATS, new HashSet<>()), p.getString(P_FMT, "m3u8"));
    }

    void save(Context c) {
        U.prefs(c).edit().putString(P_HOST, host).putString(P_USER, user).putString(P_PASS, pass)
                .putStringSet(P_CATS, new HashSet<>(cats)).putString(P_FMT, fmt).apply();
    }

    static void forget(Context c) { U.prefs(c).edit().remove(P_PASS).apply(); }

    /** "http://host:port" from whatever was typed. */
    static String cleanHost(String h) {
        h = h == null ? "" : h.trim();
        if (!h.matches("(?i)^https?://.*")) h = "http://" + h;
        int slash = h.indexOf('/', h.indexOf("://") + 3);
        if (slash > 0) h = h.substring(0, slash);
        return h;
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    String apiUrl(String params) {
        return host + "/player_api.php?username=" + enc(user) + "&password=" + enc(pass) + (params != null ? "&" + params : "");
    }

    String get(String params) throws Exception { return Http.get(apiUrl(params), UA); }

    String streamUrl(String id, String f) {
        return host + "/live/" + enc(user) + "/" + enc(pass) + "/" + id + "." + f;
    }

    // ------------------------------------------------------------------ login

    /** Checks the login. Returns the account info, or throws with a message in Dutch. */
    JSONObject check() throws Exception {
        String body;
        try {
            body = get(null);
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.startsWith("HTTP ")) throw new Exception("De server antwoordt met fout " + m.substring(5) + ". Controleer het serveradres.");
            throw new Exception("De server is niet bereikbaar. Controleer het serveradres en het internet.");
        }
        JSONObject info;
        try { info = new JSONObject(body); } catch (Exception e) { throw new Exception("De server gaf geen geldig antwoord. Controleer het serveradres."); }
        JSONObject ui = info.optJSONObject("user_info");
        if (ui == null || !"1".equals(ui.optString("auth"))) throw new Exception("Inloggen mislukt. Controleer gebruikersnaam en wachtwoord.");
        return info;
    }

    /** m3u8 when the account allows it, otherwise ts. */
    static String pickFormat(JSONObject info) {
        JSONObject ui = info.optJSONObject("user_info");
        JSONArray f = ui != null ? ui.optJSONArray("allowed_output_formats") : null;
        if (f == null || f.length() == 0) return "m3u8";
        for (int i = 0; i < f.length(); i++) if ("m3u8".equals(f.optString(i))) return "m3u8";
        return "ts";
    }

    /** All categories with their channel count: [{id, name, n}]. */
    JSONArray categoriesWithCounts() throws Exception {
        JSONArray cats = new JSONArray(get("action=get_live_categories"));
        JSONArray streams = new JSONArray(get("action=get_live_streams"));
        Map<String, Integer> count = new LinkedHashMap<>();
        for (int i = 0; i < streams.length(); i++) {
            String c = streams.optJSONObject(i).optString("category_id");
            Integer n = count.get(c);
            count.put(c, n == null ? 1 : n + 1);
        }
        JSONArray out = new JSONArray();
        for (int i = 0; i < cats.length(); i++) {
            JSONObject c = cats.optJSONObject(i);
            String id = c.optString("category_id");
            Integer n = count.get(id);
            out.put(new JSONObject().put("id", id).put("name", c.optString("category_name")).put("n", n == null ? 0 : n));
        }
        return out;
    }

    // ------------------------------------------------------------------ guide data (same layout as the kit's data files)

    String categoriesJson() throws Exception {
        JSONArray a = new JSONArray(get("action=get_live_categories"));
        JSONObject out = new JSONObject();
        for (int i = 0; i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            String id = c.optString("category_id");
            if (cats.isEmpty() || cats.contains(id)) out.put(id, c.optString("category_name"));
        }
        return out.toString();
    }

    /** Channels of the chosen categories, in the provider's order. */
    String channelsJson() throws Exception {
        JSONArray a = new JSONArray(get("action=get_live_streams"));
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null) continue;
            String cat = s.optString("category_id");
            if (!cats.isEmpty() && !cats.contains(cat)) continue;
            list.add(s);
        }
        Collections.sort(list, (x, y) -> Integer.compare(x.optInt("num"), y.optInt("num")));
        String other = "m3u8".equals(fmt) ? "ts" : "m3u8";
        JSONArray out = new JSONArray();
        for (JSONObject s : list) {
            String id = s.optString("stream_id");
            JSONObject ch = new JSONObject();
            ch.put("id", id);
            ch.put("n", s.optString("name", "Channel").trim());
            String logo = s.optString("stream_icon", "");
            if (!logo.isEmpty()) ch.put("l", logo);
            ch.put("c", new JSONArray().put(s.optString("category_id")));
            String epg = s.optString("epg_channel_id", "");
            ch.put("g", epg.isEmpty() || "null".equals(epg) ? 0 : 1);
            ch.put("v", 1);
            ch.put("o", new JSONArray().put("xtream"));
            JSONArray st = new JSONArray();
            for (String f : new String[] {fmt, other})
                st.put(new JSONObject().put("u", streamUrl(id, f)).put("a", UA).put("k", 1).put("o", "xtream"));
            ch.put("s", st);
            out.put(ch);
        }
        return out.toString();
    }

    String countriesJson(String channelsJson) throws Exception {
        JSONArray a = new JSONArray(channelsJson);
        int g = 0;
        for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optInt("g") == 1) g++;
        return new JSONObject().put("x", new JSONObject().put("flag", "📺").put("name", "Live TV")
                .put("channels", a.length()).put("guide", g)).toString();
    }

    /** Now/next for the first `max` channels that have a guide, a few requests at a time. */
    String nowJson(String channelsJson, int max) throws Exception {
        JSONArray a = new JSONArray(channelsJson);
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < a.length() && ids.size() < max; i++) {
            JSONObject c = a.optJSONObject(i);
            if (c.optInt("g") == 1) ids.add(c.optString("id"));
        }
        ExecutorService ex = Executors.newFixedThreadPool(4);
        Map<String, Future<JSONArray>> futs = new LinkedHashMap<>();
        for (final String id : ids) futs.put(id, ex.submit(() -> progs(new JSONObject(get("action=get_short_epg&stream_id=" + id + "&limit=12")))));
        JSONObject p = new JSONObject();
        for (Map.Entry<String, Future<JSONArray>> e : futs.entrySet()) {
            try { p.put(e.getKey(), e.getValue().get(20, TimeUnit.SECONDS)); } catch (Exception ignored) {}
        }
        ex.shutdownNow();
        return new JSONObject().put("p", p).toString();
    }

    /** Full schedule of one channel. */
    String guideJson(String id) throws Exception {
        JSONArray l;
        try { l = progs(new JSONObject(get("action=get_simple_data_table&stream_id=" + id))); } catch (Exception e) { l = new JSONArray(); }
        if (l.length() == 0) l = progs(new JSONObject(get("action=get_short_epg&stream_id=" + id + "&limit=60")));
        return l.toString();
    }

    private static String b64(String s) {
        if (s == null || s.isEmpty()) return "";
        try { return new String(Base64.getDecoder().decode(s.trim()), StandardCharsets.UTF_8).trim(); } catch (Exception e) { return s; }
    }

    private static long ts(JSONObject p, String stamp, String text) {
        long t = p.optLong(stamp, 0);
        if (t > 0) return t;
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            return f.parse(p.optString(text)).getTime() / 1000;
        } catch (Exception e) { return 0; }
    }

    /** Xtream epg_listings -> [{s, e, t, d}] sorted by start, duplicates dropped. */
    static JSONArray progs(JSONObject d) throws Exception {
        JSONArray l = d.optJSONArray("epg_listings");
        List<JSONObject> out = new ArrayList<>();
        if (l != null) for (int i = 0; i < l.length(); i++) {
            JSONObject p = l.optJSONObject(i);
            if (p == null) continue;
            long s = ts(p, "start_timestamp", "start"), e = ts(p, "stop_timestamp", p.has("end") ? "end" : "stop");
            if (s <= 0 || e <= s) continue;
            JSONObject o = new JSONObject().put("s", s).put("e", e);
            String t = b64(p.optString("title"));
            o.put("t", t.isEmpty() ? "Programme" : t);
            String desc = b64(p.optString("description"));
            if (!desc.isEmpty()) o.put("d", desc);
            out.add(o);
        }
        Collections.sort(out, (x, y) -> Long.compare(x.optLong("s"), y.optLong("s")));
        JSONArray a = new JSONArray();
        long last = -1;
        for (JSONObject o : out) { if (o.optLong("s") != last) a.put(o); last = o.optLong("s"); }
        return a;
    }
}
