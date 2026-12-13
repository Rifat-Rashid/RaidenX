package com.genius.raidenx;

import static org.junit.Assert.*;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

public class FlashCodecsTest {
    @Test public void everyFlashEffectMatchesTheDesktopWaveform() throws IOException {
        Path assets = Path.of("src/main/assets");
        byte[] raw = Files.readAllBytes(assets.resolve("effects.bin"));
        JsonValue bank = new JsonReader().parse(Files.readString(assets.resolve("audio-bank.json")));
        int checked = 0;
        for (JsonValue spec : bank.require("effects")) {
            String codec = spec.getString("codec");
            if (codec.equals("mp3")) continue;
            int offset = spec.getInt("offset"), length = spec.getInt("length");
            int channels = spec.getInt("channels", 1);
            int frames = spec.getInt("samples") / spec.getInt("plays", 1);
            boolean adpcm = codec.equals("adpcm");
            short[] decoded = adpcm ? FlashAdpcm.decode(raw, offset, length, frames, channels)
                    : Nellymoser.decode(raw, offset, length, frames);
            ShortBuffer reference = pcm(Path.of("../core/assets/audio", spec.name));
            assertEquals(spec.name, spec.getInt("samples") * channels, reference.remaining());
            assertEquals(spec.name, frames * channels, decoded.length);
            int peak = 0;
            for (int i = 0; reference.hasRemaining(); i++) {
                peak = Math.max(peak, Math.abs(reference.get() - decoded[i % decoded.length]));
            }
            assertTrue(spec.name + " peak " + peak, peak <= (adpcm ? 0 : 1));
            checked++;
        }
        assertEquals(33, checked);
    }

    private static ShortBuffer pcm(Path path) throws IOException {
        ByteBuffer wav = ByteBuffer.wrap(Files.readAllBytes(path)).order(ByteOrder.LITTLE_ENDIAN);
        wav.position(12);
        while (wav.remaining() >= 8) {
            int chunk = wav.getInt(), length = wav.getInt();
            if (chunk == 0x61746164) {
                wav.limit(wav.position() + length);
                return wav.asShortBuffer();
            }
            wav.position(wav.position() + length + (length & 1));
        }
        throw new IOException("Missing WAV samples in " + path);
    }

    @Test public void threeAndFourBitCodesUseTheirOwnIndexTables() throws IOException {
        assertArrayEquals(new short[]{0, 4, 12, -3},
                FlashAdpcm.decode(new byte[]{0x40, 0, 0, 0x2b, (byte) 0x80}, 0, 5, 4, 1));
        assertArrayEquals(new short[]{0, 11, -19},
                FlashAdpcm.decode(new byte[]{(byte) 0x80, 0, 0, 0x7f}, 0, 4, 3, 1));
    }

    @Test public void invalidRangesAndTruncatedBlocksAreRejected() {
        assertThrows(IOException.class, () -> Nellymoser.decode(new byte[64], 1, 64, 256));
        assertThrows(IOException.class, () -> Nellymoser.decode(new byte[64], 0, 64, 257));
        assertThrows(IOException.class, () -> FlashAdpcm.decode(new byte[3], 0, 3, 2, 1));
        assertThrows(IOException.class, () -> FlashAdpcm.decode(new byte[3], 0, 3, 1, 2));
        assertThrows(IOException.class, () -> FlashAdpcm.decode(new byte[9], -1, 3, 1, 1));
    }
}
