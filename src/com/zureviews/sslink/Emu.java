package com.zureviews.sslink;

import android.graphics.Bitmap;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The built-in emulator's thread: one emulated frame per display refresh (or an accumulator on screens that aren't a multiple of
 * 59.73 Hz), audio resampled to follow (AudioOut), the picture handed to GameView. After Super Mario Advance Dual's Emu (Jack,
 * GPL-2.0-or-later); the Mario parts (3D view, bezel themes, playtest codes, tracker) are gone.
 */
final class Emu extends Thread {
    interface Host { void osd(String s); }
    volatile int ffx = 4;                             // frames per refresh while fast-forwarding (2-5, set from the gear menu)

    private static boolean inited;
    private final GameView view;
    private final Host host;
    private final String romPath, sysDir, saveDir, stateDir;
    final VSync vsync = new VSync();
    volatile int keyBits, axisBits;
    volatile boolean colorFix;                        // mGBA's GBA colour correction (the original handheld's washed-out LCD look)
    void setColor(final boolean v) { colorFix = v; post(new Runnable() { public void run() { Native.setColorCorrection(v); } }); }
    volatile boolean ffMusic;                         // fast-forward with the music at normal speed (tempo cut + time-stretched audio)
    volatile boolean fast, paused = true, quit, started, audioOn = true;
    volatile String error = "";
    volatile long frames;
    private final Object pauseLock = new Object();
    private final ConcurrentLinkedQueue<Runnable> jobs = new ConcurrentLinkedQueue<Runnable>();
    private final Bitmap[] bufs = new Bitmap[3];
    private int bufIdx, fw, fh;
    private final ByteBuffer px = ByteBuffer.allocateDirect(256 * 240 * 2).order(ByteOrder.nativeOrder());
    private final short[] samples = new short[16384];
    private AudioOut audio;
    private final Stretch stretch = new Stretch();
    private final short[] ffbuf = new short[65536];
    private boolean tempoCut;

    Emu(GameView v, Host h, String rom, String sys, String save, String states) {
        super("emu");
        view = v; host = h; romPath = rom; sysDir = sys; saveDir = save; stateDir = states;
    }

    void setPaused(boolean p) {
        paused = p;
        if (p) vsync.stop(); else vsync.start();
        AudioOut a = audio;
        if (a != null) { if (p) a.pause(); else { a.resync(); a.play(); } }
        synchronized (pauseLock) { pauseLock.notifyAll(); }
    }
    void quit() { quit = true; setPaused(true); }

    /** Runs r on this thread between frames. */
    void post(Runnable r) { jobs.add(r); synchronized (pauseLock) { pauseLock.notifyAll(); } }
    void saveState(final int slot) {
        post(new Runnable() { public void run() {
            new java.io.File(stateDir).mkdirs();
            boolean ok = Native.stateSave(stateDir + "/slot" + slot + ".state") == 0;
            if (ok) saveThumb(stateDir + "/slot" + slot + ".jpg");
            host.osd(ok ? "STATE " + slot + " SAVED" : "SAVE FAILED");
        } });
    }
    /** A small picture of the screen as it was when the state was saved, for the states screen. */
    private void saveThumb(String path) {
        try {
            Bitmap f; synchronized (view.lock) { f = view.frame; }
            if (f == null) return;
            Bitmap t = Bitmap.createScaledBitmap(f, 120, 80, true);
            java.io.FileOutputStream o = new java.io.FileOutputStream(path);
            t.compress(Bitmap.CompressFormat.JPEG, 82, o); o.close(); t.recycle();
        } catch (Throwable ignored) { }
    }
    void loadState(final int slot) {
        post(new Runnable() { public void run() {
            host.osd(Native.stateLoad(stateDir + "/slot" + slot + ".state") == 0 ? "STATE " + slot + " LOADED" : "NO STATE " + slot);
        } });
    }
    void flush() { post(new Runnable() { public void run() { Native.saveFlush(); } }); }

    @Override public void run() {
        try {
            if (!inited) { if (Native.init(sysDir, saveDir) != 0) { error = "core init failed"; return; } inited = true; }
            int r = Native.load(romPath);
            if (r != 0) { error = "load failed (" + r + ")"; return; }
            Native.setColorCorrection(colorFix);
            try { Native.raLoadGame(romPath); } catch (Throwable ignored) { }
            double rate = Native.rate();
            audio = new AudioOut((int) Math.round(rate > 0 ? rate : 48000));
            if (!paused) audio.play();
            started = true;
            loop();
        } catch (Throwable t) {
            error = String.valueOf(t);
        } finally {
            started = false;
            try { Native.raUnload(); Native.saveFlush(); Native.unload(); } catch (Throwable ignored) { }
            if (audio != null) audio.release();
            vsync.stop();
        }
    }

    private void loop() {
        long seen = 0, next = System.nanoTime();
        double acc = 0;
        int vsyncsSinceRun = 0;
        while (!quit) {
            Runnable j;
            while ((j = jobs.poll()) != null) j.run();
            if (paused) {
                synchronized (pauseLock) {
                    if (paused && jobs.isEmpty() && !quit) { try { pauseLock.wait(200); } catch (InterruptedException ignored) { } }
                }
                seen = vsync.count(); next = System.nanoTime(); acc = 0;
                continue;
            }
            double coreFps = Native.fps(); if (coreFps <= 0) coreFps = 59.7275;
            double hz = vsync.hz();
            int runs;
            double effFps;
            long v = vsync.waitAfter(seen, 50);
            if (v < 0) {                                    // no vsync ticks (window hidden): timer pacing
                next += (long) (1e9 / coreFps);
                long wait = next - System.nanoTime();
                if (wait > 0) { try { Thread.sleep(wait / 1000000, (int) (wait % 1000000)); } catch (InterruptedException ignored) { } }
                else if (wait < -100000000) next = System.nanoTime();
                runs = 1; effFps = coreFps;
            } else {
                long ticks = Math.min(v - seen, 4);
                seen = v;
                next = System.nanoTime();
                int m = (int) Math.round(hz / coreFps);
                if (m >= 1 && Math.abs(hz / m - coreFps) / coreFps < 0.02) {
                    vsyncsSinceRun += ticks;
                    runs = vsyncsSinceRun / m;
                    vsyncsSinceRun -= runs * m;
                    effFps = hz / m;
                } else {
                    acc += ticks * coreFps / hz;
                    runs = (int) acc; acc -= runs;
                    effFps = coreFps;
                }
                if (runs > 2) runs = 2;
            }
            if (runs == 0) continue;
            boolean ff = fast;
            final int FAST = ffx;
            if (ff) runs *= FAST;
            int pic = 0;
            boolean mus = ff && ffMusic && audioOn && audio != null;
            if (!mus && tempoCut) { Native.musicTempo(256); tempoCut = false; stretch.reset(); }
            int ab = 0;
            for (int i = 0; i < runs; i++) {
                if (mus) { Native.musicTempo((256 + FAST / 2) / FAST); tempoCut = true; }   // the song advances 1/FAST per frame, so FAST frames = normal pace
                int rr = Native.runFrame(keyBits | axisBits, px);
                if (rr != 0) pic = rr;
                frames++;
                int n = Native.audio(samples);
                if (mus) { if (ab + n <= ffbuf.length) { System.arraycopy(samples, 0, ffbuf, ab, n); ab += n; } }
                else if (!ff && audioOn && audio != null) audio.write(samples, n, coreFps / effFps);
                if (frames % 600 == 0) Native.saveFlush();   // the game's battery save, when it changed
            }
            if (mus && ab > 0) { short[] o = stretch.process(ffbuf, ab, FAST); if (stretch.outN > 0) audio.write(o, stretch.outN, coreFps / effFps); }
            if (pic != 0) publish(pic >> 16, pic & 0xFFFF);
        }
    }

    private void publish(int w, int h) {
        Bitmap b = bufs[bufIdx];
        if (b == null || fw != w || fh != h) {
            fw = w; fh = h;
            for (int i = 0; i < 3; i++) bufs[i] = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
            b = bufs[bufIdx];
        }
        px.rewind();
        b.copyPixelsFromBuffer(px);
        synchronized (view.lock) { view.frame = b; }
        bufIdx = (bufIdx + 1) % 3;
        view.postInvalidateOnAnimation();
    }
}
