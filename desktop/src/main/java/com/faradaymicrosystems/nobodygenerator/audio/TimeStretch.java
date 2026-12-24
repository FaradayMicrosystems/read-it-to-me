package com.faradaymicrosystems.nobodygenerator.audio;

import java.util.Arrays;

/**
 * Plays speech faster or slower without changing its pitch (WSOLA): short overlapping slices are
 * laid closer together or further apart, each nudged to where it lines up best with the last.
 */
public final class TimeStretch {
    private final int half; // half a slice; also the overlap
    private final int seek; // how far a slice may be nudged each way
    private final float[] window;
    private float[] in = new float[0];
    private int inLen;
    /** Input position of in[0]. */
    private long inStart;
    /** Ideal input position of the next slice. */
    private double nextAt;
    /** Second half of the last slice, faded out, waiting for the next to overlap it. */
    private float[] tail;
    /** Where the last slice would carry on naturally; the next should resemble this. */
    private long naturalNext;

    public TimeStretch(int sampleRate) {
        half = sampleRate * 15 / 1000;
        seek = sampleRate * 8 / 1000;
        window = new float[half];
        for (int i = 0; i < half; i++) window[i] = (float) (0.5 - 0.5 * Math.cos(Math.PI * (i + 0.5) / half));
    }

    /** Input samples used up so far. */
    public long consumed() {
        return (long) nextAt;
    }

    /** Takes in some sound and gives back whatever is ready at this speed. */
    public short[] process(short[] samples, float speed) {
        if (inLen + samples.length > in.length) in = Arrays.copyOf(in, (inLen + samples.length) * 2);
        for (short s : samples) in[inLen++] = s;

        float[] out = new float[Math.max(half, (int) (inLen / speed) + 2 * half)];
        int n = 0;
        while (true) {
            long ideal = (long) nextAt;
            long needed = Math.max(ideal + seek + 2L * half, naturalNext + half);
            if (needed > inStart + inLen) break;
            long at = tail == null ? ideal : bestMatch(ideal);
            if (n + half > out.length) out = Arrays.copyOf(out, out.length * 2);
            int p = (int) (at - inStart);
            for (int i = 0; i < half; i++) {
                out[n + i] = tail == null ? in[p + i] : tail[i] + in[p + i] * window[i];
            }
            n += half;
            if (tail == null) tail = new float[half];
            for (int i = 0; i < half; i++) tail[i] = in[p + half + i] * (1 - window[i]);
            naturalNext = at + half;
            nextAt += half * (double) speed;
            discardBefore(Math.min((long) nextAt - seek, naturalNext));
        }
        short[] result = new short[n];
        for (int i = 0; i < n; i++) result[i] = (short) Math.max(-32768, Math.min(32767, Math.round(out[i])));
        return result;
    }

    private long bestMatch(long ideal) {
        int ref = (int) (naturalNext - inStart);
        long best = Math.max(ideal, inStart);
        double bestScore = Double.NEGATIVE_INFINITY;
        // Coarse pass, then refine around the winner.
        for (long at = Math.max(ideal - seek, inStart); at <= ideal + seek; at += 4) {
            double score = similarity(ref, (int) (at - inStart), 2);
            if (score > bestScore) {
                bestScore = score;
                best = at;
            }
        }
        long centre = best;
        bestScore = Double.NEGATIVE_INFINITY;
        for (long at = Math.max(centre - 3, inStart); at <= Math.min(centre + 3, ideal + seek); at++) {
            double score = similarity(ref, (int) (at - inStart), 1);
            if (score > bestScore) {
                bestScore = score;
                best = at;
            }
        }
        return best;
    }

    private double similarity(int a, int b, int step) {
        double dot = 0;
        double energy = 1;
        for (int i = 0; i < half; i += step) {
            dot += in[a + i] * in[b + i];
            energy += in[b + i] * in[b + i];
        }
        return dot / Math.sqrt(energy);
    }

    private void discardBefore(long position) {
        int drop = (int) Math.min(position - inStart, inLen);
        if (drop <= 0) return;
        System.arraycopy(in, drop, in, 0, inLen - drop);
        inLen -= drop;
        inStart += drop;
    }
}
