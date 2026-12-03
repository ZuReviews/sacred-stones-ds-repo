package com.zureviews.sslink;
/** Desktop check against tests/mock_ra.py: link, game id, blocks read, FAST_FORWARD arrives. */
public class RaCheck {
    public static void main(String[] a) throws Exception {
        RetroArch ra = new RetroArch(); ra.setTarget("127.0.0.1", Integer.parseInt(a[0])); ra.start();
        LinkCore core = new LinkCore(ra);
        Thread.sleep(1500);
        System.out.println("problem(rom ok)=[" + core.problem(true, true) + "] problem(no rom)=[" + core.problem(false, false) + "]");
        System.out.println("state=" + ra.state + " crc=" + ra.crc + " ver=" + ra.version + " game=" + ra.game);
        System.out.println("gPlaySt+0E=" + ra.mem("202bcfe:1") + " (want 07)  stateFresh=" + ra.stateFresh());
        ra.mem("202e4d4:8"); Thread.sleep(600);
        System.out.println("map header 202e4d4:8=" + ra.mem("202e4d4:8") + " (want 16 zeros)");
        System.out.println("outside mirror=[" + ra.mem("8000000:4") + "] (want empty)");
        ra.send("FAST_FORWARD"); Thread.sleep(400);
        ra.stop();
        System.out.println("rounds=" + ra.rounds + " bytes/round=" + (ra.rounds == 0 ? 0 : ra.bytes / ra.rounds));
    }
}
