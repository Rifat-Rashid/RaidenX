package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.InputMultiplexer;
import com.badlogic.gdx.Preferences;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.backends.android.AndroidGraphics;
import com.badlogic.gdx.backends.android.AndroidMusic;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.PixmapIO;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.FrameBuffer;
import com.badlogic.gdx.math.Rectangle;
import com.genius.raidenx.sim.AndroidCampaignPilot;
import com.genius.raidenx.sim.CampaignPilot;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.HqCampaignPilot;
import com.genius.raidenx.sim.WeaponInventory;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class PortraitGameplayTest {
    private static final int CAMPAIGN_DECISION_TICKS = 2;
    private static final int CAMPAIGN_MAX_PLANNING_STEP = 6;
    private static final int[] PILOT_ANDROID_KEYS = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X};
    private static final int LIFECYCLE_SLOT = 4;
    private static final String LIFECYCLE_SLOT_KEY = "slot-5";
    private static final String LIFECYCLE_NAME = "LIF.5";
    private static final int LIFECYCLE_START_SCORE = 42_500;
    private static final int LIFECYCLE_BONUS = 6_000;
    private static final WeaponInventory.Snapshot LIFECYCLE_WEAPONS = new WeaponInventory.Snapshot(
            WeaponInventory.Primary.PLASMA, 4, WeaponInventory.Secondary.HOMING, 2, 3);
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();

    @Test
    public void spriteBatchKeepsEveryBattlePixelAndReducesDraws() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            renderer.setAccessible(true);
            GameRenderer scene = (GameRenderer) renderer.get(activity.game);
            var spriteBatch = GameRenderer.class.getDeclaredField("batch");
            spriteBatch.setAccessible(true);
            SpriteBatch batch = (SpriteBatch) spriteBatch.get(scene);
            GameSimulation game = new GameSimulation(1);
            ViewportLayout layout = activity.game.viewport();
            game.setPortraitFlightBounds(layout.flightTop(), layout.flightBottom());
            AndroidBattleProfile.prepareBattle(game);
            for (int ticks : new int[] {32, 180, 260}) {
                for (int i = 0; i < ticks; i++) {
                    game.tick(new GameSimulation.Input(false, false, false, false, true, false));
                }
                onRenderThread(activity, () -> {
                    SpriteBatchComparison.battle(scene, game, batch);
                    return null;
                });
            }
            onRenderThread(activity, () -> {
                SpriteBatchComparison.overlapAndLimits();
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void transparentControlsFadeOnlyNearTheJet() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            onRenderThread(activity, () -> {
                ViewportLayout layout = new ViewportLayout();
                layout.resize(600, 1200, 1.5f, true, 0, 0, 0, 0);
                GameInput input = new GameInput(activity.game, layout);
                FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, 600, 1200, false);
                SpriteBatch batch = new SpriteBatch();
                FlightControls controls = new FlightControls(batch, layout);
                target.begin();
                try {
                    batch.getProjectionMatrix().setToOrtho2D(0, 0, 600, 1200);
                    Rectangle pad = new Rectangle(layout.padX - layout.padRadius, layout.padY - layout.padRadius,
                            layout.padRadius * 2, layout.padRadius * 2);
                    Rectangle[] areas = {pad, layout.bomb, layout.fire, layout.pause};
                    long[] baseline = new long[areas.length];
                    for (int pass = -1; pass < areas.length; pass++) {
                        float x = pass < 0 ? 300 : areas[pass].x + areas[pass].width / 2;
                        float y = pass < 0 ? 600 : areas[pass].y + areas[pass].height / 2;
                        Gdx.gl.glClearColor(0, 0, 0, 1);
                        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                        controls.draw(input, 1200, x, y, true);
                        Pixmap pixels = Pixmap.createFromFrameBuffer(0, 0, 600, 1200);
                        try {
                            for (int i = 0; i < areas.length; i++) {
                                Rectangle box = areas[i];
                                long brightness = 0;
                                int visible = 0;
                                for (int a = (int) box.x; a < box.x + box.width; a++) {
                                    for (int b = (int) box.y; b < box.y + box.height; b++) {
                                        int red = pixels.getPixel(a, 1199 - b) >>> 24;
                                        brightness += red;
                                        if (red > 5) visible++;
                                    }
                                }
                                if (pass < 0) {
                                    assertTrue("Missing control " + i, visible > box.area() * 0.02f);
                                    assertTrue("Control obscures scenery " + i, visible < box.area() * 0.35f);
                                    baseline[i] = brightness;
                                } else if (pass == i) {
                                    assertTrue("Control must fade near the ship", brightness < baseline[i] / 3);
                                } else if (i == 0 || i == 3) {
                                    assertEquals("Distant control changed", baseline[i], brightness);
                                }
                            }
                        } finally {
                            pixels.dispose();
                        }
                    }
                } finally {
                    target.end();
                    controls.dispose();
                    batch.dispose();
                    target.dispose();
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }


    @Test
    public void bootsInPortraitAndAcceptsMovementFireBombAndCancellationTogether() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                    && activity.game.viewport().menu.width > 0);
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, activity.getRequestedOrientation());
            Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
            SystemClock.sleep(300);
            capture(activity, "title-animation-portrait.png");
            tap(menu.x + menu.width * 0.5f, menu.y + menu.height * 0.84f);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STARTUP);
            SystemClock.sleep(3_400);
            capture(activity, "startup-portrait.png");
            SystemClock.sleep(3_900);
            capture(activity, "startup-credits-portrait.png");
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU, 12_000);
            waitFor(activity, () -> activity.game.menuSourceFrame() >= 12);
            capture(activity, "main-menu-portrait.png");
            waitFor(activity, () -> activity.game.menuSourceFrame() >= 24);
            long[] firstSample = onRenderThread(activity, PortraitGameplayTest::renderSample);
            waitFor(activity, () -> activity.game.menuSourceFrame() >= 92);
            long[] lastSample = onRenderThread(activity, PortraitGameplayTest::renderSample);
            android.util.Log.i("RaidenXTest", "Animated menu submitted " + (lastSample[0] - firstSample[0])
                    + " frames in " + (lastSample[1] - firstSample[1]) / 1_000_000 + " ms");
            capture(activity, "main-menu-portrait-later.png");
            tap(menu.x + menu.width * 0.5f, menu.y + menu.height * 0.88f);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.SETTINGS);
            SystemClock.sleep(170);
            capture(activity, "settings-menu-portrait.png");
            backTo(activity, RaidenXGame.Screen.MENU);
            tap(menu.x + menu.width * 0.5f, menu.y + menu.height * 0.7f);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU_LAUNCH);
            captureMenu(activity, "new-game-confirmation-portrait.png");
            waitFor(activity, () -> activity.game.session().phase() == GameSimulation.Phase.PLAYING);
            captureMenu(activity, "controls-idle.png");
            int startingBombs = onRenderThread(activity, () -> activity.game.session().bombs());
            float[][] points = onRenderThread(activity, () -> {
                ViewportLayout layout = activity.game.viewport();
                return new float[][] {
                        {layout.padX + layout.padRadius * 0.75f, layout.padY},
                        {layout.fire.x + layout.fire.width / 2, layout.fire.y + layout.fire.height / 2},
                        {layout.bomb.x + layout.bomb.width / 2, layout.bomb.y + layout.bomb.height / 2}
                };
            });

            long down = SystemClock.uptimeMillis();
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, points, 1));
            assertTrue(touch(down, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), points, 2));
            waitFor(activity, () -> activity.game.session().shipX() >= 175
                    && activity.game.session().projectiles().stream().anyMatch(
                            shot -> shot.type() == GameSimulation.ProjectileType.VULCAN));
            capture(activity, "controls-firing.png");
            assertTrue(touch(down, MotionEvent.ACTION_POINTER_DOWN | (2 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), points, 3));
            waitFor(activity, () -> activity.game.session().bombs() == startingBombs - 1);
            double xBeforeTurn = onRenderThread(activity, () -> activity.game.session().shipX());
            points[0][0] = onRenderThread(activity, () -> {
                ViewportLayout layout = activity.game.viewport();
                return layout.padX - layout.padRadius * 0.75f;
            });
            assertTrue(touch(down, MotionEvent.ACTION_MOVE, points, 3));
            waitFor(activity, () -> activity.game.session().shipX() < xBeforeTurn);
            assertTrue(touch(down, MotionEvent.ACTION_CANCEL, points, 3));
            waitFor(activity, () -> {
                GameInput applied = (GameInput) Gdx.input.getInputProcessor();
                return !applied.isFiring() && !applied.isBombing();
            });
            SystemClock.sleep(80);
            double xAfterCancel = onRenderThread(activity, () -> activity.game.session().shipX());
            assertTrue(xAfterCancel < 285);
            SystemClock.sleep(150);
            assertEquals(xAfterCancel, onRenderThread(activity, () -> activity.game.session().shipX()), 0.001);
            backTo(activity, RaidenXGame.Screen.PAUSED);
            SystemClock.sleep(200);
            capture(activity, "pause-menu-portrait.png");
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            tapSourcePoint(stage, 150, 179);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (stage.x + stage.width * 0.95f), (int) (stage.y + stage.height * 87 / 350)) == 0);
            captureMenu(activity, "pause-information-portrait.png");
            tapSourcePoint(stage, 150, 208);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (stage.x + stage.width * 0.95f), (int) (stage.y + stage.height * 87 / 350)) < 0);
            backTo(activity, RaidenXGame.Screen.RUN);
            exerciseCampaignTouchInput(activity);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static long[] renderSample() {
        return new long[] {Gdx.graphics.getFrameId(), System.nanoTime()};
    }

    @Test
    public void stageOneDoorsAndRunwayReachThePortraitEdges() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var field = RaidenXGame.class.getDeclaredField("renderer");
            field.setAccessible(true);
            var renderer = (GameRenderer) field.get(activity.game);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                GameInput input = (GameInput) Gdx.input.getInputProcessor();
                var mosaic = new MenuLaunchSequence(0);
                mosaic.advance(0.8f);
                int w = Gdx.graphics.getBackBufferWidth(), h = Gdx.graphics.getBackBufferHeight();
                for (int tick : new int[]{-1, 0, 40, 80, 135, 170, 217}) {
                    while (game.stageTick() < tick) game.tick(GameSimulation.Input.NONE);
                    renderer.draw(tick < 0 ? RaidenXGame.Screen.MENU_LAUNCH : RaidenXGame.Screen.RUN,
                            game, input, 0, null, 0, new OriginalMenuNavigation(), 0, null, null, null,
                            0, tick < 0 ? mosaic : null, false);
                    if (tick <= 0) assertTrue("Metal panels at both edges", marginBrightness(w, h) > 100);
                    if (tick == 80) {
                        Rectangle stage = activity.game.viewport().stage;
                        int deckHeight = (int) (h - stage.y - stage.height) - 1;
                        if (deckHeight > 0) {
                            int lane = Math.round(stage.x + stage.width * 0.30f);
                            Pixmap deck = Pixmap.createFromFrameBuffer(lane, 0, 1, deckHeight);
                            try {
                                for (int y = 0; y < deckHeight; y++) {
                                    int pixel = deck.getPixel(0, y);
                                    assertTrue("Gap in the launch deck at " + y,
                                            (pixel >>> 8 & 255) > (pixel >>> 16 & 255));
                                }
                            } finally {
                                deck.dispose();
                            }
                        }
                    }
                    if (tick >= 80 && tick < 217) {
                        assertEquals(GameSimulation.Phase.LAUNCHING, game.phase());
                        Pixmap row = Pixmap.createFromFrameBuffer(0, h / 24, w, 1);
                        try {
                            int panel = 0;
                            for (int x = 0; x < w; x++) {
                                int pixel = row.getPixel(x, 0);
                                if (Math.abs((pixel >>> 24) - 6) <= 1 && Math.abs((pixel >>> 16 & 255) - 11) <= 1
                                        && Math.abs((pixel >>> 8 & 255) - 16) <= 1) panel++;
                            }
                            assertTrue("Unpainted lower edge at " + tick, panel < w / 10);
                        } finally {
                            row.dispose();
                        }
                    }
                    if (tick == 217) assertTrue(game.controlsEnabled());
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void portraitSteeringReachesBothEdgesAndRendersTheJet() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0 && activity.hasWindowFocus());
            var immunity = GameSimulation.class.getDeclaredField("invulnerableTicks");
            immunity.setAccessible(true);
            float[][] pad = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                for (int i = 0; i < 217; i++) game.tick(GameSimulation.Input.NONE);
                // This visual check needs both edges in one run. JVM tests exercise lethal collisions.
                try {
                    immunity.setInt(game, 1500);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                ViewportLayout layout = activity.game.viewport();
                return new float[][] {{layout.padX, layout.padY - layout.padRadius * 0.75f}};
            });
            long down = SystemClock.uptimeMillis();
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, pad, 1));
            try {
                for (boolean top : new boolean[]{true, false}) {
                    if (!top) {
                        pad[0][1] = onRenderThread(activity, () -> {
                            ViewportLayout layout = activity.game.viewport();
                            return layout.padY + layout.padRadius * 0.75f;
                        });
                        assertTrue(touch(down, MotionEvent.ACTION_MOVE, pad, 1));
                    }
                    waitFor(activity, () -> {
                        ViewportLayout layout = activity.game.viewport();
                        double limit = top ? layout.flightTop() + 15 : layout.flightBottom() - 15;
                        return Math.abs(activity.game.session().shipY() - limit) < 0.01;
                    });
                    int[] center = onRenderThread(activity, () -> {
                        ViewportLayout layout = activity.game.viewport();
                        GameSimulation game = activity.game.session();
                        return new int[]{Math.round(layout.stage.x + (float) game.shipX() * layout.scale),
                                Math.round(layout.stage.y + (float) game.shipY() * layout.scale),
                                Math.round(layout.scale * 10)};
                    });
                    SystemClock.sleep(120);
                    Bitmap frame = instrumentation.getUiAutomation().takeScreenshot();
                    assertNotNull(frame);
                    try {
                        int red = 0;
                        for (int x = center[0] - center[2]; x <= center[0] + center[2]; x++) {
                            for (int y = center[1] - center[2]; y <= center[1] + center[2]; y++) {
                                int pixel = frame.getPixel(x, y);
                                int r = android.graphics.Color.red(pixel);
                                if (r > 110 && r > 2 * android.graphics.Color.green(pixel)
                                        && r > 2 * android.graphics.Color.blue(pixel)) red++;
                            }
                        }
                        assertTrue("Jet missing at " + (top ? "top" : "bottom"), red > center[2]);
                        try (FileOutputStream out = new FileOutputStream(new File(activity.getCacheDir(),
                                top ? "flight-top.png" : "flight-bottom.png"))) {
                            frame.compress(Bitmap.CompressFormat.PNG, 100, out);
                        }
                    } finally {
                        frame.recycle();
                    }
                }
            } finally {
                touch(down, MotionEvent.ACTION_UP, pad, 1);
            }
        } finally {
            finish(activity);
        }
    }

    @Test
    public void stageOneWalkersRenderFourRegisteredFeetAndIndependentTurrets() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0 && activity.hasWindowFocus());
            var damage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
            var immunity = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var discard = RaidenXGame.class.getDeclaredField("discardFrameElapsed");
            damage.setAccessible(true);
            immunity.setAccessible(true);
            discard.setAccessible(true);
            onRenderThread(activity, () -> {
                RaidenXGame app = activity.game;
                app.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = app.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15);
                try {
                    immunity.setInt(game, 10000);
                    for (int variant = 0; variant < 2; variant++) {
                        int wave = variant == 0 ? 102 : 108;
                        for (int i = 0; i < 6000 && game.stageFrame() != wave; i++) game.tick(GameSimulation.Input.NONE);
                        assertEquals(wave, game.stageFrame());
                        GameSimulation.EnemyType type = variant == 0
                                ? GameSimulation.EnemyType.BOSS1A : GameSimulation.EnemyType.BOSS1B;
                        GameSimulation.Enemy boss = game.enemies().stream().filter(e -> e.type() == type)
                                .findFirst().orElseThrow();
                        // SWF frame, turret angle, hull X and hull Y from the live clip trace.
                        double[][] samples = variant == 0
                                ? new double[][] {{161, 0, 149.95, 104.95}, {285, 75, 149.9, 73.05}}
                                : new double[][] {{82, 66, 149.9, 67.1}, {112, 156, 149.95, 104.95}};
                        for (double[] sample : samples) {
                            int target = (int) sample[0];
                            for (int i = 0; i < 200 && boss.positionFrame() < target; i++) game.tick(GameSimulation.Input.NONE);
                            discard.setBoolean(app, true);
                            app.render();
                            assertEquals(target, boss.positionFrame());
                            assertEquals(sample[1], boss.rotation(), .001);
                            assertEquals(sample[2], boss.x(), .001);
                            assertEquals(sample[3], boss.y(), .001);
                            checkWalkerFeet(activity, variant, target);
                        }
                        if (variant == 0) damage.invoke(game, boss, 10000.0);
                    }
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private void checkWalkerFeet(AndroidLauncher activity, int variant, int target) {
        ViewportLayout view = activity.game.viewport();
        Pixmap frame = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(),
                Gdx.graphics.getBackBufferHeight());
        try {
            File file = new File(activity.getCacheDir(), "walker-" + (variant + 1) + "-" + target + ".png");
            PixmapIO.writePNG(Gdx.files.absolute(file.getAbsolutePath()), frame, -1, true);
            int color = variant == 0 ? 0x202010 : 0x161c09;
            int r = Math.round(18 * view.scale);
            float[][] feet = {{48.95f, 56.66f}, {251.37f, 29.11f}, {211.81f, 223.03f}, {76.19f, 179.97f}};
            if (target == 285) feet = new float[][] {{50.78f, -15.06f}, {230.63f, 15.83f}, {214.28f, 159.41f}, {75.99f, 184.7f}};
            if (target == 82) feet = new float[][] {{51.88f, -28.26f}, {226.66f, 13.49f}, {214.69f, 147.16f}, {76.15f, 185.19f}};
            for (float[] foot : feet) {
                int x = Math.round(view.stage.x + foot[0] * view.scale);
                int y = Math.round(frame.getHeight() - view.stage.y - foot[1] * view.scale);
                if (y - r < 0 || y + r >= frame.getHeight()) continue;
                int pixels = 0;
                for (int row = y - r; row <= y + r; row++) {
                    for (int col = x - r; col <= x + r; col++) {
                        if (frame.getPixel(col, row) >>> 8 == color) pixels++;
                    }
                }
                assertTrue("Missing foot at " + x + ", " + y, pixels > 10 * view.scale * view.scale);
            }
        } finally {
            frame.dispose();
        }
    }

    @Test
    public void stageOneBossAllowsDownwardReversalsByKeyboardAndPad() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0 && activity.hasWindowFocus());
            var immunity = GameSimulation.class.getDeclaredField("invulnerableTicks");
            immunity.setAccessible(true);
            GameSimulation game = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation session = activity.game.session();
                try {
                    immunity.setInt(session, 10000);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                for (int i = 0; i < 6000 && session.stageFrame() != 102; i++) session.tick(GameSimulation.Input.NONE);
                assertEquals(102, session.stageFrame());
                return session;
            });
            ViewportLayout layout = activity.game.viewport();
            double bottom = layout.flightBottom() - 15;
            long keys = SystemClock.uptimeMillis();
            try {
                sendHardwareKey(keys, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z);
                sendHardwareKey(keys, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP);
                waitFor(activity, () -> game.shipY() < 200);
                sendHardwareKey(keys, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN);
                waitFor(activity, () -> Math.abs(game.shipY() - bottom) < 0.01);
                capture(activity, "boss-keyboard-bottom.png");
                sendHardwareKey(keys, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN);
                waitFor(activity, () -> game.shipY() < 250);
            } finally {
                sendHardwareKey(keys, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP);
                sendHardwareKey(keys, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z);
            }
            long down = SystemClock.uptimeMillis();
            float[][] pad = {{layout.padX, layout.padY + layout.padRadius * 0.28f}};
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, pad, 1));
            try {
                pad[0][0] += layout.padRadius * 0.93f;
                assertTrue(touch(down, MotionEvent.ACTION_MOVE, pad, 1));
                waitFor(activity, () -> Math.abs(game.shipY() - bottom) < 0.01 && game.shipX() == 285);
                assertEquals(102, (int) onRenderThread(activity, game::stageFrame));
                capture(activity, "boss-pad-bottom.png");
            } finally {
                touch(down, MotionEvent.ACTION_UP, pad, 1);
            }
        } finally {
            finish(activity);
        }
    }

    @Test
    public void fireTapBetweenSimulationTicksFiresOnceAndCancellationClearsIt() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            onRenderThread(activity, () -> {
                RaidenXGame app = activity.game;
                app.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = app.session();
                for (int tick = 0; tick < 400 && !game.controlsEnabled(); tick++) {
                    game.tick(GameSimulation.Input.NONE);
                }
                assertTrue(game.controlsEnabled());

                GameInput input = (GameInput) Gdx.input.getInputProcessor();
                Rectangle fire = app.viewport().fire;
                int x = Math.round(fire.x + fire.width / 2);
                int y = Math.round(fire.y + fire.height / 2);
                assertTrue(input.touchDown(x, y, 0, 0));
                assertTrue(input.touchCancelled(x, y, 0, 0));
                assertFalse(input.sample().fire());

                // Android can deliver both edges of a tap in one batch before the next gameplay update.
                for (int tap = 0; tap < 2; tap++) {
                    assertTrue(input.touchDown(x, y, 0, 0));
                    assertTrue(input.touchUp(x, y, 0, 0));
                }
                assertFalse(input.isFiring());
                GameSimulation.Input releasedTap = input.sample();
                assertTrue("A released tap should reach one gameplay update", releasedTap.fire());
                game.tick(releasedTap);
                assertTrue(game.events().contains(GameSimulation.Event.FIRE));
                GameSimulation.Input nextInput = input.sample();
                assertFalse(nextInput.fire());
                game.tick(nextInput);
                assertFalse(game.events().contains(GameSimulation.Event.FIRE));

                assertTrue(input.touchDown(x, y, 0, 0));
                assertTrue(input.touchUp(x, y, 0, 0));
                app.activate(RaidenXGame.Action.PAUSE);
                assertEquals(RaidenXGame.Screen.PAUSED, app.screen());
                assertFalse(input.sample().fire());
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private void backTo(AndroidLauncher activity, RaidenXGame.Screen expected) throws Exception {
        if ("true".equals(InstrumentationRegistry.getArguments().getString("systemBackGesture"))) {
            int y = onRenderThread(activity, () -> Gdx.graphics.getHeight() / 2);
            for (int swipe = 0; swipe < 2 && onRenderThread(activity, activity.game::screen) != expected; swipe++) {
                // On immersive tablet windows the first system-edge swipe can reveal transient bars.
                String input = "input swipe 3 " + y + " 250 " + y + " 320";
                try (var output = new ParcelFileDescriptor.AutoCloseInputStream(
                        instrumentation.getUiAutomation().executeShellCommand(input))) {
                    output.readAllBytes();
                }
                SystemClock.sleep(250);
            }
        } else {
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        }
        waitFor(activity, () -> activity.game.screen() == expected);
    }

    @Test
    public void drawsBothTitleMuzzleGlowsAtTheAircraft() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            var flashEnd = TitleAnimation.class.getDeclaredField("muzzleEndTick");
            flashEnd.setAccessible(true);
            onRenderThread(activity, () -> {
                TitleAnimation animation = new TitleAnimation();
                animation.reset(150, 245);
                animation.tick();
                assertTrue(animation.muzzleVisible());
                Rectangle menu = activity.game.viewport().menu;
                float scale = menu.width / GameSimulation.WIDTH;
                int centerX = Math.round(menu.x + animation.planeX * scale);
                int bottomY = Gdx.graphics.getBackBufferHeight()
                        - Math.round(menu.y + (animation.planeY + 1) * scale);
                int halfWidth = (int) Math.ceil(11 * scale);
                int height = (int) Math.ceil(15 * scale);
                GameInput input = (GameInput) Gdx.input.getInputProcessor();

                try {
                    GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
                    int endTick = flashEnd.getInt(animation);
                    flashEnd.setInt(animation, 0);
                    renderTitleFrame(renderer, animation, input);
                    Pixmap idle = Pixmap.createFromFrameBuffer(centerX - halfWidth, bottomY, 2 * halfWidth, height);
                    flashEnd.setInt(animation, endTick);
                    renderTitleFrame(renderer, animation, input);
                    Pixmap firing = Pixmap.createFromFrameBuffer(centerX - halfWidth, bottomY, 2 * halfWidth, height);
                    try {
                        int[] changed = new int[2];
                        for (int row = 0; row < height; row++) {
                            for (int column = 0; column < 2 * halfWidth; column++) {
                                if (firing.getPixel(column, row) != idle.getPixel(column, row)) {
                                    changed[column / halfWidth]++;
                                }
                            }
                        }
                        assertTrue("Both authored glows should change the framebuffer", changed[0] > 5 && changed[1] > 5);
                        Pixmap screenshot = Pixmap.createFromFrameBuffer(0, 0,
                                Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
                        try {
                            File file = new File(activity.getCacheDir(), "title-muzzle-glows.png");
                            PixmapIO.writePNG(Gdx.files.absolute(file.getAbsolutePath()), screenshot, -1, true);
                        } finally {
                            screenshot.dispose();
                        }
                    } finally {
                        firing.dispose();
                        idle.dispose();
                    }
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void titleJetOnlyFlashesDuringTheLaserBurst() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var field = RaidenXGame.class.getDeclaredField("renderer");
            field.setAccessible(true);
            GameRenderer renderer = (GameRenderer) field.get(activity.game);
            onRenderThread(activity, () -> {
                Rectangle menu = activity.game.viewport().menu;
                GameInput input = (GameInput) Gdx.input.getInputProcessor();
                TitleAnimation title = new TitleAnimation();
                title.resetPortrait(27, 150.05f, 245);
                title.tick();
                renderTitleFrame(renderer, title, input);
                assertTrue("Missing paired flash", titleCyan(menu, title.planeX, 234) > 0);
                assertEquals("Laser at its parked position", 0, titleCyan(menu, 140, 100));
                float launchX = title.planeX;
                title.tick();
                renderTitleFrame(renderer, title, input);
                assertTrue("No laser above the nose", titleCyan(menu, launchX, 212) > 0);
                for (int tick = 3; tick <= 16; tick++) title.tick();
                renderTitleFrame(renderer, title, input);
                assertEquals("Flash baked into jet artwork", 0, titleCyan(menu, title.planeX, 234));
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private static int titleCyan(Rectangle menu, float x, float y) {
        float scale = menu.width / GameSimulation.WIDTH;
        Pixmap strip = Pixmap.createFromFrameBuffer(Math.round(menu.x + (x - 12) * scale),
                Gdx.graphics.getBackBufferHeight() - Math.round(menu.y + y * scale),
                Math.round(24 * scale), 1);
        try {
            int count = 0;
            for (int i = 0; i < strip.getWidth(); i++) {
                int pixel = strip.getPixel(i, 0);
                int r = pixel >>> 24, g = pixel >>> 16 & 255, b = pixel >>> 8 & 255;
                if (r > 100 && r < 190 && g > 235 && b > 235) count++;
            }
            return count;
        } finally {
            strip.dispose();
        }
    }

    @Test
    public void startSparksOnlyMoveWhileHeldAndReleaseStartsIntro() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                    && activity.game.viewport().menu.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
            Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
            GameInput input = onRenderThread(activity, () -> (GameInput) Gdx.input.getInputProcessor());
            TitleAnimation animation = new TitleAnimation();
            animation.resetPortrait(27, 150.05f, 245);
            float scale = menu.width / GameSimulation.WIDTH;
            int w = Math.round(130 * scale), h = Math.round(62 * scale);
            boolean[] previous = new boolean[w * h];
            onRenderThread(activity, () -> {
                for (int i = 0; i < 150; i++) animation.tick();
                renderTitleFrame(renderer, animation, input);
                assertStartSparks(menu, w, h, previous, false);
                return null;
            });
            float[][] points = {{menu.x + menu.width * 0.5f, menu.y + menu.height * 0.84f}};
            long down = SystemClock.uptimeMillis();
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, points, 1));
            try {
                waitFor(activity, () -> input.isPressing(RaidenXGame.Action.START));
                onRenderThread(activity, () -> {
                    renderTitleFrame(renderer, animation, input);
                    for (int ticks : new int[]{60, 60, 25, 45}) {
                        for (int i = 0; i < ticks; i++) animation.tick();
                        renderTitleFrame(renderer, animation, input);
                        assertStartSparks(menu, w, h, previous, true);
                    }
                    assertEquals(RaidenXGame.Screen.TITLE, activity.game.screen());
                    return null;
                });
            } finally {
                assertTrue(touch(down, MotionEvent.ACTION_UP, points, 1));
            }
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STARTUP);
        } finally {
            finish(activity);
        }
    }

    private static void assertStartSparks(Rectangle menu, int w, int h, boolean[] previous, boolean held) {
        float scale = menu.width / GameSimulation.WIDTH;
        int x = Math.round(menu.x + 85 * scale);
        int y = Gdx.graphics.getBackBufferHeight() - Math.round(menu.y + 323 * scale);
        Pixmap button = Pixmap.createFromFrameBuffer(x, y, w, h);
        try {
            int purple = 0, changed = 0;
            for (int i = 0; i < previous.length; i++) {
                int pixel = button.getPixel(i % w, i / w);
                int red = pixel >>> 24, green = pixel >>> 16 & 255, blue = pixel >>> 8 & 255;
                boolean spark = red > 120 && red > green + 45 && blue > green + 45;
                if (spark) purple++;
                if (spark != previous[i]) changed++;
                previous[i] = spark;
            }
            if (held) {
                assertTrue("Missing START sparks", purple > 10);
                assertTrue("Frozen START sparks", changed > 10);
            } else {
                assertEquals("Idle START should be plain", 0, purple);
            }
        } finally {
            button.dispose();
        }
    }

    private static void renderTitleFrame(GameRenderer renderer, TitleAnimation animation, GameInput input) {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        renderer.draw(RaidenXGame.Screen.TITLE, null, input, 0, null, 0, new OriginalMenuNavigation(),
                0, animation, null, null, 0, null, false);
    }

    @Test
    public void movesSponsorStarsWhileTheArtworkFrameIsHeld() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            var starsField = RaidenXGame.class.getDeclaredField("sponsorStars");
            rendererField.setAccessible(true);
            starsField.setAccessible(true);
            onRenderThread(activity, () -> {
                try {
                    GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
                    SponsorStarfield stars = (SponsorStarfield) starsField.get(activity.game);
                    stars.showTick(0);
                    StarMotion star = stars.authored[0];
                    star.x = 150;
                    star.y = 260;
                    star.width = 5;
                    star.speed = 5;
                    star.opacity = 0.75f;

                    Rectangle menu = activity.game.viewport().menu;
                    float scale = menu.width / GameSimulation.WIDTH;
                    int left = Math.round(menu.x + 125 * scale);
                    int height = Gdx.graphics.getBackBufferHeight();
                    int bottom = height - Math.round(menu.y + 315 * scale);
                    int regionWidth = Math.round(50 * scale);
                    int regionHeight = Math.round(75 * scale);
                    GameInput input = (GameInput) Gdx.input.getInputProcessor();
                    renderSponsorFrame(renderer, input);
                    Pixmap before = Pixmap.createFromFrameBuffer(left, bottom, regionWidth, regionHeight);
                    try {
                        stars.showTick(8);
                        assertEquals(300, star.y, 0);
                        renderSponsorFrame(renderer, input);
                        Pixmap after = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(), height);
                        try {
                            assertTrue("Moving stars should change the framebuffer behind the held sponsor card",
                                    changedPixels(before, after, left, bottom) > 25);
                            File file = new File(activity.getCacheDir(), "sponsor-live-starfield.png");
                            PixmapIO.writePNG(Gdx.files.absolute(file.getPath()), after, -1, true);
                        } finally {
                            after.dispose();
                        }
                    } finally {
                        before.dispose();
                    }
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private static void renderSponsorFrame(GameRenderer renderer, GameInput input) {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        renderer.draw(RaidenXGame.Screen.STARTUP, null, input, 0, null, 0, new OriginalMenuNavigation(),
                140, null, null, null, 0, null, false);
    }

    @Test
    public void rendersTheTitleAsteroidAtItsLiveAnchor() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            onRenderThread(activity, () -> {
                TitleAnimation animation = new TitleAnimation(new Random(2));
                animation.reset(150.05f, 245);
                TitleAnimation.Body rock = findVisibleTitleRock(animation);
                assertNotNull("A live title asteroid should cross the middle of the playfield", rock);
                float x = rock.x;
                float y = rock.y;
                Rectangle menu = activity.game.viewport().menu;
                float scale = menu.width / GameSimulation.WIDTH;
                int radius = (int) Math.ceil(22 * scale);
                int centerX = Math.round(menu.x + x * scale);
                int centerY = Gdx.graphics.getBackBufferHeight() - Math.round(menu.y + y * scale);
                GameInput input = (GameInput) Gdx.input.getInputProcessor();
                try {
                    GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
                    Pixmap background;
                    rock.x = GameSimulation.WIDTH + 200;
                    try {
                        renderTitleFrame(renderer, animation, input);
                        background = Pixmap.createFromFrameBuffer(centerX - radius, centerY - radius,
                                2 * radius, 2 * radius);
                    } finally {
                        rock.x = x;
                    }
                    try {
                        renderTitleFrame(renderer, animation, input);
                        Pixmap frame = Pixmap.createFromFrameBuffer(0, 0,
                                Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
                        try {
                            int left = centerX - radius;
                            int bottom = centerY - radius;
                            assertTrue("The title asteroid should draw at its published anchor",
                                    changedPixels(background, frame, left, bottom) > 30);
                            PixmapIO.writePNG(Gdx.files.absolute(new File(activity.getCacheDir(),
                                    "title-moving-asteroid.png").getPath()), frame, -1, true);

                            // Keep the anchor fixed and check the rotating child is drawn from its published pose.
                            int originalPose = rock.asteroidPose;
                            try {
                                rock.asteroidPose = (originalPose - 1 + 8) % 22 + 1;
                                renderTitleFrame(renderer, animation, input);
                                Pixmap alternate = Pixmap.createFromFrameBuffer(left, bottom, 2 * radius, 2 * radius);
                                try {
                                    assertTrue("Advancing the asteroid's child should change its silhouette",
                                            changedPixels(alternate, frame, left, bottom) > 30);
                                } finally {
                                    alternate.dispose();
                                }
                            } finally {
                                rock.asteroidPose = originalPose;
                            }
                        } finally {
                            frame.dispose();
                        }
                    } finally {
                        background.dispose();
                    }
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private static TitleAnimation.Body findVisibleTitleRock(TitleAnimation animation) {
        for (int tick = 0; tick < 220; tick++) {
            animation.tick();
            for (TitleAnimation.Body rock : animation.asteroids) {
                if (rock.health > 0 && rock.x > 45 && rock.x < 255 && rock.y > 150 && rock.y < 215) return rock;
            }
        }
        return null;
    }

    private static int changedPixels(Pixmap crop, Pixmap frame, int x, int y) {
        int changed = 0;
        for (int row = 0; row < crop.getHeight(); row++) {
            for (int column = 0; column < crop.getWidth(); column++) {
                if (crop.getPixel(column, row) != frame.getPixel(x + column, y + row)) changed++;
            }
        }
        return changed;
    }

    @Test
    public void drawsTheAuthoredMildewForestFlyerDefeat() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var random = GameSimulation.class.getDeclaredField("random");
            random.setAccessible(true);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            onRenderThread(activity, () -> {
                RaidenXGame app = activity.game;
                app.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = app.session();
                GameRenderer renderer;
                try {
                    ((Random) random.get(game)).setSeed(123);
                    renderer = (GameRenderer) rendererField.get(app);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                game.start(GameSimulation.Difficulty.NORMAL);
                for (int tick = 0; tick < 900 && game.flyerDefeats().isEmpty(); tick++) {
                    var flyer = game.enemies().stream()
                            .filter(enemy -> enemy.type() == GameSimulation.EnemyType.FLY
                                    || enemy.type() == GameSimulation.EnemyType.FLY2)
                            .findFirst().orElse(null);
                    double distance = flyer == null ? 0 : flyer.x() - game.shipX();
                    game.tick(new GameSimulation.Input(false, false, distance < -3.5,
                            distance > 3.5, true, false));
                }
                assertFalse("Vulcan fire must reach the author's flyer defeat timeline", game.flyerDefeats().isEmpty());
                GameSimulation.FlyerDefeat flyer = game.flyerDefeats().get(0);
                assertEquals(2, flyer.frame());
                assertTrue(game.events().contains(GameSimulation.Event.ENEMY_DESTROYED));
                renderer.acceptEvents(game, 1f);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                renderer.draw(RaidenXGame.Screen.RUN, game, (GameInput) Gdx.input.getInputProcessor(),
                        0, null, 0, new OriginalMenuNavigation(), 0, null, null, null, 0, null, false);

                ViewportLayout view = app.viewport();
                int x = Math.round(view.stage.x + (float) flyer.x() * view.scale);
                int y = Math.round(Gdx.graphics.getHeight() - view.stage.y - (float) flyer.y() * view.scale);
                int radius = (int) Math.ceil(5 * view.scale);
                Pixmap frame = Pixmap.createFromFrameBuffer(0, 0,
                        Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
                try {
                    int brightPixels = 0;
                    for (int row = Math.max(0, y - radius); row <= Math.min(frame.getHeight() - 1, y + radius); row++) {
                        for (int column = Math.max(0, x - radius);
                             column <= Math.min(frame.getWidth() - 1, x + radius); column++) {
                            int pixel = frame.getPixel(column, row);
                            if ((pixel >>> 24) > 248 && ((pixel >>> 16) & 255) > 248
                                    && ((pixel >>> 8) & 255) > 205) brightPixels++;
                        }
                    }
                    assertTrue("The authored burst should be visible at the flyer anchor", brightPixels > 20);
                    File capture = new File(activity.getCacheDir(), "mildew-forest-flyer-defeat.png");
                    PixmapIO.writePNG(Gdx.files.absolute(capture.getAbsolutePath()), frame, -1, true);
                } finally {
                    frame.dispose();
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void drawsVulcanSpreadAndTwinSparksAtTheirSourceTransforms() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            var assetsField = RaidenXGame.class.getDeclaredField("assets");
            var batchField = GameRenderer.class.getDeclaredField("batch");
            var shipY = GameSimulation.class.getDeclaredField("shipY");
            var pending = GameSimulation.Projectile.class.getDeclaredField("flightImpactPending");
            var effects = GameRenderer.class.getDeclaredMethod("drawEffects", GameSimulation.class);
            for (var field : List.of(rendererField, assetsField, batchField, shipY, pending)) field.setAccessible(true);
            effects.setAccessible(true);
            onRenderThread(activity, () -> {
                try {
                    var renderer = (GameRenderer) rendererField.get(activity.game);
                    var batch = (SpriteBatch) batchField.get(renderer);
                    var assets = (GameAssets) assetsField.get(activity.game);
                    var game = new GameSimulation(1);
                    game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15, 1, 0, 0,
                            new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.NONE, 0));
                    shipY.setDouble(game, 304);
                    var fire = new GameSimulation.Input(false, false, false, false, true, false);
                    for (int i = 0; i < 3; i++) game.tick(fire);
                    for (int i = 0; i < 8; i++) game.tick(GameSimulation.Input.NONE);
                    assertEquals(5, game.projectiles().size());
                    for (var shot : game.projectiles()) pending.setBoolean(shot, true);
                    game.tick(GameSimulation.Input.NONE);
                    renderer.acceptEvents(game, 0);
                    Gdx.gl.glClearColor(0, 0, 0, 1);
                    Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                    batch.begin();
                    effects.invoke(renderer, game);
                    batch.end();
                    int width = Gdx.graphics.getBackBufferWidth();
                    int height = Gdx.graphics.getBackBufferHeight();
                    Pixmap actual = Pixmap.createFromFrameBuffer(0, 0, width, height);
                    try {
                        File capture = new File(activity.getCacheDir(), "vulcan-spread.png");
                        PixmapIO.writePNG(Gdx.files.absolute(capture.getAbsolutePath()), actual, -1, true);
                        // Sprite 219 at 180 local units of travel, including the two center placements.
                        float[][] poses = {{144,120,0}, {156,120,0}, {103.4f,126.1f,-14.99894f},
                                {196.55f,126.1f,14.999784f}, {46.75f,152.55f,-34.99983f}, {253.2f,152.55f,35.00176f}};
                        var view = activity.game.viewport();
                        float scale = view.scale;
                        var spark = assets.weapons().impact(GameSimulation.Event.VULCAN_BLAST, 0);
                        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                        batch.begin();
                        for (float[] pose : poses) {
                            batch.draw(spark.region, view.stage.x + (pose[0] - 10.5f) * scale,
                                    height - view.stage.y - (pose[1] + 18.5f) * scale,
                                    10.5f * scale, 18.5f * scale, 21 * scale, 37 * scale, 1, 1, -pose[2]);
                        }
                        batch.end();
                        Pixmap expected = Pixmap.createFromFrameBuffer(0, 0, width, height);
                        try {
                            int lit = 0;
                            int mismatch = 0;
                            for (int y = 0; y < height; y++) {
                                for (int x = 0; x < width; x++) {
                                    int reference = expected.getPixel(x, y) >>> 8;
                                    if (reference != 0) lit++;
                                    if (reference != actual.getPixel(x, y) >>> 8) mismatch++;
                                }
                            }
                            assertTrue("Visible sparks", lit > 100);
                            assertTrue("Mismatched spark pixels " + mismatch + " of " + lit, mismatch < lit * 0.01);
                        } finally {
                            expected.dispose();
                        }
                    } finally {
                        actual.dispose();
                    }
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void drawsTheRegisteredMildewForestTankHullAndMuzzleFlash() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            invulnerability.setAccessible(true);
            onRenderThread(activity, () -> {
                RaidenXGame app = activity.game;
                app.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = app.session();
                GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
                GameSimulation.Enemy tank = null;
                for (int tick = 0; tick < 3_000 && tank == null; tick++) {
                    try {
                        // Keep the ship alive while advancing to the original tank firing pose.
                        invulnerability.setInt(game, 30);
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                    game.tick(fire);
                    tank = game.enemies().stream().filter(enemy -> enemy.tankMuzzleFlash() && enemy.visible())
                            .findFirst().orElse(null);
                }
                assertNotNull("Tank must reach the muzzle flash through its own timeline", tank);
                app.render();
                ViewportLayout view = app.viewport();
                float scale = view.scale;
                int x = Math.round(view.stage.x + (float) tank.x() * scale);
                int y = Math.round(Gdx.graphics.getHeight() - view.stage.y - (float) tank.y() * scale);
                int radius = (int) Math.ceil(27 * scale);
                Pixmap frame = Pixmap.createFromFrameBuffer(0, 0,
                        Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
                try {
                    int treadPixels = 0;
                    for (int row = y - radius; row <= y + radius; row++) {
                        for (int column = x - radius; column <= x + radius; column++) {
                            if (frame.getPixel(column, row) >>> 8 == 0x8c825c) treadPixels++;
                        }
                    }
                    assertTrue("The original opaque tank tread color should be visible", treadPixels > 100);
                    File capture = new File(activity.getCacheDir(), "pixel8-mildew-forest-tank.png");
                    PixmapIO.writePNG(Gdx.files.absolute(capture.getAbsolutePath()), frame, -1, true);
                } finally {
                    frame.dispose();
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void drawsTheMildewForestTankDefeatAndScrollsItsWreckAfterPause() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            invulnerability.setAccessible(true);
            GameSimulation.TankDefeat wreck = onRenderThread(activity, () -> {
                RaidenXGame app = activity.game;
                app.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = app.session();
                for (int tick = 0; tick < 3_000 && game.tankDefeats().isEmpty(); tick++) {
                    try {
                        invulnerability.setInt(game, 30);
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                    game.tick(new GameSimulation.Input(false, false, false, game.shipX() < 240, true, false));
                }
                assertFalse("Vulcan fire should destroy a live tank", game.tankDefeats().isEmpty());
                GameSimulation.TankDefeat defeated = game.tankDefeats().get(0);
                assertTrue(defeated.fadeVisible());
                assertTrue(defeated.wreckVisible());
                assertEquals(1, defeated.fadeIndex());
                app.render();
                Pixmap frame = Pixmap.createFromFrameBuffer(0, 0,
                        Gdx.graphics.getBackBufferWidth(), Gdx.graphics.getBackBufferHeight());
                try {
                    File capture = new File(activity.getCacheDir(), "pixel8-mildew-forest-tank-defeat.png");
                    PixmapIO.writePNG(Gdx.files.absolute(capture.getAbsolutePath()), frame, -1, true);
                } finally {
                    frame.dispose();
                }
                app.activate(RaidenXGame.Action.PAUSE);
                return defeated;
            });
            double pausedY = onRenderThread(activity, wreck::wreckY);
            long frame = onRenderThread(activity, () -> Gdx.graphics.getFrameId());
            waitFor(activity, () -> Gdx.graphics.getFrameId() > frame + 4);
            assertEquals(0, (int) onRenderThread(activity, wreck::age));
            assertEquals(pausedY, onRenderThread(activity, wreck::wreckY), 0.001);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> !wreck.fadeVisible() && wreck.wreckY() > pausedY + 8);
            captureMenu(activity, "pixel8-mildew-forest-tank-wreck.png");
        } finally {
            finish(activity);
        }
    }

    @Test
    public void drawsTheAuthoredSatelliteSmokeAndDestruction() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var random = GameSimulation.class.getDeclaredField("random");
            random.setAccessible(true);
            int satelliteId = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                try {
                    ((Random) random.get(game)).setSeed(123);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                game.start(GameSimulation.Difficulty.NORMAL);
                while (game.stageTick() < 650) {
                    var satellite = game.enemies().stream()
                            .filter(enemy -> enemy.type() == GameSimulation.EnemyType.SATELLITE1)
                            .findFirst().orElse(null);
                    if (satellite == null) {
                        game.tick(GameSimulation.Input.NONE);
                    } else {
                        if (satellite.satelliteSmokeAge() >= 0) return satellite.id();
                        double difference = satellite.x() - game.shipX();
                        game.tick(new GameSimulation.Input(false, false, difference < -3.5,
                                difference > 3.5, true, false));
                    }
                }
                return -1;
            });
            assertTrue("First satellite should reach its smoke animation", satelliteId > 0);
            captureMenu(activity, "satellite-smoke-portrait.png");

            float[][] points = onRenderThread(activity, () -> {
                Rectangle fire = activity.game.viewport().fire;
                return new float[][] {{fire.x + fire.width / 2, fire.y + fire.height / 2}};
            });
            long down = SystemClock.uptimeMillis();
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, points, 1));
            waitFor(activity, () -> activity.game.session().enemies().stream().noneMatch(enemy -> enemy.id() == satelliteId));
            captureMenu(activity, "satellite-destruction-portrait.png");
            assertTrue(touch(down, MotionEvent.ACTION_UP, points, 1));
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void loadsEveryBlueAndPurpleBombPageDuringPlayback() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var bombs = new com.badlogic.gdx.utils.JsonReader().parse(Gdx.files.internal("weapon-manifest.json"))
                    .require("bombs");
            for (String color : new String[]{"blue", "purple"}) {
                var data = bombs.require(color).require("timeline");
                TimelineArtwork clip = onRenderThread(activity, () -> new TimelineArtwork(data, null, true));
                try {
                    int[] tiles = data.require("tiles_by_source_frame").asIntArray();
                    int capacity = data.getInt("columns") * data.getInt("rows");
                    int pages = 0;
                    for (int i = 0; i < tiles.length; i++) {
                        if (tiles[i] < pages * capacity) continue;
                        int frame = i;
                        waitFor(activity, () -> clip.atFrame(frame) != null && clip.displayedFrame() == frame);
                        pages++;
                    }
                    assertEquals(color, data.require("atlas_paths").size, pages);
                } finally {
                    onRenderThread(activity, () -> { clip.dispose(); return null; });
                }
            }
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void drawsTheRedBombShakeAtTheSourceScale() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            renderer.setAccessible(true);
            GameRenderer scene = (GameRenderer) renderer.get(activity.game);
            onRenderThread(activity, () -> {
                verifyRedBombShake(activity, scene);
                return null;
            });
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static void verifyRedBombShake(AndroidLauncher activity, GameRenderer scene) {
        int width = Gdx.graphics.getBackBufferWidth();
        int height = Gdx.graphics.getBackBufferHeight();
        ViewportLayout layout = activity.game.viewport();
        Rectangle stage = layout.stage;
        int scoreLeft = Math.round(stage.x + stage.width * 0.9f);
        int scoreBottom = Math.round(height - stage.y - 21 * layout.scale);
        int scoreWidth = Math.round(stage.x + stage.width) - scoreLeft;
        int scoreHeight = Math.round(20 * layout.scale);
        GameSimulation game = new GameSimulation(1);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15);
        while (game.stageTick() < 219) game.tick(GameSimulation.Input.NONE);
        game.tick(new GameSimulation.Input(false, false, false, false, false, true));
        game.tick(GameSimulation.Input.NONE);
        GameInput idleInput = new GameInput(activity.game, layout);
        OriginalMenuNavigation menu = new OriginalMenuNavigation();

        FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, width, height, false);
        String[] names = {"red-bomb-neutral.png", "red-bomb-right.png", "red-bomb-left.png", "red-bomb-reset.png"};
        double[] centers = new double[names.length];
        target.begin();
        try {
            for (int index = 0; index < names.length; index++) {
                int frame = index == 3 ? 32 : index + 2;
                while (game.activeBombs().get(0).frame() < frame) game.tick(GameSimulation.Input.NONE);
                Gdx.gl.glClearColor(0, 0, 0, 1);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                scene.draw(RaidenXGame.Screen.RUN, game, idleInput, 0, null, 0,
                        menu, 0, null, null, null, 0, null, false);

                Pixmap score = Pixmap.createFromFrameBuffer(scoreLeft, scoreBottom, scoreWidth, scoreHeight);
                Pixmap capture = Pixmap.createFromFrameBuffer(0, 0, width, height);
                try {
                    int yellowPixels = 0;
                    int sum = 0;
                    for (int y = 0; y < score.getHeight(); y++) {
                        for (int x = 0; x < score.getWidth(); x++) {
                            int rgba = score.getPixel(x, y);
                            if ((rgba >>> 24) > 190 && (rgba >>> 16 & 255) > 160 && (rgba >>> 8 & 255) < 80) {
                                yellowPixels++;
                                sum += x;
                            }
                        }
                    }
                    assertTrue("The score glyph should be visible at frame " + frame, yellowPixels > 20);
                    centers[index] = (double) sum / yellowPixels;
                    File file = new File(activity.getCacheDir(), names[index]);
                    PixmapIO.writePNG(Gdx.files.absolute(file.getAbsolutePath()), capture, -1, true);
                } finally {
                    score.dispose();
                    capture.dispose();
                }
            }
            assertEquals(2 * layout.scale, centers[1] - centers[0], 1.0);
            assertEquals(-2 * layout.scale, centers[2] - centers[0], 1.0);
            assertEquals(centers[0], centers[3], 1.0);
        } finally {
            target.end();
            target.dispose();
        }
    }

    @Test
    public void pausesAndCentersTheRedBombBeforeResumingItsShake() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            int pausedTick = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                while (game.stageTick() < 219) game.tick(GameSimulation.Input.NONE);
                game.tick(new GameSimulation.Input(false, false, false, false, false, true));
                game.tick(GameSimulation.Input.NONE);
                while (game.activeBombs().get(0).frame() < 10) game.tick(GameSimulation.Input.NONE);
                assertEquals(-2, game.redBombShakeX());
                activity.game.back();
                assertEquals(RaidenXGame.Screen.PAUSED, activity.game.screen());
                assertEquals(0, game.redBombShakeX());
                return game.stageTick();
            });
            captureMenu(activity, "red-bomb-paused.png");
            onRenderThread(activity, () -> {
                GameSimulation game = activity.game.session();
                assertEquals(pausedTick, game.stageTick());
                assertEquals(10, game.activeBombs().get(0).frame());
                assertEquals(0, game.redBombShakeX());
                activity.game.activate(RaidenXGame.Action.RESUME);
                game.tick(GameSimulation.Input.NONE);
                assertEquals(11, game.activeBombs().get(0).frame());
                assertEquals(4, game.redBombShakeX());
                return null;
            });
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void drawsTheAuthoredShipBurstBeforeDebitingTheCredit() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var random = GameSimulation.class.getDeclaredField("random");
            random.setAccessible(true);
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            renderer.setAccessible(true);
            var destructions = GameRenderer.class.getDeclaredField("shipDestructions");
            destructions.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                try {
                    ((Random) random.get(game)).setSeed(123);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                WeaponInventory.Snapshot weapons = new WeaponInventory.Snapshot(
                        WeaponInventory.Primary.PLASMA, 4, WeaponInventory.Secondary.NONE, 0, 0);
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, weapons);
                while (game.stageTick() < 730) game.tick(GameSimulation.Input.NONE);
                assertTrue(game.shipVisible());
                return null;
            });
            waitFor(activity, () -> !activity.game.session().shipVisible());
            onRenderThread(activity, () -> {
                try {
                    List<?> active = (List<?>) destructions.get(renderer.get(activity.game));
                    assertEquals(1, active.size());
                    ShipDestruction death = (ShipDestruction) active.get(0);
                    assertEquals(WeaponInventory.Primary.PLASMA, death.primary);
                    assertEquals(15, activity.game.session().credits());
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            capture(activity, "player-ship-destruction-portrait.png");
            waitFor(activity, () -> activity.game.session().credits() == 14 && activity.game.session().shipVisible());
            onRenderThread(activity, () -> {
                try {
                    assertRespawnHullDimming((GameRenderer) renderer.get(activity.game),
                            activity.game.session(), activity.game.viewport(), activity.getCacheDir());
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static void assertRespawnHullDimming(GameRenderer renderer, GameSimulation game,
                                                ViewportLayout layout, File cache) throws ReflectiveOperationException {
        var field = GameRenderer.class.getDeclaredField("batch");
        field.setAccessible(true);
        SpriteBatch batch = (SpriteBatch) field.get(renderer);
        var draw = GameRenderer.class.getDeclaredMethod("drawShip", GameSimulation.class, int.class);
        draw.setAccessible(true);
        for (int tick = 0; tick < 90 && game.shipHullOpacity() == 1; tick++) {
            game.tick(GameSimulation.Input.NONE);
        }
        assertEquals("Respawn reaches the authored dim tick", .25f, game.shipHullOpacity(), 0f);
        int animationTick = game.stageTick();
        int width = Gdx.graphics.getBackBufferWidth();
        int height = Gdx.graphics.getBackBufferHeight();
        int radius = Math.round(35 * layout.scale);
        int x = Math.round(layout.stage.x + (float) game.shipX() * layout.scale) - radius;
        int y = height - Math.round(layout.stage.y + (float) game.shipY() * layout.scale) - radius;
        FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, width, height, false);
        Pixmap[] frames = new Pixmap[2];
        target.begin();
        try {
            for (int index = 0; index < frames.length; index++) {
                Gdx.gl.glClearColor(.5f, .5f, .5f, 1);
                Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                batch.begin();
                try {
                    draw.invoke(renderer, game, animationTick);
                } finally {
                    batch.end();
                }
                frames[index] = Pixmap.createFromFrameBuffer(x, y, radius * 2, radius * 2);
                if (index == 0) {
                    game.tick(GameSimulation.Input.NONE);
                    assertEquals(1f, game.shipHullOpacity(), 0f);
                }
            }
            int dimmedHull = 0;
            int fixedShadow = 0;
            for (int row = 0; row < frames[0].getHeight(); row++) {
                for (int column = 0; column < frames[0].getWidth(); column++) {
                    int dim = frames[0].getPixel(column, row);
                    int full = frames[1].getPixel(column, row);
                    if (full == dim && (full >>> 24) < 105 && (full >>> 16 & 255) < 105
                            && (full >>> 8 & 255) < 105) fixedShadow++;
                    if ((full >>> 8 & 255) > 185 && (dim >>> 8 & 255) < 165) dimmedHull++;
                }
            }
            String[] names = {"player-respawn-dimmed.png", "player-respawn-restored.png"};
            for (int i = 0; i < frames.length; i++) {
                File file = new File(cache, names[i]);
                PixmapIO.writePNG(Gdx.files.absolute(file.getAbsolutePath()), frames[i], -1, true);
            }
            assertTrue("Expected dimmed hull pixels, observed " + dimmedHull, dimmedHull > 20);
            assertTrue("Expected unchanged shadow pixels, observed " + fixedShadow, fixedShadow > 20);
        } finally {
            target.end();
            target.dispose();
            for (Pixmap frame : frames) if (frame != null) frame.dispose();
        }
    }

    @Test
    public void coldEffectsCanBeControlledBeforeSoundPoolFinishesLoading() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            GameAudio bank = onRenderThread(activity, () -> (GameAudio) Gdx.audio);
            GameAudio.Effect ready = (GameAudio.Effect) bank.newSound(Gdx.files.internal("audio/vulcan.wav"));
            waitFor(activity, () -> ready.source.sample > 0);
            onRenderThread(activity, () -> {
                // Deliver a real sample id manually, after exercising the cold controls.
                GameAudio.Sample sample = bank.new Sample("test");
                GameAudio.Effect cue = bank.new Effect(sample);
                GameAudio.Effect alias = bank.new Effect(sample);
                long stopped = cue.play(0f);
                long paused = cue.loop(0f);
                long playing = alias.loop(0f);
                assertTrue(stopped > 0 && paused > 0 && playing > 0);
                cue.stop(stopped);
                cue.pause(paused);
                cue.setPitch(paused, .8f);
                cue.setPan(paused, -.5f, 0f);
                assertEquals(0, alias.find(playing).stream);
                sample.loaded(ready.source.sample);
                assertNull(cue.find(stopped));
                assertEquals(0, cue.find(paused).stream);
                assertTrue(alias.find(playing).stream > 0);
                cue.resume(paused);
                assertTrue(cue.find(paused).stream > 0);
                assertEquals(.8f, cue.find(paused).pitch, 0f);
                cue.stop();
                alias.stop();
                assertNull(cue.find(paused));
                assertNull(alias.find(playing));
                return null;
            });
            assertEquals(0, bank.failures.get());
        } finally {
            finish(activity);
        }
    }

    @Test
    public void preloadsEffectsAndLoopsAtOriginalMusicBoundaries() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            GameAudio bank = onRenderThread(activity, () -> (GameAudio) Gdx.audio);
            String[] names = activity.getAssets().list("audio");
            assertNotNull(names);
            List<String> cues = new java.util.ArrayList<>();
            for (String name : names) if (name.endsWith(".wav")) cues.add(name);
            assertTrue(cues.isEmpty());
            FlashMusic audio = new FlashMusic(activity);
            for (var effect : audio.effects) cues.add(effect.name);
            assertEquals(55, cues.size());
            for (var alias : audio.aliases) {
                if (!alias.name.endsWith(".wav")) continue;
                cues.add(alias.name);
                assertNotSame(bank.newSound(Gdx.files.internal("audio/" + alias.name)),
                        bank.newSound(Gdx.files.internal("audio/" + alias.asString())));
            }
            assertEquals(69, cues.size());
            for (String name : cues) {
                assertTrue(bank.hasAudio(name));
                GameAudio.Effect loaded = (GameAudio.Effect) bank.newSound(Gdx.files.internal("audio/" + name));
                if (loaded.source.sample <= 0) waitFor(activity, () -> loaded.source.sample > 0);
                onRenderThread(activity, () -> {
                    Sound effect = bank.newSound(Gdx.files.internal("audio/" + name));
                    long id = effect.play(0f);
                    assertTrue("First playback failed for " + name, id > 0);
                    effect.stop(id);
                    return null;
                });
            }
            assertEquals(0, bank.failures.get());
            var field = RaidenXGame.class.getDeclaredField("currentMusic");
            field.setAccessible(true);
            Music title = (Music) field.get(activity.game);
            assertTrue(title.isLooping());
            waitFor(activity, () -> title.getPosition() > 2.5f, 5_000);
            waitFor(activity, () -> title.getPosition() < 0.5f, 2_000);
            assertTrue(title.isPlaying());
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.START);
                return null;
            });
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STARTUP
                    && !title.isPlaying(), 5_000);
            Music intro = null;
            long deadline = SystemClock.uptimeMillis() + 8_000;
            while (intro == null && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50);
                intro = (Music) field.get(activity.game);
            }
            assertNotNull(intro);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU, 16_000);
            Music menu = (Music) field.get(activity.game);
            assertNotSame(title, menu);
            assertSame("Intro and main menu should share one continuous player", intro, menu);
            assertTrue(menu.isLooping());
            waitFor(activity, () -> menu.isPlaying() && menu.getPosition() > 7.18f
                    && activity.game.menuSourceFrame() < 100);
            onRenderThread(activity, () -> {
                menu.setPosition(76.5f);
                return null;
            });
            waitFor(activity, () -> menu.getPosition() > 75f);
            waitFor(activity, () -> menu.getPosition() < 1f && activity.game.menuSourceFrame() >= 2115, 4_000);
            assertEquals(0, bank.failures.get());
        } finally {
            finish(activity);
        }
    }

    @Test
    public void everyAndroidStreamCanReachItsLoopOrCompletion() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            var streams = FlashMusicTest.probes();
            assertEquals(16, streams.size);
            for (var stream : streams) {
                String name = stream.name;
                boolean loop = !name.endsWith("-intro") && !name.equals("stage-1-boss")
                        && !name.equals("ending") && !name.equals("stage-5-takeoff");
                CountDownLatch completed = new CountDownLatch(1);
                AndroidMusic track = onRenderThread(activity, () ->
                        (AndroidMusic) Gdx.audio.newMusic(Gdx.files.internal("audio/" + name + ".mp3")));
                try {
                    float end = onRenderThread(activity, () -> {
                        float seconds = track.getDuration();
                        assertEquals(name, stream.getFloat("samples") / stream.getInt("rate"), seconds, .003f);
                        assertTrue("Missing duration for " + name, seconds > 2f);
                        track.setVolume(0);
                        track.setLooping(loop);
                        if (!loop) track.setOnCompletionListener(ignored -> completed.countDown());
                        track.setPosition(seconds - 1f);
                        track.play();
                        return seconds;
                    });
                    waitFor(activity, () -> track.getPosition() > end - 1.5f, 4_000);
                    if (loop) {
                        waitFor(activity, () -> track.isPlaying() && track.getPosition() < 1f, 4_000);
                        // Android 6 can post a completion event even while the next iteration plays.
                        waitFor(activity, () -> track.isPlaying() && track.getPosition() > 0.25f, 2_000);
                    } else {
                        assertTrue(name, completed.await(4, TimeUnit.SECONDS));
                    }
                } catch (AssertionError failure) {
                    throw new AssertionError("Playback failed for " + name, failure);
                } finally {
                    onRenderThread(activity, () -> { track.dispose(); return null; });
                }
            }
        } finally {
            finish(activity);
        }
    }

    @Test
    public void mutedStageMusicAdvancesAndOnlyPausesWithTheGame() throws Exception {
        SharedPreferences preferences = instrumentation.getTargetContext()
                .getSharedPreferences("raidenx-settings-v1", Context.MODE_PRIVATE);
        boolean hadVolume = preferences.contains("volume");
        int savedVolume = preferences.getInt("volume", 100);
        assertTrue(preferences.edit().putInt("volume", 0).commit());
        AndroidLauncher activity = null;
        try {
            var currentMusic = RaidenXGame.class.getDeclaredField("currentMusic");
            currentMusic.setAccessible(true);
            activity = launch();
            final AndroidLauncher gameActivity = activity;
            waitFor(gameActivity, () -> gameActivity.game.viewport().menu.width > 0);
            Rectangle menu = onRenderThread(gameActivity, () -> {
                gameActivity.game.activate(RaidenXGame.Action.MENU);
                return new Rectangle(gameActivity.game.viewport().menu);
            });
            tapSourcePoint(menu, 150, 245);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.RUN
                    && gameActivity.game.session().phase() == GameSimulation.Phase.PLAYING);

            Music stageMusic = onRenderThread(gameActivity, () -> {
                try {
                    return (Music) currentMusic.get(gameActivity.game);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            assertNotNull(stageMusic);
            float firstPosition = onRenderThread(gameActivity, stageMusic::getPosition);
            waitFor(gameActivity, () -> stageMusic.isPlaying()
                    && stageMusic.getPosition() > firstPosition + 0.2f, 4_000);
            assertEquals(0f, onRenderThread(gameActivity, stageMusic::getVolume), 0.001f);

            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.PAUSED
                    && !stageMusic.isPlaying());
            Rectangle stage = onRenderThread(gameActivity, () -> new Rectangle(gameActivity.game.viewport().stage));
            float pausedPosition = onRenderThread(gameActivity, stageMusic::getPosition);
            SystemClock.sleep(250);
            assertEquals(pausedPosition, onRenderThread(gameActivity, stageMusic::getPosition), 0.05f);

            tapSourcePoint(stage, 150, 87);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.RUN
                    && stageMusic.isPlaying() && stageMusic.getPosition() > pausedPosition + 0.2f, 4_000);
            assertEquals(0f, onRenderThread(gameActivity, stageMusic::getVolume), 0.001f);
        } finally {
            if (activity != null) finish(activity);
            SharedPreferences.Editor restore = preferences.edit();
            if (hadVolume) restore.putInt("volume", savedVolume);
            else restore.remove("volume");
            assertTrue(restore.commit());
        }
    }

    @Test
    public void holdsVolumeArrowAndCancelsPauseVolumePreview() throws Exception {
        SharedPreferences preferences = instrumentation.getTargetContext()
                .getSharedPreferences("raidenx-settings-v1", Context.MODE_PRIVATE);
        boolean hadVolume = preferences.contains("volume");
        int savedVolume = preferences.getInt("volume", 100);
        assertTrue(preferences.edit().putInt("volume", 80).commit());
        AndroidLauncher activity = null;
        try {
            activity = launch();
            final AndroidLauncher gameActivity = activity;
            waitFor(gameActivity, () -> gameActivity.game.viewport().menu.width > 0);
            onRenderThread(gameActivity, () -> {
                gameActivity.game.activate(RaidenXGame.Action.MENU);
                return null;
            });
            Rectangle menu = onRenderThread(gameActivity, () -> new Rectangle(gameActivity.game.viewport().menu));
            tapSourcePoint(menu, 150, 309);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.SETTINGS);
            tapSourcePoint(menu, 225, 279);
            holdKey(KeyEvent.KEYCODE_DPAD_LEFT, 450);
            captureMenu(gameActivity, "settings-volume-held-portrait.png");
            tapSourcePoint(menu, 140, 279);
            waitFor(gameActivity, () -> preferences.getInt("volume", 80) <= 70);
            int confirmedVolume = preferences.getInt("volume", 80);

            tapSourcePoint(menu, 225, 309);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.MENU);
            tapSourcePoint(menu, 150, 245);
            waitFor(gameActivity, () -> gameActivity.game.session().phase() == GameSimulation.Phase.PLAYING);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            waitFor(gameActivity, () -> gameActivity.game.screen() == RaidenXGame.Screen.PAUSED);
            Rectangle stage = onRenderThread(gameActivity, () -> new Rectangle(gameActivity.game.viewport().stage));
            tapSourcePoint(stage, 150, 118);
            tapSourcePoint(stage, 150, 148);
            tapSourcePoint(stage, 195, 87);
            captureMenu(gameActivity, "pause-volume-preview-portrait.png");
            tapSourcePoint(stage, 140, 209);
            captureMenu(gameActivity, "pause-volume-cancelled-portrait.png");
            assertEquals(confirmedVolume, preferences.getInt("volume", 80));
            tapSourcePoint(stage, 150, 148);
            long down = SystemClock.uptimeMillis();
            float[][] slider = {{stage.x + stage.width * 110 / 300, stage.y + stage.height * 87 / 350}};
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, slider, 1));
            slider[0][0] = stage.x + stage.width * 195 / 300;
            assertTrue(touch(down, MotionEvent.ACTION_MOVE, slider, 1));
            captureMenu(gameActivity, "pause-volume-drag-portrait.png");
            assertTrue(touch(down, MotionEvent.ACTION_UP, slider, 1));
            tapSourcePoint(stage, 140, 178);
            waitFor(gameActivity, () -> preferences.getInt("volume", 80) >= 85);
        } finally {
            if (activity != null) finish(activity);
            SharedPreferences.Editor restore = preferences.edit();
            if (hadVolume) restore.putInt("volume", savedVolume);
            else restore.remove("volume");
            assertTrue(restore.commit());
        }
    }

    @Test
    public void restartsThePauseGlintWhenTheOpeningKeyIsReleased() throws Exception {
        AndroidLauncher activity = launch();
        try {
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            var glintTime = GameRenderer.class.getDeclaredField("menuGlintTime");
            renderer.setAccessible(true);
            glintTime.setAccessible(true);
            Supplier<Float> time = () -> {
                try {
                    return glintTime.getFloat(renderer.get(activity.game));
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
            };
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                return null;
            });
            waitFor(activity, () -> activity.game.session().phase() == GameSimulation.Phase.PLAYING);
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            int resumeX = (int) (stage.x + stage.width / 2);
            int resumeY = (int) (stage.y + stage.height * 87 / 350);
            long down = SystemClock.uptimeMillis();
            instrumentation.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            try {
                waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED && time.get() > 0.8f);
                assertEquals(-1, (int) onRenderThread(activity, () -> activity.game.originalMenuRowAt(resumeX, resumeY)));
                captureMenu(activity, "pause-opening-held-menu-portrait.png");
            } finally {
                instrumentation.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(),
                        KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
            }
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED && time.get() < 0.6f
                    && activity.game.originalMenuRowAt(resumeX, resumeY) == 0, 3_000);
            captureMenu(activity, "pause-after-opening-release-menu-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN);
        } finally {
            finish(activity);
        }
    }

    @Test
    public void discardsPauseTouchesWhenTheKeyboardChangesPanels() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                return null;
            });
            waitFor(activity, () -> activity.game.session().controlsEnabled());
            Rectangle pause = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().pause));
            tap(pause.x + pause.width / 2, pause.y + pause.height / 2);
            waitFor(activity, () -> activity.game.originalMenuPanel() == PauseMenuNavigation.Page.MENU);
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            float[][] resume = {{stage.x + stage.width * 150 / 300, stage.y + stage.height * 87 / 350}};
            long down = SystemClock.uptimeMillis();
            assertTrue(touch(down, MotionEvent.ACTION_DOWN, resume, 1));
            try {
                // LibGDX dispatches keys before touches when they share a render frame.
                var pressedPanel = GameInput.class.getDeclaredField("pressedMenuPanel");
                pressedPanel.setAccessible(true);
                waitFor(activity, () -> {
                    try {
                        return pressedPanel.get(Gdx.input.getInputProcessor()) == PauseMenuNavigation.Page.MENU;
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                });
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
                waitFor(activity, () -> activity.game.originalMenuPanel() == PauseMenuNavigation.Page.SETTINGS);
            } finally {
                assertTrue(touch(down, MotionEvent.ACTION_UP, resume, 1));
            }
            long afterRelease = onRenderThread(activity, () -> Gdx.graphics.getFrameId());
            waitFor(activity, () -> Gdx.graphics.getFrameId() > afterRelease + 1);
            assertEquals(PauseMenuNavigation.Page.SETTINGS, onRenderThread(activity, activity.game::originalMenuPanel));

            tapSourcePoint(stage, 150, 87);
            waitFor(activity, () -> activity.game.originalMenuPanel() == PauseMenuNavigation.Page.CONTROLS);
        } finally {
            finish(activity);
        }
    }

    @Test
    public void navigatesAuthoredMenuSelectionsByKeyboardAndTouch() throws Exception {
        AndroidLauncher activity = launch();
        String[] originalSlots = null;
        String[] slotKeys = {"slot-1", "slot-2", "slot-3", "slot-5"};
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                    && activity.game.viewport().menu.width > 0);
            originalSlots = onRenderThread(activity, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                String[] previous = new String[slotKeys.length + 1];
                for (int i = 0; i < slotKeys.length; i++) previous[i] = preferences.getString(slotKeys[i], null);
                previous[slotKeys.length] = Gdx.app.getPreferences("raidenx-settings-v1").getString("quality", null);
                preferences.remove("slot-1");
                preferences.putString("slot-2", "2,2,NORMAL,900,3,15,1");
                CheckpointStore store = new CheckpointStore(preferences);
                store.write(2, new CheckpointStore.Checkpoint(2, GameSimulation.Difficulty.NORMAL, 900, 3, 15));
                store.write(4, new CheckpointStore.Checkpoint(
                        2, GameSimulation.Difficulty.NORMAL, 900, 3, 15, 1, 0, 0, "QA129"));
                activity.game.activate(RaidenXGame.Action.MENU);
                return previous;
            });
            Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
            assertEquals(RaidenXGame.Action.NONE, onRenderThread(activity, () ->
                    activity.game.actionAt(Math.round(menu.x + menu.width * .4f),
                            Math.round(menu.y + menu.height * 109 / 350))));
            assertEquals(RaidenXGame.Action.RAIDAR, onRenderThread(activity, () -> {
                Rectangle credit = activity.game.viewport().menuCredit;
                return activity.game.actionAt(Math.round(credit.x + credit.width / 2),
                        Math.round(credit.y + credit.height / 2));
            }));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_Z);
            assertEquals(RaidenXGame.Screen.MENU, onRenderThread(activity, activity.game::screen));
            captureMenu(activity, "main-menu-settings-selected-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.SETTINGS);
            int graphicsX = (int) (menu.x + menu.width * 0.75f);
            int firstRowY = (int) (menu.y + menu.height * 245 / 350);
            tapSourcePoint(menu, 90, 245);
            waitFor(activity, () -> activity.game.originalMenuRowAt(graphicsX, firstRowY) == 0);
            captureMenu(activity, "settings-controls-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.originalMenuRowAt(graphicsX, firstRowY) == 3);
            tapSourcePoint(menu, 225, 245);
            waitFor(activity, () -> activity.game.originalMenuRowAt(graphicsX, firstRowY) == -1);
            captureMenu(activity, "settings-graphics-portrait.png");
            var navigationField = RaidenXGame.class.getDeclaredField("menuNavigation");
            navigationField.setAccessible(true);
            OriginalMenuNavigation menuNavigation = (OriginalMenuNavigation) navigationField.get(activity.game);
            tapSourcePoint(menu, 150, 309);
            waitFor(activity, () -> activity.game.originalMenuRowAt(graphicsX, firstRowY) == 3);
            assertEquals(OriginalMenuNavigation.Quality.BEST, onRenderThread(activity, menuNavigation::quality));
            tapSourcePoint(menu, 90, 279);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (menu.x + menu.width * 0.8f), (int) (menu.y + menu.height * 245 / 350)) < 0);
            captureMenu(activity, "settings-difficulty-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (menu.x + menu.width * 0.8f), (int) (menu.y + menu.height * 245 / 350)) == 3);
            tapSourcePoint(menu, 225, 309);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU);
            // From Setting, pass High Scores to reach Load Game.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_SPACE);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD);
            java.lang.reflect.Field slotLabels = RaidenXGame.class.getDeclaredField("checkpointLabels");
            slotLabels.setAccessible(true);
            String[] labels = (String[]) slotLabels.get(activity.game);
            assertEquals("---", onRenderThread(activity, () -> labels[0]));
            assertEquals("STG02", onRenderThread(activity, () -> labels[1]));
            assertEquals("", onRenderThread(activity, () -> labels[2]));
            tapSourcePoint(menu, 70, 245);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD && "ERROR!".equals(labels[0]));
            captureMenu(activity, "load-menu-empty-slot-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            captureMenu(activity, "load-menu-slot-selected-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU_LAUNCH);
            captureMenu(activity, "load-launch-portrait.png");
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                    && activity.game.session().stageNumber() == 2 && activity.game.session().score() == 900);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED);
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            for (int i = 0; i < 3; i++) instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            long infoPress = SystemClock.uptimeMillis();
            instrumentation.sendKeySync(new KeyEvent(infoPress, infoPress, KeyEvent.ACTION_DOWN,
                    KeyEvent.KEYCODE_ENTER, 0));
            try {
                waitFor(activity, () -> activity.game.originalMenuRowAt(
                        (int) (stage.x + stage.width * 0.95f), (int) (stage.y + stage.height * 87 / 350)) == 0);
            } finally {
                instrumentation.sendKeySync(new KeyEvent(infoPress, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_ENTER, 0));
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            tapSourcePoint(stage, 150, 208);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (stage.x + stage.width * 0.5f), (int) (stage.y + stage.height * 87 / 350)) < 0);
            tapSourcePoint(stage, 150, 147);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STARTUP);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU, 12_000);
            assertEquals(OriginalMenuNavigation.Quality.LOW, onRenderThread(activity, menuNavigation::quality));
            var currentMusic = RaidenXGame.class.getDeclaredField("currentMusic");
            var menuLaunch = RaidenXGame.class.getDeclaredField("menuLaunch");
            currentMusic.setAccessible(true);
            menuLaunch.setAccessible(true);
            waitFor(activity, () -> {
                RaidenXGame game = activity.game;
                int frame = game.displayedMenuSourceFrame();
                if (!MenuArtwork.grantsBombBonus(frame)) return false;
                try {
                    Music track = (Music) currentMusic.get(game);
                    // Simulate the audio clock advancing before the next atlas tile is drawn.
                    Music advanced = (Music) Proxy.newProxyInstance(Music.class.getClassLoader(),
                            new Class<?>[] {Music.class}, (proxy, method, args) -> {
                                if (method.getName().equals("getPosition")) return 3f;
                                return method.invoke(track, args);
                            });
                    currentMusic.set(game, advanced);
                    try {
                        assertFalse(MenuArtwork.grantsBombBonus(game.menuSourceFrame()));
                        game.onKey(Keys.ENTER);
                        assertEquals(frame, ((MenuLaunchSequence) menuLaunch.get(game)).sceneryFrame());
                    } finally {
                        if (currentMusic.get(game) == advanced) currentMusic.set(game, track);
                    }
                    return true;
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
            }, 15_000);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN);
            assertEquals(5, (int) onRenderThread(activity, () -> activity.game.session().bombs()));
        } finally {
            if (originalSlots != null) {
                final String[] previous = originalSlots;
                onRenderThread(activity, () -> {
                    Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                    for (int i = 0; i < slotKeys.length; i++) {
                        if (previous[i] == null) preferences.remove(slotKeys[i]);
                        else preferences.putString(slotKeys[i], previous[i]);
                    }
                    preferences.flush();
                    Preferences settings = Gdx.app.getPreferences("raidenx-settings-v1");
                    if (previous[slotKeys.length] == null) settings.remove("quality");
                    else settings.putString("quality", previous[slotKeys.length]);
                    settings.flush();
                    return null;
                });
            }
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void mainMenuWaitsForBothOverlappingHardwareKeysToRelease() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                    && activity.game.viewport().menu.width > 0);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.MENU);
                return null;
            });
            long down = SystemClock.uptimeMillis();
            long enter = 0;
            try {
                sendHardwareKey(down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN);
                enter = SystemClock.uptimeMillis();
                sendHardwareKey(enter, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER);
                long frame = onRenderThread(activity, () -> Gdx.graphics.getFrameId());
                waitFor(activity, () -> Gdx.graphics.getFrameId() > frame + 1);
                assertEquals(RaidenXGame.Screen.MENU, onRenderThread(activity, activity.game::screen));

                sendHardwareKey(down, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN);
                down = 0;
                long releaseFrame = onRenderThread(activity, () -> Gdx.graphics.getFrameId());
                waitFor(activity, () -> Gdx.graphics.getFrameId() > releaseFrame + 1);
                assertEquals(RaidenXGame.Screen.MENU, onRenderThread(activity, activity.game::screen));
            } finally {
                if (down != 0) sendHardwareKey(down, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN);
                if (enter != 0) sendHardwareKey(enter, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER);
            }
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD);
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsBasaltCityThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(2, "basalt-city.png");
    }

    @Test
    public void drawsBasaltCityCarrierSwarmDamageAndDefeat() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var damage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var backdrop = GameSimulation.class.getDeclaredField("scrollY");
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            var defeat = GameRenderer.class.getDeclaredField("basaltDefeat");
            enterWave.setAccessible(true);
            damage.setAccessible(true);
            invulnerability.setAccessible(true);
            backdrop.setAccessible(true);
            renderer.setAccessible(true);
            defeat.setAccessible(true);
            GameSimulation.Enemy carrier = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15);
                try {
                    invulnerability.setInt(game, 3600);
                    // Match the reference seek, 2,600 units before the end of the terrain.
                    backdrop.setDouble(game, 4886.2);
                    enterWave.invoke(game, 121);
                    for (int tick = 0; tick < 122; tick++) game.tick(GameSimulation.Input.NONE);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.BOSS2)
                        .findFirst().orElseThrow();
            });
            waitFor(activity, () -> activity.game.session().enemies().stream().anyMatch(enemy ->
                    enemy.type() == GameSimulation.EnemyType.PLANE_APPEAR && enemy.frame() >= 8));
            capture(activity, "basalt-city-carrier-swarm-portrait.png");
            onRenderThread(activity, () -> {
                try {
                    damage.invoke(activity.game.session(), carrier, 3000);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> carrier.damagedAppearance() && carrier.basaltDamageAge() >= 2);
            captureMenu(activity, "basalt-city-carrier-damaged-portrait.png");
            onRenderThread(activity, () -> {
                try {
                    damage.invoke(activity.game.session(), carrier, 3000);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> {
                try {
                    BasaltCityDefeat active = (BasaltCityDefeat) defeat.get(renderer.get(activity.game));
                    return active != null && !active.debris.isEmpty();
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            assertFalse(onRenderThread(activity, () -> activity.game.session().enemies().contains(carrier)));
            capture(activity, "basalt-city-carrier-defeat-portrait.png");
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsRockyHarbourThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(3, "rocky-harbour.png");
    }

    @Test
    public void drawsTheRockyHarbourFlyerDiveAndDefeat() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var enemies = GameSimulation.class.getDeclaredField("enemies");
            var defeats = GameSimulation.class.getDeclaredField("flyerDefeats");
            for (var field : List.of(rendererField, invulnerability, enemies, defeats)) field.setAccessible(true);
            onRenderThread(activity, () -> {
                try {
                    GameSimulation game = new GameSimulation(123);
                    game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 0, 3, 15);
                    invulnerability.setInt(game, 1200);
                    while (game.stageTick() < 715) game.tick(GameSimulation.Input.NONE);
                    GameSimulation.Enemy flyer = game.enemies().stream()
                            .filter(enemy -> enemy.type() == GameSimulation.EnemyType.FLY3)
                            .findFirst().orElseThrow(() -> new AssertionError("The wave 8 flyer should still be diving"));
                    double previousX = flyer.x();
                    double previousY = flyer.y();
                    for (int tick = 0; tick < 3; tick++) game.tick(GameSimulation.Input.NONE);
                    assertTrue("The flyer should advance after its old 65-frame limit",
                            Math.hypot(flyer.x() - previousX, flyer.y() - previousY) > 2);

                    GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
                    @SuppressWarnings("unchecked")
                    List<GameSimulation.Enemy> liveActors = (List<GameSimulation.Enemy>) enemies.get(game);
                    assertRockyFlyerChangesPixels(activity, renderer, game, liveActors, flyer,
                            flyer.x(), flyer.y(), "rocky-harbour-flyer-dive.png");

                    game.tick(new GameSimulation.Input(false, false, false, false, false, true));
                    for (int tick = 0; tick < 12 && game.flyerDefeats().isEmpty(); tick++) {
                        game.tick(GameSimulation.Input.NONE);
                    }
                    assertEquals(2, game.bombs());
                    GameSimulation.FlyerDefeat defeat = game.flyerDefeats().stream()
                            .filter(actor -> actor.symbolId() == GameSimulation.EnemyType.FLY3.symbolId())
                            .findFirst().orElseThrow(() -> new AssertionError("The bomb should defeat a diving flyer"));
                    assertEquals(2, defeat.frame());
                    @SuppressWarnings("unchecked")
                    List<GameSimulation.FlyerDefeat> defeatActors = (List<GameSimulation.FlyerDefeat>) defeats.get(game);
                    assertRockyFlyerChangesPixels(activity, renderer, game, defeatActors, defeat,
                            defeat.x(), defeat.y(), "rocky-harbour-flyer-defeat.png");
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private <T> void assertRockyFlyerChangesPixels(AndroidLauncher activity, GameRenderer renderer,
                                                   GameSimulation game, List<T> actors, T actor,
                                                   double x, double y, String fileName) {
        ViewportLayout view = activity.game.viewport();
        int radius = (int) Math.ceil(9 * view.scale);
        int centerX = (int) Math.round(view.stage.x + x * view.scale);
        int height = Gdx.graphics.getBackBufferHeight();
        int centerY = height - (int) Math.round(view.stage.y + y * view.scale);
        GameInput input = (GameInput) Gdx.input.getInputProcessor();
        int index = actors.indexOf(actor);
        assertTrue(index >= 0);
        T removed = actors.remove(index);
        Pixmap background;
        try {
            renderFlyerFrame(renderer, game, input);
            background = Pixmap.createFromFrameBuffer(centerX - radius, centerY - radius, 2 * radius, 2 * radius);
        } finally {
            actors.add(index, removed);
        }
        try {
            renderFlyerFrame(renderer, game, input);
            Pixmap frame = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(), height);
            try {
                assertTrue(fileName + " should draw the flyer at its published anchor",
                        changedPixels(background, frame, centerX - radius, centerY - radius) > 30);
                PixmapIO.writePNG(Gdx.files.absolute(new File(activity.getCacheDir(), fileName).getPath()), frame, -1, true);
            } finally {
                frame.dispose();
            }
        } finally {
            background.dispose();
        }
    }

    private static void renderFlyerFrame(GameRenderer renderer, GameSimulation game, GameInput input) {
        Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
        renderer.draw(RaidenXGame.Screen.RUN, game, input, 0, null, 0, new OriginalMenuNavigation(),
                0, null, null, null, 0, null, false);
    }

    @Test
    public void drawsRockyHarbourBossTurretDamageAndWreck() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterFrame = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var damage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var shipX = GameSimulation.class.getDeclaredField("shipX");
            var hp = GameSimulation.Enemy.class.getDeclaredField("hp");
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            var defeat = GameRenderer.class.getDeclaredField("rockyDefeat");
            enterFrame.setAccessible(true);
            damage.setAccessible(true);
            invulnerability.setAccessible(true);
            shipX.setAccessible(true);
            hp.setAccessible(true);
            renderer.setAccessible(true);
            defeat.setAccessible(true);
            GameSimulation.Enemy boss = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 3, 0, 3, 15);
                try {
                    invulnerability.setInt(game, 3600);
                    shipX.setDouble(game, 275);
                    enterFrame.invoke(game, 145);
                    for (int tick = 0; tick < 270; tick++) game.tick(GameSimulation.Input.NONE);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.BOSS3)
                        .findFirst().orElseThrow();
            });
            assertTrue(Math.abs(Math.IEEEremainder(boss.turretRotation(), 360)) > 10);
            captureMenu(activity, "rocky-harbour-boss-portrait.png");
            onRenderThread(activity, () -> {
                try {
                    damage.invoke(activity.game.session(), boss, hp.getDouble(boss) / 2);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> boss.damagedAppearance() && boss.rockyDamageAge() >= 2);
            captureMenu(activity, "rocky-harbour-boss-damage-portrait.png");
            onRenderThread(activity, () -> {
                try {
                    damage.invoke(activity.game.session(), boss, hp.getDouble(boss));
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> {
                try {
                    RockyHarbourDefeat active = (RockyHarbourDefeat) defeat.get(renderer.get(activity.game));
                    return active != null && active.wreckVisible() && !active.debris.isEmpty();
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            assertFalse(onRenderThread(activity, () -> activity.game.session().enemies().contains(boss)));
            capture(activity, "rocky-harbour-boss-wreck-portrait.png");
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsGoldenDesertThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(4, "golden-desert.png");
    }

    @Test
    public void drawsGoldenDesertDamageAndDefeatEffects() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterFrame = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var applyDamage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
            var hp = GameSimulation.Enemy.class.getDeclaredField("hp");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            var defeats = GameRenderer.class.getDeclaredField("desertDefeats");
            enterFrame.setAccessible(true);
            applyDamage.setAccessible(true);
            hp.setAccessible(true);
            invulnerability.setAccessible(true);
            renderer.setAccessible(true);
            defeats.setAccessible(true);
            var encounter = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 4, 0, 3, 15);
                try {
                    invulnerability.setInt(game, 600);
                    enterFrame.invoke(game, 115);
                    for (int tick = 0; tick < 413; tick++) game.tick(GameSimulation.Input.NONE);
                    var actors = game.enemies().stream().filter(enemy -> enemy.type() == GameSimulation.EnemyType.ENGINE
                            || enemy.type() == GameSimulation.EnemyType.BOSS4B).collect(java.util.stream.Collectors.toList());
                    assertEquals(3, actors.size());
                    for (var actor : actors) {
                        assertEquals(actor.type() == GameSimulation.EnemyType.ENGINE ? 150 : 34, actor.y(), 0.01);
                        applyDamage.invoke(game, actor, hp.getDouble(actor) / 2);
                    }
                    return actors;
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
            });
            waitFor(activity, () -> encounter.stream().allMatch(GameSimulation.Enemy::damagedAppearance));
            captureMenu(activity, "golden-desert-boss-portrait.png");
            int score = onRenderThread(activity, () -> {
                GameSimulation game = activity.game.session();
                var boss = encounter.stream().filter(e -> e.type() == GameSimulation.EnemyType.BOSS4B).findFirst().orElseThrow();
                try {
                    applyDamage.invoke(game, boss, hp.getDouble(boss));
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return game.score();
            });
            waitFor(activity, () -> activity.game.session().stageFrame() == 120
                    && encounter.stream().noneMatch(activity.game.session().enemies()::contains));
            assertEquals(score + 12_800, (int) onRenderThread(activity, activity.game.session()::score));
            waitFor(activity, () -> {
                try {
                    List<?> effects = (List<?>) defeats.get(renderer.get(activity.game));
                    return effects.size() == 3 && effects.stream().map(DesertDefeat.class::cast)
                            .allMatch(effect -> effect.wreckVisible() && !effect.debris.isEmpty());
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            captureMenu(activity, "golden-desert-wreckage-portrait.png");
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsNuclearFactoryThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(5, "nuclear-factory.png");
    }

    @Test
    public void drawsNuclearFactoryBossPhasesAndHandoffs() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var scroll = GameSimulation.class.getDeclaredField("scrollY");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            var renderer = RaidenXGame.class.getDeclaredField("renderer");
            var defeats = GameRenderer.class.getDeclaredField("factoryDefeats");
            enterWave.setAccessible(true);
            scroll.setAccessible(true);
            invulnerability.setAccessible(true);
            renderer.setAccessible(true);
            defeats.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 5, 0, 3, 15);
                try {
                    // Use the same exterior position and wave as the Ruffle fixture.
                    scroll.setDouble(game, 4738.75);
                    invulnerability.setInt(game, 3600);
                    enterWave.invoke(game, 200);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });

            GameSimulation.Enemy ground = awaitBoss(activity, GameSimulation.EnemyType.BOSS5A);
            waitFor(activity, () -> ground.factoryHatchAge() >= 3, 25_000);
            damageBoss(activity, ground, 1250);
            waitFor(activity, () -> ground.factoryDamageAge() >= 8);
            captureMenu(activity, "nuclear-factory-boss-ground-damage.png");

            damageBoss(activity, ground, 1250);
            GameSimulation.Enemy aircraft = awaitBoss(activity, GameSimulation.EnemyType.BOSS5B);
            waitFor(activity, () -> aircraft.frame() >= 95);
            assertFalse(onRenderThread(activity, () -> activity.game.session().enemies().contains(ground)));
            captureMenu(activity, "nuclear-factory-boss-handoff.png");
            damageBoss(activity, aircraft, 3000);

            GameSimulation.Enemy finalForm = awaitBoss(activity, GameSimulation.EnemyType.BOSS5C);
            waitFor(activity, () -> finalForm.frame() >= 36);
            damageBoss(activity, finalForm, 3000);
            waitFor(activity, () -> finalForm.factoryDamageAge() >= 8);
            captureMenu(activity, "nuclear-factory-boss-final-damage.png");
            damageBoss(activity, finalForm, 3000);
            waitFor(activity, () -> {
                try {
                    return ((List<?>) defeats.get(renderer.get(activity.game))).stream().anyMatch(effect -> {
                        FactoryBossDefeat defeat = (FactoryBossDefeat) effect;
                        return defeat.symbol == finalForm.type().symbolId() && !defeat.debris.isEmpty();
                    });
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            assertFalse(onRenderThread(activity, () -> activity.game.session().enemies().contains(finalForm)));
        } finally {
            finish(activity);
        }
    }

    private static GameSimulation.Enemy awaitBoss(AndroidLauncher activity, GameSimulation.EnemyType type)
            throws Exception {
        waitFor(activity, () -> activity.game.session().enemies().stream().anyMatch(enemy -> enemy.type() == type), 25_000);
        return onRenderThread(activity, () -> activity.game.session().enemies().stream()
                .filter(enemy -> enemy.type() == type).findFirst().orElseThrow());
    }

    private static void damageBoss(AndroidLauncher activity, GameSimulation.Enemy enemy, double points) throws Exception {
        var damage = GameSimulation.class.getDeclaredMethod("applyContactDamage", GameSimulation.Enemy.class, double.class);
        damage.setAccessible(true);
        onRenderThread(activity, () -> {
            try {
                damage.invoke(activity.game.session(), enemy, points);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
            return null;
        });
    }

    @Test
    public void loadsAsteroidBeltThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(6, "asteroid-belt.png");
    }

    @Test
    public void drawsAsteroidBeltTurretsDamageAndWreck() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var scroll = GameSimulation.class.getDeclaredField("scrollY");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            enterWave.setAccessible(true);
            scroll.setAccessible(true);
            invulnerability.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 6, 0, 3, 15);
                try {
                    // Start 550 units before the belt's scroll origin, as in the SWF capture.
                    scroll.setDouble(game, 5065.4);
                    invulnerability.setInt(game, 3600);
                    enterWave.invoke(game, 195);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });

            GameSimulation.Enemy boss = awaitBoss(activity, GameSimulation.EnemyType.BOSS6);
            waitFor(activity, () -> boss.frame() > 5 && !activity.game.session().scrolling(), 25_000);
            captureMenu(activity, "asteroid-belt-boss-turrets.png");
            damageBoss(activity, boss, 3500);
            waitFor(activity, () -> boss.asteroidHullDamaged() && boss.asteroidDamageAge() >= 8, 25_000);
            captureMenu(activity, "asteroid-belt-boss-damaged.png");

            damageBoss(activity, boss, 3500);
            waitFor(activity, () -> activity.game.session().scrolling() && boss.asteroidDefeatAge() > 3);
            captureMenu(activity, "asteroid-belt-boss-defeat.png");
            waitFor(activity, () -> !activity.game.session().enemies().contains(boss));
            assertTrue(onRenderThread(activity, () -> activity.game.session().asteroidWreckY() > 80));
            captureMenu(activity, "asteroid-belt-boss-wreck.png");
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsDreadBattleshipThroughTheCheckpointMenu() throws Exception {
        verifyCheckpoint(7, "dread-battleship.png");
    }

    @Test
    public void drawsDreadBattleshipExhaustDamageAndDefeat() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var scroll = GameSimulation.class.getDeclaredField("scrollY");
            var delay = GameSimulation.class.getDeclaredField("timelineDelay");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            enterWave.setAccessible(true);
            scroll.setAccessible(true);
            delay.setAccessible(true);
            invulnerability.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 7, 0, 3, 15);
                try {
                    // Match the Ruffle encounter's backdrop origin and inherited wave delay.
                    scroll.setDouble(game, 4417.45);
                    delay.setDouble(game, 3.5);
                    invulnerability.setInt(game, 3600);
                    enterWave.invoke(game, 90);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });

            GameSimulation.Enemy boss = awaitBoss(activity, GameSimulation.EnemyType.BOSS7);
            waitFor(activity, () -> boss.battleshipDeploymentAge() >= 6, 25_000);
            assertEquals(92, (int) onRenderThread(activity, () -> activity.game.session().stageFrame()));
            captureMenu(activity, "dread-battleship-boss-exhaust.png");
            damageBoss(activity, boss, 3000);
            waitFor(activity, () -> boss.battleshipDamageAge() >= 8);
            captureMenu(activity, "dread-battleship-boss-damaged.png");

            damageBoss(activity, boss, 3000);
            waitFor(activity, () -> boss.battleshipDefeatAge() >= 5
                    && activity.game.session().stageFrame() == 93);
            captureMenu(activity, "dread-battleship-boss-defeat.png");
            waitFor(activity, () -> !activity.game.session().enemies().contains(boss));
            assertTrue(onRenderThread(activity, () -> activity.game.session().score() > 0));
        } finally {
            finish(activity);
        }
    }

    @Test
    public void loadsRaidenHqAndRestoresTheMissionNumber() throws Exception {
        verifyCheckpoint(8, "raiden-hq.png");
    }

    @Test
    public void drawsTheAuthoredStageSevenAsteroidDefeat() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var timelineHeld = GameSimulation.class.getDeclaredField("timelineHeld");
            timelineHeld.setAccessible(true);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            var spawn = GameSimulation.class.getDeclaredMethod("spawnEnemy", GameSimulation.EnemyType.class,
                    double.class, double.class);
            spawn.setAccessible(true);
            var widthField = GameSimulation.Enemy.class.getDeclaredField("meteorWidth");
            widthField.setAccessible(true);
            var originY = GameSimulation.Enemy.class.getDeclaredField("originY");
            originY.setAccessible(true);
            var damage = GameSimulation.class.getDeclaredMethod("damageEnemy", GameSimulation.Enemy.class, double.class);
            damage.setAccessible(true);
            onRenderThread(activity, () -> {
                try {
                    RaidenXGame app = activity.game;
                    app.activate(RaidenXGame.Action.NEW_GAME);
                    GameSimulation game = app.session();
                    game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 7, 0, 3, 15);
                    timelineHeld.setBoolean(game, true);
                    while (game.stageTick() < 220) game.tick(GameSimulation.Input.NONE);
                    GameSimulation.Enemy rock = (GameSimulation.Enemy) spawn.invoke(game, GameSimulation.EnemyType.ASTEROID, 150.0, 147.0);
                    widthField.setInt(rock, 36);
                    originY.setDouble(rock, 147);
                    game.tick(GameSimulation.Input.NONE);
                    damage.invoke(game, rock, 100.0);
                    assertEquals(7, rock.asteroidDefeatFrame());
                    game.tick(GameSimulation.Input.NONE);
                    assertEquals(6, rock.asteroidDefeatFrame());
                    assertEquals(0, game.score());
                    game.tick(GameSimulation.Input.NONE);
                    assertEquals(7, rock.asteroidDefeatFrame());
                    assertEquals(220, game.score());

                    GameRenderer renderer = (GameRenderer) rendererField.get(app);
                    renderer.acceptEvents(game, 1f);
                    Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                    renderer.draw(RaidenXGame.Screen.RUN, game, (GameInput) Gdx.input.getInputProcessor(),
                            0, null, 0, new OriginalMenuNavigation(), 0, null, null, null, 0, null, false);
                    int height = Gdx.graphics.getBackBufferHeight();
                    ViewportLayout view = app.viewport();
                    int centerX = Math.round(view.stage.x + (float) (rock.x() - 10) * view.scale);
                    int centerY = height - Math.round(view.stage.y + (float) (rock.y() - 10) * view.scale);
                    int radius = Math.round(6 * view.scale);
                    Pixmap frame = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(), height);
                    try {
                        int bright = 0;
                        for (int y = centerY - radius; y < centerY + radius; y++) {
                            for (int x = centerX - radius; x < centerX + radius; x++) {
                                int pixel = frame.getPixel(x, y);
                                if ((pixel >>> 24) > 200 && (pixel >>> 16 & 255) > 120) bright++;
                            }
                        }
                        assertTrue("Expected the authored asteroid flare near its registration, saw " + bright, bright > 20);
                        File output = new File(activity.getCacheDir(), "stage7-asteroid-defeat-portrait.png");
                        PixmapIO.writePNG(Gdx.files.absolute(output.getAbsolutePath()), frame, -1, true);
                    } finally {
                        frame.dispose();
                    }
                    while (rock.asteroidDefeatFrame() < 17) game.tick(GameSimulation.Input.NONE);
                    assertFalse(game.enemies().contains(rock));
                    return null;
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void drawsRaidenHqShellsAndTheRotatingCore() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
            var scroll = GameSimulation.class.getDeclaredField("scrollY");
            var invulnerability = GameSimulation.class.getDeclaredField("invulnerableTicks");
            enterWave.setAccessible(true);
            scroll.setAccessible(true);
            invulnerability.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 8, 0, 3, 15);
                try {
                    scroll.setDouble(game, 2935.05);
                    invulnerability.setInt(game, 3600);
                    enterWave.invoke(game, 182);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });

            GameSimulation.Enemy outer = awaitBoss(activity, GameSimulation.EnemyType.BOSS8);
            waitFor(activity, () -> outer.y() >= 58);
            damageBoss(activity, outer, 1000);
            waitFor(activity, () -> outer.hqDamageAge() >= 8);
            captureMenu(activity, "raiden-hq-outer-shell.png");
            damageBoss(activity, outer, 1000);

            GameSimulation.Enemy middle = awaitBoss(activity, GameSimulation.EnemyType.BOSS8B);
            assertEquals(188, (int) onRenderThread(activity, () -> activity.game.session().stageFrame()));
            waitFor(activity, () -> activity.game.session().enemies().stream()
                    .filter(enemy -> enemy.type() == GameSimulation.EnemyType.RTANK2 && enemy.frame() == 90)
                    .count() == 2);
            captureMenu(activity, "raiden-hq-support-tanks.png");

            GameSimulation.Enemy diamond = awaitBoss(activity, GameSimulation.EnemyType.DIAMOND2);
            waitFor(activity, () -> diamond.frame() == 12);
            damageBoss(activity, diamond, 400);
            waitFor(activity, () -> diamond.hqDiamondHealthFrame() >= 5);
            waitFor(activity, () -> !activity.game.session().enemies().contains(diamond)
                    && activity.game.session().enemies().stream().anyMatch(enemy -> enemy.type() == GameSimulation.EnemyType.DIAMOND2
                            && enemy != diamond && Math.abs(enemy.x() - diamond.x()) < 0.05
                            && Math.abs(enemy.y() - diamond.y()) < 0.05));
            captureMenu(activity, "raiden-hq-inner-diamonds.png");

            damageBoss(activity, middle, 1500);
            waitFor(activity, () -> middle.hqDamageAge() >= 8);
            captureMenu(activity, "raiden-hq-middle-shell.png");
            damageBoss(activity, middle, 1500);

            GameSimulation.Enemy core = awaitBoss(activity, GameSimulation.EnemyType.BOSS8C);
            damageBoss(activity, core, 5000);
            waitFor(activity, () -> core.rotation() != 0 && core.hqDamageAge() >= 8, 20_000);
            captureMenu(activity, "raiden-hq-core-spiral.png");
            damageBoss(activity, core, 5000);
            waitFor(activity, () -> core.hqDefeatAge() >= 3 && activity.game.session().hqTankWrecks().size() == 2);
            capture(activity, "raiden-hq-core-defeat.png");
            waitFor(activity, () -> activity.game.session().stageResultsFrame() >= 4, 30_000);
        } finally {
            finish(activity);
        }
    }

    @Test
    public void rendersRaidenHqOnTheHiddenNuclearLaunchTick() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                WeaponInventory.Snapshot weapons = new WeaponInventory.Snapshot(
                        WeaponInventory.Primary.VULCAN, 8, WeaponInventory.Secondary.NUCLEAR, 1, 1);
                game.startFromCheckpoint(GameSimulation.Difficulty.EASY, 8, 927120, 3, 15, 1, 0, 0, weapons);
                GameSimulation.Input fire = new GameSimulation.Input(false, false, false, false, true, false);
                for (int i = 0; i < 600; i++) {
                    game.tick(fire);
                    for (GameSimulation.Projectile shot : game.projectiles()) {
                        if (!shot.nuclearAwaitingAnchor()) continue;
                        // The first render after a screen change discards elapsed time.
                        activity.game.render();
                        assertTrue(shot.nuclearAwaitingAnchor());
                        game.tick(fire);
                        assertFalse(shot.nuclearAwaitingAnchor());
                        activity.game.render();
                        return null;
                    }
                }
                throw new AssertionError("No level-one Nuclear launch in Raiden HQ");
            });
        } finally {
            finish(activity);
        }
    }

    @Test
    public void firesCheckpointLaserAndNuclearMissilesAndUsesTheBlueBomb() throws Exception {
        verifyCheckpoint(2, "laser-nuclear-portrait.png",
                new WeaponInventory.Snapshot(WeaponInventory.Primary.LASER, 8, WeaponInventory.Secondary.NUCLEAR, 4, 1),
                GameSimulation.BombType.BLUE, "blue-bomb-portrait.png");
    }

    @Test
    public void firesCheckpointPlasmaAndHomingMissilesAndUsesThePurpleBomb() throws Exception {
        verifyCheckpoint(2, "plasma-homing-portrait.png",
                new WeaponInventory.Snapshot(WeaponInventory.Primary.PLASMA, 8, WeaponInventory.Secondary.HOMING, 4),
                GameSimulation.BombType.PURPLE, "purple-bomb-portrait.png");
    }

    @Test
    public void showsBothFairyRescueClipsAndPausesTheirTimeline() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            assertTrue(onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0,
                        new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, 1,
                                WeaponInventory.Secondary.NONE, 0, 1));
                while (game.stageTick() < 3000 && !game.events().contains(GameSimulation.Event.SHIP_DESTROYED)) {
                    game.tick(GameSimulation.Input.NONE);
                }
                pauseAtClipFrame(activity, game::fairyDepartureFrame, 10);
                return game.fairyDepartureFrame() == 1;
            }));
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED);
            int pausedFrame = onRenderThread(activity, () -> activity.game.session().fairyDepartureFrame());
            assertTrue(pausedFrame >= 10 && pausedFrame < 72);
            capture(activity, "fairy-departure-paused-portrait.png");
            SystemClock.sleep(250);
            assertEquals(pausedFrame, (int) onRenderThread(activity, () -> activity.game.session().fairyDepartureFrame()));
            onRenderThread(activity, () -> {
                activity.game.back();
                pauseAtClipFrame(activity, activity.game.session()::fairyReturnFrame, 55);
                return null;
            });
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED);
            int returnFrame = onRenderThread(activity, () -> activity.game.session().fairyReturnFrame());
            assertTrue(returnFrame >= 55 && returnFrame < 95);
            capture(activity, "fairy-return-paused-portrait.png");
            assertEquals(0, (int) onRenderThread(activity, () -> activity.game.session().weaponSnapshot().fairies()));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            waitFor(activity, () -> activity.game.session().fairyReturnFrame() == 0);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static void pauseAtClipFrame(AndroidLauncher activity, IntSupplier frame, int firstCaptureFrame) {
        // An Android screenshot can take longer than the remaining visible clip.
        activity.postRunnable(new Runnable() {
            @Override
            public void run() {
                if (activity.game.screen() != RaidenXGame.Screen.RUN) return;
                if (frame.getAsInt() >= firstCaptureFrame) activity.game.back();
                else activity.postRunnable(this);
            }
        });
    }

    @Test
    public void scoreMatchesTheSwfTextFieldsAtFourTimesScale() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var field = RaidenXGame.class.getDeclaredField("assets");
            field.setAccessible(true);
            GameAssets assets = (GameAssets) field.get(activity.game);
            onRenderThread(activity, () -> {
                FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, 1200, 700, false);
                SpriteBatch batch = new SpriteBatch();
                target.begin();
                try {
                    Gdx.gl.glClearColor(0.267f, 0.267f, 0.267f, 1);
                    Gdx.gl.glClear(GL20.GL_COLOR_BUFFER_BIT);
                    batch.getProjectionMatrix().setToOrtho2D(0, 0, 1200, 700);
                    batch.begin();
                    assets.hudCounters.drawScore(batch, 0, 700, 4, 2179520);
                    // Shift only the lower HUD into the test target, preserving its 4x scale.
                    assets.hudCounters.draw(batch, 0, 700 + 256 * 4, 4, 3, 15);
                    assets.menuDetails().ranking[0].drawScore(batch, assets.hudCounters,
                            new Rectangle(0, 0, 1200, 1400), 4, 700, "2179520");
                    batch.end();
                    Pixmap pixels = Pixmap.createFromFrameBuffer(0, 0, 1200, 700);
                    try {
                        PixmapIO.writePNG(Gdx.files.absolute(new File(activity.getCacheDir(),
                                "score-geometry.png").getPath()), pixels, -1, true);
                        // Fields 1538 and 1526 use Arial Bold, with the same 2-unit shadow.
                        checkScoreBounds(pixels, 0, false, 959, 29, 1189, 73);
                        checkScoreBounds(pixels, 0, true, 967, 37, 1197, 81);
                        checkCounterInk(pixels, 212, 170, 200, 580);  // Bombs, 3
                        checkCounterInk(pixels, 312, 172, 233, 1080); // Lives, 15
                        // Field 1826 on the Game Over screen keeps the Ruffle menu type.
                        checkScoreBounds(pixels, 540, false, 817, 599, 1062, 643);
                    } finally {
                        pixels.dispose();
                    }
                } finally {
                    target.end();
                    batch.dispose();
                    target.dispose();
                }
                return null;
            });
        } finally {
            finish(activity);
        }
    }

    private static void checkCounterInk(Pixmap pixels, int top, int left, int right, int minimum) {
        int first = 300, last = 0, digits = 0, label = 0;
        for (int y = top - 2; y < top + 47; y++) {
            for (int x = 100; x < 300; x++) {
                if ((pixels.getPixel(x, 699 - y) >>> 16 & 255) < 160) continue;
                if (x < 155) {
                    label++;
                } else {
                    first = Math.min(first, x);
                    last = Math.max(last, x + 1);
                    digits++;
                }
            }
        }
        assertEquals("counter left", left, first, 2);
        assertEquals("counter right", right, last, 2);
        assertTrue("Expected bold green counter digits", digits >= minimum);
        assertTrue("Expected the bold x label", label >= 420);
    }

    private static void checkScoreBounds(Pixmap pixels, int top, boolean shadow,
                                         int left, int first, int right, int bottom) {
        int x0 = 1200, x1 = 0, y0 = 700, y1 = 0;
        for (int y = top; y < top + 144; y++) {
            for (int x = 0; x < 1200; x++) {
                int red = pixels.getPixel(x, 699 - y) >>> 24;
                if (shadow ? red < 25 : red > 160) {
                    x0 = Math.min(x0, x);
                    x1 = Math.max(x1, x + 1);
                    y0 = Math.min(y0, y);
                    y1 = Math.max(y1, y + 1);
                }
            }
        }
        assertEquals("left", left, x0, 2);
        assertEquals("right", right, x1, 2);
        assertEquals("top", first, y0, 2);
        assertEquals("bottom", bottom, y1, 2);
    }


    @Test
    public void highScoresPersistFromGameOverAndBrowseWithoutChangingDifficulty() throws Exception {
        SharedPreferences scores = instrumentation.getTargetContext()
                .getSharedPreferences(HighScores.FILE, Context.MODE_PRIVATE);
        String previous = scores.getString("NORMAL", null);
        String sample = "988700,8,1,ACE;765430,7,1,JET;653200,6,1,HAWK;492500,5,1,NOVA;"
                + "389000,4,1,ZEKE;301240,3,1,SKY;201030,2,1,VOLT;107400,1,1,FOX;45000,1,1,KAI;";
        assertTrue(scores.edit().putString("NORMAL", sample).commit());
        try {
            int points;
            try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
                AndroidLauncher activity = currentActivity(scenario);
                waitFor(activity, () -> activity.game.viewport().menu.width > 0);
                points = onRenderThread(activity, () -> {
                    activity.game.activate(RaidenXGame.Action.NEW_GAME);
                    GameSimulation game = activity.game.session();
                    game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 2179300, 3, 0, 2);
                    for (int i = 0; i < 12000 && game.phase() != GameSimulation.Phase.GAME_OVER; i++) {
                        game.tick(GameSimulation.Input.NONE);
                    }
                    assertEquals(GameSimulation.Phase.GAME_OVER, game.phase());
                    return game.score();
                });
                waitFor(activity, activity.game::rankingAvailable, 20_000);
                assertTrue(scores.getString("NORMAL", "").startsWith(points + ",1,2,PILOT;"));
                captureMenu(activity, "score-result.png");
                Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
                int buttonY = onRenderThread(activity, () -> (int) activity.game.viewport().scoreButtonY());
                tapSourcePoint(stage, 150, buttonY);
                waitFor(activity, activity.game::isEnteringSaveName);
                typeSaveName(activity, "rAF12");
                waitFor(activity, () -> activity.game.scores.draft().equals("RAF12"));
                captureMenu(activity, "score-name.png");
                Rectangle keyboard = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
                tapSourcePoint(keyboard, 206, 235);
                waitFor(activity, () -> activity.game.scorePage() == HighScores.Page.TABLE && !isSaveKeyboardVisible(activity));
                assertTrue(scores.getString("NORMAL", "").startsWith(points + ",1,2,RAF12;"));
                captureMenu(activity, "score-highlight.png");
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                waitFor(activity, () -> activity.game.scorePage() == HighScores.Page.CLOSED && activity.game.rankingAvailable());
            }
            try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
                AndroidLauncher activity = currentActivity(scenario);
                waitFor(activity, () -> activity.game.viewport().menu.width > 0);
                Rectangle menu = onRenderThread(activity, () -> {
                    activity.game.activate(RaidenXGame.Action.MENU);
                    return new Rectangle(activity.game.viewport().menu);
                });
                tapSourcePoint(menu, 150, 294);
                waitFor(activity, () -> activity.game.scorePage() == HighScores.Page.TABLE);
                GameSimulation.Difficulty initial = onRenderThread(activity, () -> activity.game.scores.difficulty());
                for (int i = 0; i < 3; i++) {
                    GameSimulation.Difficulty level = onRenderThread(activity, () -> activity.game.scores.difficulty());
                    if (level == GameSimulation.Difficulty.NORMAL) {
                        assertEquals(points, (int) onRenderThread(activity, () -> activity.game.scores.row(0).points));
                        assertEquals("RAF12", onRenderThread(activity, () -> activity.game.scores.row(0).name));
                        captureMenu(activity, "score-restored.png");
                    }
                    tapSourcePoint(menu, 226, 54);
                    waitFor(activity, () -> activity.game.scores.difficulty() != level);
                }
                tapSourcePoint(menu, 73, 54);
                waitFor(activity, () -> activity.game.scores.difficulty() != initial);
                tapSourcePoint(menu, 150, 326);
                waitFor(activity, () -> activity.game.scorePage() == HighScores.Page.CLOSED);
                captureMenu(activity, "score-menu.png");
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
                waitFor(activity, () -> activity.game.scorePage() == HighScores.Page.TABLE);
                assertEquals(initial, onRenderThread(activity, () -> activity.game.scores.difficulty()));
            }
        } finally {
            assertTrue(scores.edit().putString("NORMAL", previous).commit());
        }
    }


    @Test
    public void showsTheOriginalGameOverRankingAndRestartsTheIntro() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var gameOverTick = RaidenXGame.class.getDeclaredField("gameOverTick");
            gameOverTick.setAccessible(true);
            var rendererField = RaidenXGame.class.getDeclaredField("renderer");
            rendererField.setAccessible(true);
            var drawGameOver = GameRenderer.class.getDeclaredMethod("drawGameOver", GameSimulation.class,
                    GameInput.class, int.class, Texture.TextureFilter.class);
            drawGameOver.setAccessible(true);
            assertEquals(GameSimulation.Phase.GAME_OVER, onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 0);
                GameSimulation.Input idle = new GameSimulation.Input(false, false, false, false, false, false);
                for (int i = 0; i < 12_000 && game.phase() != GameSimulation.Phase.GAME_OVER; i++) {
                    game.tick(idle);
                }
                return game.phase();
            }));
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOST);
            waitFor(activity, () -> {
                try {
                    return gameOverTick.getInt(activity.game) >= 95;
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            captureMenu(activity, "game-over-announcement-portrait.png");
            int[] margin = onRenderThread(activity, () -> {
                int width = Gdx.graphics.getBackBufferWidth();
                int height = Gdx.graphics.getBackBufferHeight();
                FrameBuffer target = new FrameBuffer(Pixmap.Format.RGBA8888, width, height, false);
                target.begin();
                try {
                    GameRenderer renderer = (GameRenderer) rendererField.get(activity.game);
                    GameSimulation game = activity.game.session();
                    drawGameOver.invoke(renderer, game, null, 0, Texture.TextureFilter.Nearest);
                    int undimmed = marginBrightness(width, height);
                    drawGameOver.invoke(renderer, game, null, 95, Texture.TextureFilter.Nearest);
                    return new int[] {undimmed, marginBrightness(width, height)};
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                } finally {
                    target.end();
                    target.dispose();
                }
            });
            assertTrue("Game Over portrait margins should dim from " + margin[0] + " to "
                            + Math.round(margin[0] * 127 / 255.0) + " but were " + margin[1],
                    margin[0] > 0 && Math.abs(margin[1] - margin[0] * 127 / 255.0) <= 3);
            waitFor(activity, activity.game::rankingAvailable);
            captureMenu(activity, "game-over-ranking-portrait.png");
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            var assetsField = RaidenXGame.class.getDeclaredField("assets");
            assetsField.setAccessible(true);
            var soundEnabled = RaidenXGame.class.getDeclaredField("sound");
            soundEnabled.setAccessible(true);
            GameAssets assets = (GameAssets) assetsField.get(activity.game);
            boolean originalSoundEnabled = soundEnabled.getBoolean(activity.game);
            var enemyShot = GameAssets.class.getDeclaredField("startupEnemyShot");
            var burst = GameAssets.class.getDeclaredField("startupBurst");
            enemyShot.setAccessible(true);
            burst.setAccessible(true);
            AtomicInteger shotPlays = new AtomicInteger();
            AtomicInteger burstPlays = new AtomicInteger();
            Sound originalShot = assets.startupEnemyShot;
            Sound originalBurst = assets.startupBurst;
            try {
                enemyShot.set(assets, countSoundPlays(originalShot, shotPlays));
                burst.set(assets, countSoundPlays(originalBurst, burstPlays));
                soundEnabled.setBoolean(activity.game, true);
                tap(stage.x + stage.width / 2, stage.y + stage.height * 300 / 350);
                waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STARTUP);
                assertEquals(1, shotPlays.get());
                assertEquals(1, burstPlays.get());
            } finally {
                enemyShot.set(assets, originalShot);
                burst.set(assets, originalBurst);
                soundEnabled.setBoolean(activity.game, originalSoundEnabled);
            }
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static Sound countSoundPlays(Sound sound, AtomicInteger plays) {
        assertNotNull(sound);
        return (Sound) Proxy.newProxyInstance(Sound.class.getClassLoader(), new Class<?>[] {Sound.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("play")) plays.incrementAndGet();
                    return method.invoke(sound, args);
                });
    }

    @Test
    public void showsResidualCombatOnTheHeldStageClearMenu() throws Exception {
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var terrain = GameSimulation.class.getDeclaredField("scrollY");
            terrain.setAccessible(true);
            var clear = GameSimulation.class.getDeclaredMethod("clearStage");
            clear.setAccessible(true);
            var shoot = GameSimulation.class.getDeclaredMethod("shootEnemy",
                    double.class, double.class, double.class, int.class, double.class);
            shoot.setAccessible(true);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                try {
                    terrain.setDouble(game, 4054);
                    clear.invoke(game);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> activity.game.session().stageResultsReady(), 25_000);
            onRenderThread(activity, () -> {
                GameSimulation game = activity.game.session();
                assertEquals(3_000, game.score());
                try {
                    shoot.invoke(game, game.shipX(), game.shipY() - 75, 180.0, 220, 1.0);
                } catch (ReflectiveOperationException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            waitFor(activity, () -> !activity.game.session().shipVisible());
            assertEquals(RaidenXGame.Screen.STAGE_CLEAR, onRenderThread(activity, activity.game::screen));
            assertTrue(onRenderThread(activity, () -> activity.game.session().stageResultsReady()));
            capture(activity, "stage-clear-live-shot-portrait.png");
            waitFor(activity, () -> activity.game.session().credits() == 14);
            assertTrue(onRenderThread(activity, () -> activity.game.session().stageResultsReady()));

            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            long down = SystemClock.uptimeMillis();
            instrumentation.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            instrumentation.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE, 0));
            try {
                assertEquals(RaidenXGame.Screen.STAGE_CLEAR, onRenderThread(activity, activity.game::screen));
            } finally {
                instrumentation.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP,
                        KeyEvent.KEYCODE_ENTER, 0));
                try {
                    assertEquals(RaidenXGame.Screen.STAGE_CLEAR, onRenderThread(activity, activity.game::screen));
                } finally {
                    instrumentation.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP,
                            KeyEvent.KEYCODE_SPACE, 0));
                }
            }
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                    && activity.game.session().stageNumber() == 2);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void drawsTheEndingAndContinuesIntoTheNextMission() throws Exception {
        AndroidLauncher activity = launch();
        String previousSlot = null;
        boolean slotChanged = false;
        try {
            waitFor(activity, () -> activity.game.viewport().menu.width > 0);
            var random = GameSimulation.class.getDeclaredField("random");
            random.setAccessible(true);
            assertEquals(GameSimulation.Phase.STAGE_CLEAR, onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                GameSimulation game = activity.game.session();
                try {
                    ((Random) random.get(game)).setSeed(11);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                game.startFromCheckpoint(GameSimulation.Difficulty.EASY, 8, 700, 3, 30, 2);
                HqCampaignPilot pilot = new HqCampaignPilot();
                for (int i = 0; i < 12_000 && game.phase() == GameSimulation.Phase.PLAYING; i++) {
                    game.tick(pilot.input(game));
                }
                return game.phase();
            }));
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STAGE_CLEAR);
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            tapSourcePoint(stage, 225, 258);
            assertFalse(onRenderThread(activity, () -> activity.game.session().stageResultsReady()));
            waitFor(activity, () -> activity.game.session().stageResultsFrame() >= 195, 25_000);
            captureMenu(activity, "stage-clear-tally-portrait.png");
            waitFor(activity, () -> activity.game.session().stageResultsReady(), 25_000);
            int score = onRenderThread(activity, () -> activity.game.session().score());
            previousSlot = onRenderThread(activity, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                String previous = preferences.getString("slot-5", null);
                preferences.remove("slot-5");
                preferences.flush();
                return previous;
            });
            slotChanged = true;
            captureMenu(activity, "stage-clear-menu-portrait.png");
            tapSourcePoint(stage, 65, 258);
            waitFor(activity, () -> activity.game.originalMenuRowAt(
                    (int) (stage.x + stage.width * 246 / 300), (int) (stage.y + stage.height * 262 / 350)) == 4);
            captureMenu(activity, "save-menu-portrait.png");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            var inputField = RaidenXGame.class.getDeclaredField("input");
            inputField.setAccessible(true);
            GameInput gameInput = (GameInput) inputField.get(activity.game);
            var saveField = RaidenXGame.class.getDeclaredField("saveNavigation");
            saveField.setAccessible(true);
            SaveMenuNavigation save = (SaveMenuNavigation) saveField.get(activity.game);
            waitFor(activity, () -> activity.game.isEnteringSaveName() && isSaveKeyboardVisible(activity));
            long firstInitial = SystemClock.uptimeMillis();
            sendHardwareKey(firstInitial, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_R);
            try {
                waitFor(activity, () -> "R".equals(save.initials()));
                long overlap = SystemClock.uptimeMillis();
                sendHardwareKey(overlap, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_B);
                try {
                    waitFor(activity, () -> gameInput.keyHeld(Keys.B));
                    assertEquals("R", onRenderThread(activity, save::initials));
                } finally {
                    sendHardwareKey(overlap, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_B);
                }
            } finally {
                sendHardwareKey(firstInitial, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_R);
            }
            waitFor(activity, () -> !gameInput.keyHeld(Keys.R) && !gameInput.keyHeld(Keys.B));
            assertEquals("R", onRenderThread(activity, save::initials));
            typeSaveName(activity, "a. 8");
            long space = SystemClock.uptimeMillis();
            sendHardwareKey(space, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE);
            try {
                waitFor(activity, () -> gameInput.keyHeld(Keys.SPACE));
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
                waitFor(activity, () -> {
                    CheckpointStore.Checkpoint checkpoint = new CheckpointStore(
                            Gdx.app.getPreferences("raidenx-checkpoints")).read(4);
                    return activity.hasWindowFocus() && !isSaveKeyboardVisible(activity)
                            && checkpoint != null && checkpoint.stage == 9 && checkpoint.mission == 2
                            && checkpoint.score == score && "RA. 8".equals(checkpoint.name);
                });
            } finally {
                sendHardwareKey(space, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE);
            }
            SystemClock.sleep(300);
            Rectangle restoredStage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            tapSourcePoint(restoredStage, 225, 258);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.ENDING);
            capture(activity, "ending-opening.png");

            seekEndingForCapture(activity, 430);
            captureMenu(activity, "ending-bonus.png");
            seekEndingForCapture(activity, 1360);
            captureMenu(activity, "ending-aircraft-portrait.png");
            seekEndingForCapture(activity, 1428);
            assertTrue(onRenderThread(activity, () -> activity.game.session().endingContinueAvailable()));
            captureMenu(activity, "ending-menu.png");
            assertEndingMarginsMatch(activity, restoredStage);

            tap(stage.x + stage.width / 2, stage.y + stage.height * 267 / 350);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                    && activity.game.session().stageNumber() == 1);
            assertEquals(3, (int) onRenderThread(activity, () -> activity.game.session().missionNumber()));
            assertEquals(score + 2_000_000, (int) onRenderThread(activity, () -> activity.game.session().score()));
        } finally {
            if (slotChanged) {
                final String original = previousSlot;
                onRenderThread(activity, () -> {
                    Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                    if (original == null) preferences.remove("slot-5");
                    else preferences.putString("slot-5", original);
                    preferences.flush();
                    return null;
                });
            }
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    @Test
    public void confirmsEndingOnKeyDownAndContinuesAfterBothKeysRelease() throws Exception {
        AndroidLauncher activity = launch();
        String previousSlot = null;
        boolean slotChanged = false;
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE);
            previousSlot = onRenderThread(activity, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                String previous = preferences.getString("slot-5", null);
                new CheckpointStore(preferences).write(4,
                        new CheckpointStore.Checkpoint(9, GameSimulation.Difficulty.EASY, 700, 3, 15));
                activity.game.activate(RaidenXGame.Action.MENU);
                return previous;
            });
            slotChanged = true;
            Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
            tapSourcePoint(menu, 150, 279);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD);
            tapSourcePoint(menu, 225, 279);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.ENDING);
            seekEndingForCapture(activity, 1428);

            var selection = RaidenXGame.class.getDeclaredField("selection");
            selection.setAccessible(true);
            for (int i = 1; i <= 4; i++) {
                int row = i;
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
                waitFor(activity, () -> {
                    try {
                        return selection.getInt(activity.game) == row;
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                });
            }

            var assetsField = RaidenXGame.class.getDeclaredField("assets");
            assetsField.setAccessible(true);
            var confirmSound = GameAssets.class.getDeclaredField("confirmSound");
            confirmSound.setAccessible(true);
            var soundEnabled = RaidenXGame.class.getDeclaredField("sound");
            soundEnabled.setAccessible(true);
            GameAssets assets = (GameAssets) assetsField.get(activity.game);
            Sound originalCue = assets.confirmSound;
            boolean originalSoundEnabled = soundEnabled.getBoolean(activity.game);
            AtomicInteger plays = new AtomicInteger();
            Sound observedCue = (Sound) Proxy.newProxyInstance(Sound.class.getClassLoader(),
                    new Class<?>[] {Sound.class}, (proxy, method, args) -> {
                        if (method.getName().equals("play")) plays.incrementAndGet();
                        return originalCue == null ? 0L : method.invoke(originalCue, args);
                    });
            onRenderThread(activity, () -> {
                try {
                    confirmSound.set(assets, observedCue);
                    soundEnabled.setBoolean(activity.game, true);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
                return null;
            });
            try {
                long enter = SystemClock.uptimeMillis();
                sendHardwareKey(enter, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER);
                try {
                    waitFor(activity, () -> plays.get() == 1);
                    assertEquals(RaidenXGame.Screen.ENDING, onRenderThread(activity, activity.game::screen));
                    long space = SystemClock.uptimeMillis();
                    sendHardwareKey(space, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SPACE);
                    try {
                        sendHardwareKey(enter, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER);
                        enter = 0;
                        long frame = onRenderThread(activity, Gdx.graphics::getFrameId);
                        waitFor(activity, () -> Gdx.graphics.getFrameId() > frame + 1);
                        assertEquals(RaidenXGame.Screen.ENDING, onRenderThread(activity, activity.game::screen));
                        assertEquals(1, plays.get());
                    } finally {
                        sendHardwareKey(space, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SPACE);
                    }
                } finally {
                    if (enter != 0) sendHardwareKey(enter, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER);
                }
                waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                        && activity.game.session().missionNumber() == 2);
                assertEquals(1, plays.get());
            } finally {
                onRenderThread(activity, () -> {
                    try {
                        confirmSound.set(assets, originalCue);
                        soundEnabled.setBoolean(activity.game, originalSoundEnabled);
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                    return null;
                });
            }
        } finally {
            if (slotChanged) {
                final String original = previousSlot;
                onRenderThread(activity, () -> {
                    Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                    if (original == null) preferences.remove("slot-5");
                    else preferences.putString("slot-5", original);
                    preferences.flush();
                    return null;
                });
            }
            finish(activity);
        }
    }

    @Test
    public void audioInterruptionPausesRunAndDoesNotAutoResumeOnGain() throws Exception {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 26);
        SharedPreferences settings = instrumentation.getTargetContext()
                .getSharedPreferences("raidenx-settings-v1", Context.MODE_PRIVATE);
        boolean hadVolume = settings.contains("volume");
        int previous = settings.getInt("volume", 100);
        assertTrue(settings.edit().putInt("volume", 65).commit());
        try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
            AndroidLauncher activity = currentActivity(scenario);
            waitFor(activity, () -> activity.game.viewport().stage.width > 0 && activity.hasWindowFocus());
            var field = RaidenXGame.class.getDeclaredField("currentMusic");
            field.setAccessible(true);
            Music track = onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                Gdx.input.getInputProcessor().keyDown(Keys.Z);
                try {
                    return (Music) field.get(activity.game);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError(failure);
                }
            });
            waitFor(activity, () -> track.isPlaying() && track.getVolume() > 0);
            float volume = onRenderThread(activity, track::getVolume);
            AudioManager manager = activity.getSystemService(AudioManager.class);
            AudioFocusRequest interruption = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setOnAudioFocusChangeListener(change -> {}).build();
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(interruption));
            int pausedTick;
            try {
                waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.PAUSED && !track.isPlaying());
                pausedTick = onRenderThread(activity, activity.game.session()::stageTick);
                assertFalse(onRenderThread(activity, () -> ((GameInput) Gdx.input.getInputProcessor()).isFiring()));
                assertEquals(0, onRenderThread(activity, track::getVolume), 0.001f);
            } finally {
                manager.abandonAudioFocusRequest(interruption);
            }
            waitFor(activity, () -> track.getVolume() == volume);
            assertFalse(onRenderThread(activity, track::isPlaying));
            assertEquals(pausedTick, (int) onRenderThread(activity, activity.game.session()::stageTick));
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> track.isPlaying() && activity.game.session().stageTick() > pausedTick);
        } finally {
            SharedPreferences.Editor restore = settings.edit();
            if (hadVolume) restore.putInt("volume", previous);
            else restore.remove("volume");
            assertTrue(restore.commit());
        }
    }

    @Test
    public void restoredRunWaitsForPlayerAndLeavesManualSavesAlone() throws Exception {
        try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
            AndroidLauncher original = currentActivity(scenario);
            waitFor(original, () -> original.game.viewport().stage.width > 0 && original.hasWindowFocus());
            SharedPreferences slots = original.getSharedPreferences("raidenx-checkpoints", Context.MODE_PRIVATE);
            var before = slots.getAll();
            onRenderThread(original, () -> {
                original.game.activate(RaidenXGame.Action.NEW_GAME);
                return null;
            });
            waitFor(original, () -> original.game.session().stageTick() > 10);
            scenario.recreate();
            AndroidLauncher restored = currentActivity(scenario);
            waitFor(restored, () -> restored.game.screen() == RaidenXGame.Screen.PAUSED);
            assertEquals(1, (int) onRenderThread(restored, restored.game.session()::stageNumber));
            assertEquals(0, (int) onRenderThread(restored, restored.game.session()::stageTick));
            assertEquals(before, slots.getAll());
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(restored, () -> restored.game.session().stageTick() > 0);
            onRenderThread(restored, () -> {
                restored.game.activate(RaidenXGame.Action.MENU);
                return null;
            });
            scenario.recreate();
            AndroidLauncher menu = currentActivity(scenario);
            waitFor(menu, () -> menu.game.viewport().stage.width > 0);
            assertEquals(RaidenXGame.Screen.TITLE, onRenderThread(menu, menu.game::screen));
        }
    }

    @Test
    public void backgroundingClearsHeldFireAndKeepsTheClockPaused() throws Exception {
        try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
            AndroidLauncher activity = currentActivity(scenario);
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.NEW_GAME);
                activity.game.session().startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 2, 0, 3, 15);
                Gdx.input.getInputProcessor().keyDown(Keys.Z);
                return null;
            });
            waitFor(activity, () -> !activity.game.session().projectiles().isEmpty());
            scenario.moveToState(Lifecycle.State.CREATED);
            int[] stoppedTick = new int[1];
            scenario.onActivity(stopped -> stoppedTick[0] = stopped.game.session().stageTick());
            SystemClock.sleep(1100);
            scenario.moveToState(Lifecycle.State.RESUMED);
            waitFor(activity, () -> activity.hasWindowFocus()
                    && activity.game.screen() == RaidenXGame.Screen.PAUSED);
            assertEquals(stoppedTick[0], (int) onRenderThread(activity, activity.game.session()::stageTick));
            assertFalse(onRenderThread(activity, () -> ((GameInput) Gdx.input.getInputProcessor()).isFiring()));

            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                    && activity.game.session().stageTick() > stoppedTick[0]);
            assertFalse(onRenderThread(activity, () -> ((GameInput) Gdx.input.getInputProcessor()).isFiring()));
        }
    }

    @Test
    public void savesAndRestoresCheckpointAcrossLifecycle() throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        String writerPid = arguments.getString("checkpointWriterPid");
        boolean keepSlot = "true".equals(arguments.getString("keepLifecycleSlot"));
        try (ActivityScenario<AndroidLauncher> scenario = ActivityScenario.launch(AndroidLauncher.class)) {
            AndroidLauncher original = currentActivity(scenario);
            waitFor(original, () -> original.game.screen() == RaidenXGame.Screen.TITLE
                    && original.game.viewport().menu.width > 0);
            if (writerPid != null) {
                assertNotEquals("Load must run in a different app process", Integer.parseInt(writerPid), Process.myPid());
                loadLifecycleCheckpoint(original, "checkpoint-after-process-restart.png");
                reportLifecyclePid("checkpointReaderPid");
                return;
            }

            String previousSlot = onRenderThread(original, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                String previous = preferences.getString(LIFECYCLE_SLOT_KEY, null);
                preferences.remove(LIFECYCLE_SLOT_KEY);
                preferences.flush();
                return previous;
            });
            boolean restored = false;
            try {
                saveLifecycleCheckpoint(original);
                scenario.recreate();
                AndroidLauncher recreated = currentActivity(scenario);
                assertNotSame("Android must create a new activity", original, recreated);
                assertNotSame("The recreated activity must have a new game instance", original.game, recreated.game);
                waitFor(recreated, () -> recreated.game.screen() == RaidenXGame.Screen.PAUSED);
                onRenderThread(recreated, () -> {
                    assertLifecycleSlot(CheckpointStore.snapshot(recreated.game.session(), 2, LIFECYCLE_NAME));
                    assertEquals(2, recreated.game.session().stageNumber());
                    assertEquals(0, recreated.game.session().stageTick());
                    recreated.game.activate(RaidenXGame.Action.MENU);
                    return null;
                });
                // Leaving the run ends automatic recovery. Verify Load independently on a fresh title.
                scenario.recreate();
                loadLifecycleCheckpoint(currentActivity(scenario), "checkpoint-after-activity-recreation.png");
                if (keepSlot) reportLifecyclePid("checkpointWriterPid");
                restored = true;
            } finally {
                if (!keepSlot || !restored) {
                    onRenderThread(currentActivity(scenario), () -> {
                        Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                        if (previousSlot == null) preferences.remove(LIFECYCLE_SLOT_KEY);
                        else preferences.putString(LIFECYCLE_SLOT_KEY, previousSlot);
                        preferences.flush();
                        return null;
                    });
                }
            }
        }
    }

    @Test
    public void savesNormallyClearStageAndRestoresAfterRestart() throws Exception {
        Bundle args = InstrumentationRegistry.getArguments();
        String phase = args.getString("naturalCheckpointPhase");
        assumeTrue("Run the host lifecycle driver to retain and restore the emulator saves",
                "write".equals(phase) || "read".equals(phase));
        AndroidLauncher activity = launch();
        try {
            if ("read".equals(phase)) {
                assertNotEquals(Integer.parseInt(args.getString("checkpointWriterPid")), Process.myPid());
                String expected = args.getString("naturalCheckpointExpected");
                assertEquals(expected, onRenderThread(activity, () -> fingerprint(lifecycleSlot())));
                openLifecycleCheckpoint(activity);
                assertEquals(expected, onRenderThread(activity, () -> fingerprint(liveCheckpoint(
                        activity.game.session(), activity.game.session().stageNumber(), lifecycleSlot().name))));
                captureMenu(activity, "natural-checkpoint-after-process-restart.png");
                reportLifecyclePid("checkpointReaderPid");
                return;
            }

            Rectangle menu = openLifecycleMenu(activity);
            onRenderThread(activity, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                preferences.remove(LIFECYCLE_SLOT_KEY);
                preferences.flush();
                return null;
            });
            startEasyCampaign(activity, menu);
            playThroughStageResults(activity, 1, false);
            captureMenu(activity, "natural-results-before-save.png");
            String name = "LIVE1";
            openLifecycleSaveName(activity);
            CheckpointStore.Checkpoint earned = onRenderThread(activity, () -> {
                GameSimulation game = activity.game.session();
                assertEquals(1, game.stageNumber());
                assertTrue(game.score() > 0);
                return liveCheckpoint(game, game.stageNumber() + 1, name);
            });
            enterSaveName(activity, name);
            waitFor(activity, () -> lifecycleSlot() != null && !activity.game.isEnteringSaveName());
            String expected = fingerprint(earned);
            assertEquals(expected, onRenderThread(activity, () -> fingerprint(lifecycleSlot())));
            Bundle status = new Bundle();
            status.putInt("checkpointWriterPid", Process.myPid());
            status.putString("naturalCheckpointExpected", expected);
            instrumentation.sendStatus(0, status);
        } finally {
            finish(activity);
        }
    }

    @Test
    public void rendersAllEightStagesWithTickByTickPilotInput() throws Exception {
        // Keep the full campaign reproducible on slow emulators. This checks game
        // logic and the renderer. The live input test below exercises Android touch.
        AndroidLauncher activity = launch();
        try {
            waitFor(activity, () -> activity.game.viewport().stage.width > 0);
            var field = RaidenXGame.class.getDeclaredField("renderer");
            field.setAccessible(true);
            GameRenderer renderer = (GameRenderer) field.get(activity.game);
            ViewportLayout layout = activity.game.viewport();
            double top = layout.flightTop(), bottom = layout.flightBottom();
            GameSimulation game = new GameSimulation(1);
            game.setPortraitFlightBounds(top, bottom);
            game.start(GameSimulation.Difficulty.EASY);
            int lastScore = 0;
            for (int stage = 1; stage <= 8; stage++) {
                String label = "Stage " + stage;
                for (int i = 0; i < 5000 && !game.controlsEnabled(); i++) game.tick(GameSimulation.Input.NONE);
                assertTrue(label, game.controlsEnabled());
                assertEquals(label, stage, game.stageNumber());
                AndroidCampaignPilot pilot = new AndroidCampaignPilot(0, Math.ceil(top + 15), Math.floor(bottom - 15));
                GameSimulation.Input input = GameSimulation.Input.NONE;
                for (int i = 0; i < 25000 && game.phase() == GameSimulation.Phase.PLAYING; i++) {
                    input = pilot.input(game, input, 1);
                    game.tick(input);
                    if (i % 240 == 0) {
                        boolean capture = i == 480;
                        onRenderThread(activity, () -> {
                            renderFlyerFrame(renderer, game, (GameInput) Gdx.input.getInputProcessor());
                            if (capture) saveCampaignFrame(activity, game.stageNumber());
                            return null;
                        });
                    }
                }
                assertEquals(label, GameSimulation.Phase.STAGE_CLEAR, game.phase());
                for (int i = 0; i < 3000 && !game.stageResultsReady(); i++) game.tick(GameSimulation.Input.NONE);
                assertTrue(label, game.stageResultsReady());
                assertTrue(label, game.score() > lastScore);
                lastScore = game.score();
                Bundle result = new Bundle();
                result.putString("renderedStage", stage + ",score=" + lastScore);
                instrumentation.sendStatus(0, result);
                assertTrue(label, game.advanceStage());
            }
            assertEquals(GameSimulation.Phase.ENDING, game.phase());
            for (int i = 0; i < 20000 && !game.endingContinueAvailable(); i++) game.tick(GameSimulation.Input.NONE);
            assertTrue(game.endingContinueAvailable());
            assertTrue(game.continueCampaign());
            assertEquals(2, game.missionNumber());
            assertEquals(1, game.stageNumber());
            assertEquals(lastScore + 1_000_000, game.score());
        } finally {
            finish(activity);
        }
    }

    private static void saveCampaignFrame(AndroidLauncher activity, int stage) {
        Pixmap image = Pixmap.createFromFrameBuffer(0, 0, Gdx.graphics.getBackBufferWidth(),
                Gdx.graphics.getBackBufferHeight());
        try {
            File file = new File(activity.getCacheDir(), "rendered-stage-" + stage + ".png");
            PixmapIO.writePNG(Gdx.files.absolute(file.getPath()), image, -1, true);
        } finally {
            image.dispose();
        }
    }

    @Test
    public void playsCampaignThroughNormalAndroidControls() throws Exception {
        assumeTrue("Run the host campaign driver to retain and restore the emulator settings",
                "true".equals(InstrumentationRegistry.getArguments().getString("naturalCampaign")));
        String controls = InstrumentationRegistry.getArguments().getString("naturalCampaignControls", "keys");
        assertTrue("Unknown campaign controls: " + controls, controls.equals("keys") || controls.equals("touch"));
        Bundle mode = new Bundle();
        mode.putString("campaignControls", controls);
        instrumentation.sendStatus(0, mode);
        AndroidLauncher activity = launch();
        try {
            Rectangle menu = openLifecycleMenu(activity);
            String seedArgument = InstrumentationRegistry.getArguments().getString("naturalCampaignSeed");
            if (seedArgument != null) {
                long seed = Long.parseLong(seedArgument);
                var random = GameSimulation.class.getDeclaredField("random");
                random.setAccessible(true);
                onRenderThread(activity, () -> {
                    try {
                        ((Random) random.get(activity.game.session())).setSeed(seed);
                    } catch (IllegalAccessException failure) {
                        throw new AssertionError(failure);
                    }
                    return null;
                });
                Bundle selectedSeed = new Bundle();
                selectedSeed.putString("campaignSeed", seedArgument);
                instrumentation.sendStatus(0, selectedSeed);
            }
            startEasyCampaign(activity, menu);
            int score = 0;
            for (int stage = 1; stage <= 8; stage++) {
                final int number = stage;
                waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                        && activity.game.session().stageNumber() == number
                        && activity.game.session().controlsEnabled(), 100_000);
                playThroughStageResults(activity, stage, true);
                captureMenu(activity, "natural-campaign-stage-" + stage + ".png");
                CheckpointStore.Checkpoint result = onRenderThread(activity, () ->
                        liveCheckpoint(activity.game.session(), number, ""));
                assertTrue("Score went backwards after Stage " + stage, result.score > score);
                score = result.score;
                Bundle status = new Bundle();
                status.putInt("campaignStage", stage);
                status.putString("campaignSummary", fingerprint(result));
                instrumentation.sendStatus(0, status);
                if (stage == 1 && "true".equals(InstrumentationRegistry.getArguments().getString("stageOneOnly"))) {
                    return;
                }
                Rectangle stageArea = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
                tapLifecycleSourcePoint(activity, stageArea, 225, 258);
            }

            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.ENDING
                    && activity.game.session().endingContinueAvailable(), 100_000);
            captureMenu(activity, "natural-campaign-ending.png");
            Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
            tapLifecycleSourcePoint(activity, stage, 150, 267);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                    && activity.game.session().stageNumber() == 1 && activity.game.session().missionNumber() == 2);
            assertEquals(score + 1_000_000, (int) onRenderThread(activity, () -> activity.game.session().score()));
            captureMenu(activity, "natural-campaign-next-mission.png");
            Bundle status = new Bundle();
            status.putInt("campaignNextMission", 2);
            instrumentation.sendStatus(0, status);
        } finally {
            finish(activity);
        }
    }

    private void startEasyCampaign(AndroidLauncher activity, Rectangle menu) throws Exception {
        tapLifecycleSourcePoint(activity, menu, 150, 309);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.SETTINGS);
        tapLifecycleSourcePoint(activity, menu, 90, 279);
        tapLifecycleSourcePoint(activity, menu, 150, 245);
        tapLifecycleSourcePoint(activity, menu, 225, 309);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU);
        tapLifecycleSourcePoint(activity, menu, 150, 245);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                && activity.game.session().controlsEnabled());
        onRenderThread(activity, () -> {
            assertEquals(1, activity.game.session().stageNumber());
            assertEquals(GameSimulation.Difficulty.EASY, activity.game.session().difficulty());
            return null;
        });
    }

    private void playThroughStageResults(AndroidLauncher activity, int stage, boolean pickupPilot) throws Exception {
        playStage(activity, stage, pickupPilot);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STAGE_CLEAR
                && activity.game.session().stageResultsReady(), 40_000);
    }

    private void playStage(AndroidLauncher activity, int stage, boolean pickupPilot) throws Exception {
        if (pickupPilot) {
            playCampaignStage(activity, stage);
            return;
        }
        long[] pressed = new long[PILOT_ANDROID_KEYS.length];
        long deadline = SystemClock.uptimeMillis() + 300_000;
        try {
            while (SystemClock.uptimeMillis() < deadline) {
                GameSimulation.Input input = onRenderThread(activity, () -> {
                    RaidenXGame game = activity.game;
                    if (game.screen() == RaidenXGame.Screen.STAGE_CLEAR) return null;
                    assertStageRunning(game, stage);
                    return CampaignPilot.input(game.session());
                });
                if (input == null) return;
                submitPilotInput(input, pressed, null, 0);
            }
            throw new AssertionError("Normal input did not clear Stage " + stage + " within five minutes");
        } finally {
            releasePilotKeys(pressed);
        }
    }

    private void playCampaignStage(AndroidLauncher activity, int stage) throws Exception {
        AndroidCampaignPilot pilot = onRenderThread(activity, () -> {
            ViewportLayout layout = activity.game.viewport();
            return new AndroidCampaignPilot(3, layout.flightTop() + 15, layout.flightBottom() - 15);
        });
        CampaignInputTelemetry telemetry = new CampaignInputTelemetry();
        long[] pressed = new long[PILOT_ANDROID_KEYS.length];
        CampaignTouchInput touchInput = "touch".equals(InstrumentationRegistry.getArguments()
                .getString("naturalCampaignControls")) ? createCampaignTouchInput(activity) : null;
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Throwable> pilotFailure = new AtomicReference<>();
        GameInput gameInput = onRenderThread(activity, () -> {
            GameInput original = (GameInput) Gdx.input.getInputProcessor();
            if (touchInput == null) {
                Gdx.input.setInputProcessor(new InputMultiplexer(new InputAdapter() {
                    @Override public boolean keyDown(int key) {
                        telemetry.dispatched(activity.game.session().stageTick(), key, true);
                        return false;
                    }

                    @Override public boolean keyUp(int key) {
                        telemetry.dispatched(activity.game.session().stageTick(), key, false);
                        return false;
                    }
                }, original));
            }
            return original;
        });
        try {
            Gdx.app.postRunnable(new Runnable() {
                private int lastDecisionTick = -1;

                @Override public void run() {
                    if (finished.getCount() == 0) return;
                    try {
                        RaidenXGame game = activity.game;
                        telemetry.observe(game);
                        if (game.screen() == RaidenXGame.Screen.STAGE_CLEAR) {
                            finished.countDown();
                            return;
                        }
                        assertStageRunning(game, stage);
                        GameSimulation session = game.session();
                        int tick = session.stageTick();
                        if (lastDecisionTick < 0 || tick - lastDecisionTick >= CAMPAIGN_DECISION_TICKS) {
                            int observedSpacing = lastDecisionTick < 0 ? CAMPAIGN_DECISION_TICKS
                                    : Math.min(tick - lastDecisionTick, CAMPAIGN_MAX_PLANNING_STEP);
                            telemetry.decision(lastDecisionTick);
                            lastDecisionTick = tick;
                            if (touchInput == null) {
                                GameSimulation.Input applied = new GameSimulation.Input(
                                        gameInput.keyHeld(Keys.UP), gameInput.keyHeld(Keys.DOWN),
                                        gameInput.keyHeld(Keys.LEFT), gameInput.keyHeld(Keys.RIGHT),
                                        gameInput.keyHeld(Keys.Z), gameInput.keyHeld(Keys.X));
                                submitPilotInput(pilot.input(session, applied, observedSpacing),
                                        pressed, telemetry, tick);
                            } else {
                                touchInput.submit(pilot.input(session, touchInput.read(gameInput), observedSpacing),
                                        game.viewport());
                            }
                        }
                        // LibGDX takes the next callback after the current frame's queued Android keys and draw.
                        Gdx.app.postRunnable(this);
                    } catch (Throwable failure) {
                        pilotFailure.set(failure);
                        finished.countDown();
                    }
                }
            });
            assertTrue("Timed out playing stage " + stage, finished.await(300, TimeUnit.SECONDS));
            if (pilotFailure.get() != null) throw new AssertionError(pilotFailure.get());
        } finally {
            finished.countDown();
            try {
                onRenderThread(activity, () -> {
                    Gdx.input.setInputProcessor(gameInput);
                    return null;
                });
                if (touchInput == null) releasePilotKeys(pressed);
                else touchInput.release();
            } finally {
                Bundle status = new Bundle();
                String summary = telemetry.summary(stage);
                if (touchInput != null) summary += ",touchEvents=" + touchInput.submitted();
                status.putString("campaignInput", summary);
                instrumentation.sendStatus(0, status);
            }
        }
    }

    private CampaignTouchInput createCampaignTouchInput(AndroidLauncher activity) {
        int[] location = new int[2];
        AndroidGraphics graphics = (AndroidGraphics) activity.getGraphics();
        instrumentation.runOnMainSync(() -> graphics.getView().getLocationOnScreen(location));
        return new CampaignTouchInput(instrumentation.getUiAutomation(), location[0], location[1]);
    }

    private void exerciseCampaignTouchInput(AndroidLauncher activity) throws Exception {
        CampaignTouchInput input = createCampaignTouchInput(activity);
        try {
            onRenderThread(activity, () -> {
                input.submit(new GameSimulation.Input(true, false, false, true, true, true),
                        activity.game.viewport());
                return null;
            });
            waitFor(activity, () -> {
                GameSimulation.Input applied = input.read((GameInput) Gdx.input.getInputProcessor());
                return applied.up() && applied.right() && applied.fire() && applied.bomb();
            });
            onRenderThread(activity, () -> {
                input.submit(new GameSimulation.Input(false, true, true, false, true, false),
                        activity.game.viewport());
                return null;
            });
            waitFor(activity, () -> {
                GameSimulation.Input applied = input.read((GameInput) Gdx.input.getInputProcessor());
                return applied.down() && applied.left() && applied.fire() && !applied.bomb();
            });
        } finally {
            input.release();
        }
        waitFor(activity, () -> {
            GameSimulation.Input applied = input.read((GameInput) Gdx.input.getInputProcessor());
            return !applied.up() && !applied.down() && !applied.left() && !applied.right()
                    && !applied.fire() && !applied.bomb();
        });
    }

    private static void assertStageRunning(RaidenXGame game, int stage) {
        assertEquals("Campaign stopped before Stage " + stage + " Results at tick "
                        + game.session().stageTick() + " with score " + game.session().score(),
                RaidenXGame.Screen.RUN, game.screen());
    }

    private void submitPilotInput(GameSimulation.Input input, long[] pressed,
                                  CampaignInputTelemetry telemetry, int tick) {
        boolean[] desired = {input.up(), input.down(), input.left(), input.right(), input.fire(), input.bomb()};
        for (int i = 0; i < PILOT_ANDROID_KEYS.length; i++) {
            if (!desired[i] && pressed[i] != 0) {
                if (telemetry != null) telemetry.sent(i, false, tick);
                sendPilotKey(pressed[i], KeyEvent.ACTION_UP, PILOT_ANDROID_KEYS[i], telemetry != null);
                pressed[i] = 0;
            }
        }
        for (int i = 0; i < PILOT_ANDROID_KEYS.length; i++) {
            if (desired[i] && pressed[i] == 0) {
                pressed[i] = SystemClock.uptimeMillis();
                if (telemetry != null) telemetry.sent(i, true, tick);
                sendPilotKey(pressed[i], KeyEvent.ACTION_DOWN, PILOT_ANDROID_KEYS[i], telemetry != null);
            }
        }
    }

    private void releasePilotKeys(long[] pressed) {
        for (int i = 0; i < PILOT_ANDROID_KEYS.length; i++) {
            if (pressed[i] != 0) sendHardwareKey(pressed[i], KeyEvent.ACTION_UP, PILOT_ANDROID_KEYS[i]);
        }
    }

    private static final class CampaignInputTelemetry {
        private static final int[] KEYS = {Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT, Keys.Z, Keys.X};
        private final ArrayDeque<KeyEdge> pending = new ArrayDeque<>();
        private RaidenXGame.Screen screen;
        private int tick = -1;
        private int wave;
        private int score;
        private int startingCredits;
        private int credits;
        private int bombs;
        private int deathsSeen;
        private int polls;
        private int maxPollGap;
        private int decisions;
        private int maxDecisionGap;
        private int edgesSent;
        private int edgesDispatched;
        private int edgesAfterTwoTicks;
        private int maxDispatchTicks;
        private long maxSubmitToViewNanos;
        private long maxViewToDispatchNanos;

        synchronized void observe(RaidenXGame game) {
            GameSimulation session = game.session();
            int nextTick = session.stageTick();
            if (tick < 0) {
                startingCredits = session.credits();
            } else {
                maxPollGap = Math.max(maxPollGap, nextTick - tick);
            }
            if (nextTick != tick && session.events().contains(GameSimulation.Event.SHIP_DESTROYED)) deathsSeen++;
            screen = game.screen();
            tick = nextTick;
            wave = session.stageFrame();
            score = session.score();
            credits = session.credits();
            bombs = session.bombs();
            polls++;
        }

        synchronized void decision(int previousTick) {
            decisions++;
            if (previousTick >= 0) maxDecisionGap = Math.max(maxDecisionGap, tick - previousTick);
        }

        synchronized void sent(int index, boolean down, int decisionTick) {
            edgesSent++;
            pending.addLast(new KeyEdge(KEYS[index], down, decisionTick, System.nanoTime()));
        }

        synchronized void dispatched(int dispatchTick, int key, boolean down) {
            for (Iterator<KeyEdge> iterator = pending.iterator(); iterator.hasNext(); ) {
                KeyEdge edge = iterator.next();
                if (edge.key != key || edge.down != down) continue;
                iterator.remove();
                int delay = dispatchTick - edge.decisionTick;
                maxDispatchTicks = Math.max(maxDispatchTicks, delay);
                if (delay > CAMPAIGN_DECISION_TICKS) edgesAfterTwoTicks++;
                long viewEventNanos = Gdx.input.getCurrentEventTime();
                maxSubmitToViewNanos = Math.max(maxSubmitToViewNanos, viewEventNanos - edge.submitNanos);
                maxViewToDispatchNanos = Math.max(maxViewToDispatchNanos, System.nanoTime() - viewEventNanos);
                edgesDispatched++;
                break;
            }
        }

        synchronized String summary(int stage) {
            return "stage=" + stage + ",screen=" + screen + ",tick=" + tick + ",wave=" + wave + ",score=" + score
                    + ",creditsStart=" + startingCredits + ",credits=" + credits + ",bombs=" + bombs
                    + ",deathsSeen=" + deathsSeen + ",polls=" + polls + ",maxPollGap=" + maxPollGap
                    + ",decisions=" + decisions + ",maxDecisionGap=" + maxDecisionGap
                    + ",edgesSent=" + edgesSent + ",edgesDispatched=" + edgesDispatched
                    + ",edgesAfterTwoTicks=" + edgesAfterTwoTicks + ",maxDispatchTicks=" + maxDispatchTicks
                    + ",maxSubmitToViewMs=" + maxSubmitToViewNanos / 1_000_000
                    + ",maxViewToDispatchMs=" + maxViewToDispatchNanos / 1_000_000
                    + ",pendingEdges=" + pending.size();
        }

        private static final class KeyEdge {
            final int key;
            final boolean down;
            final int decisionTick;
            final long submitNanos;

            KeyEdge(int key, boolean down, int decisionTick, long submitNanos) {
                this.key = key;
                this.down = down;
                this.decisionTick = decisionTick;
                this.submitNanos = submitNanos;
            }
        }
    }

    private void sendPilotKey(long down, int action, int code, boolean asynchronous) {
        if (asynchronous) {
            KeyEvent event = new KeyEvent(down, SystemClock.uptimeMillis(), action, code, 0);
            assertTrue("Android rejected campaign input", instrumentation.getUiAutomation().injectInputEvent(event, false));
        } else {
            sendHardwareKey(down, action, code);
        }
    }

    private static CheckpointStore.Checkpoint liveCheckpoint(GameSimulation game, int stage, String name) {
        return new CheckpointStore.Checkpoint(stage, game.difficulty(), game.score(), game.bombs(), game.credits(),
                game.missionNumber(), game.bombsUsed(), game.itemsCollected(), name, game.weaponSnapshot());
    }

    private static String fingerprint(CheckpointStore.Checkpoint checkpoint) {
        assertNotNull(checkpoint);
        WeaponInventory.Snapshot weapons = checkpoint.weapons;
        return checkpoint.stage + "," + checkpoint.difficulty + "," + checkpoint.score + "," + checkpoint.bombs
                + "," + checkpoint.credits + "," + checkpoint.mission + "," + checkpoint.bombsUsed + ","
                + checkpoint.itemsCollected + "," + checkpoint.name + "," + weapons.primary() + ","
                + weapons.primaryLevel() + "," + weapons.secondary() + "," + weapons.secondaryLevel() + "," + weapons.fairies();
    }

    private void saveLifecycleCheckpoint(AndroidLauncher activity) throws Exception {
        var terrain = GameSimulation.class.getDeclaredField("scrollY");
        var commonMedals = GameSimulation.class.getDeclaredField("commonMedals");
        var rareMedals = GameSimulation.class.getDeclaredField("rareMedals");
        var clearStage = GameSimulation.class.getDeclaredMethod("clearStage");
        terrain.setAccessible(true);
        commonMedals.setAccessible(true);
        rareMedals.setAccessible(true);
        clearStage.setAccessible(true);
        onRenderThread(activity, () -> {
            // Seed the Stage 1 boss-clear boundary. The live Results timeline computes the bonus and saves it.
            activity.game.activate(RaidenXGame.Action.NEW_GAME);
            GameSimulation game = activity.game.session();
            game.startFromCheckpoint(GameSimulation.Difficulty.HARD, 1, LIFECYCLE_START_SCORE, 2, 11,
                    3, 5, 6, LIFECYCLE_WEAPONS);
            try {
                terrain.setDouble(game, 4054);
                commonMedals.setInt(game, 2);
                rareMedals.setInt(game, 1);
                clearStage.invoke(game);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError(failure);
            }
            return null;
        });
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.STAGE_CLEAR
                && activity.game.session().stageResultsReady(), 25_000);
        assertEquals(LIFECYCLE_BONUS, (int) onRenderThread(activity, () -> activity.game.session().stageBonus()));
        assertEquals(0, (int) onRenderThread(activity, () -> activity.game.session().stageResultsPoints()));
        assertEquals(LIFECYCLE_START_SCORE + LIFECYCLE_BONUS,
                (int) onRenderThread(activity, () -> activity.game.session().score()));
        captureMenu(activity, "checkpoint-results-before-save.png");

        openLifecycleSaveName(activity);
        enterSaveName(activity, LIFECYCLE_NAME);
        waitFor(activity, () -> lifecycleSlot() != null && !activity.game.isEnteringSaveName());
        assertLifecycleSlot(onRenderThread(activity, PortraitGameplayTest::lifecycleSlot));
    }

    private void openLifecycleSaveName(AndroidLauncher activity) throws Exception {
        Rectangle stage = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().stage));
        tapLifecycleSourcePoint(activity, stage, 65, 258);
        waitFor(activity, () -> activity.game.originalMenuRowAt((int) (stage.x + stage.width * 246 / 300),
                (int) (stage.y + stage.height * 262 / 350)) == LIFECYCLE_SLOT);
        tapLifecycleSourcePoint(activity, stage, 246, 262);
        waitFor(activity, activity.game::isEnteringSaveName);
    }

    private void loadLifecycleCheckpoint(AndroidLauncher activity, String screenshot) throws Exception {
        assertLifecycleSlot(onRenderThread(activity, PortraitGameplayTest::lifecycleSlot));
        openLifecycleCheckpoint(activity);
        onRenderThread(activity, () -> {
            GameSimulation game = activity.game.session();
            assertEquals(GameSimulation.Phase.PLAYING, game.phase());
            assertEquals(0, game.stageBonus());
            assertLifecycleSlot(new CheckpointStore.Checkpoint(game.stageNumber(), game.difficulty(), game.score(),
                    game.bombs(), game.credits(), game.missionNumber(), game.bombsUsed(), game.itemsCollected(),
                    lifecycleSlot().name, game.weaponSnapshot()));
            return null;
        });
        captureMenu(activity, screenshot);
    }

    private Rectangle openLifecycleMenu(AndroidLauncher activity) throws Exception {
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                && activity.game.viewport().menu.width > 0);
        Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
        tapLifecycleSourcePoint(activity, menu, 150, 294);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU, 20_000);
        return menu;
    }

    private void openLifecycleCheckpoint(AndroidLauncher activity) throws Exception {
        Rectangle menu = openLifecycleMenu(activity);
        tapLifecycleSourcePoint(activity, menu, 150, 280);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD);
        tapLifecycleSourcePoint(activity, menu, 225, 279);
        waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN
                && activity.game.session().stageTick() >= 51);
    }

    private static CheckpointStore.Checkpoint lifecycleSlot() {
        return new CheckpointStore(Gdx.app.getPreferences("raidenx-checkpoints")).read(LIFECYCLE_SLOT);
    }

    private void tapLifecycleSourcePoint(AndroidLauncher activity, Rectangle area, int x, int y) {
        int[] location = new int[2];
        AndroidGraphics graphics = (AndroidGraphics) activity.getGraphics();
        instrumentation.runOnMainSync(() -> graphics.getView().getLocationOnScreen(location));
        tap(location[0] + area.x + area.width * x / 300, location[1] + area.y + area.height * y / 350);
    }

    private static void assertLifecycleSlot(CheckpointStore.Checkpoint checkpoint) {
        assertNotNull("Checkpoint slot must contain the saved campaign", checkpoint);
        assertEquals(2, checkpoint.stage);
        assertEquals(GameSimulation.Difficulty.HARD, checkpoint.difficulty);
        assertEquals(LIFECYCLE_START_SCORE + LIFECYCLE_BONUS, checkpoint.score);
        assertEquals(2, checkpoint.bombs);
        assertEquals(11, checkpoint.credits);
        assertEquals(3, checkpoint.mission);
        assertEquals(5, checkpoint.bombsUsed);
        assertEquals(6, checkpoint.itemsCollected);
        assertEquals(LIFECYCLE_NAME, checkpoint.name);
        assertEquals(LIFECYCLE_WEAPONS.primary(), checkpoint.weapons.primary());
        assertEquals(LIFECYCLE_WEAPONS.primaryLevel(), checkpoint.weapons.primaryLevel());
        assertEquals(LIFECYCLE_WEAPONS.secondary(), checkpoint.weapons.secondary());
        assertEquals(LIFECYCLE_WEAPONS.secondaryLevel(), checkpoint.weapons.secondaryLevel());
        assertEquals(LIFECYCLE_WEAPONS.fairies(), checkpoint.weapons.fairies());
    }

    private void reportLifecyclePid(String key) {
        Bundle status = new Bundle();
        status.putInt(key, Process.myPid());
        instrumentation.sendStatus(0, status);
    }

    private static AndroidLauncher currentActivity(ActivityScenario<AndroidLauncher> scenario) {
        AtomicReference<AndroidLauncher> activity = new AtomicReference<>();
        scenario.onActivity(activity::set);
        return activity.get();
    }

    private void enterSaveName(AndroidLauncher activity, String value) throws Exception {
        typeSaveName(activity, value);
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
    }

    private void typeSaveName(AndroidLauncher activity, String value) throws Exception {
        AndroidGraphics graphics = (AndroidGraphics) activity.getGraphics();
        waitFor(activity, () -> {
            int keyboard = saveKeyboardHeight(graphics);
            if (keyboard == 0 && !isSaveKeyboardVisible(activity)) return false;
            Rectangle stage = activity.game.viewport().stage;
            return stage.y + stage.height <= graphics.getHeight() - keyboard;
        });
        instrumentation.runOnMainSync(() -> {
            InputConnection connection = graphics.getView().onCreateInputConnection(new EditorInfo());
            assertTrue(connection.commitText(value, 1));
        });
        SystemClock.sleep(480);
        captureMenu(activity, "save-initials-with-keyboard-portrait.png");
    }

    private static boolean isSaveKeyboardVisible(AndroidLauncher activity) {
        AndroidGraphics graphics = (AndroidGraphics) activity.getGraphics();
        if (android.os.Build.VERSION.SDK_INT < 30) return saveKeyboardHeight(graphics) > 0;
        // A floating IME or hardware keyboard toolbar is visible with a zero bottom inset.
        WindowInsets insets = graphics.getView().getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime());
    }

    private static int saveKeyboardHeight(AndroidGraphics graphics) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            android.graphics.Rect visible = new android.graphics.Rect();
            graphics.getView().getWindowVisibleDisplayFrame(visible);
            int hidden = graphics.getHeight() - visible.bottom;
            return hidden > graphics.getHeight() / 5 ? hidden : 0;
        }
        WindowInsets insets = graphics.getView().getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime())
                ? insets.getInsets(WindowInsets.Type.ime()).bottom : 0;
    }

    private static void seekEndingForCapture(AndroidLauncher activity, int frame) throws Exception {
        onRenderThread(activity, () -> {
            GameSimulation game = activity.game.session();
            GameSimulation.Input idle = new GameSimulation.Input(false, false, false, false, false, false);
            for (int i = 0; i < 3_000 && game.endingFrame() < frame; i++) {
                game.tick(idle);
            }
            return null;
        });
        SystemClock.sleep(180);
    }

    private void verifyCheckpoint(int stage, String screenshotName) throws Exception {
        verifyCheckpoint(stage, screenshotName, WeaponInventory.Snapshot.NEW_GAME, null, null);
    }

    private void verifyCheckpoint(int stage, String screenshotName, WeaponInventory.Snapshot expectedWeapons,
                                  GameSimulation.BombType bombType, String bombScreenshot) throws Exception {
        AndroidLauncher activity = launch();
        final String slotKey = "slot-5";
        final int mission = stage == 8 ? 2 : 1;
        String previous = null;
        boolean slotChanged = false;
        try {
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.TITLE
                    && activity.game.viewport().menu.width > 0);
            previous = onRenderThread(activity, () -> {
                Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                String oldValue = preferences.getString(slotKey, null);
                if (stage == 7) {
                    preferences.putString(slotKey, "1,7,HARD,720,2,11").flush();
                } else if (stage == 6) {
                    preferences.putString(slotKey, "2,6,HARD,720,2,11,1").flush();
                } else if (stage == 5) {
                    preferences.putString(slotKey, "3,5,HARD,720,2,11,1,0,0,FACTY").flush();
                } else {
                    new CheckpointStore(preferences).write(4, new CheckpointStore.Checkpoint(
                            stage, GameSimulation.Difficulty.HARD, 720, 2, 11, mission, 0, 0, "", expectedWeapons));
                }
                return oldValue;
            });
            slotChanged = true;
            Rectangle menu = onRenderThread(activity, () -> new Rectangle(activity.game.viewport().menu));
            onRenderThread(activity, () -> {
                activity.game.activate(RaidenXGame.Action.MENU);
                return null;
            });
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.MENU);
            tap(menu.x + menu.width * 0.5f, menu.y + menu.height * 0.80f);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.LOAD);
            tap(menu.x + menu.width * 0.75f, menu.y + (279 / 350f) * menu.height);
            waitFor(activity, () -> activity.game.screen() == RaidenXGame.Screen.RUN);
            waitFor(activity, () -> activity.game.session().controlsEnabled());
            if (stage >= 6) {
                waitFor(activity, () -> activity.game.session().stageTick() >= 35);
            }
            assertTrue(onRenderThread(activity, () -> {
                GameSimulation game = activity.game.session();
                WeaponInventory.Snapshot actual = game.weaponSnapshot();
                return game.stageNumber() == stage && game.difficulty() == GameSimulation.Difficulty.HARD
                        && game.score() == 720 && game.bombs() == 2 && game.credits() == 11
                        && game.missionNumber() == mission && actual.primary() == expectedWeapons.primary()
                        && actual.primaryLevel() == expectedWeapons.primaryLevel() && actual.secondary() == expectedWeapons.secondary()
                        && actual.secondaryLevel() == expectedWeapons.secondaryLevel() && actual.fairies() == expectedWeapons.fairies();
            }));
            if (bombType == null && stage == 7) {
                waitFor(activity, () -> activity.game.session().enemies().stream().anyMatch(enemy ->
                        enemy.type() == GameSimulation.EnemyType.ASTEROID && enemy.y() >= 24));
                captureMenu(activity, screenshotName);
            } else if (bombType == null) {
                capture(activity, screenshotName);
            } else {
                exerciseWeapon(activity, bombType, screenshotName, bombScreenshot);
            }
        } finally {
            final String original = previous;
            if (slotChanged) {
                onRenderThread(activity, () -> {
                    Preferences preferences = Gdx.app.getPreferences("raidenx-checkpoints");
                    if (original == null) {
                        preferences.remove(slotKey);
                    } else {
                        preferences.putString(slotKey, original);
                    }
                    preferences.flush();
                    return null;
                });
            }
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private void exerciseWeapon(AndroidLauncher activity, GameSimulation.BombType type, String fireScreenshot,
                                String bombScreenshot) throws Exception {
        float[][] points = onRenderThread(activity, () -> {
            ViewportLayout layout = activity.game.viewport();
            return new float[][] {{layout.fire.x + layout.fire.width / 2, layout.fire.y + layout.fire.height / 2},
                    {layout.bomb.x + layout.bomb.width / 2, layout.bomb.y + layout.bomb.height / 2}};
        });
        long down = SystemClock.uptimeMillis();
        assertTrue(touch(down, MotionEvent.ACTION_DOWN, points, 1));
        waitFor(activity, () -> {
            GameSimulation game = activity.game.session();
            if (game.stageTick() < 116) return false;
            if (type == GameSimulation.BombType.BLUE) {
                return game.projectiles().stream().anyMatch(shot -> shot.type() == GameSimulation.ProjectileType.LASER)
                        && game.projectiles().stream().anyMatch(shot -> shot.type() == GameSimulation.ProjectileType.NUCLEAR);
            }
            return !game.plasmaArcs().isEmpty()
                    && game.projectiles().stream().anyMatch(shot -> shot.type() == GameSimulation.ProjectileType.HOMING);
        });
        SystemClock.sleep(180);
        capture(activity, fireScreenshot);
        assertTrue(touch(down, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT), points, 2));
        waitFor(activity, () -> activity.game.session().activeBombs().stream()
                .anyMatch(bomb -> bomb.type() == type && bomb.frame() >= 32));
        capture(activity, bombScreenshot);
        assertTrue(touch(down, MotionEvent.ACTION_CANCEL, points, 2));
    }

    private void capture(AndroidLauncher activity, String name) throws Exception {
        Bitmap screenshot = instrumentation.getUiAutomation().takeScreenshot();
        if (screenshot != null) {
            // Android can reclaim cache files during the APK swap used to collect audio evidence.
            boolean keep = "true".equals(InstrumentationRegistry.getArguments().getString("keep-" + name));
            File directory = keep ? activity.getNoBackupFilesDir() : activity.getCacheDir();
            try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
                screenshot.compress(Bitmap.CompressFormat.PNG, 100, output);
            } finally {
                screenshot.recycle();
            }
        }
    }

    private static int marginBrightness(int width, int height) {
        int total = 0;
        for (int y : new int[] {height / 20, height * 19 / 20}) {
            Pixmap row = Pixmap.createFromFrameBuffer(0, y, width, 1);
            try {
                for (int x = 0; x < width; x++) {
                    int rgba = row.getPixel(x, 0);
                    total += (rgba >>> 24) + (rgba >>> 16 & 255) + (rgba >>> 8 & 255);
                }
            } finally {
                row.dispose();
            }
        }
        return total / (width * 2);
    }

    private void captureMenu(AndroidLauncher activity, String name) throws Exception {
        long frame = onRenderThread(activity, () -> Gdx.graphics.getFrameId());
        waitFor(activity, () -> Gdx.graphics.getFrameId() > frame + 1);
        capture(activity, name);
    }

    private static void assertEndingMarginsMatch(AndroidLauncher activity, Rectangle stage) {
        Bitmap cinematic = BitmapFactory.decodeFile(
                new File(activity.getCacheDir(), "ending-aircraft-portrait.png").getAbsolutePath());
        Bitmap menu = BitmapFactory.decodeFile(new File(activity.getCacheDir(), "ending-menu.png").getAbsolutePath());
        assertNotNull(cinematic);
        assertNotNull(menu);
        try {
            int x = Math.round(stage.x + stage.width * 0.5f);
            int[] rows = {Math.round(stage.y * 0.5f),
                    Math.round((stage.y + stage.height + menu.getHeight()) * 0.5f)};
            for (int y : rows) {
                int expected = menu.getPixel(x, y);
                assertNotEquals("Expected ending artwork outside the original stage", 0, expected & 0xffffff);
                assertEquals("The portrait artwork should persist into the ending menu", expected,
                        cinematic.getPixel(x, y));
            }
        } finally {
            cinematic.recycle();
            menu.recycle();
        }
    }

    private AndroidLauncher launch() {
        Intent intent = new Intent(instrumentation.getTargetContext(), AndroidLauncher.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return (AndroidLauncher) instrumentation.startActivitySync(intent);
    }

    private void finish(AndroidLauncher activity) {
        instrumentation.runOnMainSync(activity::finish);
    }

    private void holdKey(int keyCode, long durationMs) {
        long down = SystemClock.uptimeMillis();
        instrumentation.sendKeySync(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, keyCode, 0));
        try {
            SystemClock.sleep(durationMs);
        } finally {
            instrumentation.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, keyCode, 0));
        }
    }

    private void sendHardwareKey(long down, int action, int keyCode) {
        instrumentation.sendKeySync(new KeyEvent(down, SystemClock.uptimeMillis(), action, keyCode, 0));
    }

    private void tap(float x, float y) {
        long down = SystemClock.uptimeMillis();
        float[][] points = {{x, y}};
        assertTrue(touch(down, MotionEvent.ACTION_DOWN, points, 1));
        assertTrue(touch(down, MotionEvent.ACTION_UP, points, 1));
    }

    private void tapSourcePoint(Rectangle area, int x, int y) {
        tap(area.x + area.width * x / 300, area.y + area.height * y / 350);
    }

    private boolean touch(long down, int action, float[][] points, int count) {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = points[i][0];
            coords[i].y = points[i][1];
            coords[i].pressure = 1;
            coords[i].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, count, properties, coords,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return instrumentation.getUiAutomation().injectInputEvent(event, true);
        } finally {
            event.recycle();
        }
    }

    private static void waitFor(AndroidLauncher activity, Supplier<Boolean> condition) throws Exception {
        waitFor(activity, condition, 9_000);
    }

    private static void waitFor(AndroidLauncher activity, Supplier<Boolean> condition, long timeoutMillis) throws Exception {
        long deadline = SystemClock.uptimeMillis() + timeoutMillis;
        do {
            if (onRenderThread(activity, condition)) {
                return;
            }
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Game did not reach the expected state");
    }

    private static <T> T onRenderThread(AndroidLauncher activity, Supplier<T> query) throws Exception {
        FutureTask<T> task = new FutureTask<>(query::get);
        activity.postRunnable(task);
        return task.get(6, TimeUnit.SECONDS);
    }
}
