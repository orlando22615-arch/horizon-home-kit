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

    // ------------------------------------------------------------------ catch-up (terugkijken)

    static final String P_TZ = "xt_tz";

    /** The server's time zone (Xtream wants the start time of a recording in it). Asked once, then kept. */
    static java.util.TimeZone serverTz(Context c, Xt xt) {
        String z = U.prefs(c).getString(P_TZ, "");
        if (z.isEmpty() && xt != null) {
            try {
                JSONObject si = new JSONObject(xt.get(null)).optJSONObject("server_info");
                z = si != null ? si.optString("timezone", "") : "";
                if (!z.isEmpty()) U.prefs(c).edit().putString(P_TZ, z).apply();
            } catch (Exception ignored) {}
        }
        return z.isEmpty() ? java.util.TimeZone.getTimeZone("UTC") : java.util.TimeZone.getTimeZone(z);
    }

    /**
     * Links to watch [archiveId] back from [start] (unix seconds) for [minutes], best guess first.
     * Providers differ: the playlist's own catch-up template (as TiviMate uses) when there is one, then the
     * usual Xtream forms in the server's time zone, in UTC and in this device's zone.
     */
    JSONArray timeshift(String archiveId, long start, int minutes, java.util.TimeZone tz) throws Exception {
        JSONArray a = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String tmpl = catchupTemplate(archiveId);
        if (tmpl != null) add(a, seen, fill(tmpl, start, minutes, tz));
        java.util.List<java.util.TimeZone> zones = new ArrayList<>();
        zones.add(tz);
        zones.add(java.util.TimeZone.getTimeZone("UTC"));
        zones.add(java.util.TimeZone.getDefault());
        String u = enc(user), pw = enc(pass);
        for (java.util.TimeZone z : zones) {
            String st = stamp("yyyy-MM-dd:HH-mm", start, z);
            String base = host + "/timeshift/" + u + "/" + pw + "/" + minutes + "/" + st + "/" + archiveId;
            add(a, seen, base + ".ts");
            add(a, seen, base + ".m3u8");
            add(a, seen, host + "/streaming/timeshift.php?username=" + u + "&password=" + pw
                    + "&stream=" + archiveId + "&start=" + st + "&duration=" + minutes);
        }
        return a;
    }

    /** What the server says to [url]: "200 video/mp2t · TS", "404", "fout: ..." (reads at most 4 kB). */
    static String probe(String url) {
        java.net.HttpURLConnection con = null;
        try {
            String u = url;
            for (int hop = 0; hop < 5; hop++) {
                con = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                con.setInstanceFollowRedirects(false);
                con.setRequestProperty("User-Agent", UA);
                con.setConnectTimeout(8000);
                con.setReadTimeout(8000);
                int code = con.getResponseCode();
                if (code >= 300 && code < 400 && con.getHeaderField("Location") != null) {
                    u = new java.net.URL(new java.net.URL(u), con.getHeaderField("Location")).toString();
                    con.disconnect();
                    continue;
                }
                String type = String.valueOf(con.getContentType());
                if (code >= 400) return code + "";
                byte[] b = new byte[4096];
                int n = 0, r;
                try (java.io.InputStream in = con.getInputStream()) {
                    while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
                }
                String head = new String(b, 0, Math.min(n, 400), StandardCharsets.ISO_8859_1);
                String kind = n == 0 ? "leeg" : (b[0] == 0x47 ? "TS" : head.startsWith("#EXTM3U") ? "HLS" : head.trim().startsWith("{") || head.trim().startsWith("<") ? "tekst: " + head.trim().replaceAll("\\s+", " ").substring(0, Math.min(80, head.trim().length())) : "data");
                return code + " " + type + " · " + kind + (hop > 0 ? " (doorgestuurd)" : "");
            }
            return "te vaak doorgestuurd";
        } catch (Exception e) {
            return "fout: " + e.getClass().getSimpleName() + (e.getMessage() != null ? " " + e.getMessage() : "");
        } finally { if (con != null) con.disconnect(); }
    }

    /** True when probe() found something a player can start. */
    static boolean playable(String probe) {
        return probe.startsWith("2") && (probe.contains("· TS") || probe.contains("· HLS") || probe.contains("· data"));
    }

    /** A link with the login hidden, to show or share. */
    String mask(String url) {
        return url.replace(enc(pass), "•••").replace(enc(user), "gebruiker").replace(pass, "•••");
    }

    /** What the provider says about catch-up on these streams: name, tv_archive, tv_archive_duration. */
    String archiveInfo(java.util.Collection<String> ids) {
        StringBuilder sb = new StringBuilder();
        try {
            JSONArray a = new JSONArray(get("action=get_live_streams"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject s = a.optJSONObject(i);
                if (s == null || !ids.contains(s.optString("stream_id"))) continue;
                sb.append(s.optString("stream_id")).append("  ").append(s.optString("name"))
                        .append("  tv_archive=").append(s.opt("tv_archive")).append("  duur=").append(s.opt("tv_archive_duration")).append('\n');
            }
        } catch (Exception e) { sb.append("streams niet gelezen: ").append(e.getMessage()).append('\n'); }
        catchupTemplate("");
        synchronized (CATCHUP) {
            int n = 0;
            for (String id : ids) if (CATCHUP.containsKey(id)) { sb.append("afspeellijst ").append(id).append(": ").append(mask(CATCHUP.get(id))).append('\n'); n++; }
            if (n == 0) sb.append("afspeellijst: geen catchup-gegevens voor deze zender (").append(CATCHUP.size()).append(" zenders met catchup)\n");
        }
        return sb.toString();
    }

    private static void add(JSONArray a, java.util.Set<String> seen, String url) throws Exception {
        if (url == null || !seen.add(url)) return;
        a.put(new JSONObject().put("u", url).put("a", UA).put("q", "terugkijken"));
    }

    private static String stamp(String f, long t, java.util.TimeZone z) {
        java.text.SimpleDateFormat d = new java.text.SimpleDateFormat(f, java.util.Locale.ROOT);
        d.setTimeZone(z);
        return d.format(new java.util.Date(t * 1000));
    }

    private static final Map<String, String> CATCHUP = new HashMap<>();
    private static boolean catchupLoaded;

    /**
     * The catch-up link template the provider's own playlist gives for this stream ("catchup-source"),
     * or null. The playlist is read once, line by line, and only the catch-up lines are kept.
     */
    private String catchupTemplate(String id) {
        synchronized (CATCHUP) {
            if (!catchupLoaded) {
                catchupLoaded = true;
                try {
                    java.net.HttpURLConnection con = (java.net.HttpURLConnection) new java.net.URL(host + "/get.php?username=" + enc(user)
                            + "&password=" + enc(pass) + "&type=m3u_plus&output=ts").openConnection();
                    con.setRequestProperty("User-Agent", UA);
                    con.setConnectTimeout(15000);
                    con.setReadTimeout(30000);
                    try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(con.getInputStream(), StandardCharsets.UTF_8))) {
                        String line, info = null;
                        while ((line = r.readLine()) != null) {
                            if (line.startsWith("#EXTINF")) { info = line.contains("catchup") ? line : null; continue; }
                            if (info == null || line.startsWith("#") || line.trim().isEmpty()) continue;
                            String url = line.trim();
                            String sid = url.replaceAll("^.*/", "").replaceAll("\\..*$", "");
                            String type = attr(info, "catchup"), src = attr(info, "catchup-source");
                            String t = null;
                            if (src != null && !src.isEmpty()) t = "append".equalsIgnoreCase(type) ? url + src : src;
                            else if ("shift".equalsIgnoreCase(type)) t = url + (url.contains("?") ? "&" : "?") + "utc={utc}&lutc={lutc}";
                            if (t != null) CATCHUP.put(sid, t);
                            info = null;
                        }
                    }
                } catch (Exception ignored) {}
            }
            return CATCHUP.get(id);
        }
    }

    private static String attr(String line, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + java.util.regex.Pattern.quote(name) + "=\"([^\"]*)\"").matcher(line);
        return m.find() ? m.group(1) : null;
    }

    /** Fills the usual catch-up placeholders: {utc} {lutc} {start} {end} {duration} {offset} {Y}{m}{d}{H}{M}{S} ${...}. */
    private static String fill(String t, long start, int minutes, java.util.TimeZone tz) {
        long end = start + minutes * 60L, now = System.currentTimeMillis() / 1000;
        String s = t.replace("${", "{");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{(utc|start|end|lutc|timestamp|utcend):([^}]+)\\}").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            long v = m.group(1).equals("end") || m.group(1).equals("utcend") ? end : m.group(1).equals("lutc") || m.group(1).equals("timestamp") ? now : start;
            StringBuilder f = new StringBuilder();
            for (char ch : m.group(2).toCharArray()) {
                String r = ch == 'Y' ? "yyyy" : ch == 'm' ? "MM" : ch == 'd' ? "dd" : ch == 'H' ? "HH" : ch == 'M' ? "mm" : ch == 'S' ? "ss" : null;
                if (r != null) f.append(r); else if (Character.isLetter(ch)) f.append('\'').append(ch).append('\''); else f.append(ch);
            }
            m.appendReplacement(sb, java.util.regex.Matcher.quoteReplacement(stamp(f.toString(), v, tz)));
        }
        m.appendTail(sb);
        s = sb.toString();
        return s.replace("{utc}", String.valueOf(start)).replace("{start}", String.valueOf(start))
                .replace("{utcend}", String.valueOf(end)).replace("{end}", String.valueOf(end))
                .replace("{lutc}", String.valueOf(now)).replace("{now}", String.valueOf(now)).replace("{timestamp}", String.valueOf(now))
                .replace("{duration}", String.valueOf(minutes * 60)).replace("{duration:60}", String.valueOf(minutes))
                .replace("{offset}", String.valueOf(now - start))
                .replace("{Y}", stamp("yyyy", start, tz)).replace("{m}", stamp("MM", start, tz)).replace("{d}", stamp("dd", start, tz))
                .replace("{H}", stamp("HH", start, tz)).replace("{M}", stamp("mm", start, tz)).replace("{S}", stamp("ss", start, tz));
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
        groups();
        JSONObject out = new JSONObject();
        for (Map.Entry<String, String> e : groupName.entrySet()) out.put(e.getKey(), e.getValue());
        return out.toString();
    }

    // ------------------------------------------------------------------ one channel per station

    private static final java.util.regex.Pattern CC_TAG =
            java.util.regex.Pattern.compile("^\\W*([A-Za-z]{2,3})\\s*[:|\\-\u2502\u258e\u2503]+\\s*|^\\|([A-Za-z]{2,3})\\|\\s*");
    private static final String QUAL = "(?i)\\b(16k|8k|4k|uhd|fhd|hd|sd|hevc|h\\.?26[45]|\\d{2,3}\\s?fps|fps|terugkijken|replay|catch\\s?-?up|backup|raw|vip|multi(?:audio)?)\\b";

    private static final String SMALL_CAPS = "\u1d00\u0299\u1d04\u1d05\u1d07\ua730\u0262\u029c\u026a\u1d0a\u1d0b\u029f\u1d0d\u0274\u1d0f\u1d18\u01eb\u0280\ua731\u1d1b\u1d1c\u1d20\u1d21\u028f\u1d22";
    private static final String PLAIN_CAPS = "ABCDEFGHIJKLMNOPQRSTUVWYZ";

    private static boolean sup(char c) {
        return Character.getType(c) == Character.MODIFIER_LETTER || (c >= '\u2070' && c <= '\u209f') || c == '\u00b2' || c == '\u00b3' || c == '\u00b9';
    }

    /**
     * Fancy provider text to plain letters: "8\u1d0b" becomes "8K", "NEDERLAND\u1d41\u1d34\u1d30" becomes "NEDERLAND UHD",
     * superscript "terugkijken" becomes plain "terugkijken".
     */
    static String tidy(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 4);
        char prev = ' ';
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (sup(c) && Character.isLetterOrDigit(prev) && !sup(prev) && SMALL_CAPS.indexOf(prev) < 0) b.append(' ');
            int k = SMALL_CAPS.indexOf(c);
            b.append(k >= 0 ? PLAIN_CAPS.charAt(k) : c);
            prev = c;
        }
        // superscript letters like \u1da6 turn into small capitals: plain letters too, lower case inside a lower-case word
        StringBuilder o = new StringBuilder(java.text.Normalizer.normalize(b, java.text.Normalizer.Form.NFKC));
        for (int i = 0; i < o.length(); i++) {
            int k = SMALL_CAPS.indexOf(o.charAt(i));
            if (k < 0) continue;
            char c = PLAIN_CAPS.charAt(k);
            o.setCharAt(i, i > 0 && Character.isLowerCase(o.charAt(i - 1)) ? Character.toLowerCase(c) : c);
        }
        return o.toString().replaceAll("\\s+", " ").trim();
    }

    /** Category id -> group id. Categories that differ only in quality ("NL | 16K NEDERLAND", "NL | 8K NEDERLAND",
     *  "NL | HD NEDERLAND terugkijken", "NL | SD NEDERLAND") share one group, shown as "NL | NEDERLAND". */
    private Map<String, String> groupOf;
    private Map<String, String> groupName;

    private void groups() throws Exception {
        if (groupOf != null) return;
        JSONArray a = new JSONArray(get("action=get_live_categories"));
        Map<String, String> of = new HashMap<>(), first = new HashMap<>();
        Map<String, Integer> size = new HashMap<>();
        Map<String, String> base = new HashMap<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject c = a.optJSONObject(i);
            String id = c.optString("category_id");
            if (!cats.isEmpty() && !cats.contains(id)) continue;
            String name = tidy(c.optString("category_name"));
            String cc = ccOfCategory(name);
            String b = baseName(name);
            String g = "g:" + cc + "|" + b.toLowerCase(java.util.Locale.ROOT);
            of.put(id, g);
            if (!first.containsKey(g)) first.put(g, name);
            base.put(g, (cc.isEmpty() ? "" : cc + " | ") + b);
            size.put(g, size.containsKey(g) ? size.get(g) + 1 : 1);
        }
        Map<String, String> names = new HashMap<>();
        for (String g : first.keySet()) names.put(g, size.get(g) > 1 ? base.get(g) : first.get(g));
        groupOf = of;
        groupName = names;
    }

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
        String n = tidy(name);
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
        String t = tidy(name + " " + cat).toLowerCase(java.util.Locale.ROOT);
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
        groups();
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
            String cc = ccOf(tidy(name));
            if (cc.isEmpty()) cc = ccOfCategory(tidy(cat));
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
            for (JSONObject s : g) {
                String gid = groupOf.get(s.optString("category_id"));
                if (gid == null) gid = s.optString("category_id");
                if (seen.add(gid)) cs.put(gid);
            }
            ch.put("c", cs);
            ch.put("g", withGuide != null ? 1 : 0);
            // catch-up: a variant the provider marks as archived, else one called "terugkijken" / "catch-up" / "replay"
            JSONObject ar = null;
            for (JSONObject s : g) if ("1".equals(s.optString("tv_archive")) || s.optBoolean("tv_archive", false)) { ar = s; break; }
            if (ar == null) for (JSONObject s : g) if (s.optString("_q").contains("terugkijken")) { ar = s; break; }
            if (ar != null) {
                int days = 0;
                try { days = Integer.parseInt(ar.optString("tv_archive_duration", "0").trim()); } catch (Exception ignored) {}
                ch.put("ar", ar.optString("stream_id")).put("ad", days > 0 ? days : 7);
            }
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
        // some guides list the same evening twice (from two sources): keep one programme at a time
        long lastEnd = -1;
        for (JSONObject o : out) {
            if (o.optLong("s") < lastEnd - 60) continue;
            a.put(o);
            lastEnd = o.optLong("e");
        }
        return a;
    }
}
