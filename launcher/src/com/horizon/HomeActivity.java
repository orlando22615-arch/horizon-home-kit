package com.horizon.home;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Horizon Home, Veil-style: artwork (or a living XGIMI scene) fills the wall, a calm hero tells you
 * what's next, and three pill rows hold Continue watching, Nuvio's streaming services and your apps.
 */
public class HomeActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static float EDGE = 64;
    /** Where the rows start on the left (room for the focus ring to grow). */
    private static final float ROW_LEFT = 22;
    /** Backdrops sit under a dark shade and drift slowly: 1280 px wide looks the same and uses half the memory of 1920. */
    static final int WALL_W = 1280;

    private SharedPreferences prefs;
    private FrameLayout root, ui;
    private String mode;
    private ScenePlayer player;
    private HeroWall wall;
    private Shade shade;

    // top bar
    private TextView clock, weatherText, privacyText, memText;
    private FrameLayout memBar;
    private View memFill;
    private final Runnable memTick = new Runnable() {
        @Override public void run() {
            updateMemory();
            if (started) U.MAIN.postDelayed(this, 15000);
        }
    };
    private Icon weatherIcon, wifiIcon, privacyIcon;

    // hero
    private LinearLayout hero;
    private TextView heroLabel, heroTitle, heroLine, heroRemaining;
    private ImageView heroLogo;
    private LinearLayout heroProgRow;
    private View heroProgFill;
    private Object heroKey;
    private int heroToken;

    // rows
    private LinearLayout cwBlock, cwRow, svcRow, appsRow;
    private TextView cwCount, cwTonight;
    private int defaultFocusId = View.NO_ID;
    private boolean firstFocusDone;

    // data
    private List<Apps.App> apps = new ArrayList<>();
    private Nuvio.Result nuvio;
    private long nuvioAt;
    private final List<Nuvio.Item> cwItems = new ArrayList<>();

    // state
    private boolean ambient, started, coldStart = true, swallowUp, receiversOn;
    private long lastInput = System.currentTimeMillis();
    private ConnectivityManager.NetworkCallback netCb;
    private View gifHost;
    private AnimatedImageDrawable gifPlaying;

    private final Runnable idleTick = new Runnable() {
        @Override public void run() {
            if (!started) return;
            int mins = prefs.getInt(U.P_AMBIENT_MIN, 3);
            // No ambient mode on a car screen: the speedometer and the map must stay in view.
            if (!ambient && mins > 0 && V.isTv(HomeActivity.this) && System.currentTimeMillis() - lastInput > mins * 60000L) enterAmbient();
            U.MAIN.postDelayed(this, 10000);
        }
    };

    private final Runnable resumeWall = () -> { if (started && !ambient && wall != null) wall.resume(); };

    private final BroadcastReceiver timeRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); }
    };
    private final BroadcastReceiver pkgRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };

    // ================================================================== lifecycle

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        U.init(this);
        V.init(this);
        prefs = U.prefs(this);
        applyIntentExtras(getIntent());
        prefs.registerOnSharedPreferenceChangeListener(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(V.BG);
        setContentView(root);
        getWindow().setBackgroundDrawable(null); // root paints the background; skip one full-screen fill per frame
        V.unclipAll(root);
        askPermissions();
        build();
        loadApps();
        Img.trim(this);
    }

    @Override protected void onStart() {
        super.onStart();
        started = true;
        lastInput = System.currentTimeMillis();
        registerReceivers();
        updateClock();
        updateNetwork();
        updatePrivacy();
        loadWeather();
        startDashboard();
        if (navCard != null) { MapsNav.listen(this::updateNav); updateNav(); }
        if (fmBox != null) { MapsNav.listenFm(this::updateFm); updateFm(); autoStartFm(); }
        startCompassSensor();
        if (NextDnsStats.configured(this)) U.IO.execute(() -> { NextDnsStats.load(getApplicationContext()); U.MAIN.post(this::updatePrivacy); });
        startBackground();
        U.MAIN.removeCallbacks(idleTick);
        U.MAIN.postDelayed(idleTick, 10000);
        U.MAIN.removeCallbacks(memTick);
        U.MAIN.post(memTick);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!V.isTv(this)) { CarButtons.horizonOnScreen(true); paintMute(); }
        lastInput = System.currentTimeMillis();
        if (System.currentTimeMillis() - nuvioAt > 45000) loadNuvio();
        if (V.isTv(this)) U.MAIN.postDelayed(this::offerHome, 1500);
    }

    private boolean homeOffered;

    /**
     * TV: after a (re)install Android may not open Horizon on Home, or has forgotten the Home-button
     * link. Offer once per start to set it up again (through the device's network-debugging port).
     */
    private void offerHome() {
        if (homeOffered || isFinishing() || !hasWindowFocus()) return;
        if (SettingsActivity.isHome(this) && SettingsActivity.linked(this)) return;
        homeOffered = true;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(L.t(this, "Make Horizon your home screen?"))
                .setMessage(L.t(this, "Switches Google's home off (it stays installed) and makes the Home button open Horizon."))
                .setPositiveButton(L.t(this, "Yes"), (d, w) -> {
                    Toast.makeText(this, L.t(this, "Working\u2026"), Toast.LENGTH_SHORT).show();
                    U.IO.execute(() -> {
                        final String out = AdbLocal.exec(getApplicationContext(), SettingsActivity.makeHomeCmd(this));
                        U.MAIN.post(() -> Toast.makeText(this, L.t(this, out != null ? "Done"
                                : "waiting".equals(AdbLocal.state) ? "Allow the network debugging prompt on screen, then try again"
                                : "Couldn't reach the projector's debugging port. Turn on network debugging in Developer options."),
                                Toast.LENGTH_LONG).show());
                    });
                })
                .setNegativeButton(L.t(this, "Cancel"), null)
                .show();
    }

    @Override protected void onPause() {
        super.onPause();
        if (!V.isTv(this)) CarButtons.horizonOnScreen(false);
    }

    @Override protected void onStop() {
        super.onStop();
        started = false;
        if (player != null) player.stop();
        if (wall != null) wall.pause();
        stopGif();
        U.MAIN.removeCallbacks(idleTick);
        U.MAIN.removeCallbacks(memTick);
        U.MAIN.removeCallbacks(resumeWall);
        unregisterReceivers();
        stopDashboard();
        MapsNav.listen(null);
        MapsNav.listenFm(null);
        stopCompassSensor();
        if (ambient) exitAmbient(false);
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_UI_HIDDEN) {
            // Home is out of sight (a film is playing): hand back cached pictures and animations.
            Img.clear();
            stopGif();
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (wifiCb != null) try { getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(wifiCb); } catch (Throwable ignored) {}
        prefs.unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyIntentExtras(intent);
        if (ambient) exitAmbient(true);
        focusDefault();
    }

    @Override public void onBackPressed() {
        if (ambient) { exitAmbient(true); return; }
        View f = getCurrentFocus();
        if (f != null && f.getId() != defaultFocusId) focusDefault(); else if (V.isTv(this)) enterAmbient();
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        lastInput = System.currentTimeMillis();
        if (ambient) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                int k = e.getKeyCode();
                if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(e);
                exitAmbient(true);
                swallowUp = true;
            }
            return true;
        }
        if (swallowUp && e.getAction() == KeyEvent.ACTION_UP) { swallowUp = false; return true; }
        // the remote's microphone / search button (when the system lets it through) starts Horizon's voice commands
        int vk = e.getKeyCode();
        if (vk == KeyEvent.KEYCODE_SEARCH || vk == KeyEvent.KEYCODE_VOICE_ASSIST || vk == KeyEvent.KEYCODE_ASSIST) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) startVoice();
            return true;
        }
        if (wall != null && e.getAction() == KeyEvent.ACTION_DOWN) {
            wall.pause();
            U.MAIN.removeCallbacks(resumeWall);
            U.MAIN.postDelayed(resumeWall, 1500);
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean swallowTouch;

    /**
     * Touch screens (car units, tablets). Keys alone kept the idle timer running, so ambient mode
     * started while someone was tapping. In ambient mode the cards are invisible but still there:
     * the first touch only wakes the screen and is not passed on, so it cannot open a hidden card.
     */
    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        lastInput = System.currentTimeMillis();
        int a = e.getActionMasked();
        if (ambient && a == MotionEvent.ACTION_DOWN) { exitAmbient(true); swallowTouch = true; }
        if (swallowTouch) {
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) swallowTouch = false;
            return true;
        }
        if (wall != null && a == MotionEvent.ACTION_DOWN) {
            wall.pause();
            U.MAIN.removeCallbacks(resumeWall);
            U.MAIN.postDelayed(resumeWall, 1500);
        }
        return super.dispatchTouchEvent(e);
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (key == null || key.startsWith("last_") || key.startsWith("count_") || key.equals("svc")) return;
        if (U.P_MODE.equals(key) || "edge".equals(key) || "theme".equals(key) || "art_colours".equals(key)
                || U.P_BG.equals(key) || (U.P_BG + "_at").equals(key)) {
            V.loadTheme(this);
            if (player != null) player.stop();
            build();
            if (started) startBackground();
            fillRows();
        } else if (U.P_SCENE_SECS.equals(key) || U.P_SCENES_OFF.equals(key) || U.P_LIFT.equals(key) || U.P_SOUND.equals(key)) {
            if (player != null) { player.stop(); configurePlayer(); if (started) player.start(false); }
        } else if (U.P_MAP.equals(key)) {
            if (liveMap != null) liveMap.setSatellite("sat".equals(prefs.getString(U.P_MAP, "street")));
        } else if (U.P_NAME.equals(key) || U.P_GREET.equals(key)) {
            updateTitleName();
            if (heroKey == null) showGreeting();
        } else if (U.P_HERO_FILL.equals(key) || "tmdb_key".equals(key)) {
            loadNuvio();
            fillRows();
        } else if ("ui_lang".equals(key)) {
            recreate();
        } else if (key.startsWith("cat_") || key.startsWith("hide_") || key.startsWith("pin_")) {
            loadApps();
        }
    }

    private void applyIntentExtras(Intent i) {
        if (i == null) return;
        String m = i.getStringExtra("mode");
        if (U.MODE_NUVIO.equals(m) || U.MODE_SCENES.equals(m)) U.prefs(this).edit().putString(U.P_MODE, m).apply();
        String nid = i.getStringExtra("nextdns_id"), nkey = i.getStringExtra("nextdns_key");
        if (nid != null) U.prefs(this).edit().putString("nextdns_id", nid.trim()).apply();
        if (nkey != null) U.prefs(this).edit().putString("nextdns_key", nkey.trim()).apply();
        String os = i.getStringExtra("open_service");
        if (os != null) startActivity(new Intent(this, ServiceActivity.class).putExtra("service", os));
        String tk = i.getStringExtra("tmdb");
        if (tk != null) U.prefs(this).edit().putString("tmdb_key", tk.trim()).apply();
        String nm = i.getStringExtra("name");
        if (nm != null) U.prefs(this).edit().putString(U.P_NAME, nm.trim()).apply();
        String lt = i.getStringExtra("livetv");   // your Live TV addon link (without /manifest.json)
        if (lt != null) U.prefs(this).edit().putString(GuideActivity.P_SRC, lt.trim().replaceAll("/manifest\\.json$", "")).apply();
    }

    private void askPermissions() {
        List<String> need = new ArrayList<>();
        for (String p : new String[] {Manifest.permission.READ_EXTERNAL_STORAGE,
                "com.android.providers.tv.permission.READ_EPG_DATA", "android.permission.READ_TV_LISTINGS"}) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        // Car screen: GPS for the speedometer and the local temperature.
        if (!V.isTv(this) && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (!need.isEmpty()) try { requestPermissions(need.toArray(new String[0]), 7); } catch (Throwable ignored) {}
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (player != null) { player.stop(); configurePlayer(); if (started) player.start(true); }
        loadNuvio();
        if (started) startDashboard();
    }

    // ================================================================== build

    private boolean artMode() { return U.MODE_NUVIO.equals(mode); }

    private void build() {
        mode = U.mode(this);
        EDGE = V.edge(this);
        panel = null; memPanel = null; scrim = null;
        root.removeAllViews();
        root.setBackgroundColor(V.BG);
        player = null;
        wall = null;
        heroKey = null;
        ambient = false;
        V.artAccent = null;

        if (artMode()) {
            wall = new HeroWall(this);
            wall.setDriftMs(24000);
            root.addView(wall, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        } else {
            player = new ScenePlayer(this);
            root.addView(player, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            configurePlayer();
            player.setListener(new ScenePlayer.Listener() {
                @Override public void onScene(Scene s, int index, int count) {
                    if (prefs.getBoolean("art_colours", true)) setAccent(s.accent);
                    if (heroKey == null) showGreeting();
                }
                @Override public void onProgress(float f) {}
            });
        }
        addOwnBackground();
        shade = new Shade(this);
        root.addView(shade, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        shade.set(V.BG, null);

        ui = new FrameLayout(this);
        root.addView(ui, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        buildTopBar();
        if (!V.isTv(this)) { buildCarHome(); return; }

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        ui.addView(col, U.flp(U.MATCH, U.WRAP, Gravity.BOTTOM, 0, 0, 0, 0));
        col.setPadding(0, 0, 0, V.dp(22 + (EDGE - 48) / 2));
        buildHero(col);
        col.addView(space(24));
        buildContinue(col);
        buildServices(col);
        col.addView(space(14));
        buildApps(col);
        showGreeting();
        updateClock();
        updateNetwork();
        updatePrivacy();
        updateMemory();
        loadWeather();
    }

    private static final String MAPS = "com.google.android.apps.maps";

    private void openMaps() {
        if (!Apps.launchPackage(this, MAPS))
            Toast.makeText(this, L.t(this, "Google Maps is not installed on this device"), Toast.LENGTH_LONG).show();
    }

    private View space(float dp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, V.dp(dp)));
        return v;
    }

    // ------------------------------------------------------------------ top bar

    private void buildTopBar() {
        FrameLayout bar = new FrameLayout(this);
        bar.setClipChildren(false);
        ui.addView(bar, U.flp(U.MATCH, V.dp(34), Gravity.TOP, 0, 0, 0, 0));
        topBar = bar;
        ((FrameLayout.LayoutParams) bar.getLayoutParams()).topMargin = V.dp(26 + (EDGE - 48) / 2);
        bar.setPadding(V.dp(EDGE), 0, V.dp(EDGE), 0);

        // Left: Horizon menu pill (customise Home)
        LinearLayout menu = V.pill(this, 34, 12, 12);
        Icon mi = new Icon(this, Icon.ORBIT);
        menu.addView(mi, new LinearLayout.LayoutParams(V.dp(14), V.dp(14)));
        TextView mt = V.text(this, "horizon", 15, 800, V.TEXT);
        // your own name from Settings > Your name, else "horizon" (TV and touch)
        titleName = mt;
        mt.setSingleLine(true);
        mt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mt.setMaxWidth(V.dp(240));
        updateTitleName();
        mt.setLetterSpacing(-0.02f);
        menu.addView(mt, lp(U.WRAP, U.WRAP, 7, 0, 6, 0));
        Icon chev = new Icon(this, Icon.CHEVRON_DOWN);
        menu.addView(chev, new LinearLayout.LayoutParams(V.dp(11), V.dp(11)));
        V.tint(menu, V.TEXT);
        menu.setContentDescription("Customise Home");
        menu.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        LinearLayout left = U.row(this);
        left.addView(menu, new LinearLayout.LayoutParams(U.WRAP, V.dp(34)));
        bar.addView(left, U.flp(U.WRAP, U.WRAP, Gravity.START | Gravity.CENTER_VERTICAL));

        // Centre: clock + weather
        LinearLayout mid = U.row(this);
        clock = V.text(this, "", 17, 400, V.TEXT);
        clock.setLetterSpacing(0.02f);
        mid.addView(clock);
        weatherIcon = new Icon(this, Icon.SUN);
        weatherIcon.setColor(U.alpha(V.TEXT, 0.9f));
        weatherIcon.setVisibility(View.GONE);
        mid.addView(weatherIcon, lp(V.dp(14), V.dp(14), 12, 0, 4, 0));
        weatherText = V.text(this, "", 14, 400, U.alpha(V.TEXT, 0.9f));
        mid.addView(weatherText);
        left.addView(mid, lp(U.WRAP, U.WRAP, 22, 0, 0, 0));

        // Memory: free RAM, refreshed every 15 s (fixed width so updates never re-layout the page)
        final LinearLayout memRow = V.pill(this, 30, 12, 12);
        memText = V.text(this, "", 11, 500, U.alpha(V.TEXT, 0.75f));
        memText.setSingleLine(true);
        memBar = new FrameLayout(this);
        memBar.setBackground(V.shape(0x33FFFFFF, 2, 0));
        memFill = new View(this);
        memFill.setPivotX(0);
        memFill.setBackground(V.shape(V.accent(), 2, 0));
        memBar.addView(memFill, new FrameLayout.LayoutParams(V.dp(36), U.MATCH));
        memRow.addView(memBar, new LinearLayout.LayoutParams(V.dp(36), V.dp(3)));
        memRow.addView(memText, lp(V.dp(74), U.WRAP, 7, 0, 0, 0));
        memRow.setContentDescription("Memory");
        memRow.setOnFocusChangeListener((v, has) -> {
            V.stylePill(memRow, has, 15, null);
            memBar.setBackground(V.shape(has ? 0x33000000 : 0x33FFFFFF, 2, 0));
            U.MAIN.removeCallbacks(openMem);
            if (has) U.MAIN.postDelayed(openMem, 200); else hideMem();
        });
        memRow.setOnClickListener(v -> { if (V.isTv(this)) freeUpMemory(); else carFreeUp(); });

        // Right: privacy pill + HDMI, Wi-Fi, projector settings
        LinearLayout right = U.row(this);
        right.setClipChildren(false);
        LinearLayout priv = V.pill(this, 30, 12, 14);
        privacyIcon = new Icon(this, Icon.SHIELD);
        priv.addView(privacyIcon, new LinearLayout.LayoutParams(V.dp(13), V.dp(13)));
        privacyText = V.text(this, "", 10, 500, V.TEXT);
        priv.addView(privacyText, lp(U.WRAP, U.WRAP, 8, 0, 0, 0));
        priv.setOnClickListener(v -> {
            if (V.isTv(this)) Toast.makeText(this, privacyMessage(), Toast.LENGTH_LONG).show();
            else carAdBlock();
        });
        priv.setOnFocusChangeListener((v, has) -> {
            V.stylePill(priv, has, 15, null);
            U.MAIN.removeCallbacks(openPanel);
            if (has) U.MAIN.postDelayed(openPanel, 200); else hidePanel();
        });
        V.tint(priv, V.TEXT);
        right.addView(memRow, lp(U.WRAP, V.dp(30), 0, 0, 9, 0));
        right.addView(priv);
        right.addView(roundButton(Icon.MIC, "Spraak", v -> startVoice()), lp(V.dp(30), V.dp(30), 9, 0, 0, 0));
        right.addView(roundButton(Icon.HDMI, "HDMI", v -> openHdmi()), lp(V.dp(30), V.dp(30), 9, 0, 0, 0));
        wifiIcon = new Icon(this, Icon.WIFI);
        View wifi = V.iconButton(this, wifiIcon, "Wi-Fi");
        wifi.setOnClickListener(v -> openSetting(Settings.ACTION_WIFI_SETTINGS));
        right.addView(wifi, lp(V.dp(30), V.dp(30), 9, 0, 0, 0));
        right.addView(roundButton(Icon.GEAR, "Projector settings", v -> openProjectorSettings()), lp(V.dp(30), V.dp(30), 9, 0, 0, 0));
        bar.addView(right, U.flp(U.WRAP, U.WRAP, Gravity.END | Gravity.CENTER_VERTICAL));
        if (!V.isTv(this)) {
            // Car: no top bar, the map runs to the top. Only the name stays, centred over the map
            // (tap: Horizon settings). Clock, weather, memory, ad blocking and Wi-Fi are left out.
            mid.setVisibility(View.GONE);
            right.setVisibility(View.GONE);
            // The name, then the three button groups spread over the width up to the clock on the right.
            FrameLayout.LayoutParams ll = U.flp(U.MATCH, U.WRAP, Gravity.START | Gravity.CENTER_VERTICAL);
            ll.rightMargin = V.dp(230);
            left.setLayoutParams(ll);
            left.setClickable(true);   // a tap between or just around the buttons must not open Google Maps underneath
            left.setPadding(0, V.dp(10), 0, V.dp(10));
            left.setMinimumHeight(V.dp(70));
            menu.setBackground(V.shape(0x99121A24, 22, 0x33FFFFFF));
            menu.getLayoutParams().height = V.dp(44);
            FrameLayout.LayoutParams bl = (FrameLayout.LayoutParams) bar.getLayoutParams();
            bl.topMargin = V.dp(10);
            bl.height = V.dp(70);   // buttons 48 dp with a tap-catching margin above and below
            bar.setPadding(V.dp(14), 0, V.dp(14), 0);
            addCarControls(left);
            addWifiHint();
        }
    }

    // ------------------------------------------------------------------ privacy panel (NextDNS)

    private LinearLayout panel;
    private View scrim, topBar;
    private final Runnable openPanel = this::showPanel;

    private void showPanel() {
        if (panel == null) {
            panel = U.col(this);
            panel.setPadding(V.dp(16), V.dp(16), V.dp(16), V.dp(16));
            panel.setBackground(V.shape(U.alpha(U.mix(V.BG, 0xFFFFFFFF, 0.16f), 0.98f), 20, 0x40FFFFFF));
            FrameLayout.LayoutParams lp = U.flp(V.dp(330), U.WRAP, Gravity.TOP | Gravity.END);
            lp.topMargin = V.dp(26 + (EDGE - 48) / 2 + 34 + 8);
            lp.rightMargin = V.dp(EDGE + 3 * 39);
            if (scrim == null) {
                scrim = new View(this);
                scrim.setBackgroundColor(0x8C000000);
                scrim.setAlpha(0f);
                ui.addView(scrim, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            }
            ui.addView(panel, lp);
            panel.setAlpha(0f);
        }
        scrim.bringToFront();
        topBar.bringToFront();
        panel.bringToFront();
        scrim.animate().cancel();
        scrim.animate().alpha(1f).setDuration(200).start();
        fillPanel(NextDnsStats.cached());
        panel.animate().cancel();
        panel.setTranslationY(-V.dpf(12));
        panel.animate().alpha(1f).translationY(0).setDuration(200).withLayer().start();
        if (NextDnsStats.configured(this)) {
            U.IO.execute(() -> {
                final NextDnsStats.Stats st = NextDnsStats.load(getApplicationContext());
                U.MAIN.post(() -> { if (panel != null && panel.getAlpha() > 0) fillPanel(st); updatePrivacy(); });
            });
        }
    }

    // ------------------------------------------------------------------ memory panel

    private LinearLayout memPanel;
    private final Runnable openMem = this::showMem;

    private void showMem() {
        if (memPanel == null) {
            memPanel = U.col(this);
            memPanel.setPadding(V.dp(16), V.dp(16), V.dp(16), V.dp(16));
            memPanel.setBackground(V.shape(U.alpha(U.mix(V.BG, 0xFFFFFFFF, 0.16f), 0.98f), 20, 0x40FFFFFF));
            FrameLayout.LayoutParams lp = U.flp(V.dp(330), U.WRAP, Gravity.TOP | Gravity.END);
            lp.topMargin = V.dp(26 + (EDGE - 48) / 2 + 34 + 8);
            lp.rightMargin = V.dp(EDGE + 3 * 39);
            if (scrim == null) {
                scrim = new View(this);
                scrim.setBackgroundColor(0x8C000000);
                scrim.setAlpha(0f);
                ui.addView(scrim, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            }
            ui.addView(memPanel, lp);
            memPanel.setAlpha(0f);
        }
        scrim.bringToFront();
        topBar.bringToFront();
        memPanel.bringToFront();
        fillMem(MemStats.cached(), null);
        scrim.animate().cancel();
        scrim.animate().alpha(1f).setDuration(200).start();
        memPanel.animate().cancel();
        memPanel.setTranslationY(-V.dpf(12));
        memPanel.animate().alpha(1f).translationY(0).setDuration(200).withLayer().start();
        memLoading = true;
        U.IO.execute(() -> {
            final MemStats.Stats st = MemStats.load(getApplicationContext(), false);
            U.MAIN.post(() -> { memLoading = false; if (memPanel != null && memPanel.getAlpha() > 0) fillMem(st, null); });
        });
        U.MAIN.postDelayed(() -> {
            if (memLoading && "waiting".equals(AdbLocal.state) && memPanel != null && memPanel.getAlpha() > 0) {
                MemStats.Stats w = new MemStats.Stats();
                w.noPermission = true;
                MemStats.Stats c = MemStats.cached();
                if (c != null) { w.totalKb = c.totalKb; w.availKb = c.availKb; }
                fillMem(c == null ? null : w, null);
                if (c == null) fillMem(w, null);
            }
        }, 1500);
    }

    private void hideMem() {
        if (scrim != null) { scrim.animate().cancel(); scrim.animate().alpha(0f).setDuration(120).start(); }
        if (memPanel != null) memPanel.animate().alpha(0f).translationY(-V.dpf(12)).setDuration(120).withLayer().start();
    }

    private boolean freeing, memLoading;

    private void freeUpMemory() {
        if (freeing) return;
        freeing = true;
        if (memPanel != null) fillMem(MemStats.cached(), "Closing background apps\u2026");
        U.IO.execute(() -> {
            final long freed = MemStats.freeUp(getApplicationContext());
            final MemStats.Stats st = MemStats.cached();
            U.MAIN.post(() -> {
                freeing = false;
                updateMemory();
                if (memPanel != null && memPanel.getAlpha() > 0) fillMem(st, freed > 1024 ? "Freed " + MemStats.mb(freed) : "Nothing more to free right now");
            });
        });
    }

    private void fillMem(MemStats.Stats st, String note) {
        memPanel.removeAllViews();
        LinearLayout head = U.row(this);
        LinearLayout ht = U.col(this);
        ht.addView(V.text(this, "Memory", 13, 800, V.TEXT));
        String sub = st == null ? "Checking\u2026" : MemStats.mb(st.availKb) + " free of " + MemStats.mb(st.totalKb);
        ht.addView(V.dim(V.text(this, sub, 9, 500, V.TEXT), 0.7f), lp(U.WRAP, U.WRAP, 0, 2, 0, 0));
        head.addView(ht, new LinearLayout.LayoutParams(0, U.WRAP, 1f));
        memPanel.addView(head);
        if (st != null) {
            FrameLayout track = new FrameLayout(this);
            track.setBackground(V.shape(0x33FFFFFF, 3, 0));
            View fill = new View(this);
            float used = 1f - st.availKb / (float) Math.max(1, st.totalKb);
            fill.setBackground(V.shape(used > 0.85f ? 0xFFFF6B5C : V.accent(), 3, 0));
            track.addView(fill, new FrameLayout.LayoutParams(Math.round(V.dp(298) * used), U.MATCH));
            memPanel.addView(track, lp(U.MATCH, V.dp(5), 0, 10, 0, 0));
        }
        if (st != null && st.noPermission) {
            String msg;
            if ("waiting".equals(AdbLocal.state)) msg = "On screen now: \u201cAllow network debugging?\u201d \u2014 tick Always allow and choose Allow. Horizon only uses it to read memory and close background apps.";
            else if ("denied".equals(AdbLocal.state)) msg = "Permission was declined. Open this again to get the prompt back.";
            else msg = "Network debugging is off on the projector, so per-app memory can't be read. Turn it on in Developer options to see it here.";
            memPanel.addView(V.dim(V.text(this, msg, 10, 500, V.TEXT), 0.8f), lp(U.MATCH, U.WRAP, 0, 12, 0, 0));
        } else if (st != null) {
            memPanel.addView(V.dim(V.caps(this, "Using the most", 8, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 14, 0, 6));
            long max = st.apps.isEmpty() ? 1 : st.apps.get(0).kb;
            int shown = 0;
            for (MemStats.App a : st.apps) {
                if (shown >= 7) break;
                shown++;
                LinearLayout r = U.row(this);
                TextView n = V.text(this, a.label + (a.self ? " (this home screen)" : ""), 10, 600, V.TEXT);
                V.ellipsize(n);
                r.addView(n, new LinearLayout.LayoutParams(0, U.WRAP, 1f));
                FrameLayout bar = new FrameLayout(this);
                View f = new View(this);
                f.setBackground(V.shape(a.system ? 0x59FFFFFF : V.accent(), 2, 0));
                bar.addView(f, new FrameLayout.LayoutParams(Math.max(V.dp(2), Math.round(V.dp(60) * a.kb / (float) max)), U.MATCH));
                r.addView(bar, lp(V.dp(60), V.dp(4), 8, 0, 8, 0));
                TextView mbv = V.dim(V.text(this, MemStats.mb(a.kb), 10, 500, V.TEXT), 0.75f);
                mbv.setGravity(Gravity.END);
                r.addView(mbv, new LinearLayout.LayoutParams(V.dp(52), U.WRAP));
                memPanel.addView(r, lp(U.MATCH, U.WRAP, 0, 3, 0, 3));
            }
        }
        String foot = note != null ? note : "OK closes background apps you aren't using \u00b7 grey = Android itself";
        memPanel.addView(V.dim(V.text(this, foot, 8.5f, 500, V.TEXT), note != null ? 0.9f : 0.5f), lp(U.WRAP, U.WRAP, 0, 12, 0, 0));
    }

    private void hidePanel() {
        if (scrim != null) { scrim.animate().cancel(); scrim.animate().alpha(0f).setDuration(120).start(); }
        if (panel != null) panel.animate().alpha(0f).translationY(-V.dpf(12)).setDuration(120).withLayer().start();
    }

    private void fillPanel(NextDnsStats.Stats st) {
        panel.removeAllViews();
        boolean on = nextDnsOn();
        LinearLayout head = U.row(this);
        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(V.shape(V.GLASS_STRONG, 8, 0));
        Icon sh = new Icon(this, on ? Icon.SHIELD : Icon.SHIELD_OFF);
        sh.setColor(V.TEXT);
        badge.addView(sh, U.flp(V.dp(15), V.dp(15), Gravity.CENTER));
        head.addView(badge, new LinearLayout.LayoutParams(V.dp(30), V.dp(30)));
        LinearLayout ht = U.col(this);
        ht.addView(V.text(this, "NextDNS", 13, 800, V.TEXT));
        ht.addView(V.dim(V.text(this, "Encrypted DNS \u00b7 DNS-over-TLS", 8.5f, 500, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 2, 0, 0));
        head.addView(ht, new LinearLayout.LayoutParams(0, U.WRAP, 1f));
        ((LinearLayout.LayoutParams) ht.getLayoutParams()).leftMargin = V.dp(10);
        TextView chip = V.caps(this, on ? "Active" : "Off", 8, on ? V.INK : U.alpha(V.TEXT, 0.75f));
        chip.setPadding(V.dp(8), V.dp(3), V.dp(8), V.dp(3));
        chip.setBackground(V.shape(on ? V.accent() : 0x1FFFFFFF, 10, 0));
        head.addView(chip);
        panel.addView(head);

        if (st == null) {
            panel.addView(V.dim(V.text(this, NextDnsStats.configured(this) ? "Loading today's numbers\u2026" : "Add your NextDNS API key to see what's being blocked.", 10, 500, V.TEXT), 0.75f), lp(U.WRAP, U.WRAP, 0, 12, 0, 0));
            return;
        }
        if (st.error != null) {
            panel.addView(V.dim(V.text(this, "Couldn't reach NextDNS right now.", 10, 500, V.TEXT), 0.75f), lp(U.WRAP, U.WRAP, 0, 12, 0, 0));
            return;
        }
        java.text.NumberFormat nf = java.text.NumberFormat.getIntegerInstance();
        panel.addView(V.text(this, nf.format(st.blocked) + " trackers stopped at the door.", 14, 800, V.TEXT), lp(U.WRAP, U.WRAP, 0, 12, 0, 0));
        TextView body = V.dim(V.text(this, "Every lookup your projector makes is encrypted and filtered before it leaves the house. Ads and trackers never get an answer.", 9, 500, V.TEXT), 0.7f);
        body.setLineSpacing(V.dpf(2), 1f);
        panel.addView(body, lp(U.MATCH, U.WRAP, 0, 6, 0, 0));

        LinearLayout boxes = U.row(this);
        long pct = st.total > 0 ? Math.round(st.blocked * 100.0 / st.total) : 0;
        boxes.addView(statBox(nf.format(st.blocked), "Blocked", true), new LinearLayout.LayoutParams(0, U.WRAP, 1f));
        boxes.addView(statBox(nf.format(st.total), "Lookups", false), lp(0, U.WRAP, 8, 0, 0, 0));
        ((LinearLayout.LayoutParams) boxes.getChildAt(1).getLayoutParams()).weight = 1f;
        boxes.addView(statBox(pct + "%", "Blocked %", false), lp(0, U.WRAP, 8, 0, 0, 0));
        ((LinearLayout.LayoutParams) boxes.getChildAt(2).getLayoutParams()).weight = 1f;
        panel.addView(boxes, lp(U.MATCH, U.WRAP, 0, 12, 0, 0));

        if (!st.topBlocked.isEmpty()) {
            panel.addView(V.dim(V.caps(this, "Most blocked \u00b7 24 h", 8, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 14, 0, 6));
            for (String[] d : st.topBlocked) {
                LinearLayout r = U.row(this);
                View dot = new View(this);
                dot.setBackground(V.shape(V.accent(), 3, 0));
                r.addView(dot, new LinearLayout.LayoutParams(V.dp(5), V.dp(5)));
                TextView dn = V.text(this, d[0], 10, 600, V.TEXT);
                V.ellipsize(dn);
                r.addView(dn, lp(0, U.WRAP, 8, 0, 8, 0));
                ((LinearLayout.LayoutParams) dn.getLayoutParams()).weight = 1f;
                r.addView(V.dim(V.text(this, d[1], 10, 500, V.TEXT), 0.7f));
                panel.addView(r, lp(U.MATCH, U.WRAP, 0, 3, 0, 3));
            }
        }

        panel.addView(V.dim(V.caps(this, "This week", 8, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 14, 0, 4));
        LinearLayout wk = U.row(this);
        wk.setGravity(Gravity.BOTTOM);
        LinearLayout wl = U.col(this);
        LinearLayout big = U.row(this);
        big.setGravity(Gravity.BOTTOM);
        TextView n = V.text(this, nf.format(st.weekBlocked), 16, 800, V.accent());
        big.addView(n);
        big.addView(V.dim(V.text(this, " blocked", 9, 500, V.TEXT), 0.7f));
        wl.addView(big);
        if (st.topWeek != null) wl.addView(V.dim(V.text(this, "Top: " + st.topWeek, 8.5f, 500, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 3, 0, 0));
        wk.addView(wl, new LinearLayout.LayoutParams(0, U.WRAP, 1f));
        long max = 1;
        for (long x : st.week) max = Math.max(max, x);
        LinearLayout bars = U.row(this);
        bars.setGravity(Gravity.BOTTOM);
        for (int i = 0; i < 7; i++) {
            View b = new View(this);
            b.setBackground(V.shape(i == 6 ? V.accent() : 0x40FFFFFF, 2, 0));
            int h = Math.max(V.dp(2), Math.round(V.dp(26) * st.week[i] / (float) max));
            bars.addView(b, lp(V.dp(7), h, 2, 0, 2, 0));
        }
        wk.addView(bars, new LinearLayout.LayoutParams(U.WRAP, V.dp(28)));
        panel.addView(wk, lp(U.MATCH, U.WRAP, 0, 0, 0, 0));
        panel.addView(V.dim(V.text(this, "Last 24 hours \u00b7 profile " + NextDnsStats.profile(this), 8, 500, V.TEXT), 0.5f), lp(U.WRAP, U.WRAP, 0, 12, 0, 0));
    }

    private View statBox(String value, String label, boolean accent) {
        LinearLayout b = U.col(this);
        b.setPadding(V.dp(10), V.dp(8), V.dp(10), V.dp(8));
        b.setBackground(V.shape(V.GLASS, 10, 0));
        TextView v = V.text(this, value, 14, 800, accent ? V.accent() : V.TEXT);
        V.ellipsize(v);
        b.addView(v);
        b.addView(V.dim(V.text(this, label, 8, 500, V.TEXT), 0.6f), lp(U.WRAP, U.WRAP, 0, 3, 0, 0));
        return b;
    }

    private void updateMemory() {
        if (memText == null) return;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            float used = 1f - mi.availMem / (float) mi.totalMem;
            memFill.setScaleX(Math.max(0.02f, Math.min(1f, used)));
            memFill.setBackground(V.shape(used > 0.85f ? 0xFFFF6B5C : V.accent(), 2, 0));
            String free = mi.availMem >= 1L << 30
                    ? String.format(java.util.Locale.US, "%.1f GB", mi.availMem / (float) (1L << 30))
                    : (mi.availMem >> 20) + " MB";
            memText.setText(free + " free");
        } catch (Throwable ignored) {}
    }

    private View roundButton(int icon, String label, View.OnClickListener l) {
        View b = V.iconButton(this, new Icon(this, icon), label);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams lp(int w, int h, float l, float t, float r, float b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(V.dp(l), V.dp(t), V.dp(r), V.dp(b));
        return p;
    }

    // ------------------------------------------------------------------ hero

    private void buildHero(LinearLayout col) {
        hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(V.dp(EDGE), 0, V.dp(EDGE), 0);
        heroLabel = V.caps(this, "", 10, V.accent());
        hero.addView(heroLabel);
        heroLogo = V.image(this, ImageView.ScaleType.FIT_START);
        heroLogo.setAdjustViewBounds(true);
        heroLogo.setMaxHeight(V.dp(96));
        heroLogo.setMaxWidth(V.dp(420));
        heroLogo.setVisibility(View.GONE);
        hero.addView(heroLogo, lp(U.WRAP, U.WRAP, 0, 8, 0, 0));
        heroTitle = V.text(this, "", 44, 800, V.TEXT);
        heroTitle.setLetterSpacing(-0.03f);
        heroTitle.setMaxLines(2);
        heroTitle.setEllipsize(TextUtils.TruncateAt.END);
        heroTitle.setLineSpacing(0, 0.92f);
        heroTitle.setMaxWidth(V.dp(520));
        hero.addView(heroTitle, lp(U.WRAP, U.WRAP, 0, 6, 0, 0));
        heroLine = V.text(this, "", 14, 400, U.alpha(V.TEXT, 0.85f));
        V.ellipsize(heroLine);
        heroLine.setMaxWidth(V.dp(560));
        hero.addView(heroLine, lp(U.WRAP, U.WRAP, 0, 8, 0, 0));
        heroProgRow = U.row(this);
        FrameLayout track = new FrameLayout(this);
        track.setBackground(V.shape(0x40FFFFFF, 2, 0));
        heroProgFill = new View(this);
        heroProgFill.setBackground(V.shape(V.accent(), 2, 0));
        heroProgFill.setPivotX(0);
        track.addView(heroProgFill, new FrameLayout.LayoutParams(V.dp(120), U.MATCH));
        heroProgRow.addView(track, new LinearLayout.LayoutParams(V.dp(120), V.dp(2.5f)));
        heroRemaining = V.text(this, "", 11, 400, U.alpha(V.TEXT, 0.8f));
        heroProgRow.addView(heroRemaining, lp(U.WRAP, U.WRAP, 9, 0, 0, 0));
        hero.addView(heroProgRow, lp(U.WRAP, U.WRAP, 0, 10, 0, 0));
        col.addView(hero, new LinearLayout.LayoutParams(U.MATCH, V.dp(150)));
        hero.setGravity(Gravity.BOTTOM);
    }

    /** Hero text glides in: old fades out quickly, new fades in and rises 12 dp. */
    private Runnable pendingHero;

    private void setHero(final Object key, final String label, final String title, final String logoUrl, final String line,
                         final float progress, final String remaining, final String art) {
        if (key != null && key.equals(heroKey)) { if (pendingHero != null) U.MAIN.removeCallbacks(pendingHero); return; }
        if (pendingHero != null) U.MAIN.removeCallbacks(pendingHero);
        pendingHero = () -> setHeroNow(key, label, title, logoUrl, line, progress, remaining, art);
        U.MAIN.postDelayed(pendingHero, heroKey == null && "greet".equals(key) ? 0 : 140);
    }

    private void setHeroNow(Object key, String label, String title, String logoUrl, String line,
                            float progress, String remaining, String art) {
        if (key != null && key.equals(heroKey)) return;
        heroKey = key;
        final int token = ++heroToken;
        hero.animate().cancel();
        hero.animate().alpha(0f).setDuration(140).withLayer().withEndAction(() -> {
            if (token != heroToken) return;
            heroLabel.setText(label);
            heroLabel.setTextColor(V.accent());
            heroTitle.setText(title);
            heroTitle.setVisibility(View.VISIBLE);
            heroLogo.setVisibility(View.GONE);
            heroLogo.setImageDrawable(null);
            heroLine.setText(line == null ? "" : line);
            U.gone(heroLine, TextUtils.isEmpty(line));
            heroProgRow.setVisibility(progress > 0 || !TextUtils.isEmpty(remaining) ? View.VISIBLE : View.GONE);
            heroProgFill.setScaleX(Math.max(0.01f, progress));
            heroProgFill.setVisibility(progress > 0 ? View.VISIBLE : View.INVISIBLE);
            ((View) heroProgFill.getParent()).setVisibility(progress > 0 ? View.VISIBLE : View.GONE);
            heroRemaining.setText(remaining == null ? "" : remaining);
            hero.setTranslationY(V.dpf(12));
            hero.animate().alpha(ambient ? 0f : 1f).translationY(0).setStartDelay(60).setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).withLayer().start();
            if (!TextUtils.isEmpty(logoUrl)) {
                Img.load(this, logoUrl, V.dp(420), bm -> {
                    if (token != heroToken || bm == null) return;
                    heroLogo.setImageBitmap(bm);
                    heroLogo.setVisibility(View.VISIBLE);
                    heroTitle.setVisibility(View.GONE);
                });
            }
        }).start();
        if (!TextUtils.isEmpty(art)) {
            // Full-screen fades are the heaviest thing this GPU draws, so the backdrop only changes once
            // focus has rested; flicking along a row moves just the text. The colour glow follows after
            // the backdrop has finished fading, never at the same time.
            final boolean first = wall == null || !wall.hasImage();
            U.MAIN.postDelayed(() -> {
                if (token != heroToken) return;
                Img.load(this, art, WALL_W, bm -> {
                    if (token != heroToken || bm == null) return;
                    if (wall != null) {
                        wall.show(bm);
                        if (root.getBackground() != null) root.setBackground(null); // the picture covers the screen now
                    }
                    if (artMode() && prefs.getBoolean("art_colours", true)) {
                        U.IO.execute(() -> {
                            final Integer c = ArtColor.extract(bm);
                            U.MAIN.postDelayed(() -> { if (token == heroToken) setAccent(c); }, 750);
                        });
                    }
                });
            }, first ? 0 : 420);
        }
    }

    private void setAccent(Integer raw) {
        V.artAccent = raw == null ? null : ArtColor.asAccent(raw);
        shade.set(V.BG, raw == null ? null : ArtColor.asGlow(raw));
        heroLabel.setTextColor(V.accent());
        heroProgFill.setBackground(V.shape(V.accent(), 2, 0));
        Ui.accent = V.accent();
    }

    private void showGreeting() {
        Calendar cal = Calendar.getInstance();
        String name = prefs.getString(U.P_NAME, "");
        String hi = U.greeting(cal.get(Calendar.HOUR_OF_DAY)) + (TextUtils.isEmpty(name) ? "" : ", " + name);
        String label;
        label = "Horizon";
        heroKey = null;
        setHero("greet", label, hi, null, DateFormat.format("EEEE, d MMMM", new Date()).toString(), 0, null, null);
    }

    // ------------------------------------------------------------------ rows

    private TextView header(LinearLayout block, String title) {
        LinearLayout h = U.row(this);
        h.setGravity(Gravity.BOTTOM);
        h.setPadding(V.dp(EDGE), 0, V.dp(EDGE), 0);
        h.addView(V.text(this, title, 12, 700, V.TEXT));
        TextView extra = V.text(this, "", 9, 400, U.alpha(V.TEXT, 0.6f));
        h.addView(extra, lp(U.WRAP, U.WRAP, 7, 0, 0, 1));
        block.addView(h);
        return extra;
    }

    private LinearLayout row(LinearLayout block, float spacing) {
        HorizontalScrollView hs = new AnchoredRow(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setHorizontalFadingEdgeEnabled(false);
        hs.setFocusable(false);
        hs.setClipToPadding(false);
        LinearLayout r = U.row(this);
        // rows run from the left edge of the screen too, as they do on the right
        r.setPadding(V.dp(ROW_LEFT), V.dp(6), V.dp(EDGE), V.dp(8));
        r.setClipChildren(false);
        r.setTag(spacing);
        hs.addView(r, new FrameLayout.LayoutParams(U.WRAP, U.WRAP));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(U.MATCH, U.WRAP);
        if (!V.isTv(this)) {
            // car: rows run edge to edge, from the very left of the screen
            r.setPadding(V.dp(10), V.dp(6), V.dp(10), V.dp(8));
        }
        block.addView(hs, hl);
        return r;
    }

    private void buildContinue(LinearLayout col) {
        cwBlock = U.col(this);
        LinearLayout h = U.row(this);
        h.setGravity(Gravity.BOTTOM);
        h.setPadding(V.dp(EDGE), 0, V.dp(EDGE), 0);
        h.addView(V.text(this, "Continue watching", 12, 700, V.TEXT));
        cwCount = V.text(this, "", 9, 400, U.alpha(V.TEXT, 0.6f));
        h.addView(cwCount, lp(U.WRAP, U.WRAP, 7, 0, 0, 1));
        cwTonight = V.text(this, "", 9, 400, U.alpha(V.TEXT, 0.6f));
        h.addView(cwTonight, lp(U.WRAP, U.WRAP, 7, 0, 0, 1));
        cwBlock.addView(h);
        cwRow = row(cwBlock, 11);
        cwBlock.addView(space(8));
        col.addView(cwBlock, new LinearLayout.LayoutParams(U.MATCH, U.WRAP));
        cwBlock.setVisibility(View.GONE);
    }

    private void buildServices(LinearLayout col) {
        LinearLayout block = U.col(this);
        header(block, "Streaming services").setText("");
        svcRow = row(block, 12);
        col.addView(block, new LinearLayout.LayoutParams(U.MATCH, U.WRAP));
    }

    private void buildApps(LinearLayout col) {
        LinearLayout block = U.col(this);
        appsRow = row(block, 10);
        col.addView(block, new LinearLayout.LayoutParams(U.MATCH, U.WRAP));
    }

    private void addToRow(LinearLayout r, View v) {
        float sp = (Float) r.getTag();
        if (v.getId() == View.NO_ID) v.setId(View.generateViewId());
        LinearLayout.LayoutParams p = v.getLayoutParams() instanceof LinearLayout.LayoutParams
                ? (LinearLayout.LayoutParams) v.getLayoutParams()
                : new LinearLayout.LayoutParams(U.WRAP, U.WRAP);
        p.rightMargin = V.dp(sp);
        r.addView(v, p);
    }

    private void fillRows() {
        if (cwRow == null) return;
        boolean hadFocus = getCurrentFocus() != null && ui.hasFocus();
        fillContinue();
        fillServices();
        fillApps();
        defaultFocusId = cwRow.getChildCount() > 0 ? cwRow.getChildAt(0).getId()
                : svcRow.getChildCount() > 0 ? svcRow.getChildAt(0).getId()
                : appsRow.getChildCount() > 0 ? appsRow.getChildAt(0).getId() : View.NO_ID;
        if (!hadFocus || (!firstFocusDone && !apps.isEmpty())) {
            focusDefault();
            if (!apps.isEmpty()) firstFocusDone = true;
        }
    }

    private void focusDefault() {
        if (defaultFocusId == View.NO_ID) return;
        final View v = findViewById(defaultFocusId);
        if (v != null) v.post(() -> {
            v.requestFocus();
            ViewGroup p = (ViewGroup) v.getParent();
            if (p != null && p.getParent() instanceof HorizontalScrollView) ((HorizontalScrollView) p.getParent()).smoothScrollTo(0, 0);
        });
    }

    // --- continue watching (from Nuvio's own Continue Watching list)

    private void fillContinue() {
        cwRow.removeAllViews();
        cwItems.clear();
        if (nuvio != null) for (Nuvio.Item it : nuvio.continueWatching) { if (cwItems.size() < 12) cwItems.add(it); }
        cwBlock.setVisibility(cwItems.isEmpty() || !V.isTv(this) ? View.GONE : View.VISIBLE);
        int queued = 0;
        for (int i = 0; i < cwItems.size(); i++) {
            final Nuvio.Item it = cwItems.get(i);
            final int idx = i;
            long left = it.durationMs > 0 ? Math.max(0, it.durationMs - it.positionMs) : 0;
            queued += left / 60000;
            LinearLayout p = V.pill(this, 54, 6, 17);
            FrameLayout thumb = new FrameLayout(this);
            thumb.setBackground(V.shape(0x1AFFFFFF, 21, 0));
            V.round(thumb, -1);
            ImageView iv = V.image(this, ImageView.ScaleType.CENTER_CROP);
            thumb.addView(iv, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            Img.load(this, Img.sized(it.cardArt(), "w500"), V.dp(80), b -> { if (b != null) iv.setImageBitmap(b); });
            if (it.progress() > 0) {
                View shadeV = Ui.gradient(this, GradientDrawable.Orientation.TOP_BOTTOM, 0x00000000, 0x8C000000);
                thumb.addView(shadeV, U.flp(U.MATCH, V.dp(14), Gravity.BOTTOM));
                FrameLayout bar = new FrameLayout(this);
                bar.setBackground(V.shape(0x59FFFFFF, 2, 0));
                View fill = new View(this);
                fill.setBackground(V.shape(V.accent(), 2, 0));
                fill.setPivotX(0);
                fill.setScaleX(it.progress());
                bar.addView(fill, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
                FrameLayout.LayoutParams blp = U.flp(U.MATCH, V.dp(2), Gravity.BOTTOM);
                blp.setMargins(V.dp(13), 0, V.dp(13), V.dp(5));
                thumb.addView(bar, blp);
            }
            p.addView(thumb, new LinearLayout.LayoutParams(V.dp(74), V.dp(42)));
            LinearLayout tx = U.col(this);
            TextView t = V.text(this, it.title, 12, 700, V.TEXT);
            V.ellipsize(t);
            String sub = !TextUtils.isEmpty(it.episode) ? it.episode : remainingLine(it);
            TextView s = V.dim(V.text(this, sub == null ? "Movie" : sub, 9.5f, 500, V.TEXT), 0.72f);
            V.ellipsize(s);
            // Fixed width from the longer line (wrap_content cut titles short on this TV).
            int tw = (int) Math.ceil(Math.max(t.getPaint().measureText(t.getText().toString()),
                    s.getPaint().measureText(s.getText().toString()))) + V.dp(2);
            tw = Math.min(tw, V.dp(220));
            tx.addView(t, new LinearLayout.LayoutParams(tw, U.WRAP));
            tx.addView(s, lp(tw, U.WRAP, 0, 3, 0, 0));
            p.addView(tx, lp(U.WRAP, U.WRAP, 10, 0, 0, 0));
            final float r = 27;
            p.setOnFocusChangeListener((v, has) -> {
                V.stylePill(p, has, r, null);
                if (has) {
                    cwCount.setText(cwItems.size() > 1 ? (idx + 1) + " of " + cwItems.size() : "");
                    showItem(it, "Continue");
                }
            });
            p.setOnClickListener(v -> Nuvio.open(this, it));
            addToRow(cwRow, p);
        }
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        cwTonight.setText((hour >= 17 || hour < 3) && queued >= 10 ? "·  Tonight · about " + Nuvio.duration(queued * 60000L) + " to catch up" : "");
    }

    private String remainingLine(Nuvio.Item it) {
        if (it.durationMs <= 0) return it.meta();
        long left = Math.max(0, it.durationMs - it.positionMs);
        return Nuvio.duration(left) + " left";
    }

    private void showItem(Nuvio.Item it, String label) {
        String line = !TextUtils.isEmpty(it.episode) ? it.episode : it.meta();
        String remaining = null;
        if (it.durationMs > 0) {
            long left = Math.max(0, it.durationMs - it.positionMs);
            Calendar c = Calendar.getInstance();
            c.add(Calendar.MILLISECOND, (int) left);
            remaining = Nuvio.duration(left) + " left · done by " + DateFormat.getTimeFormat(this).format(c.getTime());
        }
        String logo = it.logo;
        setHero(it.key(), label, it.title, logo, line, it.progress(), remaining, Img.sized(it.art(), "w1280"));
        if (TextUtils.isEmpty(logo) && it.tmdbId > 0) {
            final Object k = heroKey;
            U.IO.execute(() -> {
                String l = Streaming.tmdbLogo(getApplicationContext(), it);
                if (l != null) U.MAIN.post(() -> {
                    it.logo = l;
                    if (k.equals(heroKey)) Img.load(this, l, V.dp(420), bm -> {
                        if (bm != null && k.equals(heroKey)) { heroLogo.setImageBitmap(bm); heroLogo.setVisibility(View.VISIBLE); heroTitle.setVisibility(View.GONE); }
                    });
                });
            });
        }
    }

    // --- streaming services (Nuvio Personalized folders)

    private void fillServices() {
        svcRow.removeAllViews();
        int th = V.dp(63), tw = V.dp(112);
        addLiveTile(tw, th);
        fillServicesCar(tw, th);   // tv and touch: your own order, "+ Toevoegen", long press (or hold OK) to move
    }

    private View serviceTile(final Streaming.Service sv, final int tw, final int th) {
        {
            final FrameLayout t = new FrameLayout(this);
            t.setFocusable(true);
            V.touchFocus(t);
            t.setLayoutParams(new LinearLayout.LayoutParams(tw, th));
            V.round(t, 12);
            t.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {U.mix(sv.color, 0xFF000000, 0.55f), 0xFF08090C}));
            final TextView name = V.text(this, sv.name, 12, 800, V.TEXT);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            t.addView(name, U.flp(U.MATCH, U.WRAP, Gravity.CENTER, 4, 0, 4, 0));
            final ImageView cover = V.image(this, ImageView.ScaleType.CENTER_CROP);
            t.addView(cover, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            Img.load(this, sv.cover, tw, b -> { if (b != null) { cover.setImageBitmap(b); name.setVisibility(View.GONE); } });
            final ImageView gif = V.image(this, ImageView.ScaleType.CENTER_CROP);
            gif.setAlpha(0f);
            t.addView(gif, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            final View ring = new View(this);
            GradientDrawable rg = V.shape(0, 11, 0);
            rg.setStroke(V.dp(2), V.TEXT);
            ring.setBackground(new android.graphics.drawable.InsetDrawable(rg, V.dp(1)));
            ring.setAlpha(0f);
            t.addView(ring, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            t.setContentDescription(sv.name);
            t.setOnFocusChangeListener((v, has) -> {
                t.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                        .setDuration(170).setInterpolator(new DecelerateInterpolator()).start();
                ring.animate().alpha(has ? 1f : 0f).setDuration(150).start();
                if (has) {
                    playGif(t, gif, Streaming.gif(sv.key), tw, th);
                    setHero("svc:" + sv.key, "Streaming", sv.name, sv.logo,
                            "Top 10 movies · Popular series · New releases", 0, null, sv.hero);
                } else if (gifHost == t) {
                    stopGif();
                }
            });
            t.setOnClickListener(v -> openService(sv.key));
            return t;
        }
    }

    // --- car: your own order of streaming services, extra apps added with "+", long press to move

    private static final String SVC_ORDER = "svc_order", SVC_HIDE = "svc_hide";

    /** Keys in the order shown: built-in service keys and "app:<package>" for apps you added. */
    private List<String> svcOrder() {
        List<String> out = new ArrayList<>();
        java.util.Set<String> hidden = new java.util.HashSet<>(java.util.Arrays.asList(prefs.getString(SVC_HIDE, "").split(",")));
        String saved = prefs.getString(SVC_ORDER, "");
        if (!saved.isEmpty()) for (String k : saved.split(",")) {
            if (k.isEmpty() || out.contains(k) || hidden.contains(k)) continue;
            if (k.startsWith("app:") ? appFor(k.substring(4)) != null : Streaming.find(k) != null) out.add(k);
        }
        for (Streaming.Service sv : Streaming.ALL) if (!out.contains(sv.key) && !hidden.contains(sv.key)) out.add(sv.key);
        return out;
    }

    private void saveSvcOrder(List<String> keys) {
        prefs.edit().putString(SVC_ORDER, TextUtils.join(",", keys)).apply();
        fillServices();
    }

    private Apps.App appFor(String pkg) {
        for (Apps.App a : apps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    private void fillServicesCar(int tw, int th) {
        for (final String k : svcOrder()) {
            View t;
            if (k.startsWith("app:")) {
                Apps.App a = appFor(k.substring(4));
                if (a == null) continue;
                t = appServiceTile(a, tw, th);
            } else {
                Streaming.Service sv = Streaming.find(k);
                if (sv == null) continue;
                t = serviceTile(sv, tw, th);
            }
            t.setOnLongClickListener(v -> { serviceMenu(k); return true; });
            addToRow(svcRow, t);
        }
        // "+": add a streaming app (or bring back a service you removed)
        FrameLayout add = new FrameLayout(this);
        add.setLayoutParams(new LinearLayout.LayoutParams(tw, th));
        V.round(add, 12);
        add.setBackground(V.shape(0x33FFFFFF, 12, 0x55FFFFFF));
        TextView plus = V.text(this, "+  Toevoegen", 13, 700, V.TEXT);
        plus.setGravity(Gravity.CENTER);
        add.addView(plus, U.flp(U.MATCH, U.WRAP, Gravity.CENTER, 0, 0, 0, 0));
        add.setContentDescription("Streamingdienst toevoegen");
        add.setOnClickListener(v -> addService());
        focusRing(add);
        addToRow(svcRow, add);
    }

    private View appServiceTile(final Apps.App a, int tw, int th) {
        FrameLayout t = new FrameLayout(this);
        t.setLayoutParams(new LinearLayout.LayoutParams(tw, th));
        V.round(t, 12);
        t.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {U.mix(a.color, 0xFF000000, 0.45f), 0xFF08090C}));
        if (a.banner != null) {
            ImageView b = V.image(this, ImageView.ScaleType.CENTER_CROP);
            b.setImageDrawable(a.banner);
            t.addView(b, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        } else {
            LinearLayout c = U.col(this);
            c.setGravity(Gravity.CENTER);
            ImageView ic = V.image(this, ImageView.ScaleType.FIT_CENTER);
            ic.setImageDrawable(a.icon);
            c.addView(ic, new LinearLayout.LayoutParams(V.dp(28), V.dp(28)));
            TextView n = V.text(this, a.label, 11, 700, V.TEXT);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.END);
            n.setGravity(Gravity.CENTER);
            c.addView(n, lp(U.MATCH, U.WRAP, 0, 4, 0, 0));
            c.setPadding(V.dp(6), 0, V.dp(6), 0);
            t.addView(c, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        }
        t.setContentDescription(a.label);
        t.setOnClickListener(v -> Apps.launch(this, a));
        focusRing(t);
        return t;
    }

    /** Focus look for the remote: grow a little and show a white ring (as the other tiles). */
    private void focusRing(final FrameLayout t) {
        t.setFocusable(true);
        V.touchFocus(t);
        final View ring = new View(this);
        GradientDrawable rg = V.shape(0, 11, 0);
        rg.setStroke(V.dp(2), V.TEXT);
        ring.setBackground(new android.graphics.drawable.InsetDrawable(rg, V.dp(1)));
        ring.setAlpha(0f);
        t.addView(ring, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        t.setOnFocusChangeListener((v, has) -> {
            t.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .setDuration(170).setInterpolator(new DecelerateInterpolator()).start();
            ring.animate().alpha(has ? 1f : 0f).setDuration(150).start();
            if (has) stopGif();
        });
    }

    private void serviceMenu(final String key) {
        final List<String> order = svcOrder();
        final int i = order.indexOf(key);
        if (i < 0) return;
        String title = key.startsWith("app:") ? (appFor(key.substring(4)) != null ? appFor(key.substring(4)).label : key) : Streaming.find(key).name;
        String[] items = L.t(this, new String[] {"\u25c0  Naar links", "Naar rechts  \u25b6", "Helemaal vooraan", "Helemaal achteraan", "Weghalen uit deze rij"});
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setItems(items, (d, w) -> {
                    order.remove(i);
                    if (w == 0) order.add(Math.max(0, i - 1), key);
                    else if (w == 1) order.add(Math.min(order.size(), i + 1), key);
                    else if (w == 2) order.add(0, key);
                    else if (w == 3) order.add(key);
                    else if (!key.startsWith("app:")) {
                        String h = prefs.getString(SVC_HIDE, "");
                        prefs.edit().putString(SVC_HIDE, h.isEmpty() ? key : h + "," + key).apply();
                    }
                    saveSvcOrder(order);
                })
                .show();
    }

    private void addService() {
        final List<String> keys = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        // services you removed earlier come first
        for (String h : prefs.getString(SVC_HIDE, "").split(",")) {
            Streaming.Service sv = Streaming.find(h);
            if (sv != null) { keys.add(h); labels.add(sv.name + "  (terugzetten)"); }
        }
        List<String> order = svcOrder();
        List<Apps.App> sorted = new ArrayList<>(apps);
        java.util.Collections.sort(sorted, (x, y) -> x.label.compareToIgnoreCase(y.label));
        for (Apps.App a : sorted) {
            if (a.pkg.equals(getPackageName()) || order.contains("app:" + a.pkg)) continue;
            keys.add("app:" + a.pkg);
            labels.add(a.label);
        }
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Streamingdienst toevoegen")
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    String k = keys.get(w);
                    if (!k.startsWith("app:")) {
                        List<String> rest = new ArrayList<>(java.util.Arrays.asList(prefs.getString(SVC_HIDE, "").split(",")));
                        rest.remove(k);
                        prefs.edit().putString(SVC_HIDE, TextUtils.join(",", rest)).apply();
                    }
                    List<String> o = svcOrder();
                    o.remove(k);
                    o.add(0, k);   // a new service goes to the front
                    saveSvcOrder(o);
                })
                .setNegativeButton("Annuleren", null)
                .show();
    }

    private void addLiveTile(int tw, int th) {
        final FrameLayout t = new FrameLayout(this);
        t.setFocusable(true);
        V.touchFocus(t);
        t.setLayoutParams(new LinearLayout.LayoutParams(tw, th));
        V.round(t, 12);
        t.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {0xFF7A1420, 0xFF1A0A0E}));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        col.setPadding(V.dp(14), 0, V.dp(10), 0);
        TextView dot = V.caps(this, "● Live", 8.5f, 0xFFFF6B6B);
        dot.setSingleLine(true);
        col.addView(dot, new LinearLayout.LayoutParams(-2, -2));
        TextView name = V.text(this, "TV Guide", 13, 800, V.TEXT);
        name.setSingleLine(true);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.topMargin = V.dp(2);
        col.addView(name, np);
        t.addView(col, new FrameLayout.LayoutParams(tw, th, Gravity.CENTER));
        final View ring = new View(this);
        GradientDrawable rg = V.shape(0, 11, 0);
        rg.setStroke(V.dp(2), V.TEXT);
        ring.setBackground(new android.graphics.drawable.InsetDrawable(rg, V.dp(1)));
        ring.setAlpha(0f);
        t.addView(ring, new FrameLayout.LayoutParams(-1, -1));
        t.setContentDescription("Live TV guide");
        t.setOnFocusChangeListener((v, has) -> {
            t.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .setDuration(170).setInterpolator(new DecelerateInterpolator()).start();
            ring.animate().alpha(has ? 1f : 0f).setDuration(150).start();
            if (has) {
                stopGif();
                setHero("svc:live", "Live TV", "TV Guide", null,
                        "Channels with a full TV guide · live and catch-up", 0, null, null);
            }
        });
        // Horizon's own guide (with the Xtream login of Orlando's guide-xtream build).
        t.setOnClickListener(v -> startActivity(new Intent(this, GuideActivity.class)));
        addToRow(svcRow, t);
    }

    private void playGif(final View host, final ImageView target, String url, int w, int h) {
        stopGif();
        gifHost = host;
        if (url == null) return;
        Anim.load(this, url, w, h, d -> {
            if (gifHost != host || !host.hasFocus() || d == null) return;
            target.setImageDrawable(d);
            if (d instanceof AnimatedImageDrawable) { gifPlaying = (AnimatedImageDrawable) d; gifPlaying.start(); }
            target.animate().alpha(1f).setDuration(220).start();
        });
    }

    private void stopGif() {
        if (gifPlaying != null) { try { gifPlaying.stop(); } catch (Throwable ignored) {} gifPlaying = null; }
        if (gifHost != null) {
            View g = ((ViewGroup) gifHost).getChildAt(2);
            if (g instanceof ImageView) { g.animate().alpha(0f).setDuration(150).start(); final ImageView gi = (ImageView) g; g.postDelayed(() -> { if (gifHost == null || gifHost != gi.getParent()) gi.setImageDrawable(null); }, 200); }
        }
        gifHost = null;
    }

    private void openService(String key) {
        Streaming.Service s = Streaming.find(key);
        if (!Streaming.canBrowse(this, s)) { Apps.launchPackage(this, U.nuvio(this)); return; }
        startActivity(new Intent(this, ServiceActivity.class).putExtra("service", key));
    }

    // --- apps (pinned) + All apps

    private void fillApps() {
        appsRow.removeAllViews();
        for (final Apps.App a : pinned()) {
            LinearLayout p = V.pill(this, 42, 6, 16);
            ImageView ic = V.image(this, ImageView.ScaleType.CENTER_CROP);
            ic.setImageDrawable(a.icon);
            ic.setBackground(V.shape(V.GLASS_STRONG, 15, 0));
            V.circle(ic);
            p.addView(ic, new LinearLayout.LayoutParams(V.dp(30), V.dp(30)));
            p.addView(V.text(this, a.label, 11.5f, 600, V.TEXT), lp(U.WRAP, U.WRAP, 10, 0, 0, 0));
            p.setContentDescription(a.label);
            p.setOnClickListener(v -> Apps.launch(this, a));
            p.setOnLongClickListener(v -> { appMenu(a); return true; });
            addToRow(appsRow, p);
        }
        LinearLayout all = V.pill(this, 42, 6, 18);
        FrameLayout dot = new FrameLayout(this);
        dot.setBackground(V.shape(0x24FFFFFF, 15, 0));
        Icon g = new Icon(this, Icon.GRID4);
        dot.addView(g, U.flp(V.dp(13), V.dp(13), Gravity.CENTER));
        all.addView(dot, new LinearLayout.LayoutParams(V.dp(30), V.dp(30)));
        all.addView(V.text(this, "All apps", 11.5f, 600, V.TEXT), lp(U.WRAP, U.WRAP, 10, 0, 0, 0));
        V.tint(all, V.TEXT);
        all.setOnClickListener(v -> startActivity(new Intent(this, AllAppsActivity.class)));
        addToRow(appsRow, all);
    }

    /** Pinned apps: your own pins first, otherwise your most-used apps (Nuvio always first). */
    private List<Apps.App> pinned() {
        List<Apps.App> out = new ArrayList<>();
        for (Apps.App a : apps) if (prefs.getBoolean("pin_" + a.pkg, false)) out.add(a);
        // your own order (car: long press > move), apps not in it keep their place at the end
        final List<String> ord = java.util.Arrays.asList(prefs.getString("pin_order", "").split(","));
        java.util.Collections.sort(out, (x, y) -> {
            int a = ord.indexOf(x.pkg), b = ord.indexOf(y.pkg);
            return Integer.compare(a < 0 ? Integer.MAX_VALUE : a, b < 0 ? Integer.MAX_VALUE : b);
        });
        if (out.size() < 3) {
            for (Apps.App a : Apps.favourites(this, apps, 7)) {
                if (out.size() >= 7) break;
                if (!out.contains(a)) out.add(a);
            }
        }
        return out;
    }

    private void appMenu(final Apps.App a) {
        final boolean pinnedNow = prefs.getBoolean("pin_" + a.pkg, false);
        if (!V.isTv(this)) { carAppMenu(a, pinnedNow); return; }
        final String[] items = L.t(this, new String[] {pinnedNow ? "Unpin from Home" : "Pin to Home", "Hide from Home", "App info"});
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) prefs.edit().putBoolean("pin_" + a.pkg, !pinnedNow).apply();
                    else if (which == 1) prefs.edit().putBoolean("hide_" + a.pkg, true).apply();
                    else Apps.start(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)));
                })
                .show();
    }

    /** Car: move an app left or right in the bottom row, or the usual pin / hide / info. */
    private void carAppMenu(final Apps.App a, final boolean pinnedNow) {
        final List<Apps.App> row = pinned();
        final int i = row.indexOf(a);
        String[] items = L.t(this, new String[] {"\u25c0  Naar links", "Naar rechts  \u25b6", "Helemaal vooraan", "Helemaal achteraan",
                pinnedNow ? "Losmaken van startscherm" : "Vastzetten op startscherm", "Verbergen op startscherm", "App-info"});
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(a.label)
                .setItems(items, (d, w) -> {
                    if (w <= 3 && i >= 0) {
                        row.remove(i);
                        if (w == 0) row.add(Math.max(0, i - 1), a);
                        else if (w == 1) row.add(Math.min(row.size(), i + 1), a);
                        else if (w == 2) row.add(0, a);
                        else row.add(a);
                        // the row as you see it now becomes your pinned row, in this order
                        List<String> ord = new ArrayList<>();
                        SharedPreferences.Editor e = prefs.edit();
                        for (Apps.App x : row) { ord.add(x.pkg); e.putBoolean("pin_" + x.pkg, true); }
                        e.putString("pin_order", TextUtils.join(",", ord)).apply();
                        fillApps();
                    } else if (w == 4) prefs.edit().putBoolean("pin_" + a.pkg, !pinnedNow).apply();
                    else if (w == 5) prefs.edit().putBoolean("hide_" + a.pkg, true).apply();
                    else if (w == 6) Apps.start(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.pkg)));
                })
                .show();
    }

    // ================================================================== data

    private void loadApps() {
        U.IO.execute(() -> {
            final List<Apps.App> list = Apps.load(getApplicationContext());
            U.MAIN.post(() -> { apps = list; fillRows(); });
        });
    }

    private void loadNuvio() {
        nuvioAt = System.currentTimeMillis();
        final boolean fill = prefs.getBoolean(U.P_HERO_FILL, true);
        U.IO.execute(() -> {
            final Nuvio.Result r = Nuvio.load(getApplicationContext(), fill);
            U.MAIN.post(() -> {
                nuvio = r;
                View f = getCurrentFocus();
                boolean onCw = f != null && f.getParent() == cwRow;
                fillContinue();
                defaultFocusId = cwRow.getChildCount() > 0 ? cwRow.getChildAt(0).getId()
                        : svcRow.getChildCount() > 0 ? svcRow.getChildAt(0).getId() : defaultFocusId;
                if (onCw || getCurrentFocus() == null) focusDefault();
            });
        });
    }

    private void loadWeather() {
        if (!prefs.getBoolean("weather", true)) { weatherIcon.setVisibility(View.GONE); weatherText.setText(""); return; }
        U.IO.execute(() -> {
            try {
                double lat = Double.longBitsToDouble(prefs.getLong("wx_lat", Double.doubleToLongBits(Double.NaN)));
                double lon = Double.longBitsToDouble(prefs.getLong("wx_lon", Double.doubleToLongBits(Double.NaN)));
                if (Double.isNaN(lat)) {
                    JSONObject loc = new JSONObject(Http.get("https://ipapi.co/json/"));
                    lat = loc.getDouble("latitude");
                    lon = loc.getDouble("longitude");
                    prefs.edit().putLong("wx_lat", Double.doubleToLongBits(lat)).putLong("wx_lon", Double.doubleToLongBits(lon))
                            .putString("wx_city", loc.optString("city")).apply();
                }
                JSONObject w = new JSONObject(Http.get("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                        + "&current=temperature_2m,weather_code,is_day")).getJSONObject("current");
                final int temp = (int) Math.round(w.getDouble("temperature_2m"));
                final int code = w.optInt("weather_code");
                final boolean day = w.optInt("is_day", 1) == 1;
                U.MAIN.post(() -> {
                    weatherIcon.setType(code >= 51 ? Icon.RAIN : code >= 2 ? Icon.CLOUD : day ? Icon.SUN : Icon.MOON);
                    if (dashWx != null) { dashWx.setType(code >= 51 ? Icon.RAIN : code >= 2 ? Icon.CLOUD : day ? Icon.SUN : Icon.MOON); dashWx.setVisibility(View.VISIBLE); }
                    weatherIcon.setVisibility(View.VISIBLE);
                    weatherText.setText(temp + "°");
                    if (dashTemp != null) dashTemp.setText(L.t(this, "Buiten ") + temp + " °C");
                });
            } catch (Throwable ignored) {}
        });
    }

    // ================================================================== background

    private void configurePlayer() {
        if (player == null) return;
        player.configure(Scene.rotation(this), prefs.getInt(U.P_SCENE_SECS, 30),
                prefs.getBoolean(U.P_LIFT, true), prefs.getBoolean(U.P_SOUND, false));
    }

    /** Own photo or plain black chosen in the settings ("Achtergrond"): covers the artwork / scenes. */
    private boolean ownBackground() {
        String bg = U.background(this);
        return "black".equals(bg) || "nav".equals(bg) || ("photo".equals(bg) && new java.io.File(getFilesDir(), "background.img").exists());
    }

    private void addOwnBackground() {
        if (!ownBackground()) return;
        if ("nav".equals(U.background(this))) {
            root.addView(new NavMap(this), new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            return;
        }
        if ("black".equals(U.background(this))) {
            View black = new View(this);
            black.setBackgroundColor(0xFF000000);
            root.addView(black, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
            return;
        }
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(iv, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        final java.io.File f = new java.io.File(getFilesDir(), "background.img");
        final int w = Math.max(getResources().getDisplayMetrics().widthPixels, 640);
        U.IO.execute(() -> {
            try {
                android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                int s = 1;
                while (o.outWidth / (s * 2) >= w) s *= 2;
                o = new android.graphics.BitmapFactory.Options();
                o.inSampleSize = s;
                final android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
                if (bm != null) U.MAIN.post(() -> iv.setImageBitmap(bm));
            } catch (Throwable ignored) {}
        });
    }

    private void startBackground() {
        if (ownBackground()) { loadNuvio(); return; }   // no video / artwork drift behind a photo
        if (player != null) {
            if (player.count() == 0) configurePlayer();
            player.start(coldStart && prefs.getBoolean(U.P_START_MARS, true));
            coldStart = false;
        }
        if (wall != null) wall.resume();
        loadNuvio();
    }

    // ================================================================== ambient

    private void enterAmbient() {
        if (ambient) return;
        ambient = true;
        stopGif();
        ui.animate().cancel();
        ui.animate().alpha(0f).setDuration(900).withLayer().start();
        shade.animate().alpha(0.35f).setDuration(900).start();
        if (player != null) player.animateLift(0f);
    }

    private void exitAmbient(boolean animate) {
        ambient = false;
        int d = animate ? 420 : 0;
        ui.animate().cancel();
        ui.animate().alpha(1f).setDuration(d).withLayer().start();
        hero.setAlpha(1f);
        shade.animate().alpha(1f).setDuration(d).start();
        if (player != null) player.animateLift(1f);
        if (getCurrentFocus() == null) focusDefault();
    }

    // ================================================================== car dashboard
    //
    // Only on a car screen (no Android TV): a large speedometer from GPS, the date and the outside
    // temperature, at the top right. Stays visible in ambient mode. Time and temperature also stay in the top bar. The weather uses
    // the GPS position (instead of the IP address) and is refreshed every 15 minutes.

    private TextView dashSpeed, dashDate, dashTemp;
    private Icon dashWx;
    private SpeedLimit speedSign;
    private int lastKmh;

    /** Speed in red when it is over the limit of this road (a little margin for GPS). */
    private void colourSpeed() {
        if (dashSpeed == null) return;
        int lim = speedSign == null ? -1 : speedSign.limit();
        dashSpeed.setTextColor(lim > 0 && lastKmh > lim + 2 ? 0xFFFF4B3E : V.TEXT);
    }
    private android.location.LocationManager gps;
    private android.location.Location lastFix;
    private long lastFixAt;
    private boolean gpsOn;

    private LiveMap liveMap;

    /**
     * Car home screen (no Android TV): below the top bar a large live map of where the car is (tap:
     * Google Maps) and a dashboard card with speed, time, date and outside temperature; below that
     * the streaming tiles and the apps. Horizon's hero text and "Continue watching" are left out.
     */
    private void buildCarHome() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        ui.addView(col, new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        col.setPadding(0, V.dp(12), 0, V.dp(16 + (EDGE - 48) / 2));   // map up to the top; the name floats over it

        LinearLayout panel = U.row(this);
        panel.setPadding(0, 0, 0, 0);   // the map runs from the left to the right edge of the screen
        panel.setGravity(Gravity.CENTER_VERTICAL);
        col.addView(panel, new LinearLayout.LayoutParams(U.MATCH, 0, 1f));

        // live map card
        FrameLayout mapCard = new FrameLayout(this);
        // edge to edge: no rounded corners
        liveMap = new LiveMap(this);
        // The map fills the whole screen, down to the bottom edge behind the app rows; the card above
        // the rows only holds the overlays. The car stays a little below the middle of that card.
        ui.addView(liveMap, ui.indexOfChild(col), new FrameLayout.LayoutParams(U.MATCH, U.MATCH));
        liveMap.setFocusY(0.5f);   // the car in the middle of the screen (see placeCar for low screens)
        TextView mapLabel = V.text(this, "Google Maps", 12, 700, V.TEXT);
        mapLabel.setPadding(V.dp(10), V.dp(5), V.dp(10), V.dp(5));
        mapLabel.setBackground(V.shape(0xB315171C, 12, 0));
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(U.WRAP, U.WRAP, Gravity.TOP | Gravity.START);
        ml.setMargins(V.dp(14), V.dp(84), 0, 0);   // below the name and buttons
        mapCard.addView(mapLabel, ml);
        this.mapLabel = mapLabel;
        // next turn from Google Maps' navigation (when allowed), over the top left of the map
        navCard = U.row(this);
        navCard.setGravity(Gravity.CENTER_VERTICAL);
        navCard.setPadding(V.dp(12), V.dp(10), V.dp(16), V.dp(10));
        navCard.setBackground(V.shape(0xE6121A24, 16, 0));
        navIcon = new android.widget.ImageView(this);
        navCard.addView(navIcon, new LinearLayout.LayoutParams(V.dp(46), V.dp(46)));
        LinearLayout navTexts = U.col(this);
        navTitle = V.text(this, "", 22, 800, V.TEXT);
        navTitle.setSingleLine(true);
        navTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navTexts.addView(navTitle);
        navText = V.text(this, "", 14, 600, U.alpha(V.TEXT, 0.9f));
        navText.setMaxLines(2);
        navText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        navTexts.addView(navText);
        navSub = V.text(this, "", 12, 600, U.alpha(V.accent(), 1f));
        navSub.setSingleLine(true);
        navTexts.addView(navSub, lp(U.WRAP, U.WRAP, 0, 2, 0, 0));
        navCard.addView(navTexts, lp(U.WRAP, U.WRAP, 12, 0, 0, 0));
        FrameLayout.LayoutParams nl = new FrameLayout.LayoutParams(U.WRAP, U.WRAP, Gravity.TOP | Gravity.START);
        nl.setMargins(V.dp(14), V.dp(84), 0, 0);   // Google Maps' next turn, under the name
        navCard.setVisibility(View.GONE);
        mapCard.addView(navCard, nl);
        // Horizon's own destination + route (Google Maps doesn't share its route line)
        goBtn = V.text(this, "", 14, 700, V.TEXT);
        goBtn.setPadding(V.dp(14), V.dp(9), V.dp(16), V.dp(9));
        goBtn.setBackground(V.shape(0xE6121A24, 18, 0x40FFFFFF));
        goBtn.setOnClickListener(v -> navMenu());
        FrameLayout.LayoutParams gl = new FrameLayout.LayoutParams(U.WRAP, U.WRAP, Gravity.BOTTOM | Gravity.START);
        gl.setMargins(V.dp(12), 0, 0, V.dp(22));
        mapCard.addView(goBtn, gl);
        // compass: north up <-> driving direction up (remembered), the needle shows where north is
        compass = new TextView(this);
        android.text.SpannableString cn = new android.text.SpannableString("\u25b2\nN");
        cn.setSpan(new android.text.style.ForegroundColorSpan(0xFFFF3B30), 0, 1, 0);
        cn.setSpan(new android.text.style.RelativeSizeSpan(0.75f), 0, 1, 0);
        compass.setText(cn);
        compass.setTextSize(15);
        compass.setLineSpacing(0, 0.8f);
        compass.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        compass.setTextColor(0xFFFFFFFF);
        compass.setGravity(Gravity.CENTER);
        compass.setContentDescription("Kaartrichting");
        compass.setOnClickListener(v -> {
            boolean on = !liveMap.headingUp();
            prefs.edit().putBoolean("map_heading", on).apply();
            liveMap.setHeadingUp(on);
            updateCompass();
            startCompassSensor();
            Toast.makeText(this, on ? (hasCompassSensor() ? L.t(this, "Rijrichting boven") : L.t(this, "Rijrichting boven \u00b7 de kaart draait mee zodra je rijdt"))
                    : L.t(this, "Noorden boven"), Toast.LENGTH_LONG).show();
        });
        // bottom right corner (clock and speed take the top right)
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(V.dp(48), V.dp(48), Gravity.BOTTOM | Gravity.END);
        cl.setMargins(0, 0, V.dp(16), V.dp(18));
        mapCard.addView(compass, cl);
        compass.setVisibility(View.GONE);   // no button: the map always turns with the driving direction
        liveMap.setHeadingUp(true);
        liveMap.onRotate(() -> compass.setRotation(liveMap.rotation()));
        updateCompass();
        updateGoBtn();
        navTexts.setMinimumWidth(V.dp(120));
        navTitle.setMaxWidth(V.dp(300));
        navText.setMaxWidth(V.dp(300));
        mapCard.setFocusable(true);
        mapCard.setContentDescription("Google Maps");
        mapCard.setOnClickListener(v -> openMaps());
        liveMap.setFocusX(0.5f);    // the car always in the middle of the screen
        panel.addView(mapCard, new LinearLayout.LayoutParams(0, U.MATCH, 1f));

        // dashboard as a transparent layer over the right side of the map, on a soft dark fade
        // The fade ends just below the speed, so the rest of the map stays clear.
        final View scrim = new View(this);
        android.graphics.drawable.GradientDrawable sg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] {0x000E1116, 0x990E1116, 0xD90E1116});
        float rr = V.dpf(28);
        sg.setCornerRadii(new float[] {0, 0, 0, 0, 0, 0, rr, rr});   // round bottom left corner
        scrim.setBackground(sg);
        mapCard.addView(scrim, new FrameLayout.LayoutParams(V.dp(340), V.dp(200), Gravity.END | Gravity.TOP));
        LinearLayout dash = new LinearLayout(this);
        dash.setOrientation(LinearLayout.VERTICAL);
        dash.setGravity(Gravity.TOP | Gravity.END);
        dash.setPadding(V.dp(22), V.dp(12), V.dp(26), V.dp(10));   // top right: time, date, temperature, then the speed
        // no card: transparent, no border, straight on the background
        LinearLayout speedRow = U.row(this);
        speedRow.setGravity(Gravity.BOTTOM);
        dashSpeed = V.text(this, "\u2013", 62, 800, V.TEXT);
        dashSpeed.setIncludeFontPadding(false);
        // speed limit of this road as a round traffic sign, left of the speed
        speedSign = new SpeedLimit(this);
        LinearLayout.LayoutParams sl = lp(V.dp(54), V.dp(54), 0, 0, 14, 0);
        sl.gravity = Gravity.CENTER_VERTICAL;
        speedRow.addView(speedSign, sl);
        speedRow.addView(dashSpeed);
        speedRow.addView(V.text(this, "km/u", 15, 600, U.alpha(V.TEXT, 0.7f)), lp(U.WRAP, U.WRAP, 8, 0, 0, 10));
        dashTime = V.text(this, "", 34, 700, V.TEXT);
        dashTime.setIncludeFontPadding(false);
        dash.addView(dashTime);
        dashDate = V.text(this, "", 14, 600, U.alpha(V.TEXT, 0.8f));
        dash.addView(dashDate, lp(U.WRAP, U.WRAP, 0, 4, 0, 0));
        LinearLayout tempRow = U.row(this);
        tempRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        dashWx = new Icon(this, Icon.CLOUD);
        dashWx.setColor(U.alpha(V.TEXT, 0.95f));
        dashWx.setVisibility(View.GONE);
        tempRow.addView(dashWx, lp(V.dp(22), V.dp(22), 0, 0, 8, 0));
        dashTemp = V.text(this, "", 15, 600, U.alpha(V.TEXT, 0.85f));
        tempRow.addView(dashTemp);
        dash.addView(tempRow, lp(U.WRAP, U.WRAP, 0, 4, 0, 0));
        dash.addView(speedRow, lp(U.WRAP, U.WRAP, 0, 10, 0, 0));
        shadow(dash);
        mapCard.addView(dash, new FrameLayout.LayoutParams(U.WRAP, U.WRAP, Gravity.END | Gravity.TOP));
        dash.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) scrim.getLayoutParams();
            int want = b + V.dp(14);
            if (p.height != want) { p.height = want; scrim.post(() -> scrim.setLayoutParams(p)); }
        });
        buildFm(mapCard);
        // Flitsmeister sits at the bottom, right after the destination button (its width varies)
        goBtn.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> liveMap.post(this::placeCar));
        goBtn.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) fmBox.getLayoutParams();
            int want = r + V.dp(10);
            if (p.leftMargin != want) { p.leftMargin = want; fmBox.post(() -> fmBox.setLayoutParams(p)); }
        });
        compass.bringToFront();   // above the dashboard layer
        topBar.bringToFront();    // the name pill floats over the map

        col.addView(space(14));
        buildHero(col);
        hero.setVisibility(View.GONE);
        buildContinue(col);
        buildServices(col);
        col.addView(space(10));
        buildApps(col);
        showGreeting();
        updateClock();
        updateNetwork();
        updatePrivacy();
        updateMemory();
        loadWeather();
        // where to start the map before the first GPS fix
        double la = Double.longBitsToDouble(prefs.getLong("wx_lat", Double.doubleToLongBits(Double.NaN)));
        double lo = Double.longBitsToDouble(prefs.getLong("wx_lon", Double.doubleToLongBits(Double.NaN)));
        liveMap.setLocation(la, lo);
        if (hasDest()) U.MAIN.postDelayed(() -> fetchRoute(false), 1500);
    }

    private TextView dashTime;
    private LinearLayout navCard;
    private android.widget.ImageView navIcon;
    private TextView navTitle, navText, navSub, mapLabel;

    // ------------------------------------------------------------------ car control buttons

    /** Back, Home, Recents, previous, play/pause, next and mute as round buttons next to the name. */
    private void addCarControls(LinearLayout row) {
        carBtn(row, "\u2190", "Terug", 12, () -> globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                .setOnLongClickListener(v -> { globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); return true; });
        carBtn(row, "\u2302", "Home", 8, () -> {
            if (!globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME))
                startActivity(new Intent(this, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
        });
        carBtn(row, "\u2750", "Recente apps", 8, () -> globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS));
        carBtn(row, "\ud83c\udfa4\ufe0e", "Spraak", 8, this::startVoice);
        carGap(row);
        carBtn(row, "\u23ee\ufe0e", "Vorige", 0, () -> CarButtons.mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS));
        carBtn(row, "\u23ef\ufe0e", "Afspelen/pauze", 8, () -> CarButtons.mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE));
        carBtn(row, "\u23ed\ufe0e", "Volgende", 8, () -> CarButtons.mediaKey(this, android.view.KeyEvent.KEYCODE_MEDIA_NEXT));
        carGap(row);
        carBtn(row, "\ud83d\udd09\ufe0e", "Zachter", 0, () -> { CarButtons.volume(this, android.media.AudioManager.ADJUST_LOWER); flashLevel(); });
        carBtn(row, "\ud83d\udd0a\ufe0e", "Harder", 8, () -> { CarButtons.volume(this, android.media.AudioManager.ADJUST_RAISE); flashLevel(); });
        muteBtn = carBtn(row, "\ud83d\udd07\ufe0e", "Dempen", 8, () -> {
            CarButtons.volume(this, android.media.AudioManager.ADJUST_TOGGLE_MUTE);
            U.MAIN.postDelayed(this::paintMute, 150);
        });
        paintMute();
    }

    /** Flexible space between the button groups, so they spread over the width. */
    private void carGap(LinearLayout row) {
        row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
    }

    private TextView muteBtn;

    /**
     * The car sits in the middle of the screen. On a low screen (a phone on its side) the middle falls
     * on the destination and Flitsmeister buttons; then it goes halfway between the buttons at the
     * top and those buttons, so nothing covers it.
     */
    private void placeCar() {
        if (liveMap == null || goBtn == null || topBar == null) return;
        int h = liveMap.getHeight();
        if (h <= 0) return;
        int[] m = new int[2], g = new int[2], t = new int[2];
        liveMap.getLocationInWindow(m);
        goBtn.getLocationInWindow(g);
        topBar.getLocationInWindow(t);
        float goTop = g[1] - m[1], barBottom = t[1] - m[1] + topBar.getHeight();
        float mid = h / 2f;
        float y = mid + V.dp(36) < goTop ? mid : (barBottom + goTop) / 2f;
        liveMap.setFocusY(y / h);
    }

    private final Runnable restoreMute = () -> { if (muteBtn != null) muteBtn.setText("\ud83d\udd07\ufe0e"); };

    /** The volume level shows on the mute button for a moment (the car's own volume bar is not used). */
    private void flashLevel() {
        if (muteBtn == null) return;
        muteBtn.setText(CarButtons.level(this));
        U.MAIN.removeCallbacks(restoreMute);
        U.MAIN.postDelayed(restoreMute, 1500);
    }

    private void paintMute() {
        if (muteBtn == null) return;
        muteBtn.setBackground(V.shape(CarButtons.muted(this) ? 0xE0C0392B : 0x99121A24, 24, 0x33FFFFFF));
    }

    private void startVoice() {
        try { startActivity(new Intent(this, VoiceActivity.class)); } catch (Exception ignored) {}
    }

    /** Button size: 48 dp, smaller on a narrow screen so all ten buttons (with the microphone) fit. */
    private int carSize() {
        int w = getResources().getConfiguration().screenWidthDp;
        // room left of the clock: width - side padding - clock margin - name pill - fixed gaps
        int room = w - 28 - 230 - 150 - 7 * 8 - 12;
        return Math.max(34, Math.min(48, room / 10));
    }

    private TextView carBtn(LinearLayout row, String glyph, String desc, int gapDp, Runnable r) {
        int sz = carSize();
        TextView b = new TextView(this);
        b.setText(glyph);
        b.setTextSize(21f * sz / 48f);
        b.setTextColor(V.TEXT);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setBackground(V.shape(0x99121A24, 24, 0x33FFFFFF));
        b.setContentDescription(desc);
        b.setOnClickListener(v -> r.run());
        row.addView(b, lp(V.dp(sz), V.dp(sz), gapDp * sz / 48f, 0, 0, 0));
        return b;
    }

    /** Back / Home / Recents for the whole car screen need the "Horizon terugknop" accessibility service. */
    private boolean globalAction(int a) {
        if (a == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK && CarButtons.back()) return true;
        if (CarButtons.global(a)) return true;
        if (a == android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK) { onBackPressed(); return true; }
        Toast.makeText(this, L.t(this, "Zet \u201cHorizon terugknop\u201d aan bij Toegankelijkheid (Instellingen > AUTO)"), Toast.LENGTH_LONG).show();
        return false;
    }

    // ------------------------------------------------------------------ compass (car)

    private TextView compass;

    private android.hardware.SensorEventListener compassListener;
    private final float[] rotM = new float[9], rotR = new float[9], orient = new float[3];
    private float sensorDeg = Float.NaN;

    private boolean hasCompassSensor() {
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        return sm != null && sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR) != null;
    }

    /** Heading-up while standing still: use the compass sensor when the screen has one. */
    private void startCompassSensor() {
        stopCompassSensor();
        if (liveMap == null || !liveMap.headingUp() || !started) return;
        final android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        android.hardware.Sensor rv = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR);
        if (rv == null) return;
        compassListener = new android.hardware.SensorEventListener() {
            @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                android.hardware.SensorManager.getRotationMatrixFromVector(rotM, e.values);
                int r = getWindowManager().getDefaultDisplay().getRotation();
                int ax = android.hardware.SensorManager.AXIS_X, ay = android.hardware.SensorManager.AXIS_Y;
                if (r == android.view.Surface.ROTATION_90) { ax = android.hardware.SensorManager.AXIS_Y; ay = android.hardware.SensorManager.AXIS_MINUS_X; }
                else if (r == android.view.Surface.ROTATION_180) { ax = android.hardware.SensorManager.AXIS_MINUS_X; ay = android.hardware.SensorManager.AXIS_MINUS_Y; }
                else if (r == android.view.Surface.ROTATION_270) { ax = android.hardware.SensorManager.AXIS_MINUS_Y; ay = android.hardware.SensorManager.AXIS_X; }
                android.hardware.SensorManager.remapCoordinateSystem(rotM, ax, ay, rotR);
                android.hardware.SensorManager.getOrientation(rotR, orient);
                float deg = (float) ((Math.toDegrees(orient[0]) + 360) % 360);
                if (Float.isNaN(sensorDeg)) sensorDeg = deg;
                else {
                    float d = ((deg - sensorDeg) % 360 + 540) % 360 - 180;
                    if (Math.abs(d) < 2f) return;   // ignore jitter
                    sensorDeg = (sensorDeg + d * 0.3f + 360) % 360;
                }
                if (liveMap != null) liveMap.setSensorHeading(sensorDeg);
            }
            @Override public void onAccuracyChanged(android.hardware.Sensor s, int a) {}
        };
        sm.registerListener(compassListener, rv, android.hardware.SensorManager.SENSOR_DELAY_UI);
    }

    private void stopCompassSensor() {
        if (compassListener == null) return;
        android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        if (sm != null) sm.unregisterListener(compassListener);
        compassListener = null;
        sensorDeg = Float.NaN;
        if (liveMap != null) liveMap.setSensorHeading(Float.NaN);
    }

    private void updateCompass() {
        if (compass == null) return;
        boolean up = liveMap != null && liveMap.headingUp();
        // filled circle when the map turns with the car, outline when north is up
        compass.setBackground(V.shape(0xD9121A24, 24, up ? 0xE6FFFFFF : 0x66FFFFFF));   // neutral; brighter ring = turning with you
        compass.setRotation(liveMap == null ? 0 : liveMap.rotation());
    }

    // ------------------------------------------------------------------ Flitsmeister (car)

    private LinearLayout fmBox, fmButtons;
    private TextView fmStatus, fmAlert;
    private static boolean fmStartedOnce;

    /** Flitsmeister's package on this device, or null when it isn't installed. */
    private String fmPkg() {
        android.content.pm.PackageManager pm = getPackageManager();
        for (String p : new String[] {"nl.flitsmeister", "nl.flitsmeister.app", "com.flitsmeister"}) {
            if (pm.getLaunchIntentForPackage(p) != null) return p;
        }
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(i, 0)) {
                String p = r.activityInfo.packageName;
                if (MapsNav.isFm(p) || String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT).contains("flitsmeister")) return p;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** A small Flitsmeister layer under the temperature: running or not, the latest alert, its own buttons. */
    /** Flitsmeister as one pill at the bottom of the map, next to the destination button: status, or the latest alert in red. */
    private void buildFm(FrameLayout mapCard) {
        fmBox = U.row(this);
        fmBox.setGravity(Gravity.CENTER_VERTICAL);
        fmBox.setPadding(V.dp(14), V.dp(8), V.dp(8), V.dp(8));
        fmStatus = V.text(this, "", 14, 700, V.TEXT);
        fmStatus.setMaxLines(2);
        fmStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fmStatus.setMaxWidth(V.dp(360));
        fmBox.addView(fmStatus, lp(U.WRAP, U.WRAP, 0, 0, 6, 0));
        fmAlert = fmStatus;   // one line: the alert replaces the status while it is fresh
        fmButtons = U.row(this);
        fmBox.addView(fmButtons);
        fmBox.setOnClickListener(v -> openFm());
        // bottom of the map, next to the destination button ("Navigeer naar…")
        final FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(U.WRAP, U.WRAP, Gravity.BOTTOM | Gravity.START);
        fl.setMargins(V.dp(300), 0, 0, V.dp(22));
        mapCard.addView(fmBox, fl);
        fmBox.setVisibility(View.GONE);
        U.MAIN.postDelayed(fmTick, 30000);
    }

    private final Runnable fmTick = new Runnable() {
        @Override public void run() {
            if (fmBox == null) return;
            updateFm();   // let an old alert fade out
            U.MAIN.postDelayed(this, 30000);
        }
    };

    private void openFm() {
        String p = fmPkg();
        if (p != null) Apps.launchPackage(this, p);
    }

    private void updateFm() {
        if (fmBox == null) return;
        fmBox.setVisibility(fmPkg() == null ? View.GONE : View.VISIBLE);
        MapsNav.Fm f = MapsNav.fm();
        // Flitsmeister just stopped (e.g. "Clear all") while Horizon is on screen: start it again
        if (fmWasActive && !f.active && started) autoStartFm();
        fmWasActive = f.active;
        if (f.active) fmGaveUp = false;
        boolean know = MapsNav.allowed(this);
        boolean fresh = !f.alert.isEmpty() && System.currentTimeMillis() - f.alertAt < 90 * 1000;
        if (fresh) {
            fmStatus.setText("\u26a0  " + f.alert);
            fmStatus.setTextColor(0xFFFFFFFF);
            fmBox.setBackground(V.shape(0xF0C62828, 18, 0));
        } else {
            if (!know) fmStatus.setText(L.t(this, "\u25cf  Flitsmeister \u00b7 tik om te openen"));
            else if (f.active) fmStatus.setText(L.t(this, "\u25cf  Flitsmeister actief"));
            else if (System.currentTimeMillis() - fmStartAt < 30000) fmStatus.setText(L.t(this, "\u25cb  Flitsmeister wordt gestart\u2026"));
            else fmStatus.setText(L.t(this, "\u25cb  Flitsmeister staat uit \u00b7 tik om te starten"));
            fmStatus.setTextColor(f.active ? 0xFF7CE38B : U.alpha(V.TEXT, 0.8f));
            fmBox.setBackground(V.shape(0xD9121A24, 18, 0x40FFFFFF));
        }
        // Flitsmeister's own notification buttons (Android can't mute one app; these are its own controls)
        fmButtons.removeAllViews();
        if (f.actions != null) {
            int shown = 0;
            for (final android.app.Notification.Action a : f.actions) {
                if (a == null || a.actionIntent == null || a.title == null || shown >= 1) continue;
                // never offer Flitsmeister's own Exit/Stop here: that would switch the alerts off
                String t = String.valueOf(a.title).toLowerCase(Locale.ROOT);
                if (t.contains("exit") || t.contains("stop") || t.contains("sluit") || t.contains("quit") || t.contains("afsluiten")) continue;
                TextView b = V.text(this, String.valueOf(a.title), 12, 700, V.TEXT);
                b.setPadding(V.dp(12), V.dp(6), V.dp(12), V.dp(6));
                b.setBackground(V.shape(0xB3121A24, 14, 0x40FFFFFF));
                b.setOnClickListener(v -> { try { a.actionIntent.send(); } catch (Throwable ignored) {} MapsNav.clearFmAlert(); });
                fmButtons.addView(b, lp(U.WRAP, U.WRAP, 4, 0, 0, 0));
                shown++;
            }
        }
        fmButtons.setVisibility(fmButtons.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    /** Car: start Flitsmeister once after Horizon starts when it isn't running, then come back to Horizon. */
    private static long fmStartAt;
    private static boolean fmGaveUp;
    private boolean fmWasActive;

    /**
     * Car: keep Flitsmeister running. Whenever Horizon is on screen and Flitsmeister is not running
     * (not started yet, or closed with "Clear all"), Horizon opens it and comes back after a few
     * seconds. Android doesn't let an app start another app from the background, so this happens
     * when you return to Horizon. At most once a minute and a half.
     */
    private void autoStartFm() {
        if (!prefs.getBoolean("fm_autostart", true)) return;
        final String p = fmPkg();
        if (p == null) return;
        boolean know = MapsNav.allowed(this);
        if (!know && fmStartedOnce) return;               // without notification access: once per start
        if (fmGaveUp) return;
        if (System.currentTimeMillis() - fmStartAt < 90000) return;
        // give the notification listener a moment to report whether Flitsmeister already runs
        U.MAIN.postDelayed(() -> {
            if (!started) return;
            if (MapsNav.allowed(this) && MapsNav.fm().active) return;
            if (System.currentTimeMillis() - fmStartAt < 90000) return;
            Intent i = getPackageManager().getLaunchIntentForPackage(p);
            if (i == null) return;
            fmStartedOnce = true;
            fmStartAt = System.currentTimeMillis();
            // Flitsmeister may not show its "running" notification while you stand still; then don't
            // keep opening it every 90 s: wait until it has been seen running again
            U.MAIN.postDelayed(() -> { if (!MapsNav.fm().active) fmGaveUp = true; updateFm(); }, 30000);
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                U.MAIN.postDelayed(() -> startActivity(new Intent(this, HomeActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_NEW_TASK)), 4000);
            } catch (Throwable ignored) {}
        }, 2500);
    }

    // ------------------------------------------------------------------ own destination and route (car)

    private TextView goBtn;
    private double[] routePts;
    private long routeAt;
    private boolean routing;

    private boolean hasDest() { return prefs.contains("dest_lat"); }

    private void updateGoBtn() {
        if (goBtn == null) return;
        String n = prefs.getString("dest_name", "");
        if (!hasDest()) { goBtn.setText(L.t(this, "\u27a4  Navigeer naar\u2026")); return; }
        String info = prefs.getString("dest_info", "");
        goBtn.setText("\u2691  " + shortName(n) + (info.isEmpty() ? "" : "  \u00b7  " + info));
    }

    private static String shortName(String n) {
        String[] p = n.split(",");
        String s = p[0].trim();
        if (p.length > 1 && s.matches("\\d+[a-zA-Z]?")) s = p[1].trim() + " " + s;   // "12, Kerkstraat" -> "Kerkstraat 12"
        return s.length() > 28 ? s.substring(0, 27) + "\u2026" : s;
    }

    private void navMenu() {
        if (!hasDest()) { askDestination(); return; }
        new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(prefs.getString("dest_name", ""))
                .setItems(new String[] {L.t(this, "Navigeren in Google Maps"), L.t(this, "Andere bestemming"), L.t(this, "Route wissen")}, (d, w) -> {
                    if (w == 0) startMapsNav();
                    else if (w == 1) askDestination();
                    else clearRoute();
                }).show();
    }

    private void askDestination() {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setHint(L.t(this, "Adres, plaats of bedrijf"));
        et.setSingleLine(true);
        et.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(V.dp(20), V.dp(8), V.dp(20), 0);
        box.addView(et);
        final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(L.t(this, "Navigeer naar"))
                .setView(box)
                .setPositiveButton(L.t(this, "Zoeken"), (d, w) -> searchDestination(et.getText().toString()))
                .setNegativeButton(L.t(this, "Annuleren"), null)
                .create();
        et.setOnEditorActionListener((v, id, ev) -> { dlg.dismiss(); searchDestination(et.getText().toString()); return true; });
        dlg.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        dlg.show();
        et.requestFocus();
    }

    private void searchDestination(final String q) {
        if (q.trim().isEmpty()) return;
        Toast.makeText(this, L.t(this, "Zoeken\u2026"), Toast.LENGTH_SHORT).show();
        final double la = lastFix != null ? lastFix.getLatitude() : Double.longBitsToDouble(prefs.getLong("wx_lat", Double.doubleToLongBits(Double.NaN)));
        final double lo = lastFix != null ? lastFix.getLongitude() : Double.longBitsToDouble(prefs.getLong("wx_lon", Double.doubleToLongBits(Double.NaN)));
        U.IO.execute(() -> {
            java.util.List<RouteNav.Place> found = null;
            try { found = RouteNav.search(q.trim(), la, lo); } catch (Throwable ignored) {}
            final java.util.List<RouteNav.Place> res = found;
            U.MAIN.post(() -> {
                if (isFinishing()) return;
                if (res == null) { Toast.makeText(this, L.t(this, "Zoeken lukt niet, geen internet?"), Toast.LENGTH_LONG).show(); return; }
                if (res.isEmpty()) { Toast.makeText(this, L.t(this, "Niets gevonden voor \u201c") + q + "\u201d", Toast.LENGTH_LONG).show(); return; }
                String[] names = new String[res.size()];
                for (int i = 0; i < names.length; i++) names[i] = res.get(i).name;
                new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(L.t(this, "Kies de bestemming"))
                        .setItems(names, (d, w) -> {
                            RouteNav.Place p = res.get(w);
                            prefs.edit().putString("dest_name", p.name).putString("dest_info", "")
                                    .putLong("dest_lat", Double.doubleToLongBits(p.lat))
                                    .putLong("dest_lon", Double.doubleToLongBits(p.lon)).apply();
                            routePts = null;
                            if (liveMap != null) liveMap.setRoute(null);
                            updateGoBtn();
                            fetchRoute(true);
                        }).show();
            });
        });
    }

    /** Hands the destination to Google Maps for turn-by-turn navigation (stays in Horizon's task). */
    private void startMapsNav() {
        if (!hasDest()) return;
        double la = Double.longBitsToDouble(prefs.getLong("dest_lat", 0)), lo = Double.longBitsToDouble(prefs.getLong("dest_lon", 0));
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(String.format(Locale.ROOT, "google.navigation:q=%.6f,%.6f&mode=d", la, lo)));
        i.setPackage("com.google.android.apps.maps");
        try { Apps.task(this, i, 0); startActivity(i); }
        catch (Throwable t) { Toast.makeText(this, L.t(this, "Google Maps is not installed on this device"), Toast.LENGTH_LONG).show(); }
    }

    private void clearRoute() {
        prefs.edit().remove("dest_name").remove("dest_info").remove("dest_lat").remove("dest_lon").apply();
        routePts = null;
        if (liveMap != null) liveMap.setRoute(null);
        updateGoBtn();
    }

    /** Asks OSRM for the road route from where the car is now; then optionally opens Google Maps. */
    private void fetchRoute(final boolean thenMaps) {
        if (!hasDest() || routing) return;
        android.location.Location from = lastFix;
        double fa, fo;
        if (from != null) { fa = from.getLatitude(); fo = from.getLongitude(); }
        else {
            fa = Double.longBitsToDouble(prefs.getLong("wx_lat", Double.doubleToLongBits(Double.NaN)));
            fo = Double.longBitsToDouble(prefs.getLong("wx_lon", Double.doubleToLongBits(Double.NaN)));
        }
        if (Double.isNaN(fa)) { if (thenMaps) startMapsNav(); return; }
        final double ta = Double.longBitsToDouble(prefs.getLong("dest_lat", 0)), to = Double.longBitsToDouble(prefs.getLong("dest_lon", 0));
        final double sa = fa, so = fo;
        routing = true;
        routeAt = System.currentTimeMillis();
        U.IO.execute(() -> {
            RouteNav.Route r = null;
            try { r = RouteNav.route(sa, so, ta, to); } catch (Throwable ignored) {}
            final RouteNav.Route got = r;
            U.MAIN.post(() -> {
                routing = false;
                if (!hasDest()) return;
                if (got != null) {
                    routePts = got.pts;
                    if (liveMap != null) liveMap.setRoute(got.pts);
                    int min = (int) Math.round(got.seconds / 60);
                    String dist = got.meters >= 10000 ? Math.round(got.meters / 1000) + " km"
                            : String.format(Locale.getDefault(), "%.1f km", got.meters / 1000);
                    prefs.edit().putString("dest_info", dist + " \u00b7 " + (min >= 60 ? (min / 60) + " u " + (min % 60) + " min" : min + " min")).apply();
                    updateGoBtn();
                } else if (thenMaps) {
                    Toast.makeText(this, L.t(this, "Route tekenen lukt nu niet; Google Maps navigeert wel"), Toast.LENGTH_LONG).show();
                }
                if (thenMaps) startMapsNav();
            });
        });
    }

    /** On each GPS fix: arrived? off the route? (re-route at most once a minute) */
    private void checkRoute(android.location.Location l) {
        if (!hasDest()) return;
        float[] d = new float[1];
        android.location.Location.distanceBetween(l.getLatitude(), l.getLongitude(),
                Double.longBitsToDouble(prefs.getLong("dest_lat", 0)), Double.longBitsToDouble(prefs.getLong("dest_lon", 0)), d);
        if (d[0] < 60) { clearRoute(); Toast.makeText(this, L.t(this, "Bestemming bereikt"), Toast.LENGTH_LONG).show(); return; }
        long now = System.currentTimeMillis();
        if (routing || now - routeAt < 60000) return;
        if (routePts == null || RouteNav.distanceTo(routePts, l.getLatitude(), l.getLongitude()) > 150) fetchRoute(false);
    }

    /** Shows Google Maps' next turn on the map card, or hides the card when Maps isn't navigating. */
    private void updateNav() {
        if (navCard == null) return;
        MapsNav.Step st = MapsNav.current();
        boolean on = st != null;
        navCard.setVisibility(on ? View.VISIBLE : View.GONE);
        if (mapLabel != null) mapLabel.setVisibility(on ? View.GONE : View.VISIBLE);
        if (!on) return;
        navIcon.setImageDrawable(st.icon);
        navIcon.setVisibility(st.icon == null ? View.GONE : View.VISIBLE);
        navTitle.setText(st.title);
        navText.setText(st.text);
        navText.setVisibility(st.text.isEmpty() ? View.GONE : View.VISIBLE);
        navSub.setText(st.sub);
        navSub.setVisibility(st.sub.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Car: close background apps (only what Android allows a normal app to close) and say how much it freed. */
    private void carFreeUp() {
        if (freeing) return;
        freeing = true;
        Toast.makeText(this, "Achtergrond-apps afsluiten\u2026", Toast.LENGTH_SHORT).show();
        U.IO.execute(() -> {
            final long freed = MemStats.freeUp(getApplicationContext());
            U.MAIN.post(() -> {
                freeing = false;
                updateMemory();
                Toast.makeText(this, freed > 1024 ? MemStats.mb(freed) + " vrijgemaakt" : "Niets meer om vrij te maken", Toast.LENGTH_LONG).show();
            });
        });
    }

    /**
     * Car: ad and tracker blocking through Android's Private DNS. Switches it directly when Horizon was
     * given WRITE_SECURE_SETTINGS once over adb; otherwise explains that and opens the network settings.
     * Uses your NextDNS profile when one is set, else AdGuard DNS (free, no account).
     */
    private void carAdBlock() {
        final boolean on = nextDnsOn();
        String nid = NextDnsStats.profile(this);
        final String host = nid.isEmpty() ? "dns.adguard-dns.com" : nid + ".dns.nextdns.io";
        boolean canWrite = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
        android.app.AlertDialog.Builder b = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
        if (canWrite) {
            // one tap: switch straight away
            try {
                if (on) Settings.Global.putString(getContentResolver(), "private_dns_mode", "opportunistic");
                else {
                    Settings.Global.putString(getContentResolver(), "private_dns_specifier", host);
                    Settings.Global.putString(getContentResolver(), "private_dns_mode", "hostname");
                }
                Toast.makeText(this, on ? "Advertentieblokkering uit" : "Advertentieblokkering aan \u00b7 " + host, Toast.LENGTH_SHORT).show();
            } catch (Throwable t) {
                Toast.makeText(this, "Kon Privé-DNS niet wijzigen", Toast.LENGTH_LONG).show();
            }
            updatePrivacy();
            return;
        }
        if (false) {
            b.setTitle(on ? "Advertentieblokkering uitzetten?" : "Advertentieblokkering aanzetten?")
             .setMessage(on ? "Het scherm gaat terug naar de gewone DNS. Advertenties en trackers laden weer."
                            : "DNS-verzoeken gaan versleuteld via " + host + ". Advertenties en trackers worden geblokkeerd voordat ze laden.")
             .setPositiveButton(on ? "Uitzetten" : "Aanzetten", (d, w) -> {
                 try {
                     if (on) {
                         Settings.Global.putString(getContentResolver(), "private_dns_mode", "opportunistic");
                     } else {
                         Settings.Global.putString(getContentResolver(), "private_dns_specifier", host);
                         Settings.Global.putString(getContentResolver(), "private_dns_mode", "hostname");
                     }
                 } catch (Throwable t) {
                     Toast.makeText(this, "Kon Private DNS niet wijzigen", Toast.LENGTH_LONG).show();
                 }
                 updatePrivacy();
             })
             .setNegativeButton(L.t(this, "Annuleren"), null);
        } else {
            b.setTitle(on ? "Advertentieblokkering staat aan" : "Advertentieblokkering")
             .setMessage(on ? privacyMessage() + "\n\nUitzetten: Netwerk en internet > Privé-DNS > Uit."
                            : "Zet in de instellingen bij Netwerk en internet > Privé-DNS de optie \"Hostnaam van privé-DNS-provider\" aan en vul in:\n\n"
                              + host + "\n\nWil je dat deze knop het zelf aan en uit zet? Geef Horizon dan eenmalig toestemming via adb (zie de uitleg in de chat).")
             .setPositiveButton("Instellingen openen", (d, w) -> {
                 try { Apps.start(this, new Intent("android.settings.WIRELESS_SETTINGS")); }
                 catch (Throwable t) { Apps.start(this, new Intent(Settings.ACTION_SETTINGS)); }
             })
             .setNegativeButton("Sluiten", null);
        }
        b.show();
    }
    private TextView titleName;

    /** The menu at the top left shows the name from Settings > Your name, else "horizon". */
    private void updateTitleName() {
        if (titleName == null) return;
        String n = U.prefs(this).getString(U.P_NAME, "").trim();
        titleName.setText(n.isEmpty() ? "horizon" : n);
    }

    /** Soft shadow under every text in the group, so it stays readable over the map. */
    private static void shadow(View v) {
        if (v instanceof TextView) ((TextView) v).setShadowLayer(V.dpf(6), 0, V.dpf(1), 0xCC000000);
        else if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) shadow(((android.view.ViewGroup) v).getChildAt(i));
    }

    private final android.location.LocationListener gpsListener = new android.location.LocationListener() {
        @Override public void onLocationChanged(android.location.Location l) { onFix(l); }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onProviderDisabled(String provider) { if (dashSpeed != null) dashSpeed.setText("–"); }
    };

    /** No fix for 10 seconds (tunnel, garage): show a dash instead of an old speed. */
    private final Runnable gpsWatch = new Runnable() {
        @Override public void run() {
            if (dashSpeed != null && System.currentTimeMillis() - lastFixAt > 10000) dashSpeed.setText("–");
            U.MAIN.postDelayed(this, 5000);
        }
    };

    private final Runnable weatherTick = new Runnable() {
        @Override public void run() { loadWeather(); U.MAIN.postDelayed(this, 15 * 60000L); }
    };

    private void startDashboard() {
        if (dashSpeed == null) return;
        U.MAIN.removeCallbacks(weatherTick);
        U.MAIN.postDelayed(weatherTick, 15 * 60000L);
        U.MAIN.removeCallbacks(gpsWatch);
        U.MAIN.postDelayed(gpsWatch, 5000);
        if (gpsOn || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        try {
            gps = getSystemService(android.location.LocationManager.class);
            gps.requestLocationUpdates(android.location.LocationManager.GPS_PROVIDER, 1000, 0, gpsListener, android.os.Looper.getMainLooper());
            if (liveMap != null) {
                android.location.Location last = gps.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER);
                if (last == null) last = gps.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER);
                if (last != null) liveMap.setLocation(last.getLatitude(), last.getLongitude());
            }
            gpsOn = true;
        } catch (Throwable ignored) {}
    }

    private void stopDashboard() {
        U.MAIN.removeCallbacks(weatherTick);
        U.MAIN.removeCallbacks(gpsWatch);
        if (gpsOn && gps != null) try { gps.removeUpdates(gpsListener); } catch (Throwable ignored) {}
        gpsOn = false;
    }

    private void onFix(android.location.Location l) {
        float mps;
        if (l.hasSpeed()) mps = l.getSpeed();
        else if (lastFix != null && l.getTime() > lastFix.getTime()) mps = l.distanceTo(lastFix) / ((l.getTime() - lastFix.getTime()) / 1000f);
        else mps = 0;
        int kmh = Math.round(mps * 3.6f);
        if (kmh < 3) kmh = 0;   // GPS jitter while standing still
        dashSpeed.setText(String.valueOf(kmh));
        lastKmh = kmh;
        colourSpeed();
        if (speedSign != null) SpeedLimit.lookup(l.getLatitude(), l.getLongitude(), l.getBearing(), v -> { speedSign.set(v); colourSpeed(); });
        lastFixAt = System.currentTimeMillis();
        // Weather for where the car is: when it is more than 10 km from the saved place, save and reload.
        double lat = Double.longBitsToDouble(prefs.getLong("wx_lat", Double.doubleToLongBits(Double.NaN)));
        double lon = Double.longBitsToDouble(prefs.getLong("wx_lon", Double.doubleToLongBits(Double.NaN)));
        float[] d = new float[1];
        if (!Double.isNaN(lat)) android.location.Location.distanceBetween(lat, lon, l.getLatitude(), l.getLongitude(), d);
        if (Double.isNaN(lat) || d[0] > 10000) {
            prefs.edit().putLong("wx_lat", Double.doubleToLongBits(l.getLatitude()))
                    .putLong("wx_lon", Double.doubleToLongBits(l.getLongitude())).apply();
            loadWeather();
        }
        lastFix = l;
        if (liveMap != null) liveMap.setLocation(l);
        checkRoute(l);
    }

    // ================================================================== top bar data

    private void updateClock() {
        if (clock == null) return;
        clock.setText(DateFormat.getTimeFormat(this).format(new Date()));
        if (dashTime != null) dashTime.setText(DateFormat.getTimeFormat(this).format(new Date()));
        if (dashDate != null) {
            String d = new java.text.SimpleDateFormat(DateFormat.getBestDateTimePattern(L.locale(this), "EEEEdMMMM"), L.locale(this)).format(new Date());
            dashDate.setText(d.isEmpty() ? d : Character.toUpperCase(d.charAt(0)) + d.substring(1));
        }
    }

    private boolean nextDnsOn() {
        try {
            String m = Settings.Global.getString(getContentResolver(), "private_dns_mode");
            String h = Settings.Global.getString(getContentResolver(), "private_dns_specifier");
            return "hostname".equals(m) && h != null && h.length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updatePrivacy() {
        boolean on = nextDnsOn();
        privacyIcon.setType(on ? Icon.SHIELD : Icon.SHIELD_OFF);
        NextDnsStats.Stats st = NextDnsStats.cached();
        String count = st != null && st.error == null ? " \u00b7 " + java.text.NumberFormat.getIntegerInstance().format(st.blocked) + " blocked" : "";
        privacyText.setText(on ? "No ads \u00b7 No tracking" + count : "Ad blocking off");
    }

    private String privacyMessage() {
        if (!nextDnsOn()) return "Ad and tracker blocking is off.";
        String h = Settings.Global.getString(getContentResolver(), "private_dns_specifier");
        return "Encrypted DNS through " + (h != null && h.contains("nextdns") ? "NextDNS" : h) + ": ads and trackers are blocked before they load.";
    }

    private void updateNetwork() {
        if (wifiIcon == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n == null ? null : cm.getNetworkCapabilities(n);
            if (nc == null) { wifiIcon.setType(Icon.WIFI_OFF); return; }
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) { wifiIcon.setType(Icon.ETHERNET); return; }
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            WifiInfo wi = wm.getConnectionInfo();
            int level = wi == null ? 0 : WifiManager.calculateSignalLevel(wi.getRssi(), 5);
            wifiIcon.setType(Icon.WIFI);
            wifiIcon.setLevel(Math.max(1, level));
        } catch (Throwable t) {
            wifiIcon.setType(Icon.WIFI);
        }
    }

    private void registerReceivers() {
        if (receiversOn) return;
        receiversOn = true;
        IntentFilter tf = new IntentFilter();
        tf.addAction(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeRx, tf);
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(pkgRx, pf);
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            netCb = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network network) { U.MAIN.post(HomeActivity.this::updateNetwork); }
                @Override public void onLost(Network network) { U.MAIN.post(HomeActivity.this::updateNetwork); }
                @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities c) { U.MAIN.post(HomeActivity.this::updateNetwork); }
            };
            cm.registerDefaultNetworkCallback(netCb);
        } catch (Throwable ignored) {}
    }

    private void unregisterReceivers() {
        if (!receiversOn) return;
        receiversOn = false;
        try { unregisterReceiver(timeRx); } catch (Throwable ignored) {}
        try { unregisterReceiver(pkgRx); } catch (Throwable ignored) {}
        try { if (netCb != null) ((ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(netCb); } catch (Throwable ignored) {}
        netCb = null;
    }

    // ================================================================== actions

    // --- car: "Wifi niet verbonden · tik" when the head unit isn't on Wi-Fi (e.g. the phone's hotspot came up late)

    private TextView wifiHint;
    private android.net.ConnectivityManager.NetworkCallback wifiCb;

    private void addWifiHint() {
        wifiHint = V.text(this, L.t(this, "Wifi niet verbonden \u00b7 tik"), 13, 700, V.TEXT);
        wifiHint.setPadding(V.dp(16), V.dp(9), V.dp(16), V.dp(9));
        wifiHint.setBackground(V.shape(0xE6B3261E, 20, 0x55FFFFFF));
        wifiHint.setElevation(V.dpf(6));
        wifiHint.setVisibility(View.GONE);
        wifiHint.setOnClickListener(v -> {
            try {
                android.net.wifi.WifiManager wm = getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
                if (wm != null && wm.isWifiEnabled()) wm.reconnect();
            } catch (Throwable ignored) {}
            if (android.os.Build.VERSION.SDK_INT >= 29 && Apps.start(this, new Intent(Settings.Panel.ACTION_WIFI))) return;
            openSetting(Settings.ACTION_WIFI_SETTINGS);
        });
        FrameLayout.LayoutParams p = U.flp(U.WRAP, U.WRAP, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        p.topMargin = V.dp(88);
        ui.addView(wifiHint, p);
        final android.net.ConnectivityManager cm = getSystemService(android.net.ConnectivityManager.class);
        Runnable check = () -> {
            boolean on = false;
            try {
                for (android.net.Network n : cm.getAllNetworks()) {
                    android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                    if (nc != null && nc.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) on = true;
                }
            } catch (Throwable ignored) { on = true; }
            final boolean wifiOn = on;
            U.MAIN.post(() -> { if (wifiHint != null) { wifiHint.setVisibility(wifiOn ? View.GONE : View.VISIBLE); wifiHint.bringToFront(); } });
        };
        wifiCb = new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network n) { check.run(); }
            @Override public void onLost(android.net.Network n) { check.run(); }
            @Override public void onCapabilitiesChanged(android.net.Network n, android.net.NetworkCapabilities c) { check.run(); }
        };
        try { cm.registerNetworkCallback(new android.net.NetworkRequest.Builder().build(), wifiCb); } catch (Throwable ignored) {}
        U.MAIN.postDelayed(check, 1500);   // first look once things have settled
    }

    private void openSetting(String action) {
        if (!Apps.start(this, new Intent(action))) Apps.start(this, new Intent(Settings.ACTION_SETTINGS));
    }

    private void openProjectorSettings() {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings"));
        if (!Apps.start(this, i)) openSetting(Settings.ACTION_SETTINGS);
    }

    private void openHdmi() {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(new ComponentName("com.xgimi.xhplayer", "com.xgimi.xhplayer.InputActivity"));
        if (Apps.start(this, i)) return;
        try {
            TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
            if (tim != null) for (TvInputInfo info : tim.getTvInputList()) {
                if (info.isPassthroughInput() && info.getType() == TvInputInfo.TYPE_HDMI) {
                    if (Apps.start(this, new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(info.getId())))) return;
                }
            }
        } catch (Throwable ignored) {}
        Toast.makeText(this, "Couldn't open the HDMI input", Toast.LENGTH_SHORT).show();
    }

    /**
     * Rows scroll so the focused card always sits at the left margin (like Google TV / Apple TV),
     * so nothing is ever pushed against the screen edge where the focus ring and scale get clipped.
     */
    static final class AnchoredRow extends HorizontalScrollView {
        AnchoredRow(Context c) { super(c); setSmoothScrollingEnabled(true); }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) {
            if (getChildCount() == 0) return 0;
            int max = Math.max(0, getChildAt(0).getWidth() - getWidth());
            int target = Math.max(0, Math.min(max, r.left - V.dp(ROW_LEFT)));
            return target - getScrollX();
        }
    }
}
