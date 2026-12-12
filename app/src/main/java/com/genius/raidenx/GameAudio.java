package com.genius.raidenx;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;
import android.util.SparseArray;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.badlogic.gdx.backends.android.DefaultAndroidAudio;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.JsonValue;
import com.genius.raidenx.sim.GameplayProfile;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicInteger;

/** Keep one SoundPool sample per unique effect and give each cue independent playback controls. */
final class GameAudio extends DefaultAndroidAudio implements GameAssets.AudioCatalog {
    private static final String TAG = "RaidenXAudio";
    private final SoundPool pool;
    private final Map<String, Effect> effects = new LinkedHashMap<>();
    private final FlashMusic music;
    private final SparseArray<Sample> loading = new SparseArray<>();
    private final ArrayDeque<Sample> pending = new ArrayDeque<>();
    // Limit outstanding decoder work so a direct checkpoint load can change the order.
    private final Semaphore slots = new Semaphore(3);
    private volatile boolean disposed;
    final AtomicInteger failures = new AtomicInteger();

    GameAudio(Context context, AndroidApplicationConfiguration config) {
        super(context, config);
        music = new FlashMusic(context);
        pool = new SoundPool.Builder().setMaxStreams(config.maxSimultaneousSounds)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            Sample effect;
            synchronized (loading) {
                effect = loading.get(id);
                if (effect == null || disposed) return;
                loading.remove(id);
                slots.release();
            }
            if (status == 0) effect.loaded(id);
            else effect.failed("decode status " + status);
        });
        AssetManager assets = context.getAssets();
        Map<String, Sample> samples = new LinkedHashMap<>();
        // The title can trigger both impacts as soon as the first frame is drawn.
        for (String name : new String[]{"title-missile-hit.wav", "projectile.wav",
                "startup-burst.wav", "startup-enemy-shot.wav", "menu-launch.wav", "vulcan.wav",
                "stage5-boss-warning.wav"}) {
            String filename = music.aliases.getString(name, name);
            samples.computeIfAbsent(filename, Sample::new);
        }
        try {
            for (String name : assets.list("audio")) {
                if (name.endsWith(".wav")) samples.computeIfAbsent(name, Sample::new);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot list game audio", e);
        }
        for (JsonValue effect : music.effects) samples.computeIfAbsent(effect.name, Sample::new);
        for (Sample sample : samples.values()) effects.put(sample.name, new Effect(sample));
        for (JsonValue alias : music.aliases) {
            if (!alias.name.endsWith(".wav")) continue;
            Sample source = samples.get(alias.asString());
            if (source == null) throw new IllegalStateException("Missing effect for " + alias.name);
            effects.put(alias.name, new Effect(source));
        }
        pending.addAll(samples.values());
        new Thread(() -> preload(assets), "RaidenX-sounds").start();
    }

    private void preload(AssetManager assets) {
        while (!disposed) {
            slots.acquireUninterruptibly();
            Sample effect;
            synchronized (pending) {
                effect = pending.poll();
            }
            if (effect == null || disposed) return;
            try {
                if (music.effects.has(effect.name)) {
                    music.openEffect(effect.name, wave -> {
                        load(effect, wave.getFD(), 0, wave.length());
                        return null;
                    });
                } else {
                    try (AssetFileDescriptor fd = assets.openFd("audio/" + effect.name)) {
                        load(effect, fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                    }
                }
            } catch (IOException e) {
                slots.release();
                effect.failed(e.toString());
            }
        }
    }

    private void load(Sample effect, FileDescriptor file, long offset, long length) throws IOException {
        synchronized (loading) {
            if (disposed) return;
            int id = pool.load(file, offset, length, 1);
            if (id == 0) throw new IOException("load rejected");
            loading.put(id, effect);
        }
    }

    @Override public boolean hasAudio(String name) {
        return effects.containsKey(name) || (name.endsWith(".mp3")
                && music.contains(name.substring(0, name.length() - 4)));
    }

    @Override public Music newMusic(FileHandle file) {
        return music.open(file.nameWithoutExtension(), super::newMusic);
    }

    @Override public void prepareMusic(FileHandle file) { music.prepare(file.nameWithoutExtension()); }
    @Override public void clearPreparedMusic() { music.clearPrepared(); }

    @Override public Sound newSound(FileHandle file) {
        Effect effect = effects.get(file.name());
        if (effect == null) throw new IllegalArgumentException("Unknown effect " + file);
        if (effect.source.sample == 0) effect.source.prioritize();
        return effect;
    }

    void stopEffects() {
        for (Effect effect : effects.values()) effect.stop();
    }

    @Override public void pause() {
        stopEffects();
        super.pause();
    }

    @Override public void dispose() {
        disposed = true;
        stopEffects();
        music.dispose();
        slots.release();
        synchronized (loading) {
            pool.setOnLoadCompleteListener(null);
            pool.release();
            loading.clear();
        }
        super.dispose();
    }

    final class Sample {
        final String name;
        final ArrayList<Effect> cues = new ArrayList<>();
        volatile int sample;

        Sample(String name) { this.name = name; }

        void loaded(int id) {
            sample = id;
            for (Effect cue : cues) cue.playPending();
        }

        void failed(String reason) {
            sample = -1;
            error(reason);
        }

        void prioritize() {
            synchronized (pending) {
                if (pending.remove(this)) pending.addFirst(this);
            }
        }

        void error(String reason) {
            failures.incrementAndGet();
            Log.e(TAG, name + " " + reason);
        }
    }

    // The same handle controls a queued request and its eventual SoundPool stream.
    static final class Voice {
        long handle, queuedAt;
        int stream;
        float gain, pitch, pan;
        boolean loop, paused;
    }

    // Alias cues share decoded bytes but own independent playback handles. Calls from
    // the render thread, the loader callback and audio focus changes share this lock.
    final class Effect implements Sound {
        final Sample source;
        final Voice[] voices = new Voice[16];
        long sequence;

        Effect(Sample source) {
            this.source = source;
            source.cues.add(this);
        }

        private long start(float volume, float pitch, float pan, boolean loop) {
            long start = GameplayProfile.begin();
            try {
                return playSample(volume, pitch, pan, loop);
            } finally {
                GameplayProfile.end(GameplayProfile.Phase.AUDIO, start);
            }
        }

        private synchronized long playSample(float volume, float pitch, float pan, boolean loop) {
            if (disposed || source.sample < 0) return -1;
            long handle = ++sequence;
            int slot = (int) (handle % voices.length);
            Voice voice = voices[slot];
            if (voice == null) voices[slot] = voice = new Voice();
            if (voice.stream != 0 && voice.loop) pool.stop(voice.stream);
            voice.handle = handle;
            voice.stream = 0;
            voice.gain = volume;
            voice.pitch = pitch;
            voice.pan = pan;
            voice.loop = loop;
            voice.paused = false;
            if (source.sample == 0) {
                voice.queuedAt = System.nanoTime();
                source.prioritize();
            } else {
                voice.queuedAt = 0;
                playReady(voice);
            }
            return voice.handle == 0 ? -1 : handle;
        }

        private synchronized void playPending() {
            for (Voice voice : voices) {
                if (voice != null && voice.handle != 0 && voice.stream == 0 && !voice.paused) playReady(voice);
            }
        }

        private void playReady(Voice voice) {
            if (disposed || source.sample <= 0) return;
            // Keep the former cold-load deadline, without freezing a frame or playing stale hits.
            if (!voice.loop && voice.queuedAt != 0 && System.nanoTime() - voice.queuedAt > 350_000_000L) {
                voice.handle = 0;
                source.error("load timeout");
                return;
            }
            voice.stream = pool.play(source.sample, voice.gain * Math.min(1, 1 - voice.pan),
                    voice.gain * Math.min(1, 1 + voice.pan), voice.loop ? 2 : 1, voice.loop ? -1 : 0, voice.pitch);
            if (voice.stream == 0) {
                voice.handle = 0;
                source.error("play rejected");
            }
        }

        synchronized Voice find(long handle) {
            if (handle <= 0) return null;
            Voice voice = voices[(int) (handle % voices.length)];
            return voice != null && voice.handle == handle ? voice : null;
        }

        @Override public long play() { return play(1); }
        @Override public long play(float gain) { return play(gain, 1, 0); }
        @Override public long play(float gain, float pitch, float pan) { return start(gain, pitch, pan, false); }
        @Override public long loop() { return loop(1); }
        @Override public long loop(float gain) { return loop(gain, 1, 0); }
        @Override public long loop(float gain, float pitch, float pan) { return start(gain, pitch, pan, true); }
        @Override public synchronized void stop() {
            for (Voice v : voices) if (v != null && v.handle != 0) stop(v.handle);
        }
        @Override public synchronized void pause() {
            for (Voice v : voices) if (v != null && v.handle != 0) pause(v.handle);
        }
        @Override public synchronized void resume() {
            for (Voice v : voices) if (v != null && v.handle != 0) resume(v.handle);
        }
        @Override public synchronized void stop(long id) {
            Voice v = find(id);
            if (v == null) return;
            if (v.stream != 0) pool.stop(v.stream);
            v.handle = 0;
            v.stream = 0;
        }
        @Override public synchronized void pause(long id) {
            Voice v = find(id);
            if (v == null) return;
            v.paused = true;
            if (v.stream != 0) pool.pause(v.stream);
        }
        @Override public synchronized void resume(long id) {
            Voice v = find(id);
            if (v == null || !v.paused) return;
            v.paused = false;
            if (v.stream != 0) pool.resume(v.stream);
            else playReady(v);
        }
        @Override public synchronized void setLooping(long id, boolean looping) {
            Voice v = find(id);
            if (v == null) return;
            v.loop = looping;
            if (v.stream != 0) pool.setLoop(v.stream, looping ? -1 : 0);
        }
        @Override public synchronized void setPitch(long id, float pitch) {
            Voice v = find(id);
            if (v == null) return;
            v.pitch = pitch;
            if (v.stream != 0) pool.setRate(v.stream, pitch);
        }
        @Override public void setVolume(long id, float gain) { setPan(id, 0, gain); }
        @Override public synchronized void setPan(long id, float pan, float gain) {
            Voice v = find(id);
            if (v == null) return;
            v.pan = pan;
            v.gain = gain;
            if (v.stream != 0) pool.setVolume(v.stream, gain * Math.min(1, 1 - pan), gain * Math.min(1, 1 + pan));
        }
        // Multiple scenes can use one effect. Only the owning GameAudio releases the sample.
        @Override public void dispose() { stop(); }
    }
}
