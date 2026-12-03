package com.zureviews.sslink;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RetroArch network commands (UDP, Settings > Network > Network Commands). Derived from Super Mario Advance Link's RetroArch.java
 * by Jack (github.com/Nihilspire/SMBA-Dual-Screen-Mods, GPL-2.0-or-later; credit: "playtester"), with the Mario block table, the
 * video mirror and the 3D feed removed and Fire Emblem 8's blocks put in.
 *
 * Every wanted block goes out as READ_CORE_MEMORY first and the replies are collected after, so one round costs about one frame
 * (RetroArch drains all waiting datagrams each frame). Answers go into a mirror of the GBA's IWRAM and EWRAM, and every read from the
 * page comes straight from that mirror and never waits on the network.
 *
 * Plain Java (no Android classes) so it runs against tests/mock_ra.py on the desktop.
 */
public final class RetroArch implements Runnable {
    public interface Listener { void onRound(); }

    // ------------------------------------------------------------------ the mirror
    final byte[] iw = new byte[0x8000], ew = new byte[0x40000];
    private byte[] region(int a) {
        switch (a >>> 24) { case 2: return ew; case 3: return iw; default: return null; }
    }
    /** One byte of the mirror, 0 for anything outside it. */
    public int peek(int a) { byte[] r = region(a); int o = a & 0xFFFFFF; return r == null || o >= r.length ? 0 : r[o] & 255; }

    // ------------------------------------------------------------------ what is read, and how often
    static final int STATE = 0, LEVEL = 1, OTHER = 2;
    static final class Block {
        final int addr, len, group, ms, off; final byte[] to;
        volatile long got, wanted; long sent;
        Block(int a, int n, int g, int ms, byte[] r) { addr = a; len = n; group = g; this.ms = ms; to = r; off = a & 0xFFFFFF; }
    }
    private final List<Block> table = new ArrayList<Block>();
    private final Map<Integer, Block> byAddr = new ConcurrentHashMap<Integer, Block>();
    private Block add(int a, int n, int g, int ms) {
        byte[] r = region(a);
        int o = a & 0xFFFFFF;
        if (r != null) n = Math.min(n, r.length - o);              // a block never runs past its region
        Block b = new Block(a, n, g, ms, r);
        synchronized (table) { table.add(b); }
        byAddr.put(a, b);
        return b;
    }

    public RetroArch() {
        // Phase 1: what the chapter strip and the unit views will need. About 9.5 KB a round, under the 12 KB a round budget.
        add(Fe8.BM_ST, 0xC0, STATE, 100);                           // gBmSt + gPlaySt (0202BCB0-0202BD70)
        add(Fe8.UNIT_BLUE, 62 * Fe8.UNIT_SIZE, STATE, 100);         // player units
        add(Fe8.UNIT_RED, (50 + 20) * Fe8.UNIT_SIZE, STATE, 100);   // enemy units, then NPC units (the arrays are back to back)
        add(Fe8.MAP_SIZE, 0x20, LEVEL, 500);                        // map size + grid pointers: changes on a new chapter
        add(Fe8.ACTIVE_UNIT_PTR, 4, STATE, 100);                    // gActiveUnit (EU address is a candidate, unverified)
    }

    // ------------------------------------------------------------------ the page's reads
    private static final class Spec { int[] addr, len; Block[][] by; }
    private final Map<String, Spec> specs = new HashMap<String, Spec>();
    private Spec spec(String s) {
        Spec sp;
        synchronized (specs) { sp = specs.get(s); }
        if (sp != null) return sp;
        String[] parts = s.split(",");
        sp = new Spec(); sp.addr = new int[parts.length]; sp.len = new int[parts.length]; sp.by = new Block[parts.length][];
        for (int i = 0; i < parts.length; i++) {
            String[] p = parts[i].split(":");
            int a = (int) Long.parseLong(p[0].trim(), 16), n = p.length > 1 ? Integer.parseInt(p[1].trim()) : 1;
            sp.addr[i] = a; sp.len[i] = n;
            List<Block> cov = new ArrayList<Block>();
            synchronized (table) { for (Block b : table) if (a < b.addr + b.len && b.addr < a + n) cov.add(b); }
            int have = 0; for (Block b : cov) have += Math.min(a + n, b.addr + b.len) - Math.max(a, b.addr);
            byte[] r = region(a);
            if (have < n && r != null && (a & 0xFFFFFF) + n <= r.length) { cov.clear(); cov.add(add(a, n, OTHER, 200)); }   // a read nobody planned for: its own block
            else if (have < n) cov.clear();                         // outside the mirror: never answers
            sp.by[i] = cov.toArray(new Block[0]);
        }
        synchronized (specs) { specs.put(s, sp); }
        return sp;
    }
    private static final char[] HX = "0123456789abcdef".toCharArray();
    /** "202bcf0:32,3004e60:4" (hex GBA addresses, decimal lengths) -> hex of the bytes in order, "" until all of them have been read. */
    public String mem(String s) {
        long now = System.currentTimeMillis();
        Spec sp;
        try { sp = spec(s); } catch (RuntimeException e) { return ""; }
        boolean ok = true; int total = 0;
        for (int i = 0; i < sp.addr.length; i++) {
            total += sp.len[i];
            if (sp.by[i].length == 0) ok = false;
            for (Block b : sp.by[i]) { b.wanted = now; if (now - b.got > FRESH_MS) ok = false; }
        }
        if (!ok) return "";
        char[] out = new char[total * 2]; int o = 0;
        for (int i = 0; i < sp.addr.length; i++) {
            byte[] r = region(sp.addr[i]); int a = sp.addr[i] & 0xFFFFFF;
            for (int k = 0; k < sp.len[i]; k++) { int v = r[a + k] & 255; out[o++] = HX[v >> 4]; out[o++] = HX[v & 15]; }
        }
        return new String(out);
    }
    /** The game state has been read recently. */
    public boolean stateFresh() {
        long now = System.currentTimeMillis();
        synchronized (table) { for (Block b : table) if (b.group == STATE && now - b.got > FRESH_MS) return false; }
        return true;
    }

    // ------------------------------------------------------------------ transport
    static final long KEEP_MS = 2500;      // a block nobody asked for in this long is no longer read (STATE ones are always read)
    static final long FRESH_MS = 3000;     // a block older than this counts as missing
    private volatile String host = "127.0.0.1";
    private volatile int port = 55355;
    private volatile boolean run;
    private volatile Listener listener;
    private Thread thread;
    private final List<String> outbox = new ArrayList<String>();
    volatile String state = "", system = "", game = "", crc = "", version = "", memErr = "";
    volatile long lastReply, lastStatus, lastMem, rounds, reads, bytes, pktSent, pktRecv;
    volatile String lastError = "";
    volatile int sent, got;

    /** What the link is doing, for the "not answering" screen: where it points, packets out and in, the last socket error. */
    public String diag() {
        return host + ":" + port + " | sent " + pktSent + ", received " + pktRecv + " | status \"" + state + "\"" + (lastError.isEmpty() ? "" : " | error " + lastError);
    }
    public void setTarget(String h, int p) { host = h; port = p; lastReply = 0; }
    public void setListener(Listener l) { listener = l; }
    public synchronized void start() {
        if (run) return;
        run = true;
        thread = new Thread(this, "retroarch");
        thread.setDaemon(true);
        thread.start();
    }
    public synchronized void stop() { run = false; if (thread != null) thread.interrupt(); thread = null; }
    public boolean linked() { return System.currentTimeMillis() - lastReply < 2000; }
    /** Memory reads are answering (RetroArch refuses them when the core gives it no memory map). */
    public boolean memOk() { return System.currentTimeMillis() - lastMem < 2000; }

    /** One-off command such as FAST_FORWARD or MENU_TOGGLE; sent with the next round. */
    public void send(String cmd) { synchronized (outbox) { outbox.add(cmd); } }

    @Override public void run() {
        DatagramSocket s = null;
        byte[] buf = new byte[65536];
        DatagramPacket in = new DatagramPacket(buf, buf.length);
        List<Block> now3 = new ArrayList<Block>();
        while (run) {
            try {
                if (s == null) { s = new DatagramSocket(); try { s.setReceiveBufferSize(1 << 20); } catch (Exception e) { } }
                InetAddress to = InetAddress.getByName(host);
                long now = System.currentTimeMillis();
                s.setSoTimeout(1);                                   // drop late replies from the last round
                try { for (int k = 0; k < 500; k++) { in.setLength(buf.length); s.receive(in); handle(buf, in.getLength()); } } catch (SocketTimeoutException e) { }
                boolean burst = false;
                List<String> cmds = new ArrayList<String>();
                synchronized (outbox) { cmds.addAll(outbox); outbox.clear(); }
                int expect = 0;
                if (now - lastStatus > 1000) { cmds.add("GET_STATUS"); expect++; if (version.isEmpty()) { cmds.add("VERSION"); expect++; } lastStatus = now; }
                // Most wanted first (the table's order), until the round's bytes run out. A first read may take more.
                synchronized (table) { for (Block b : table) if (b.got == 0 && (b.group == STATE || now - b.wanted <= KEEP_MS)) burst = true; }
                int budget = 12000 * (burst ? 3 : 1), used = 0;
                now3.clear();
                synchronized (table) {
                    for (Block b : table) {
                        if (b.group != STATE && now - b.wanted > KEEP_MS) continue;
                        if (now - b.sent < b.ms || used + b.len > budget) continue;
                        now3.add(b); used += b.len;
                    }
                }
                for (Block b : now3) { b.sent = now; cmds.add("READ_CORE_MEMORY " + Integer.toHexString(b.addr) + " " + b.len); expect++; }
                for (String c : cmds) {
                    byte[] d = (c + "\n").getBytes("US-ASCII");
                    s.send(new DatagramPacket(d, d.length, to, port)); pktSent++;
                }
                sent = now3.size();
                int replies = 0;
                long deadline = System.currentTimeMillis() + (linked() ? 120 : 300);
                while (replies < expect) {
                    long left = deadline - System.currentTimeMillis();
                    if (left <= 0) break;
                    s.setSoTimeout((int) left);
                    in.setLength(buf.length);
                    try { s.receive(in); } catch (SocketTimeoutException e) { break; }
                    replies++;
                    lastReply = System.currentTimeMillis();
                    handle(buf, in.getLength());
                }
                got = replies;
                rounds++; reads += now3.size(); bytes += used;
                Listener l = listener;
                if (l != null && linked()) l.onRound();
                Thread.sleep(Math.max(3, 100 - (System.currentTimeMillis() - now)));
            } catch (InterruptedException e) {
                break;
            } catch (Exception e) {
                lastError = e.toString();
                if (s != null) s.close();
                s = null;
                try { Thread.sleep(500); } catch (InterruptedException x) { break; }
            }
        }
        if (s != null) s.close();
    }

    private static int hexv(int c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1; }
    private static boolean starts(byte[] b, int n, String t) {
        if (n < t.length()) return false;
        for (int i = 0; i < t.length(); i++) if (b[i] != t.charAt(i)) return false;
        return true;
    }
    private void handle(byte[] b, int n) {
        pktRecv++;
        if (starts(b, n, "READ_CORE_MEMORY ")) {                     // READ_CORE_MEMORY 202bcb0 0A 1B ...  |  ... -1 no memory map defined
            int p = 17, a = 0, v;
            while (p < n && (v = hexv(b[p])) >= 0) { a = a << 4 | v; p++; }
            Block k = byAddr.get(a);
            if (k == null) return;
            if (p + 1 < n && b[p + 1] == '-') { memErr = new String(b, p + 1, n - p - 1).trim(); return; }
            int i = k.off, end = k.off + k.len, count = 0;
            while (p + 2 < n && i < end && b[p] == ' ') {
                int h = hexv(b[p + 1]), l = hexv(b[p + 2]);
                if (h < 0 || l < 0) break;
                k.to[i++] = (byte) (h << 4 | l); p += 3; count++;
            }
            if (count >= k.len) { k.got = System.currentTimeMillis(); lastMem = k.got; memErr = ""; }
        } else if (starts(b, n, "GET_STATUS ")) {
            // GET_STATUS PLAYING game_boy_advance,Fire Emblem - The Sacred Stones (Europe) (En,Fr,De,Es,It),crc32=b3005195  |  GET_STATUS CONTENTLESS
            String t = new String(b, 11, n - 11).trim();
            int sp = t.indexOf(' ');
            state = sp < 0 ? t : t.substring(0, sp);
            String info = sp < 0 ? "" : t.substring(sp + 1);
            int c1 = info.indexOf(','), ci = info.lastIndexOf(",crc32=");
            system = c1 < 0 ? info : info.substring(0, c1);
            game = c1 < 0 ? "" : info.substring(c1 + 1, ci > c1 ? ci : info.length());
            crc = ci < 0 ? "" : info.substring(ci + 7).trim().toLowerCase();
        } else if (starts(b, n, "VERSION ")) {
            version = new String(b, 8, n - 8).trim();
        } else if (n > 0 && b[0] >= '0' && b[0] <= '9' && version.isEmpty()) {
            version = new String(b, 0, n).trim();                    // older builds answer VERSION with the bare number
        }
    }
}
