package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class FlashMusicTest {
    static JsonValue probes() throws IOException {
        try (InputStream input = InstrumentationRegistry.getInstrumentation().getContext()
                .getAssets().open("audio-probes.json")) {
            return new JsonReader().parse(input);
        }
    }

    @Test public void prepareOriginalEffectsForSoundPool() throws IOException {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        FlashMusic audio = new FlashMusic(context);
        boolean export = "true".equals(InstrumentationRegistry.getArguments().getString("exportPcm"));
        assertEquals(55, audio.effects.size);
        for (JsonValue effect : audio.effects) {
            audio.openEffect(effect.name, wave -> {
                assertEquals(effect.name, 0L, wave.getFilePointer());
                int channels = effect.getInt("channels", 1);
                assertEquals(effect.name, 44L + 2L * channels * effect.getInt("samples"), wave.length());
                wave.seek(22);
                assertEquals(effect.name, channels, Short.reverseBytes(wave.readShort()));
                assertEquals(effect.name, effect.getInt("rate"), Integer.reverseBytes(wave.readInt()));
                assertEquals(effect.name, effect.getInt("rate") * 2 * channels, Integer.reverseBytes(wave.readInt()));
                assertEquals(effect.name, 2 * channels, Short.reverseBytes(wave.readShort()));
                if (export) {
                    // Export the entire file as received by SoundPool, including its WAV header.
                    wave.seek(0);
                    byte[] bytes = new byte[(int) wave.length()];
                    wave.readFully(bytes);
                    // The host verifier replaces the release APK before pulling these files.
                    // Android can evict cache entries during that installation.
                    File target = new File(context.getNoBackupFilesDir(), "effect-" + effect.name);
                    try (FileOutputStream file = new FileOutputStream(target)) {
                        file.write(bytes);
                    }
                }
                return null;
            });
        }
    }

    @Test public void decoderPreservesFlashSampleWindowsAndMenuJoin() throws IOException {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        FlashMusic music = new FlashMusic(context);
        boolean export = "true".equals(InstrumentationRegistry.getArguments().getString("exportPcm"));
        for (JsonValue reference : probes()) {
            String name = reference.name;
            long start = System.nanoTime();
            short[] samples = music.decode(name);
            long elapsed = System.nanoTime() - start;
            assertEquals(name, reference.getInt("rate"), music.rate(name));
            assertEquals(name, reference.getInt("samples"), samples.length);
            if (export) {
                try (FileOutputStream file = new FileOutputStream(new File(context.getNoBackupFilesDir(), name + ".pcm"))) {
                    ByteBuffer bytes = ByteBuffer.allocate(2 * samples.length).order(ByteOrder.LITTLE_ENDIAN);
                    bytes.asShortBuffer().put(samples);
                    file.write(bytes.array());
                }
            }
            int peak = 0;
            for (JsonValue probe : reference.require("probes")) {
                int[] expected = probe.asIntArray();
                for (int i = 1; i < expected.length; i++) {
                    peak = Math.max(peak, Math.abs(samples[expected[0] + i - 1] - expected[i]));
                }
            }
            android.util.Log.i("RaidenXTest", name + " decoded in " + elapsed / 1000000f + " ms, peak error " + peak);
            // Independent ISO decoders round differently. The joined intro also passes through a FIR.
            assertTrue(name + " peak PCM difference " + peak, peak <= (name.equals("menu-cycle") ? 12 : 4));
        }
    }
}
