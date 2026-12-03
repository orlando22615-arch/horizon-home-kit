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
import java.util.HashMap;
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

    // ------------------------------------------------------------------ one channel per station

    private static final java.util.regex.Pattern CC_TAG =
            java.util.regex.Pattern.compile("^\\W*([A-Za-z]{2,3})\\s*[:|\\-\u2502\u258e\u2503]+\\s*|^\\|([A-Za-z]{2,3})\\|\\s*");
    private static final String QUAL = "(?i)\\b(16k|8k|4k|uhd|fhd|hd|sd|hevc|h\\.?26[45]|\\d{2,3}\\s?fps|fps|terugkijken|replay|catch\\s?-?up|backup|raw|vip|multi(?:audio)?)\\b";

    /** Country tag at the start of a name or category ("NL |", "NL:", "|NL|"), upper case, or "". */
    static String ccOf(String name) {
        java.util.regex.Matcher m = CC_TAG.matcher(name == null ? "" : name);
        if (!m.find()) return "";
        String g = m.group(1) != null ? m.group(1) : m.group(2);
        return g == null ? "" : g.toUpperCase(java.util.Locale.ROOT);
    }

    /** Like ccOf, but a category may also start with just "NL " (e.g. "NL SD", "NL HD TERUGKIJKEN"). */
    static String ccOfCategory(String cat) {
        String c = ccOf(cat);
        if (!c.isEmpty()) return c;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\W*([A-Z]{2,3})\\s").matcher(cat == null ? "" : cat);
        return m.find() ? m.group(1) : "";
    }

    /** "NL | RTL 7 4K UHD" and "NL: RTL 7 HD (terugkijken)" both become "RTL 7". */
    static String baseName(String name) {
        String n = name == null ? "" : name;
        n = CC_TAG.matcher(n).replaceFirst("");
        n = n.replaceAll("[\\(\\[][^\\)\\]]*[\\)\\]]", " ");                 // (backup) [4K]
        n = n.replaceAll("[\u1d2c-\u1d6a\u02b0-\u02ff\u1d43-\u1dbf]+", " ");   // ᴴᴰ ᵁᴴᴰ superscripts
        n = n.replaceAll(QUAL, " ");
        n = n.replaceAll("[*\u2605\u2606\u25cf|]+", " ");
        n = n.replaceAll("\\s+", " ").trim();
        n = n.replaceAll("^[\\W_]+|[\\W_&&[^+!)]]+$", "").trim();
        return n.isEmpty() ? (name == null ? "" : name.trim()) : n;
    }

    /** Short quality label of one variant: "16K", "8K", "4K", "HD", "SD", plus "terugkijken". */
    static String qualityOf(String name, String cat) {
        String t = (name + " " + cat).toLowerCase(java.util.Locale.ROOT);
        String q = t.matches(".*\\b16k\\b.*") ? "16K" : t.matches(".*\\b8k\\b.*") ? "8K"
                : t.matches(".*\\b(4k|uhd)\\b.*") ? "4K" : t.matches(".*\\bfhd\\b.*") ? "FHD"
                : t.matches(".*\\bhd\\b.*") || name.contains("\u1d34\u1d30") ? "HD" : t.matches(".*\\bsd\\b.*") ? "SD" : "";
        if (t.contains("terugkijk") || t.contains("replay") || t.contains("catch")) q = (q + " terugkijken").trim();
        return q;
    }

    /** First try for a channel before Horizon has learned anything: HD first, the heavy 4K/8K/16K later, SD last. */
    static int rank(String q) {
        if (q.startsWith("FHD") || q.startsWith("HD")) return 0;
        if (q.isEmpty() || q.equals("terugkijken")) return 1;
        if (q.startsWith("4K")) return 2;
        if (q.startsWith("8K")) return 3;
        if (q.startsWith("16K")) return 4;
        return 5;   // SD
    }

    /**
     * Channels of the chosen categories, in the provider's order. The same station in several
     * categories (RTL 7 16K, 8K, 4K, HD terugkijken) becomes one channel; its variants become the
     * channel's streams, tried in the order that plays best (see StreamScore).
     */
    String channelsJson() throws Exception {
        JSONArray a = new JSONArray(get("action=get_live_streams"));
        Map<String, String> catName = new HashMap<>();
        try {
            JSONArray cs = new JSONArray(get("action=get_live_categories"));
            for (int i = 0; i < cs.length(); i++) catName.put(cs.optJSONObject(i).optString("category_id"), cs.optJSONObject(i).optString("category_name"));
        } catch (Exception ignored) {}
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s == null) continue;
            String cat = s.optString("category_id");
            if (!cats.isEmpty() && !cats.contains(cat)) continue;
            list.add(s);
        }
        Collections.sort(list, (x, y) -> Integer.compare(x.optInt("num"), y.optInt("num")));
        // group by country + station name
        Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
        for (JSONObject s : list) {
            String name = s.optString("name", "Channel").trim();
            String cat = catName.containsKey(s.optString("category_id")) ? catName.get(s.optString("category_id")) : "";
            String cc = ccOf(name);
            if (cc.isEmpty()) cc = ccOfCategory(cat);
            String key = cc + "|" + baseName(name).toLowerCase(java.util.Locale.ROOT);
            List<JSONObject> g = groups.get(key);
            if (g == null) { g = new ArrayList<>(); groups.put(key, g); }
            s.put("_q", qualityOf(name, cat));
            s.put("_cat", cat);
            g.add(s);
        }
        String other = "m3u8".equals(fmt) ? "ts" : "m3u8";
        JSONArray out = new JSONArray();
        for (List<JSONObject> g : groups.values()) {
            Collections.sort(g, (x, y) -> Integer.compare(rank(x.optString("_q")), rank(y.optString("_q"))));
            JSONObject first = g.get(0), withGuide = null;
            for (JSONObject s : g) {
                String epg = s.optString("epg_channel_id", "");
                if (!epg.isEmpty() && !"null".equals(epg)) { withGuide = s; break; }
            }
            JSONObject main = withGuide != null ? withGuide : first;
            JSONObject ch = new JSONObject();
            ch.put("id", main.optString("stream_id"));    // the guide is read with this stream's id
            ch.put("n", baseName(first.optString("name", "Channel").trim()));
            String logo = "";
            for (JSONObject s : g) { logo = s.optString("stream_icon", ""); if (!logo.isEmpty()) break; }
            if (!logo.isEmpty()) ch.put("l", logo);
            JSONArray cs = new JSONArray();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (JSONObject s : g) if (seen.add(s.optString("category_id"))) cs.put(s.optString("category_id"));
            ch.put("c", cs);
            ch.put("g", withGuide != null ? 1 : 0);
            ch.put("v", 1);
            ch.put("o", new JSONArray().put("xtream"));
            JSONArray st = new JSONArray();
            for (JSONObject s : g) {
                String id = s.optString("stream_id");
                String q = s.optString("_q");
                for (String f : new String[] {fmt, other})
                    st.put(new JSONObject().put("u", streamUrl(id, f)).put("a", UA).put("k", 1).put("o", "xtream")
                            .put("id", id).put("q", q.isEmpty() ? s.optString("_cat") : q));
            }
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
