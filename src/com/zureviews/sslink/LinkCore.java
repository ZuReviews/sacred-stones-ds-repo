package com.zureviews.sslink;

/**
 * What is in the way of reading the game, with no Android in it so tests/ can run it on the desktop. After Super Mario Advance
 * Link's LinkCore (Jack, GPL-2.0-or-later); its stats tracker and 3D feed are gone.
 */
final class LinkCore {
    final RetroArch ra;
    LinkCore(RetroArch r) { ra = r; }

    /** "" if nothing is in the way. The page says what to do about each. */
    String problem(boolean haveRom, boolean romOk) {
        if (!haveRom) return "norom";
        if (!romOk) return "badrom";
        if (!ra.linked()) return "noreply";
        String st = ra.state, c = ra.crc;
        if (st.isEmpty()) return "noreply";
        if (st.equals("CONTENTLESS")) return "nogame";
        if (!c.isEmpty() && !c.equals(Fe8.ROM_CRC_HEX)) return "wrong";
        if (!ra.memOk() && !ra.memErr.isEmpty()) return "nomap";
        return "";
    }
}
