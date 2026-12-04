package com.horizon.home;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.view.KeyEvent;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Car: voice commands. Opened by the microphone button (top bar and floating bar) or the voice
 * button on the steering wheel. Listens once through the phone's/head unit's speech recogniser and
 * does what was said:
 *
 *   "(navigatie) navigeer naar <adres>"      Google Maps route
 *   "(navigatie) speel <muziek>"             the music app plays it
 *   "(navigatie) open <app | film | serie>"  the app, or the title in Nuvio
 *   "(navigatie) volume harder / zachter / dempen", "pauze", "volgende", "vorige"
 *   "(navigatie) neem op" / "ophangen"       answer or end a phone call
 *   "zet NPO 1 op", "zender RTL 4", "kijk ESPN" the channel in the TV guide (TV and car)
 *
 * English works too ("navigate to", "play", "open", "louder", "answer").
 */
public class VoiceActivity extends Activity {
    private static final int REQ_SPEECH = 1, REQ_PHONE = 2;
    private String pendingCall;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        listen();
    }

    private void listen() {
        boolean en = L.english(this);
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, en ? "en-GB" : "nl-NL")
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, en ? (V.isTv(this) ? "Say: channel BBC One, open Netflix, watch <film>, louder" : "Say: navigate to…, play…, open…, louder, answer")
                        : (V.isTv(this) ? "Zeg: zet NPO 1 op, open Netflix, kijk <film>, harder, pauze"
                                : "Zeg: navigeer naar…, speel…, open…, harder, neem op"));
        try {
            startActivityForResult(i, REQ_SPEECH);
        } catch (Exception e) {
            Toast.makeText(this, en ? "No speech recognition on this device (install the Google app)"
                    : "Geen spraakherkenning op dit apparaat (installeer de Google-app)", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_SPEECH) return;
        ArrayList<String> said = data != null ? data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS) : null;
        if (res != RESULT_OK || said == null || said.isEmpty()) { finish(); return; }
        for (String s : said) if (handle(s)) { if (pendingCall == null) finish(); return; }
        // TV: anything else goes to Google's own search/assistant, so the remote's mic keeps that too
        if (V.isTv(this)) {
            for (String act : new String[] {Intent.ACTION_WEB_SEARCH, "android.search.action.GLOBAL_SEARCH"}) {
                try {
                    startActivity(new Intent(act).putExtra(android.app.SearchManager.QUERY, said.get(0))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    finish(); return;
                } catch (Exception ignored) {}
            }
        }
        Toast.makeText(this, (L.english(this) ? "Didn't get that: " : "Niet begrepen: ") + said.get(0), Toast.LENGTH_LONG).show();
        finish();
    }

    /** Does what [text] says; false when it isn't a command. */
    boolean handle(String text) {
        String t = text.toLowerCase(Locale.ROOT).trim().replaceAll("[.!?]+$", "");
        t = t.replaceFirst("^(hey |hallo |oké |ok )?(navigatie|navigation)[ ,]*", "").trim();
        String rest;
        if ((rest = after(t, "navigeer naar", "navigeren naar", "rijd naar", "rij naar", "breng me naar", "route naar", "navigate to", "drive to", "take me to")) != null) {
            navigate(rest); return true;
        }
        if (t.matches("(volume )?(harder|hoger|omhoog|luider|louder|volume up|turn it up)( zetten)?")) {
            for (int k = 0; k < 2; k++) CarButtons.volume(this, AudioManager.ADJUST_RAISE);
            CarButtons.flash(this); return true;
        }
        if (t.matches("(volume )?(zachter|lager|omlaag|softer|quieter|volume down|turn it down)( zetten)?")) {
            for (int k = 0; k < 2; k++) CarButtons.volume(this, AudioManager.ADJUST_LOWER);
            CarButtons.flash(this); return true;
        }
        if (t.matches("(volume )?(dempen|demp|stil|geluid uit|mute)|unmute|geluid aan")) {
            CarButtons.volume(this, AudioManager.ADJUST_TOGGLE_MUTE); return true;
        }
        if (t.matches("(pauze|pauzeer|stop|pause|hervat|verder|resume|afspelen)")) { CarButtons.mediaKey(this, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); return true; }
        if (t.matches("(volgende|volgend nummer|skip|next)( nummer| song)?")) { CarButtons.mediaKey(this, KeyEvent.KEYCODE_MEDIA_NEXT); return true; }
        if (t.matches("(vorige|vorig nummer|previous)( nummer| song)?")) { CarButtons.mediaKey(this, KeyEvent.KEYCODE_MEDIA_PREVIOUS); return true; }
        if (t.matches("(neem op|opnemen|aannemen|neem het op|beantwoord|answer|pick up)( de telefoon| het gesprek| the call)?")) { call("answer"); return true; }
        if (t.matches("(ophangen|hang op|leg neer|gesprek beëindigen|hang up|end call)( de telefoon| het gesprek)?")) { call("end"); return true; }
        // TV channels: "zet NPO 1 op", "zender RTL 4", "schakel naar ESPN", "kijk Nick Jr"
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^zet (.+) op$").matcher(t);
        if (m.find()) { channel(m.group(1)); return true; }
        if ((rest = after(t, "zender", "kanaal", "schakel naar", "schakel over naar", "zap naar", "switch to", "channel")) != null) { channel(rest); return true; }
        if ((rest = after(t, "kijk", "kijken naar", "watch", "zet")) != null && !rest.startsWith("op ") && looksLikeChannel(rest)) { channel(rest); return true; }
        if ((rest = after(t, "speel", "play", "zet op", "luister naar", "listen to")) != null) { play(rest); return true; }
        if ((rest = after(t, "open", "start", "kijk", "kijken naar", "watch")) != null) { open(rest); return true; }
        return false;
    }

    private static boolean looksLikeChannel(String w) {
        return w.matches(".*\\b(npo|rtl|sbs|veronica|net ?5|ziggo|espn|nick|nickelodeon|disney|discovery|national geographic|bbc|cnn|eurosport|viaplay|comedy central|tlc|vtm|canvas|videoland|kanaal|zender|tv)\\b.*")
                || w.matches(".*\\d.*");
    }

    /** Opens the TV guide on that channel and starts it. */
    private void channel(String name) {
        String n = name.replaceFirst("^(de |het )?(zender |kanaal )?", "").trim();
        startActivity(new Intent(this, GuideActivity.class)
                .setData(Uri.parse("horizon://guide?name=" + Uri.encode(n)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static String after(String t, String... starts) {
        for (String s : starts) if (t.startsWith(s + " ")) { String r = t.substring(s.length()).trim(); return r.isEmpty() ? null : r; }
        return null;
    }

    // ---- navigeer naar

    private void navigate(String where) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(where) + "&mode=d"));
        if (Apps.start(this, i)) return;
        Apps.start(this, new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(where))));
    }

    // ---- speel <muziek>

    private void play(String what) {
        Intent i = new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(android.app.SearchManager.QUERY, what)
                .putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*");
        // the music app you used last, if it can do this
        String last = U.prefs(this).getString("voice_music", "");
        if (!last.isEmpty() && Apps.start(this, new Intent(i).setPackage(last))) return;
        List<android.content.pm.ResolveInfo> ri = getPackageManager().queryIntentActivities(i, 0);
        if (!ri.isEmpty()) {
            String pkg = ri.get(0).activityInfo.packageName;
            for (android.content.pm.ResolveInfo r : ri) {
                String p = r.activityInfo.packageName;
                if (p.contains("spotify") || p.contains("music") || p.contains("deezer")) { pkg = p; break; }
            }
            if (Apps.start(this, new Intent(i).setPackage(pkg))) { U.prefs(this).edit().putString("voice_music", pkg).apply(); return; }
        }
        // no app takes voice searches: YouTube Music search
        if (!Apps.start(this, new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=" + Uri.encode(what)))))
            Toast.makeText(this, L.english(this) ? "No music app found" : "Geen muziek-app gevonden", Toast.LENGTH_LONG).show();
    }

    // ---- open <app | film | serie>

    private void open(String what) {
        String w = what.replaceFirst("^(de |het |een |the )", "").replaceFirst("^(film|serie|series|movie|show|app) ", "").trim();
        // an installed app with that name
        String best = null;
        android.content.pm.PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(main, 0)) {
            String l = String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT);
            if (l.equals(w)) { best = r.activityInfo.packageName; break; }
            if (best == null && (l.startsWith(w) || w.startsWith(l)) && Math.min(l.length(), w.length()) >= 3) best = r.activityInfo.packageName;
        }
        if (best != null && !what.matches("^(de |het |een |the )?(film|serie|series|movie|show) .*")) { Apps.launchPackage(this, best); return; }
        // a film or series: find it on TMDB and open it in Nuvio
        final String q = w;
        final String key = Streaming.tmdbKey(this);
        if (key.isEmpty()) { nuvioSearch(q); return; }
        pendingCall = "tmdb";   // keep this screen open while we look it up
        U.IO.execute(() -> {
            Nuvio.Item it = null;
            try {
                JSONObject o = new JSONObject(Http.get("https://api.themoviedb.org/3/search/multi?api_key=" + key
                        + "&language=nl-NL&query=" + Uri.encode(q)));
                JSONArray r = o.optJSONArray("results");
                if (r != null) for (int i = 0; i < r.length(); i++) {
                    JSONObject x = r.optJSONObject(i);
                    String mt = x.optString("media_type");
                    if (!"movie".equals(mt) && !"tv".equals(mt)) continue;
                    it = new Nuvio.Item();
                    it.type = "tv".equals(mt) ? "series" : "movie";
                    it.tmdbId = x.optLong("id");
                    it.title = x.optString("tv".equals(mt) ? "name" : "title");
                    break;
                }
            } catch (Exception ignored) {}
            final Nuvio.Item found = it;
            U.MAIN.post(() -> {
                if (found != null) Streaming.open(this, found); else nuvioSearch(q);
                finish();
            });
        });
    }

    private void nuvioSearch(String q) {
        // Nuvio has no search link: open it with the title on the clipboard, ready to paste
        try {
            android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("zoek", q));
        } catch (Throwable ignored) {}
        Apps.launchPackage(this, U.nuvio(this));
        Toast.makeText(this, (L.english(this) ? "Search in Nuvio for: " : "Zoek in Nuvio naar: ") + q, Toast.LENGTH_LONG).show();
    }

    // ---- neem op / ophangen

    private void call(String what) {
        if (checkSelfPermission(android.Manifest.permission.ANSWER_PHONE_CALLS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingCall = what;
            requestPermissions(new String[] {android.Manifest.permission.ANSWER_PHONE_CALLS}, REQ_PHONE);
            return;
        }
        doCall(what);
    }

    @SuppressWarnings("MissingPermission")
    private void doCall(String what) {
        try {
            android.telecom.TelecomManager tm = getSystemService(android.telecom.TelecomManager.class);
            if ("answer".equals(what)) tm.acceptRingingCall();
            else if (android.os.Build.VERSION.SDK_INT >= 28) tm.endCall();
        } catch (Throwable e) {
            // the head unit's own phone app handles the call: the headset key answers / ends it there
            CarButtons.mediaKey(this, KeyEvent.KEYCODE_HEADSETHOOK);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_PHONE) {
            String w = pendingCall;
            pendingCall = null;
            if (res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) doCall(w);
            else CarButtons.mediaKey(this, KeyEvent.KEYCODE_HEADSETHOOK);
            finish();
        }
    }
}
