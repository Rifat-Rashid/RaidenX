package com.genius.raidenx;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Debug;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.badlogic.gdx.ApplicationListener;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.backends.android.AndroidApplication;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameplayProfile;
import com.genius.raidenx.sim.WeaponInventory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public final class AndroidBattleProfile {
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    @Test
    public void measuresTheLiveGoldenDesertBossFight() throws Exception {
        Instrumentation runner = InstrumentationRegistry.getInstrumentation();
        Intent intent = new Intent(runner.getTargetContext(), AndroidLauncher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        AndroidLauncher activity = (AndroidLauncher) runner.startActivitySync(intent);
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            activity.postRunnable(() -> {
                try {
                    begin(activity, done);
                } catch (ReflectiveOperationException | RuntimeException error) {
                    failure.set(error);
                    done.countDown();
                }
            });
            assertTrue("Timed out profiling the render thread", done.await(45, TimeUnit.SECONDS));
            if (failure.get() != null) throw new AssertionError(failure.get());
        } finally {
            runner.runOnMainSync(activity::finish);
        }
    }

    static void prepareBattle(GameSimulation game) throws ReflectiveOperationException {
        game.startFromCheckpoint(GameSimulation.Difficulty.HARD, 4, 0, 3, 15, 1, 0, 0,
                new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.HOMING, 4));
        var wave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        wave.setAccessible(true);
        wave.invoke(game, 115);
        var protection = GameSimulation.class.getDeclaredField("invulnerableTicks");
        protection.setAccessible(true);
        protection.setInt(game, 10_000);
        for (int tick = 0; tick < 413; tick++) game.tick(GameSimulation.Input.NONE);
        var health = GameSimulation.Enemy.class.getDeclaredField("hp");
        health.setAccessible(true);
        for (GameSimulation.Enemy enemy : game.enemies()) health.setDouble(enemy, 50_000);
    }

    private static void begin(AndroidLauncher activity, CountDownLatch done) throws ReflectiveOperationException {
        RaidenXGame app = activity.game;
        app.activate(RaidenXGame.Action.NEW_GAME);
        GameSimulation game = app.session();
        prepareBattle(game);
        var renderer = RaidenXGame.class.getDeclaredField("renderer");
        renderer.setAccessible(true);
        var spriteBatch = GameRenderer.class.getDeclaredField("batch");
        spriteBatch.setAccessible(true);
        SpriteBatch batch = (SpriteBatch) spriteBatch.get(renderer.get(app));
        Gdx.input.getInputProcessor().keyDown(Keys.Z);
        var listener = AndroidApplication.class.getDeclaredField("listener");
        listener.setAccessible(true);
        listener.set(activity, new Sample(app, game, batch, done));
    }

    private static final class Sample implements ApplicationListener {
        private final ApplicationListener delegate;
        private final GameSimulation game;
        private final SpriteBatch batch;
        private final CountDownLatch done;
        private final long warmupEnd = System.nanoTime() + 4 * SECOND;
        private final List<Long> frameTimes = new ArrayList<>();
        private long start;
        private long lastFrame;
        private long startCpu;
        private int startDraws;
        private int startTick;
        private int projectiles;
        private int peakProjectiles;
        private long renderCpu;
        private long renderWall;
        private boolean reported;
        private GameplayProfile profile;

        Sample(ApplicationListener delegate, GameSimulation game, SpriteBatch batch, CountDownLatch done) {
            this.delegate = delegate;
            this.game = game;
            this.batch = batch;
            this.done = done;
        }

        @Override public void create() { delegate.create(); }
        @Override public void resize(int width, int height) { delegate.resize(width, height); }
        @Override public void pause() { delegate.pause(); }
        @Override public void resume() { delegate.resume(); }
        @Override public void dispose() { delegate.dispose(); }

        @Override
        public void render() {
            long entered = System.nanoTime();
            long cpu = Debug.threadCpuTimeNanos();
            delegate.render();
            if (reported) return;
            long now = System.nanoTime();
            if (now >= warmupEnd) {
                if (start == 0) {
                    start = now;
                    startCpu = Debug.threadCpuTimeNanos();
                    startDraws = batch.totalRenderCalls;
                    startTick = game.stageTick();
                    profile = GameplayProfile.start();
                } else {
                    frameTimes.add(now - lastFrame);
                    renderWall += now - entered;
                    renderCpu += Debug.threadCpuTimeNanos() - cpu;
                    int count = game.projectiles().size();
                    projectiles += count;
                    peakProjectiles = Math.max(peakProjectiles, count);
                }
            }
            lastFrame = now;
            if (start != 0 && now - start >= 12 * SECOND) {
                GameplayProfile.stop();
                report(now);
                Gdx.input.getInputProcessor().keyUp(Keys.Z);
                reported = true;
                done.countDown();
            }
        }

        private void report(long now) {
            int frames = frameTimes.size();
            frameTimes.sort(Long::compare);
            double elapsed = (now - start) / (double) SECOND;
            Log.i("RaidenXBattleProfile", String.format(Locale.ROOT,
                    "Golden Desert GLES %d at %dx%d, %.2fs, %d frames, %.2f FPS, p50 %.2f ms, p95 %.2f ms, "
                            + "GL thread %.2f CPU ms/frame, game render %.2f wall and %.2f CPU ms/frame, "
                            + "%.2f draws/frame, %.2f simulation ticks/s, "
                            + "%.2f mean and %d peak projectiles, sample_ns=%d..%d, %s",
                    Gdx.gl30 == null ? 2 : 3, Gdx.graphics.getWidth(), Gdx.graphics.getHeight(),
                    elapsed, frames, frames / elapsed,
                    frameTimes.get(frames / 2) / 1e6, frameTimes.get((int) Math.ceil(frames * .95) - 1) / 1e6,
                    (Debug.threadCpuTimeNanos() - startCpu) / 1e6 / frames,
                    renderWall / 1e6 / frames, renderCpu / 1e6 / frames,
                    (batch.totalRenderCalls - startDraws) / (double) frames,
                    (game.stageTick() - startTick) / elapsed, projectiles / (double) frames, peakProjectiles,
                    start, now, profile.report(frames)));
        }
    }
}
