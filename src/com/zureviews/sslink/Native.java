package com.zureviews.sslink;

import java.nio.ByteBuffer;

/** JNI entry points into libsslink.so (mGBA libretro core + glue in native/gbajni.c, gbacore.c). After Jack's Native.java. */
public final class Native {
    static { System.loadLibrary("sslink"); }
    private Native() {}
    public static native int init(String sysDir, String saveDir);
    public static native int load(String romPath);
    public static native void unload();
    public static native void reset();
    public static native double fps();
    public static native double rate();
    public static native void setColorCorrection(boolean on);
    /** Writes the cartridge save to disk if it changed. 1 written, 0 unchanged. */
    public static native int saveFlush();
    /** Runs one frame; returns (w << 16 | h) when a new picture was copied into dst. */
    public static native int runFrame(int pad, ByteBuffer dst);
    public static native int audio(short[] out);
    /** One byte of the GBA address space (02 EWRAM, 03 IWRAM, 04 IO, 05 palette, 06 VRAM, 07 OAM, 08 ROM). */
    public static native int peek(int addr);
    /** Held cheats, one bit each: 1 god mode, 2 infinite durability, 4 unlimited actions, 8 enemies at 1 HP, 16 infinite gold. */
    public static native void setCheats(int mask);
    /** ROM address of the portrait table (first entry), found by its shape; 0 if not found. */
    public static native int portraits();
    /** ROM address of the portrait layout table (standard), found by shape; 0 if not found. */
    public static native int faceTsa();
    /** Comma-separated hex ROM addresses of everything shaped like a 10x9 portrait layout table. */
    public static native String faceTsaList();
    /** Comma-separated hex addresses of the game's letter tables (menu font first), and one table's glyphs as hex. */
    public static native String fontTables();
    public static native String fontDump(int table);
    public static native String fontProbe();
    /** Writes hex bytes into EWRAM/IWRAM. */
    public static native void poke(int addr, String hex);
    /** "202bcf0:32,3004e60:4" -> hex string of the bytes, in order. */
    public static native String mem(String spec);
    public static native void read(int addr, byte[] out, int off, int n);
    public static native int stateSave(String path);
    public static native int stateLoad(String path);

    /** The game's music engine: tempoU for every music player (256 = normal speed). Returns the players found. */
    public static native int musicTempo(int u);
    public static native String musicProbe();
    // ---- RetroAchievements (native/ra.c, rcheevos rc_client). Softcore only. ----
    public static native int raInit(String agent);
    public static native String raAgentClause();
    public static native void raLogin(String user, String passOrToken, boolean isToken);
    public static native void raLogout();
    public static native void raLoadGame(String romPath);
    public static native void raUnload();
    public static native void raReset();
    public static native void raResponse(int id, int status, byte[] body);
    public static native String raStatus();
    public static native String raToken();
    public static native String raPoll();
    public static native String raList();
    static volatile String agent = "SacredStonesDS";

    /** Called from native (any thread): does one rcheevos request on its own thread and hands the answer back. */
    static void httpRequest(final int id, final String url, final String post, final String contentType) {
        new Thread(new Runnable() { public void run() {
            int status = -2; byte[] body = new byte[0];   // -2: retryable client error
            java.net.HttpURLConnection c = null;
            try {
                c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("User-Agent", agent);
                if (post != null) {
                    byte[] d = post.getBytes("UTF-8");
                    c.setRequestMethod("POST"); c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", contentType);
                    c.setFixedLengthStreamingMode(d.length);
                    java.io.OutputStream o = c.getOutputStream(); o.write(d); o.close();
                }
                status = c.getResponseCode();
                java.io.InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) {
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    in.close(); body = bo.toByteArray();
                }
            } catch (Throwable t) { status = -2; }
            finally { if (c != null) c.disconnect(); }
            try { raResponse(id, status, body); } catch (Throwable ignored) { }
        } }, "ra-http").start();
    }
}
