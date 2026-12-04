package com.zureviews.sslink;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.database.Cursor;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.zip.CRC32;

/**
 * Sacred Stones DS: a second-screen companion for Fire Emblem: The Sacred Stones (Europe).
 *
 * Built-in mode (the default): the game runs in this app's own mGBA core on one screen and the Link page fills the other (a second
 * display such as the AYN Thor's lower screen gets the page through a Presentation; on one screen the two sit side by side or one
 * above the other). Nothing to set up in RetroArch. RetroArch mode: no emulator here, the page reads the game running in RetroArch
 * through its network commands, so RetroAchievements keeps working.
 *
 * Built on Super Mario Advance Dual and Link by Jack (github.com/Nihilspire/SMBA-Dual-Screen-Mods, GPL-2.0-or-later; credit:
 * "playtester"). Nothing from the game ships: the player picks their own ROM, and the page reads its tables at run time.
 */
public class LinkActivity extends Activity {
    static final int SLOTS = 8;
    static final String VERSION = "0.42";
    static final int PICK_ROM = 1;

    WebView web;
    GameView game;
    LinearLayout root;
    FrameLayout linkPane;
    Presentation presentation;
    DisplayManager displays;
    final RetroArch ra = new RetroArch();
    final LinkCore core = new LinkCore(ra);
    SharedPreferences prefs;
    volatile boolean labelAB = true;                       // true: pad A is GBA A (default); false: by position
    File romFile;
    volatile int romState;                  // 0 none, 1 wrong file, 2 the right ROM
    volatile String romName = "";
    boolean builtin, ffMusic, ambient, gbaColor, mapGfx = true;
    int ffx = 4;
    String lastCrumb = "";
    volatile boolean cheated; int cheatMask;   // cheats are per-session: never saved, and the first one switches RetroAchievements off
    int filter;
    /** Built-in mode: the player has tapped CONTINUE (or START) on this launch; until then nothing runs. */
    volatile boolean go;
    Emu emu;
    /** RetroArch mode only: the app's best guess at RetroArch's fast-forward state (FAST_FORWARD is a toggle it can't read back). */
    volatile boolean ffGuess;
    int keys;                               // buttons held on the keyboard / pad (RETRO_DEVICE_ID_JOYPAD bits)
    private final Triggers triggers = new Triggers();
    final Handler ui = new Handler(Looper.getMainLooper());

    // RETRO_DEVICE_ID_JOYPAD_* bits
    static final int B = 1, SELECT = 1 << 2, START = 1 << 3, UP = 1 << 4, DOWN = 1 << 5, LEFT = 1 << 6, RIGHT = 1 << 7, A = 1 << 8,
            L = 1 << 10, R = 1 << 11;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("sslink", MODE_PRIVATE);
        // A breadcrumb is written before each risky game-font step and cleared after it; if one is left over, the app died there last time.
        lastCrumb = prefs.getString("crumb", "");
        if (!lastCrumb.isEmpty()) prefs.edit().putString("crumb", "").putInt("fontPick", 3).putString("gfBlockVer", VERSION).commit();
        if (!prefs.getBoolean("fr40", false)) prefs.edit().putBoolean("fr40", true).putInt("fontPick", 3).commit();
        labelAB = prefs.getBoolean("labelAB", true);
        filter = prefs.contains("filter") ? prefs.getInt("filter", 0) : (prefs.getBoolean("lcd3x", false) ? 1 : 0);
        gbaColor = prefs.getBoolean("gbaColor", false);
        ambient = prefs.getBoolean("ambient", true);
        ffMusic = prefs.getBoolean("ffMusic", false);
        ffx = Math.max(2, Math.min(6, prefs.getInt("ffx", 4)));
        mapGfx = prefs.getBoolean("mapGfx", true);
        builtin = prefs.getString("source", "builtin").equals("builtin");
        romFile = new File(getFilesDir(), "rom.gba");
        ra.setTarget("127.0.0.1", 55355);
        if (!builtin) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        web = new WebView(this);
        web.setBackgroundColor(0xFF000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setWebViewClient(new WebViewClient());
        web.addJavascriptInterface(new Bridge(), "Native");

        root = new LinearLayout(this);
        root.setBackgroundColor(0xFF000000);
        linkPane = new FrameLayout(this);
        linkPane.addView(web, new FrameLayout.LayoutParams(-1, -1));
        if (builtin) {
            game = new GameView(this); game.setFilter(filter); game.setAmbient(ambient);
            root.addView(game, new LinearLayout.LayoutParams(0, -1, 1));
        }
        root.addView(linkPane, new LinearLayout.LayoutParams(0, -1, 1));
        setContentView(root);
        immersive();
        if (builtin) {
            displays = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            displays.registerDisplayListener(new DisplayManager.DisplayListener() {
                public void onDisplayAdded(int id) { updatePresentation(); }
                public void onDisplayRemoved(int id) { updatePresentation(); }
                public void onDisplayChanged(int id) { arrange(); }
            }, ui);
            updatePresentation();
        }
        arrange();
        new Thread(new Runnable() { public void run() {         // the ROM is 32 MB: not on the main thread
            checkRom();
            if (builtin) raStart();
            ui.post(new Runnable() { public void run() { web.loadUrl("file:///android_asset/index.html"); startEmu(); } });
        } }, "rom").start();
    }

    void raPrompt() {
        final android.widget.EditText u = new android.widget.EditText(this), p = new android.widget.EditText(this);
        u.setHint("username"); u.setSingleLine(true); u.setText(prefs.getString("raUser", ""));
        u.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        p.setHint("password"); p.setSingleLine(true);
        p.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density); box.setPadding(pad, pad / 2, pad, 0);
        box.addView(u, new LinearLayout.LayoutParams(-1, -2)); box.addView(p, new LinearLayout.LayoutParams(-1, -2));
        final android.app.AlertDialog d = new android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("RetroAchievements").setView(box)
            .setPositiveButton("SIGN IN", new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface di, int w) {
                String name = u.getText().toString().trim(), pw = p.getText().toString();
                if (name.isEmpty() || pw.isEmpty()) return;
                try { prefs.edit().putString("raUser", name).remove("raToken").apply(); Native.raLogin(name, pw, false); } catch (Throwable ignored) { }
            } })
            .setNegativeButton("CANCEL", null).create();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN);
        d.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() { public void onDismiss(android.content.DialogInterface di) { immersive(); } });
        d.show();
        final android.widget.EditText first = u.getText().length() > 0 ? p : u;
        first.requestFocus();
        first.postDelayed(new Runnable() { public void run() {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(first, android.view.inputmethod.InputMethodManager.SHOW_FORCED);
        } }, 250);
    }

    /** RetroAchievements: create the client, then sign back in with the saved token (never the password). */
    void raStart() {
        try {
            Native.raInit(Native.agent);
            Native.agent = "SacredStonesDS/" + VERSION + " " + Native.raAgentClause();
            String u = prefs.getString("raUser", ""), t = prefs.getString("raToken", "");
            if (!u.isEmpty() && !t.isEmpty()) Native.raLogin(u, t, true);
        } catch (Throwable ignored) { }
    }

    @Override protected void onStart() {
        super.onStart();
        if (builtin) { startEmu(); unpause(); } else ra.start();
    }
    @Override protected void onStop() {
        if (emu != null) { emu.setPaused(true); emu.flush(); }
        ra.stop();
        super.onStop();
    }
    /** Stops the emulator thread and waits for it to let go of the core (a new one can't load until it has). */
    void stopEmu() {
        Emu e = emu; emu = null;
        if (e == null) return;
        e.quit();
        try { e.join(2000); } catch (InterruptedException x) { }
    }
    @Override protected void onDestroy() {
        stopEmu();
        if (presentation != null) { try { presentation.dismiss(); } catch (Exception e) { } }
        super.onDestroy();
    }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); arrange(); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }
    @Override public void onBackPressed() { if (builtin) moveTaskToBack(true); else finish(); }

    void immersive() { immersive(getWindow().getDecorView()); }
    static void immersive(View v) {
        v.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    void js(final String code) { ui.post(new Runnable() { public void run() { web.evaluateJavascript(code, null); } }); }

    // ------------------------------------------------------------------ screens
    /** One display: the game and the page side by side (wide window) or one above the other. A second display: the game fills this one. */
    void arrange() {
        if (!builtin) return;
        boolean wide = root.getWidth() > 0 ? root.getWidth() >= root.getHeight()
            : getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        boolean own = presentation != null;
        linkPane.setVisibility(own ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams gp = (LinearLayout.LayoutParams) game.getLayoutParams(), lp = (LinearLayout.LayoutParams) linkPane.getLayoutParams();
        gp.width = wide ? 0 : -1; gp.height = wide ? -1 : 0; gp.weight = own ? 1 : (wide ? 3 : 1);
        lp.width = wide ? 0 : -1; lp.height = wide ? -1 : 0; lp.weight = wide ? 2 : 1;
        game.setLayoutParams(gp); linkPane.setLayoutParams(lp);
    }

    void updatePresentation() {
        Display target = null;
        Display mine = getWindowManager().getDefaultDisplay();
        for (Display d : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (d.getDisplayId() != mine.getDisplayId()) { target = d; break; }
        if (presentation != null && (target == null || presentation.getDisplay().getDisplayId() != target.getDisplayId())) {
            ((ViewGroup) web.getParent()).removeView(web);
            presentation.dismiss();
            presentation = null;
            linkPane.addView(web, new FrameLayout.LayoutParams(-1, -1));
        }
        if (target != null && presentation == null) {
            try {
                presentation = new LinkPresentation(this, target);
                // The page's window can be touched but never takes input focus, so tapping it doesn't pull the controller
                // away from the game (Android moves focus to the last touched display otherwise).
                presentation.getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                ((ViewGroup) web.getParent()).removeView(web);
                FrameLayout box = new FrameLayout(presentation.getContext());
                box.setBackgroundColor(0xFF000000);
                box.addView(web, new FrameLayout.LayoutParams(-1, -1));
                presentation.setContentView(box);
                presentation.show();
                immersive(presentation.getWindow().getDecorView());
            } catch (Exception e) {
                presentation = null;
                if (web.getParent() == null) linkPane.addView(web, new FrameLayout.LayoutParams(-1, -1));
            }
        }
        arrange();
    }

    /** The page's window hands any key or stick input it receives straight back to the game. */
    final class LinkPresentation extends Presentation {
        LinkPresentation(Context c, Display d) { super(c, d); }
        @Override public boolean dispatchKeyEvent(KeyEvent e) { return LinkActivity.this.dispatchKeyEvent(e); }
        @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
            return (e.getSource() & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
                    ? LinkActivity.this.dispatchGenericMotionEvent(e) : super.dispatchGenericMotionEvent(e);
        }
    }

    // ------------------------------------------------------------------ the built-in emulator
    void startEmu() {
        if (!builtin || !go || emu != null || romState != 2) return;
        File sys = getFilesDir(), saves = new File(getFilesDir(), "saves"), states = new File(getFilesDir(), "states");
        saves.mkdirs(); states.mkdirs();
        emu = new Emu(game, new Emu.Host() { public void osd(String s) { game.showOsd(s); } },
            romFile.getAbsolutePath(), sys.getAbsolutePath(), saves.getAbsolutePath(), states.getAbsolutePath());
        emu.ffMusic = ffMusic; emu.ffx = ffx; emu.colorFix = gbaColor;
        emu.start();
        unpause();
    }

    volatile boolean menuOpen;                              // the states screen is up: the game stays paused
    void unpause() { Emu e = emu; if (e != null && !menuOpen) e.setPaused(false); }
    File stateFile(int slot) { return new File(new File(getFilesDir(), "states"), "slot" + slot + ".state"); }

    /** CONTINUE on the start screen, or START / A on the controller. */
    void begin() {
        if (go) return;
        go = true;
        startEmu();
        unpause();
    }

    // ------------------------------------------------------------------ input
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if (!builtin || code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE
            || code == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        int trig = code == KeyEvent.KEYCODE_BUTTON_L2 ? 0 : code == KeyEvent.KEYCODE_BUTTON_R2 ? 1 : -1;
        if (trig >= 0 && !triggers.key(trig, e.getAction() == KeyEvent.ACTION_DOWN)) return true;
        return handleKey(code, e.getAction() == KeyEvent.ACTION_DOWN, e.getRepeatCount() == 0, e);
    }

    private boolean handleKey(int code, boolean down, boolean first, KeyEvent e) {
        if (!go) {                                         // the start screen: START or either face button continues
            if (down && first && romState == 2 && (code == KeyEvent.KEYCODE_BUTTON_START || code == KeyEvent.KEYCODE_BUTTON_A
                || code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ENTER)) begin();
            return true;
        }
        int bit = 0;
        if (labelAB) {                                     // match the labels printed on the pad: Android A -> GBA A
            if (code == KeyEvent.KEYCODE_BUTTON_A) bit = A;
            else if (code == KeyEvent.KEYCODE_BUTTON_B) bit = B;
        }
        if (bit == 0) switch (code) {                      // by position: Android's A is the lower face button, the GBA's B
            case KeyEvent.KEYCODE_DPAD_UP: bit = UP; break;       case KeyEvent.KEYCODE_DPAD_DOWN: bit = DOWN; break;
            case KeyEvent.KEYCODE_DPAD_LEFT: bit = LEFT; break;   case KeyEvent.KEYCODE_DPAD_RIGHT: bit = RIGHT; break;
            case KeyEvent.KEYCODE_BUTTON_A: case KeyEvent.KEYCODE_Z: bit = B; break;
            case KeyEvent.KEYCODE_BUTTON_B: case KeyEvent.KEYCODE_X: bit = A; break;
            case KeyEvent.KEYCODE_BUTTON_L1: case KeyEvent.KEYCODE_A: bit = L; break;
            case KeyEvent.KEYCODE_BUTTON_R1: case KeyEvent.KEYCODE_S: bit = R; break;
            case KeyEvent.KEYCODE_BUTTON_SELECT: case KeyEvent.KEYCODE_SHIFT_RIGHT: bit = SELECT; break;
            case KeyEvent.KEYCODE_BUTTON_START: case KeyEvent.KEYCODE_ENTER: bit = START; break;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: case KeyEvent.KEYCODE_TAB: if (down && first) toggleFast(); return true;
            default: return e != null ? super.dispatchKeyEvent(e) : false;
        }
        if (down) keys |= bit; else keys &= ~bit;
        if (emu != null) emu.keyBits = keys;
        return true;
    }

    private void triggerAxis(int i, float v) {
        int a = triggers.axis(i, v);
        if (a != 0) handleKey(i == 0 ? KeyEvent.KEYCODE_BUTTON_L2 : KeyEvent.KEYCODE_BUTTON_R2, a > 0, true, null);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (!builtin || (e.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK || e.getAction() != MotionEvent.ACTION_MOVE)
            return super.dispatchGenericMotionEvent(e);
        triggerAxis(0, Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)));
        triggerAxis(1, Math.max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)));
        float x = e.getAxisValue(MotionEvent.AXIS_HAT_X), y = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        float sx = e.getAxisValue(MotionEvent.AXIS_X), sy = e.getAxisValue(MotionEvent.AXIS_Y);
        if (Math.abs(sx) > Math.abs(x)) x = sx;
        if (Math.abs(sy) > Math.abs(y)) y = sy;
        int b = 0;
        if (x < -0.5f) b |= LEFT; else if (x > 0.5f) b |= RIGHT;
        if (y < -0.5f) b |= UP; else if (y > 0.5f) b |= DOWN;
        if (emu != null) emu.axisBits = b;
        return true;
    }

    /** Fast-forward, from the page's button or the L3 key. Built-in: the emulator runs 4 frames per refresh with the sound off. */
    boolean toggleFast() {
        if (builtin) {
            if (emu == null) return false;
            emu.fast = !emu.fast;
            game.showOsd(emu.fast ? "FAST FORWARD " + ffx + "X" : "NORMAL SPEED");
            return emu.fast;
        }
        if (!ra.linked()) return ffGuess;
        ra.send("FAST_FORWARD");
        ffGuess = !ffGuess;
        return ffGuess;
    }

    // ------------------------------------------------------------------ the player's ROM
    /** Reads the stored ROM's CRC (32 MB, off the main thread). */
    void checkRom() {
        try {
            if (!romFile.exists()) { romState = 0; return; }
            romState = crcOf(new FileInputStream(romFile)) == Fe8.ROM_CRC ? 2 : 1;
            romName = prefs.getString("romName", "");
        } catch (Exception e) { romState = 0; }
    }
    static long crcOf(InputStream in) throws java.io.IOException {
        CRC32 c = new CRC32(); byte[] buf = new byte[1 << 16]; int r;
        while ((r = in.read(buf)) > 0) c.update(buf, 0, r);
        in.close();
        return c.getValue();
    }
    void pickRom() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, PICK_ROM); } catch (Exception e) { }
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_ROM || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        new Thread(new Runnable() { public void run() {
            String name = "rom";
            Cursor c = null;
            try {
                c = getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null);
                if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
            } catch (Exception e) { } finally { if (c != null) c.close(); }
            File tmp = new File(getFilesDir(), "rom.tmp");
            try {
                InputStream in = getContentResolver().openInputStream(uri);
                FileOutputStream out = new FileOutputStream(tmp);
                CRC32 crc = new CRC32(); byte[] buf = new byte[1 << 16]; int r; long n = 0;
                while ((r = in.read(buf)) > 0 && n <= (64 << 20)) { out.write(buf, 0, r); crc.update(buf, 0, r); n += r; }
                in.close(); out.close();
                if (crc.getValue() == Fe8.ROM_CRC) {                           // only keep the right game
                    stopEmu();
                    tmp.renameTo(romFile);
                    prefs.edit().putString("romName", name).apply();
                    romName = name; romState = 2; go = true;           // just chosen: no second tap
                } else { tmp.delete(); if (romState != 2) romState = 1; }       // a good ROM already kept stays
            } catch (Exception e) { tmp.delete(); if (romState != 2) romState = 1; }
            ui.post(new Runnable() { public void run() { startEmu(); unpause(); } });
            js("window.onRom&&onRom()");
        } }, "rom-pick").start();
    }

    String problem() {
        if (!builtin) return core.problem(romState != 0, romState == 2);
        if (romState == 0) return "norom";
        if (romState == 1) return "badrom";
        if (!go) return "start";
        Emu e = emu;
        if (e != null && !e.error.isEmpty()) return "error";
        return e != null && e.started ? "" : "loading";
    }

    /** window.Native for the page. */
    final class Bridge {
        @JavascriptInterface public String version() { return VERSION; }
        // ---- RetroAchievements (built-in mode only; the page hides the tab otherwise) ----
        @JavascriptInterface public String raStatus() {
            try {
                String st = Native.raStatus();
                if (st.contains("\"login\":2")) {      // signed in: keep the token for next launch
                    String t = Native.raToken();
                    if (!t.isEmpty() && !t.equals(prefs.getString("raToken", ""))) prefs.edit().putString("raToken", t).apply();
                }
                return st;
            } catch (Throwable t) { return "{\"login\":0,\"lerr\":\"RA unavailable\",\"game\":0}"; }
        }
        @JavascriptInterface public void raLogin(String user, String pass) {
            try { user = user.trim(); prefs.edit().putString("raUser", user).remove("raToken").apply(); Native.raLogin(user, pass, false); } catch (Throwable ignored) { }
        }
        @JavascriptInterface public void raLogout() {
            try { Native.raLogout(); } catch (Throwable ignored) { }
            prefs.edit().remove("raToken").remove("raUser").apply();
        }
        /** The sign-in form is a real Android dialog: the page's own text fields never raised the keyboard on the handheld. */
        @JavascriptInterface public void raPrompt() { ui.post(new Runnable() { public void run() { LinkActivity.this.raPrompt(); } }); }
        @JavascriptInterface public String raUser() { return prefs.getString("raUser", ""); }
        @JavascriptInterface public String raList() { try { return Native.raList(); } catch (Throwable t) { return "[]"; } }
        @JavascriptInterface public String raPoll() { try { return Native.raPoll(); } catch (Throwable t) { return ""; } }
        @JavascriptInterface public boolean raAvailable() { return builtin; }
        @JavascriptInterface public String source() { return builtin ? "builtin" : "retroarch"; }
        @JavascriptInterface public void setSource(final String s) {
            prefs.edit().putString("source", s.equals("retroarch") ? "retroarch" : "builtin").commit();
            ui.post(new Runnable() { public void run() { recreate(); } });
        }
        /** Opens/closes the states screen; the game is paused while it is open and held keys are released. */
        @JavascriptInterface public void stateMenu(final boolean open) {
            ui.post(new Runnable() { public void run() {
                menuOpen = open; Emu e = emu;
                if (open) { keys = 0; if (e != null) { e.keyBits = 0; e.setPaused(true); } } else unpause();
            } });
        }
        /** Modified time (ms) of each state slot, 0 for an empty one: "t1,t2,t3". */
        @JavascriptInterface public String slots() {
            StringBuilder b = new StringBuilder();
            for (int i = 1; i <= SLOTS; i++) { File f = stateFile(i); b.append(i > 1 ? "," : "").append(f.isFile() && f.length() > 0 ? f.lastModified() : 0); }
            return b.toString();
        }
        /** The picture saved with a state slot as a data: URI, or "" when there is none. */
        @JavascriptInterface public String thumb(int n) {
            try {
                File f = new File(new File(getFilesDir(), "states"), "slot" + n + ".jpg");
                if (n < 1 || n > SLOTS || !f.isFile() || !stateFile(n).isFile()) return "";
                java.io.FileInputStream in = new java.io.FileInputStream(f); byte[] b = new byte[(int) f.length()]; int o = 0, r;
                while (o < b.length && (r = in.read(b, o, b.length - o)) > 0) o += r;
                in.close(); return "data:image/jpeg;base64," + android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP);
            } catch (Throwable t) { return ""; }
        }
        @JavascriptInterface public void saveSlot(int n) { Emu e = emu; if (e != null && n >= 1 && n <= SLOTS) e.saveState(n); }
        @JavascriptInterface public void loadSlot(int n) { Emu e = emu; if (e != null && n >= 1 && n <= SLOTS && stateFile(n).isFile()) e.loadState(n); }
        @JavascriptInterface public int font() { return prefs.getInt("fontPick", 3); }
        @JavascriptInterface public void setFont(int v) { prefs.edit().putInt("fontPick", v).apply(); }
        @JavascriptInterface public boolean ambient() { return ambient; }
        @JavascriptInterface public void setAmbient(final boolean v) { ambient = v; prefs.edit().putBoolean("ambient", v).apply(); ui.post(new Runnable() { public void run() { if (game != null) game.setAmbient(v); } }); }
        private void markCheated() { if (!cheated) { cheated = true; try { Native.raUnload(); } catch (Throwable ignored) { } } }
        @JavascriptInterface public boolean cheated() { return cheated; }
        @JavascriptInterface public int cheats() { return cheatMask; }
        @JavascriptInterface public void setCheats(int m) { if (!builtin) return; if (m != 0) markCheated(); cheatMask = m; try { Native.setCheats(m); } catch (Throwable ignored) { } }
        @JavascriptInterface public void poke(String addrHex, String hex) { if (!builtin) return; markCheated(); try { Native.poke((int) Long.parseLong(addrHex, 16), hex); } catch (Throwable ignored) { } }
        @JavascriptInterface public boolean mapGfx() { return mapGfx; }
        @JavascriptInterface public void setMapGfx(boolean v) { mapGfx = v; prefs.edit().putBoolean("mapGfx", v).apply(); }
        private int portTab = 0;
        @JavascriptInterface public String portraits() { try { if (portTab <= 0) portTab = Native.portraits(); } catch (Throwable t) { portTab = 0; } return Integer.toHexString(portTab); }
        private String tsaList = "";
        // The game's letter tables, found by reading the ROM file here in Java (a bad read is an exception, not a crash).
        private String fontTabs = null, fontProbeTxt = "";
        private final java.util.HashMap<Integer, String> fontDumps = new java.util.HashMap<Integer, String>();
        private java.nio.MappedByteBuffer romMap() throws java.io.IOException {
            java.io.RandomAccessFile f = new java.io.RandomAccessFile(romFile, "r");
            try { java.nio.MappedByteBuffer m = f.getChannel().map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, f.length()); m.order(java.nio.ByteOrder.LITTLE_ENDIAN); return m; } finally { f.close(); }
        }
        private boolean glyphOk(java.nio.MappedByteBuffer m, long p) {
            long rs = m.limit(); if ((p & 3) != 0 || p < 0x08000000L || p + 0x48 > 0x08000000L + rs) return false;
            int o = (int) (p - 0x08000000L); return (m.get(o + 5) & 255) <= 16 && m.get(o + 4) == 0;
        }
        /** Runs of consecutive glyph pointers (minLen or more) that mostly step by one glyph (0x48 bytes): start addresses, lengths. */
        private java.util.ArrayList<long[]> glyphRuns(java.nio.MappedByteBuffer m, int minLen) {
            java.util.ArrayList<long[]> r = new java.util.ArrayList<long[]>(); int rs = m.limit();
            for (int o = 0; o + 4 <= rs && r.size() < 16; ) {
                if (!glyphOk(m, m.getInt(o) & 0xFFFFFFFFL)) { o += 4; continue; }
                int e = o, cnt = 0, step = 0;
                while (e + 4 <= rs) { long v = m.getInt(e) & 0xFFFFFFFFL; if (!glyphOk(m, v)) break; if (cnt > 0 && v - (m.getInt(e - 4) & 0xFFFFFFFFL) == 0x48) step++; cnt++; e += 4; }
                if (cnt >= minLen && step * 10 >= (cnt - 1) * 7) r.add(new long[] { 0x08000000L + o, cnt });
                o = e + 4;
            }
            return r;
        }
        @JavascriptInterface public String fontTables() {
            try {
                if ((fontTabs == null || fontTabs.isEmpty()) && romState == 2 && romFile.isFile()) {
                    java.nio.MappedByteBuffer m = romMap(); StringBuilder b = new StringBuilder();
                    for (long[] run : glyphRuns(m, 60)) {
                        long first = m.getInt((int) (run[0] - 0x08000000L)) & 0xFFFFFFFFL; int idx = (m.get((int) (first - 0x08000000L) + 5) & 255) == 0 ? 31 : 32;
                        if (run[0] - 0x08000000L < idx * 4L) continue;
                        b.append(b.length() > 0 ? "," : "").append(Long.toHexString(run[0] - idx * 4L));
                    }
                    StringBuilder pr = new StringBuilder(); for (long[] run : glyphRuns(m, 20)) pr.append(" ").append(Long.toHexString(run[0])).append("(").append(run[1]).append(")");
                    fontProbeTxt = glyphRuns(m, 20).size() + " runs of 20+:" + pr; fontTabs = b.toString();
                }
            } catch (Throwable t) { fontTabs = ""; fontProbeTxt = "scan failed: " + t; }
            return fontTabs == null ? "" : fontTabs;
        }
        @JavascriptInterface public String fontDump(int table) {
            try {
                String d = fontDumps.get(table); if (d != null) return d;
                java.nio.MappedByteBuffer m = romMap(); long t = table - 0x08000000L; StringBuilder b = new StringBuilder(); String H = "0123456789abcdef";
                if (t < 0 || t + 1024 > m.limit()) return "";
                for (int i = 0; i < 256; i++) {
                    long p = m.getInt((int) t + i * 4) & 0xFFFFFFFFL; if (!glyphOk(m, p)) continue; int o = (int) (p - 0x08000000L);
                    b.append(H.charAt(i >> 4)).append(H.charAt(i & 15)); int w = m.get(o + 5) & 255; b.append(H.charAt(w >> 4)).append(H.charAt(w & 15));
                    for (int k = 0; k < 64; k++) { int v = m.get(o + 8 + k) & 255; b.append(H.charAt(v >> 4)).append(H.charAt(v & 15)); }
                }
                d = b.toString(); fontDumps.put(table, d); return d;
            } catch (Throwable t) { return ""; }
        }
        @JavascriptInterface public String fontProbe() { return fontProbeTxt; }
        @JavascriptInterface public void crumb(String c) { prefs.edit().putString("crumb", c == null ? "" : c).commit(); }
        @JavascriptInterface public String lastCrumb() { return lastCrumb; }
        @JavascriptInterface public boolean gfBlocked() { return VERSION.equals(prefs.getString("gfBlockVer", "")); }
        @JavascriptInterface public String faceTsaList() { try { if (tsaList.isEmpty()) tsaList = Native.faceTsaList(); } catch (Throwable t) { tsaList = ""; } return tsaList; }
        private int tsaTab = 0;
        @JavascriptInterface public String faceTsa() { try { if (tsaTab <= 0) tsaTab = Native.faceTsa(); } catch (Throwable t) { tsaTab = 0; } return Integer.toHexString(tsaTab); }
        @JavascriptInterface public int ffx() { return ffx; }
        @JavascriptInterface public void setFfx(int v) { ffx = Math.max(2, Math.min(6, v)); prefs.edit().putInt("ffx", ffx).apply(); Emu e = emu; if (e != null) e.ffx = ffx; }
        @JavascriptInterface public boolean ffMusic() { return ffMusic; }
        @JavascriptInterface public void setFfMusic(boolean v) { ffMusic = v; prefs.edit().putBoolean("ffMusic", v).apply(); Emu e = emu; if (e != null) e.ffMusic = v; }
        @JavascriptInterface public String musicProbe() { try { Emu e = emu; return e != null && e.started ? Native.musicProbe() : "emulator not running"; } catch (Throwable t) { return "n/a"; } }
        @JavascriptInterface public int filter() { return filter; }
        @JavascriptInterface public void setFilter(final int v) { filter = v; prefs.edit().putInt("filter", v).apply(); ui.post(new Runnable() { public void run() { if (game != null) game.setFilter(v); } }); }
        @JavascriptInterface public boolean gbaColor() { return gbaColor; }
        @JavascriptInterface public void setGbaColor(final boolean v) { gbaColor = v; prefs.edit().putBoolean("gbaColor", v).apply(); Emu e = emu; if (e != null) e.setColor(v); }
        @JavascriptInterface public boolean labelAB() { return labelAB; }
        @JavascriptInterface public void setLabelAB(boolean v) { labelAB = v; prefs.edit().putBoolean("labelAB", v).apply(); }
        @JavascriptInterface public String problem() { return LinkActivity.this.problem(); }
        @JavascriptInterface public void begin() { ui.post(new Runnable() { public void run() { LinkActivity.this.begin(); } }); }
        @JavascriptInterface public String raVersion() { return ra.version; }
        @JavascriptInterface public String raGame() { return ra.game; }
        @JavascriptInterface public String raCrc() { return ra.crc; }
        @JavascriptInterface public String diag() {
            if (builtin) { Emu e = emu; return "built-in mGBA" + (e == null ? ", not started" : ", frames " + e.frames) + (e != null && !e.error.isEmpty() ? " | " + e.error : ""); }
            return ra.diag();
        }
        @JavascriptInterface public void exit() { ui.post(new Runnable() { public void run() { finish(); } }); }
        @JavascriptInterface public boolean running() { return problem().isEmpty(); }
        /** "202bcf0:32,3004e60:4" -> hex of those bytes from the game's memory, "" until they have all been read. */
        @JavascriptInterface public String mem(String spec) {
            if (!builtin) return ra.mem(spec);
            Emu e = emu;
            return e != null && e.started ? Native.mem(spec) : "";
        }
        @JavascriptInterface public String rom(int off, int len) {
            if (romState != 2 || off < 0 || len <= 0) return "";
            try {
                RandomAccessFile f = new RandomAccessFile(romFile, "r");
                try {
                    if (off >= f.length()) return "";
                    byte[] b = new byte[(int) Math.min(len, f.length() - off)];
                    f.seek(off); f.readFully(b);
                    return Base64.encodeToString(b, Base64.NO_WRAP);
                } finally { f.close(); }
            } catch (Exception e) { return ""; }
        }
        @JavascriptInterface public String romName() { return romName; }
        @JavascriptInterface public void pickRom() { ui.post(new Runnable() { public void run() { LinkActivity.this.pickRom(); } }); }
        @JavascriptInterface public void menu() { if (!builtin) ra.send("MENU_TOGGLE"); }
        /** Built-in: exact. RetroArch: sends FAST_FORWARD (a toggle) only when RetroArch is answering, so a tap that went nowhere doesn't
         *  leave the button saying ON. Returns the state after the tap. */
        @JavascriptInterface public boolean toggleFastForward() { return LinkActivity.this.toggleFast(); }
        /** RetroArch mode: tells the app RetroArch's fast-forward state when the player used the hotkey. */
        @JavascriptInterface public void setFastForwardGuess(boolean on) { ffGuess = on; }
        @JavascriptInterface public boolean fastForward() { Emu e = emu; return builtin ? e != null && e.fast : ffGuess; }
    }
}
