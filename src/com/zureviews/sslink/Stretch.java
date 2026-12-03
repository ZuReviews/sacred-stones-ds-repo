package com.zureviews.sslink;

/**
 * Plays fast-forwarded audio at normal speed with the pitch kept (WSOLA): a block holding R frames' worth of sound comes out as 1/R
 * of the length, each chunk starting where its waveform best continues the previous one, then a short crossfade. Used with the music
 * engine's tempo cut to 1/R, so what is left is the song at its normal pace.
 */
final class Stretch {
    private static final int OVER = 128, SEARCH = 384;      // crossfade length and how far a chunk's start may slide, in stereo frames
    private final short[] tail = new short[OVER * 2];
    private boolean have;
    private short[] out = new short[8192];

    void reset() { have = false; }

    /** in: interleaved stereo, n shorts holding r times the wanted output. Returns the output in [short[], count] form via outN. */
    short[] process(short[] in, int n, int r) {
        int N = n / 2, M = N / r;
        outN = 0;
        if (M <= OVER + 8 || N < M + OVER + SEARCH) return out;      // too little to work with: drop it
        if (out.length < M * 2) out = new short[M * 2];
        int best = 0;
        if (have) {                                                     // slide the start to where it best continues the last chunk
            long bs = Long.MIN_VALUE;
            for (int c = 0; c <= SEARCH && c + M + OVER <= N; c += 2) {
                long sc = 0;
                for (int i = 0; i < OVER; i += 2) sc += (long) in[(c + i) * 2] * tail[i * 2];
                if (sc > bs) { bs = sc; best = c; }
            }
            for (int i = 0; i < OVER; i++) {                            // crossfade the old continuation into the new start
                int a = tail[i * 2], b = in[(best + i) * 2], a2 = tail[i * 2 + 1], b2 = in[(best + i) * 2 + 1];
                out[i * 2] = (short) ((a * (OVER - i) + b * i) / OVER); out[i * 2 + 1] = (short) ((a2 * (OVER - i) + b2 * i) / OVER);
            }
        } else {
            for (int i = 0; i < OVER * 2; i++) out[i] = in[i];
        }
        for (int i = OVER * 2; i < M * 2; i++) out[i] = in[best * 2 + i];
        for (int i = 0; i < OVER * 2; i++) tail[i] = in[(best + M) * 2 + i];   // what would have come next
        have = true;
        outN = M * 2;
        return out;
    }
    int outN;
}
