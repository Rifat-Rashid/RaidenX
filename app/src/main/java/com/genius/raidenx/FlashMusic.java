package com.genius.raidenx;

import android.content.Context;
import android.content.res.AssetManager;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.utils.GdxRuntimeException;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.badlogic.gdx.utils.StreamUtils;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.Arrays;

/** Decode the original SWF audio and apply each cue's playback window before Android plays it. */
final class FlashMusic {
    static { System.loadLibrary("raiden_music"); }

    private static native short[] decodeWindow(byte[] mp3, int rate, int seek, int count);

    interface PlayerFactory {
        Music open(FileDescriptor descriptor);
    }

    interface WaveReader<T> {
        T read(RandomAccessFile wave) throws IOException;
    }

    private final File cache;
    private final AssetManager assets;
    private final JsonValue tracks;
    final JsonValue aliases;
    final JsonValue effects;
    private byte[] effectData;
    private final StagePreloader<RandomAccessFile> upcoming =
            new StagePreloader<>("RaidenX music", FlashMusic::closeWave);

    FlashMusic(Context context) {
        cache = context.getCacheDir();
        assets = context.getAssets();
        try (InputStream input = new ByteArrayInputStream(PackedGameFiles.load(assets, "audio-bank.json"))) {
            JsonValue bank = new JsonReader().parse(input);
            tracks = bank.require("tracks");
            aliases = bank.require("aliases");
            effects = bank.require("effects");
        } catch (IOException e) {
            throw new GdxRuntimeException("Missing Android audio index", e);
        }
    }

    boolean contains(String name) {
        return name.equals("menu-cycle") || tracks.has(name);
    }

    int rate(String name) {
        return tracks.require(name.equals("menu-cycle") ? "menu" : name).getInt("rate");
    }

    private short[] window(String name) throws IOException {
        JsonValue spec = tracks.require(name);
        String path = aliases.getString(name + ".mp3", name + ".mp3");
        try (InputStream input = assets.open("audio/" + path)) {
            short[] pcm = decodeWindow(StreamUtils.copyStreamToByteArray(input),
                    spec.getInt("rate"), spec.getInt("seek"), spec.getInt("samples"));
            if (pcm == null) throw new IOException("Invalid SWF MP3 window for " + name);
            return pcm;
        }
    }

    short[] decode(String name) throws IOException {
        if (!name.equals("menu-cycle")) return window(name);
        short[] intro = window("title");
        short[] menu = window("menu");
        if (2 * rate("title") != rate("menu")) throw new IOException("Unexpected menu sample rates");
        short[] joined = new short[2 * intro.length + menu.length];
        doubleRate(intro, joined);
        System.arraycopy(menu, 0, joined, 2 * intro.length, menu.length);
        return joined;
    }

    // Half-sample phase of the 32-tap Kaiser interpolator used in the 11,025 -> 22,050 Hz
    // reference render, measured with a unit impulse. The even phase is the original sample.
    private static final int[] HALF = {-2, 6, -17, 36, -71, 126, -212, 338,
            -519, 774, -1132, 1646, -2427, 3759, -6698, 20774};

    private static void doubleRate(short[] in, short[] out) {
        for (int i = 0; i < in.length; i++) {
            long value = 0;
            for (int j = 0; j < HALF.length; j++) {
                int left = Math.abs(i - 15 + j);
                int right = i + 16 - j;
                if (right >= in.length) right = 2 * in.length - 1 - right;
                value += (long) HALF[j] * (in[left] + in[right]);
            }
            out[2*i] = in[i];
            out[2*i + 1] = (short) Math.max(Short.MIN_VALUE,
                    Math.min(Short.MAX_VALUE, Math.round(value / 32762.0)));
        }
    }

    void prepare(String name) {
        upcoming.prepare(name, () -> createWave(rate(name), decode(name)));
    }

    void clearPrepared() { upcoming.clear(); }
    void dispose() { upcoming.close(); }

    Music open(String name, PlayerFactory factory) {
        RandomAccessFile prepared = upcoming.take(name);
        try (RandomAccessFile wave = prepared != null ? prepared : createWave(rate(name), decode(name))) {
            return factory.open(wave.getFD());
        } catch (IOException e) {
            throw new GdxRuntimeException("Cannot prepare music " + name, e);
        }
    }

    // Called on the sound preload worker. SoundPool keeps the decoded sample across stages.
    <T> T openEffect(String name, WaveReader<T> reader) throws IOException {
        if (effectData == null) {
            try (InputStream input = assets.open("effects.bin")) {
                effectData = StreamUtils.copyStreamToByteArray(input);
            }
        }
        JsonValue spec = effects.require(name);
        int offset = spec.getInt("offset"), length = spec.getInt("length");
        if (offset < 0 || length <= 0 || offset > effectData.length - length)
            throw new IOException("Invalid audio range for " + name);
        int rate = spec.getInt("rate");
        int channels = spec.getInt("channels", 1);
        int frames = spec.getInt("samples");
        int plays = spec.getInt("plays", 1);
        if (frames < 1 || frames > 1_000_000 || plays < 1 || frames % plays != 0)
            throw new IOException("Invalid sample window for " + name);
        short[] samples;
        switch (spec.getString("codec")) {
            case "mp3":
                samples = decodeWindow(Arrays.copyOfRange(effectData, offset, offset + length),
                        rate, spec.getInt("seek"), frames / plays);
                break;
            case "nellymoser":
                samples = Nellymoser.decode(effectData, offset, length, frames / plays);
                break;
            case "adpcm":
                samples = FlashAdpcm.decode(effectData, offset, length, frames / plays, channels);
                break;
            default:
                throw new IOException("Unknown SWF audio codec for " + name);
        }
        if (samples == null || samples.length != frames / plays * channels)
            throw new IOException("Invalid SWF playback window for " + name);
        if (plays > 1) {
            int cycle = samples.length;
            samples = Arrays.copyOf(samples, cycle * plays);
            for (int pos = cycle; pos < samples.length; pos += cycle) {
                System.arraycopy(samples, 0, samples, pos, cycle);
            }
        }
        try (RandomAccessFile file = createWave(rate, samples, channels)) {
            return reader.read(file);
        }
    }

    private static void closeWave(RandomAccessFile file) {
        try { file.close(); } catch (IOException ignored) { }
    }

    private RandomAccessFile createWave(int rate, short[] samples) throws IOException {
        return createWave(rate, samples, 1);
    }

    // Android duplicates the descriptor. Unlink immediately so an interrupted
    // load cannot leave a decoded file in the app cache.
    private RandomAccessFile createWave(int rate, short[] samples, int channels) throws IOException {
        File temp = File.createTempFile("rx-audio-", ".wav", cache);
        RandomAccessFile file = null;
        try {
            file = new RandomAccessFile(temp, "rw");
            if (!temp.delete()) throw new IOException("Could not unlink temporary audio");
            writeWave(file.getChannel(), rate, samples, channels);
            file.seek(0);
            return file;
        } catch (IOException | RuntimeException | Error failure) {
            if (file != null) closeWave(file);
            throw failure;
        } finally {
            if (temp.exists()) temp.delete();
        }
    }

    private static void writeWave(FileChannel output, int rate, short[] samples, int channels) throws IOException {
        int bytes = samples.length * 2;
        ByteBuffer block = ByteBuffer.allocate(Math.min(65536, 44 + bytes)).order(ByteOrder.LITTLE_ENDIAN);
        block.putInt(0x46464952).putInt(36 + bytes).putInt(0x45564157); // RIFF, WAVE
        block.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels);
        block.putInt(rate).putInt(rate * 2 * channels).putShort((short) (2 * channels)).putShort((short) 16);
        block.putInt(0x61746164).putInt(bytes); // data
        for (int offset = 0; offset < samples.length;) {
            int n = Math.min(samples.length - offset, block.remaining() / 2);
            block.asShortBuffer().put(samples, offset, n);
            block.limit(block.position() + n * 2);
            block.position(0);
            while (block.hasRemaining()) output.write(block);
            block.clear();
            offset += n;
        }
    }
}
