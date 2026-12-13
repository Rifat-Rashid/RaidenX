package com.genius.raidenx;

import java.io.IOException;

/** Decode mono Nellymoser ASAO blocks from the game's SWF on the sound preload thread. */
final class Nellymoser {
    private static final int BINS = 124, DETAIL = 198;
    private final int[] energy = new int[BINS], widths = new int[BINS];
    private final float[] gain = new float[BINS];
    private final double[] spectrum = new double[128], overlap = new double[128];
    private final double[] real = new double[64], imag = new double[64];
    private final byte[] data;
    private int bit;

    // Only parity is needed from the zero-seeded additive random sequence used
    // by the reference WAV exporter. Reset it and the overlap for every sound.
    private long noise = 0x60f744b379472a00L;

    private Nellymoser(byte[] data) { this.data = data; }

    static short[] decode(byte[] data, int offset, int length, int frames) throws IOException {
        if (frames < 1 || frames > 1_000_000 || offset < 0 || offset > data.length - length
                || length != ((frames + 255) / 256) * 64) throw new IOException("Invalid Nellymoser block count");
        Nellymoser decoder = new Nellymoser(data);
        short[] pcm = new short[frames];
        for (int pos = 0; pos < frames; pos += 256, offset += 64) {
            decoder.readBands(offset * 8);
            decoder.synthesize(offset * 8 + 116, pcm, pos);
            if (pos + 128 < frames) decoder.synthesize(offset * 8 + 116 + DETAIL, pcm, pos + 128);
        }
        return pcm;
    }

    // Fields are little-endian and never wider than six bits.
    private int read(int width) {
        int at = bit >>> 3;
        int shift = bit & 7;
        int word = data[at] & 255;
        if (shift + width > 8) word |= (data[at + 1] & 255) << 8;
        bit += width;
        return (word >>> shift) & ((1 << width) - 1);
    }

    private void readBands(int start) {
        bit = start;
        int level = NellyTables.START[read(6)];
        int max = level;
        for (int band = 0, bin = 0; band < NellyTables.WIDTH.length; band++) {
            if (band > 0) level += NellyTables.DELTA[read(5)];
            max = Math.max(level, max);
            float scale = (float) (Math.pow(2, level / 2048.0) / 8);
            for (int i = 0; i < NellyTables.WIDTH[band]; i++, bin++) {
                energy[bin] = level;
                gain[bin] = scale;
            }
        }
        allocate(max);
    }

    private static int shift(int value, int bits) {
        return bits < 0 ? value >> -bits : value << bits;
    }

    private int cost(int offset, int precision) {
        int total = 0;
        int half = 1 << (precision - 1);
        for (int value : energy) {
            total += Math.max(0, Math.min(6, (value - offset + half) >> precision));
        }
        return total;
    }

    // Fixed-point bit allocation adapted from FFmpeg n8.0 libavcodec/nellymoser.c
    // (MIT, see assets/nellymoser-license.txt). The rounding, search limit and
    // tie break affect where every subsequent codeword starts in the 198 bits.
    private void allocate(int max) {
        int scale = Integer.numberOfLeadingZeros(max) - 17;
        int precision = scale + 11;
        int total = -(DETAIL << precision);
        for (int i = 0; i < BINS; i++) {
            energy[i] = (3 * (short) shift(energy[i], scale)) >> 2;
            total += energy[i];
        }
        int normalize = Integer.numberOfLeadingZeros(Math.abs(total)) - 1;
        int offset = shift((((total << normalize) >> 16) * 4228) >> 15, 12 - normalize);
        int error = cost((short) offset, precision) - DETAIL;
        if (error != 0) {
            int expand = Integer.numberOfLeadingZeros(Math.abs(error)) - 17;
            int stride = shift(((error << expand) * 4228) >> 15, precision - 4 - expand);
            int other = offset, otherError = error;
            int step = 1;
            for (; step < 20; step++) {
                other = offset;
                otherError = error;
                offset += stride;
                error = cost((short) offset, precision) - DETAIL;
                if (error * otherError <= 0) break;
            }
            while (error != 0 && step++ < 20) {
                int mid = (offset + other) >> 1;
                int diff = cost((short) mid, precision) - DETAIL;
                if (diff * error < 0) {
                    other = offset;
                    otherError = error;
                }
                offset = mid;
                error = diff;
            }
            if (Math.abs(otherError) < Math.abs(error)
                    || (Math.abs(otherError) == Math.abs(error) && error > 0)) offset = other;
        }
        int remaining = DETAIL;
        for (int i = 0; i < BINS; i++) {
            int bits = (energy[i] - offset + (1 << (precision - 1))) >> precision;
            widths[i] = Math.min(remaining, Math.min(6, Math.max(0, bits)));
            remaining -= widths[i];
        }
    }

    private void synthesize(int start, short[] pcm, int out) {
        bit = start;
        for (int i = 0; i < BINS; i++) {
            int width = widths[i];
            if (width == 0) {
                long sign = ((noise >>> 40) ^ (noise >>> 9)) & 1;
                noise = (noise >>> 1) | (sign << 63);
                spectrum[i] = (float) (gain[i] * (sign == 0 ? Math.sqrt(.5) : -Math.sqrt(.5)));
            } else {
                spectrum[i] = gain[i] * NellyTables.VALUE[(1 << width) - 1 + read(width)];
            }
        }
        for (int i = BINS; i < 128; i++) spectrum[i] = 0;
        cosineTransform();
        // Unfold the DCT-IV into a sine-windowed 256-sample inverse MDCT.
        for (int i = 0; i < 128; i++) {
            double current = i < 64 ? spectrum[64 + i] : -spectrum[191 - i];
            double tail = i < 64 ? -spectrum[63 - i] : -spectrum[i - 64];
            double value = overlap[i] + current * WINDOW[i];
            overlap[i] = tail * WINDOW[127 - i];
            if (out + i < pcm.length) pcm[out + i] = (short) Math.max(-32768, Math.min(32767, Math.rint(value)));
        }
    }

    private static final double[] WINDOW = new double[128];
    private static final double[] COS = new double[64], SIN = new double[64];
    private static final double[] ROOT_R = new double[32], ROOT_I = new double[32];
    static {
        for (int i = 0; i < 128; i++) WINDOW[i] = Math.sin(Math.PI * (i + .5) / 256);
        for (int i = 0; i < 64; i++) {
            double angle = Math.PI * (i + .125) / 128;
            COS[i] = Math.cos(angle);
            SIN[i] = Math.sin(angle);
        }
        for (int i = 0; i < 32; i++) {
            ROOT_R[i] = Math.cos(Math.PI * i / 32);
            ROOT_I[i] = Math.sin(Math.PI * i / 32);
        }
    }

    // Pair even and reversed odd bins. Two rotations around a positive-sign
    // 64-point FFT give all 128 cosine coefficients without a dense matrix.
    private void cosineTransform() {
        for (int k = 0; k < 64; k++) {
            int dest = Integer.reverse(k) >>> 26;
            double even = spectrum[2 * k], odd = spectrum[127 - 2 * k];
            real[dest] = even * COS[k] + odd * SIN[k];
            imag[dest] = even * SIN[k] - odd * COS[k];
        }
        for (int half = 1; half < 64; half *= 2) {
            for (int base = 0; base < 64; base += 2 * half) {
                for (int j = 0; j < half; j++) {
                    int left = base + j, right = left + half, root = j * (32 / half);
                    double x = real[right] * ROOT_R[root] - imag[right] * ROOT_I[root];
                    double y = real[right] * ROOT_I[root] + imag[right] * ROOT_R[root];
                    real[right] = real[left] - x;
                    imag[right] = imag[left] - y;
                    real[left] += x;
                    imag[left] += y;
                }
            }
        }
        for (int k = 0; k < 64; k++) {
            spectrum[2 * k] = real[k] * COS[k] - imag[k] * SIN[k];
            spectrum[127 - 2 * k] = real[k] * SIN[k] + imag[k] * COS[k];
        }
    }
}
