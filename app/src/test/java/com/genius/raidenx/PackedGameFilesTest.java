package com.genius.raidenx;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import org.junit.Test;
import org.tukaani.xz.LZMA2Options;
import org.tukaani.xz.LZMAOutputStream;

public class PackedGameFilesTest {
    private static byte[] pack(byte[] data) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        LZMA2Options options = new LZMA2Options(1);
        options.setDictSize(4096);
        try (LZMAOutputStream encoder = new LZMAOutputStream(output, options, data.length)) {
            encoder.write(data);
        }
        return output.toByteArray();
    }

    @Test public void restoresDataAcrossDictionaryBoundaries() throws IOException {
        byte[] original = new byte[150013];
        for (int i = 0; i < original.length; i++) original[i] = (byte) (i * i / 17);
        assertArrayEquals(original, PackedGameFiles.decode(new ByteArrayInputStream(pack(original))));
    }

    @Test public void rejectsTruncationAndTrailingBytes() throws IOException {
        byte[] data = pack(new byte[18000]);
        reject(Arrays.copyOf(data, 10));
        reject(Arrays.copyOf(data, data.length - 1));
        reject(Arrays.copyOf(data, data.length + 1));
    }

    @Test public void rejectsOversizedDictionaryAndOutputBeforeAllocation() throws IOException {
        byte[] data = pack(new byte[64]);
        data[4] = 0x40;
        reject(data);
        data[4] = 0;
        data[8] = 0x40;
        reject(data);
    }

    private static void reject(byte[] data) {
        assertThrows(IOException.class, () -> PackedGameFiles.decode(new ByteArrayInputStream(data)));
    }
}
