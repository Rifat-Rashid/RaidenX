package com.genius.raidenx;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.util.Log;
import android.util.SparseArray;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.badlogic.gdx.backends.android.DefaultAndroidAudio;
import com.badlogic.gdx.files.FileHandle;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Keep the small effects bank alive across stage changes. Music still streams via LibGDX. */
final class GameAudio extends DefaultAndroidAudio {
    private static final String TAG = "RaidenXAudio";
    private final SoundPool pool;
    private final Map<String, Effect> effects = new LinkedHashMap<>();
    private final SparseArray<Effect> loading = new SparseArray<>();
    private final ArrayDeque<Effect> pending = new ArrayDeque<>();
    // Limit outstanding decoder work so a direct checkpoint load can change the order.
    private final Semaphore slots = new Semaphore(3);
    private volatile boolean disposed;
    final AtomicInteger failures = new AtomicInteger();

    GameAudio(Context context, AndroidApplicationConfiguration config) {
        super(context, config);
        pool = new SoundPool.Builder().setMaxStreams(config.maxSimultaneousSounds)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
        pool.setOnLoadCompleteListener((p, id, status) -> {
            synchronized (loading) {
                Effect effect = loading.get(id);
                if (effect == null || disposed) return;
                loading.remove(id);
                slots.release();
                if (status == 0) effect.sample = id;
                else effect.error("decode status " + status);
                effect.ready.countDown();
            }
        });
        AssetManager assets = context.getAssets();
        // The title can trigger both impacts as soon as the first frame is drawn.
        for (String name : new String[]{"title-missile-hit.wav", "projectile.wav",
                "startup-burst.wav", "startup-enemy-shot.wav", "menu-launch.wav", "vulcan.wav",
                "stage5-boss-warning.wav"}) {
            effects.put(name, new Effect(name));
        }
        try {
            for (String name : assets.list("audio")) {
                if (name.endsWith(".wav")) effects.put(name, new Effect(name));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Cannot list game audio", e);
        }
        pending.addAll(effects.values());
        new Thread(() -> preload(assets), "RaidenX-sounds").start();
    }

    private void preload(AssetManager assets) {
        while (!disposed) {
            slots.acquireUninterruptibly();
            Effect effect;
            synchronized (pending) {
                effect = pending.poll();
            }
            if (effect == null || disposed) return;
            try (AssetFileDescriptor fd = assets.openFd("audio/" + effect.name)) {
                synchronized (loading) {
                    if (disposed) return;
                    int id = pool.load(fd, 1);
                    if (id == 0) throw new IOException("load rejected");
                    loading.put(id, effect);
                }
            } catch (IOException e) {
                slots.release();
                effect.error(e.toString());
                effect.ready.countDown();
            }
        }
    }

    @Override public Music newMusic(FileHandle file) {
        // The original MP3 payloads lack Flash's separate seek and end points.
        return super.newMusic(Gdx.files.internal("music/" + file.nameWithoutExtension() + ".flac"));
    }

    @Override public Sound newSound(FileHandle file) {
        Effect effect = effects.get(file.name());
        if (effect == null) throw new IllegalArgumentException("Unknown effect " + file);
        if (effect.sample == 0) effect.prioritize();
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
        slots.release();
        synchronized (loading) {
            pool.setOnLoadCompleteListener(null);
            pool.release();
            loading.clear();
        }
        super.dispose();
    }

    private final class Effect implements Sound {
        final String name;
        final CountDownLatch ready = new CountDownLatch(1);
        final int[] streams = new int[16];
        int cursor;
        volatile int sample;

        Effect(String name) { this.name = name; }

        void prioritize() {
            synchronized (pending) {
                if (pending.remove(this)) pending.addFirst(this);
            }
        }

        void error(String reason) {
            failures.incrementAndGet();
            Log.e(TAG, name + " " + reason);
        }

        private long start(float volume, float pitch, float pan, boolean loop) {
            // Only the render thread may wait. The main thread delivers load callbacks.
            if (sample == 0) {
                prioritize();
                try {
                    if (!ready.await(350, TimeUnit.MILLISECONDS)) error("load timeout");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return -1;
                }
                if (sample == 0) return -1;
            }
            int id = pool.play(sample, volume * Math.min(1, 1 - pan), volume * Math.min(1, 1 + pan),
                    loop ? 2 : 1, loop ? -1 : 0, pitch);
            if (id == 0) {
                error("play rejected");
                return -1;
            }
            streams[cursor] = id;
            cursor = (cursor + 1) % streams.length;
            return id;
        }

        @Override public long play() { return play(1); }
        @Override public long play(float gain) { return play(gain, 1, 0); }
        @Override public long play(float gain, float pitch, float pan) { return start(gain, pitch, pan, false); }
        @Override public long loop() { return loop(1); }
        @Override public long loop(float gain) { return loop(gain, 1, 0); }
        @Override public long loop(float gain, float pitch, float pan) { return start(gain, pitch, pan, true); }
        @Override public void stop() {
            for (int i = 0; i < streams.length; i++) {
                if (streams[i] != 0) pool.stop(streams[i]);
                streams[i] = 0;
            }
        }
        @Override public void pause() { for (int id : streams) if (id != 0) pool.pause(id); }
        @Override public void resume() { for (int id : streams) if (id != 0) pool.resume(id); }
        @Override public void stop(long id) { pool.stop((int) id); }
        @Override public void pause(long id) { pool.pause((int) id); }
        @Override public void resume(long id) { pool.resume((int) id); }
        @Override public void setLooping(long id, boolean looping) { pool.setLoop((int) id, looping ? -1 : 0); }
        @Override public void setPitch(long id, float pitch) { pool.setRate((int) id, pitch); }
        @Override public void setVolume(long id, float gain) { pool.setVolume((int) id, gain, gain); }
        @Override public void setPan(long id, float pan, float gain) {
            pool.setVolume((int) id, gain * Math.min(1, 1 - pan), gain * Math.min(1, 1 + pan));
        }
        // Multiple scenes can use one effect. Only the owning GameAudio releases the sample.
        @Override public void dispose() { stop(); }
    }
}
