package com.zureviews.sslink;

/**
 * Fire Emblem: The Sacred Stones (Europe) (En,Fr,De,Es,It), game code BE8P, 32 MB, the RetroAchievements version.
 * Addresses from RAM-MAP.md (USA decomp layouts, EU addresses found by static scan). Nothing here has been checked against the
 * running game yet: EWRAM ones are "same as USA" in the scan, gActiveUnit is a "likely".
 */
final class Fe8 {
    private Fe8() {}
    static final long ROM_CRC = 0xB3005195L;
    static final String ROM_CRC_HEX = "b3005195";
    static final long ROM_SIZE = 32L << 20;

    // EWRAM (same as USA)
    static final int BM_ST = 0x0202BCB0;          // map/camera state
    static final int PLAY_ST = 0x0202BCF0;        // chapter, turn, phase, gold, flags
    static final int UNIT_BLUE = 0x0202BE4C;      // 62 player units, 0x48 each
    static final int UNIT_RED = 0x0202CFBC;       // 50 enemy units
    static final int UNIT_GREEN = 0x0202DDCC;     // 20 NPC units
    static final int UNIT_SIZE = 0x48;
    static final int MAP_SIZE = 0x0202E4D4;       // map width, height, then the grid pointers up to gBmMapHidden
    // IWRAM (shifted on EU): USA 03004E50 has no refs, +0x10 has 361. Unverified.
    static final int ACTIVE_UNIT_PTR = 0x03004E60;
}
