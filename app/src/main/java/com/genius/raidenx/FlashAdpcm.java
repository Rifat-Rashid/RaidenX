package com.genius.raidenx;

import java.io.IOException;

/** SWF DefineSound ADPCM. Blocks are bit-aligned, with a new predictor every 4096 frames. */
final class FlashAdpcm {
    private static final int[] STEP = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544,
            598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707,
            1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871,
            5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635,
            13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
    };
    private static final int[][] ADJUST = {
            {-1, 2},
            {-1, -1, 2, 4},
            {-1, -1, -1, -1, 2, 4, 6, 8},
            {-1, -1, -1, -1, -1, -1, -1, -1, 1, 2, 4, 6, 8, 10, 13, 16}
    };

    private final byte[] data;
    private int bit;

    private FlashAdpcm(byte[] data, int offset) {
        this.data = data;
        bit = offset * 8;
    }

    private int read(int size) {
        int value = 0;
        for (int i = 0; i < size; i++, bit++) {
            value = (value << 1) | ((data[bit >>> 3] >>> (7 - (bit & 7))) & 1);
        }
        return value;
    }

    static short[] decode(byte[] data, int offset, int length, int frames, int channels) throws IOException {
        if (offset < 0 || length < 1 || offset > data.length - length || frames < 1 || frames > 1_000_000
                || (channels != 1 && channels != 2)) throw new IOException("Invalid Flash ADPCM clip");
        FlashAdpcm reader = new FlashAdpcm(data, offset);
        int width = reader.read(2) + 2;
        int blocks = (frames + 4095) / 4096;
        int bits = 2 + channels * (blocks * 22 + (frames - blocks) * width);
        if ((bits + 7) / 8 != length) throw new IOException("Incorrect Flash ADPCM block length");
        int sign = 1 << (width - 1);
        int[] change = ADJUST[width - 2];
        int[] index = new int[channels];
        short[] pcm = new short[frames * channels];
        for (int frame = 0, out = 0; frame < frames; frame++) {
            for (int ch = 0; ch < channels; ch++, out++) {
                if (frame % 4096 == 0) {
                    pcm[out] = (short) reader.read(16);
                    index[ch] = reader.read(6);
                    continue;
                }
                int code = reader.read(width);
                int magnitude = code & (sign - 1);
                int step = STEP[index[ch]];
                int difference = step >> (width - 1);
                for (int mask = sign >> 1; mask != 0; mask >>= 1, step >>= 1) {
                    if ((magnitude & mask) != 0) difference += step;
                }
                int predicted = pcm[out - channels] + ((code & sign) == 0 ? difference : -difference);
                pcm[out] = (short) Math.max(-32768, Math.min(32767, predicted));
                index[ch] = Math.max(0, Math.min(88, index[ch] + change[magnitude]));
            }
        }
        return pcm;
    }
}
