package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.OrthographicCamera;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.RaidenSpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.HdpiUtils;
import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Align;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.ScreenUtils;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.WeaponInventory.Primary;
import com.genius.raidenx.sim.WeaponPatterns;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

final class GameRenderer implements Disposable {
    private static final Color SCREEN_BACKGROUND = new Color(0.015f, 0.025f, 0.035f, 1);
    private static final Color PANEL = new Color(0.025f, 0.055f, 0.064f, 1);
    private static final Color HIGHLIGHT = new Color(0.55f, 0.95f, 0.9f, 1);
    private static final Color FOREST_UNDERLAY = new Color(0, 0.125f, 0, 1);

    private final ViewportLayout layout;
    private final GameAssets assets;
    private final boolean touch;
    private static final float PORTRAIT_PLANE_SCALE = 1.4f;
    private final SponsorStarfield sponsorStars;
    private final OrthographicCamera camera = new OrthographicCamera();
    private final RaidenSpriteBatch batch;
    private final FlightControls controls;
    private final BitmapFont font = new BitmapFont();
    private final float capHeight = font.getCapHeight();
    private final Texture white;
    private final List<Explosion> explosions = new ArrayList<>();
    private final ArrayDeque<Explosion> spareExplosions = new ArrayDeque<>();
    private final ArrayDeque<WeaponImpact> spareImpacts = new ArrayDeque<>();
    private final List<ShipDestruction> shipDestructions = new ArrayList<>(2);
    private final List<DesertDefeat> desertDefeats = new ArrayList<>(4);
    private final List<FactoryBossDefeat> factoryDefeats = new ArrayList<>(3);
    private final List<FactoryFuel> factoryFuel = new ArrayList<>(6);
    private final List<ShipDestruction.Debris> spaceBossDebris = new ArrayList<>(32);
    private final List<HqDebris> hqDebris = new ArrayList<>(3);
    private final Affine2 stageFrameTransform = new Affine2();
    private final Affine2 burstTransform = new Affine2();
    private final Matrix4 stageShakeTransform = new Matrix4();
    private BasaltCityDefeat basaltDefeat;
    private GameSimulation.EventPosition walkerDefeat;
    private int walkerDefeatAge;
    private RockyHarbourDefeat rockyDefeat;
    private final List<WeaponImpact> impacts = new ArrayList<>();
    private int displayedBombTypes;

    private float width;
    private float height;
    private float menuGlintTime;
    private SaveMenuNavigation.Page saveGlintPage;
    private boolean endingGlintVisible;
    private boolean pauseOpeningGlint;
    private RaidenXGame.Screen glintScreen;
    private boolean checkpointDoors;
    private final HighScores scores;
    private final ScoreArtwork scoreArtwork;

    GameRenderer(ViewportLayout layout, GameAssets assets, boolean touch, SponsorStarfield sponsorStars, HighScores scores) {
        this.layout = layout;
        this.assets = assets;
        this.touch = touch;
        batch = new RaidenSpriteBatch(touch);
        controls = touch ? new FlightControls(batch, layout) : null;
        this.sponsorStars = sponsorStars;
        Pixmap pixel = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
        pixel.setColor(Color.WHITE);
        pixel.fill();
        white = new Texture(pixel);
        pixel.dispose();
        this.scores = scores;
        scoreArtwork = new ScoreArtwork(batch, white, scores, assets.hudCounters);
        font.getRegion().getTexture().setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
    }

    void resize(int width, int height) {
        this.width = width;
        this.height = height;
        camera.setToOrtho(false, width, height);
        batch.setProjectionMatrix(camera.combined);
    }

    void draw(RaidenXGame.Screen screen, GameSimulation simulation, GameInput input,
              int selection, String[] checkpointLabels,
              int menuFrame, OriginalMenuNavigation originalMenu, int startupFrame, TitleAnimation titleAnimation,
              PauseMenuNavigation pauseMenu, SaveMenuNavigation saveMenu, int gameOverTick,
              MenuLaunchSequence menuLaunch, boolean pauseOpening) {
        boolean endingMenu = screen == RaidenXGame.Screen.ENDING && simulation.endingContinueAvailable();
        SaveMenuNavigation.Page savePage = screen == RaidenXGame.Screen.STAGE_CLEAR && simulation.stageResultsReady()
                ? saveMenu.page() : null;
        boolean pauseHandoff = screen == RaidenXGame.Screen.PAUSED && pauseOpeningGlint && !pauseOpening;
        boolean newGlint = endingMenu && !endingGlintVisible || savePage != null && savePage != saveGlintPage
                || pauseHandoff;
        if (!newGlint && (screen == glintScreen || isMainMenu(screen) && isMainMenu(glintScreen))) {
            menuGlintTime += Gdx.graphics.getDeltaTime();
        } else {
            menuGlintTime = 0;
        }
        glintScreen = screen;
        saveGlintPage = savePage;
        endingGlintVisible = endingMenu;
        pauseOpeningGlint = screen == RaidenXGame.Screen.PAUSED && pauseOpening;
        boolean smoothStage = screen == RaidenXGame.Screen.STAGE_CLEAR
                ? simulation.stageNumber() != 5 || simulation.stageResultsReady()
                : screen == RaidenXGame.Screen.PAUSED || originalMenu.quality() != OriginalMenuNavigation.Quality.LOW;
        Texture.TextureFilter stageFilter = smoothStage
                ? Texture.TextureFilter.Linear : Texture.TextureFilter.Nearest;
        boolean drawsPlayfield = screen == RaidenXGame.Screen.LOST ? gameOverTick < assets.gameOver().rankingTick
                : (screen == RaidenXGame.Screen.RUN || screen == RaidenXGame.Screen.PAUSED
                || screen == RaidenXGame.Screen.STAGE_CLEAR) && simulation.phase() != GameSimulation.Phase.ENDING;
        ScreenUtils.clear(touch && drawsPlayfield ? PANEL : SCREEN_BACKGROUND);
        switch (screen) {
            case TITLE:
                drawTitle(assets.startScreen(), titleAnimation, input, true);
                return;
            case STARTUP:
                drawStartup(startupFrame, titleAnimation, input);
                return;
            case MENU:
            case SETTINGS:
            case LOAD:
                drawMenu(checkpointLabels, menuFrame, originalMenu);
                return;
            case MENU_LAUNCH:
                drawMenuLaunch(menuLaunch, simulation.stageNumber());
                return;
            case LOST:
                drawGameOver(simulation, input, gameOverTick, stageFilter);
                return;
            default:
                if (simulation.phase() == GameSimulation.Phase.ENDING) {
                    drawEnding(simulation, selection);
                    if (screen == RaidenXGame.Screen.PAUSED) {
                        drawRunOverlay(screen, simulation, pauseMenu, saveMenu, checkpointLabels, pauseOpening);
                    } else if (touch && !simulation.endingContinueAvailable()) {
                        drawControls(input, simulation, false);
                    }
                    return;
                }
                drawRun(simulation, stageFilter, touch);
                if (touch && screen == RaidenXGame.Screen.RUN) {
                    drawControls(input, simulation, simulation.phase() != GameSimulation.Phase.TAKEOFF
                            && simulation.phase() != GameSimulation.Phase.LAUNCHING);
                }
                if (screen != RaidenXGame.Screen.RUN) {
                    drawRunOverlay(screen, simulation, pauseMenu, saveMenu, checkpointLabels, pauseOpening);
                }
        }
    }

    private static boolean isMainMenu(RaidenXGame.Screen screen) {
        return screen == RaidenXGame.Screen.MENU || screen == RaidenXGame.Screen.SETTINGS || screen == RaidenXGame.Screen.LOAD;
    }

    private void drawGameOver(GameSimulation game, GameInput input, int tick, Texture.TextureFilter stageFilter) {
        GameOverArtwork art = assets.gameOver();
        if (tick < art.rankingTick) {
            drawRun(game, stageFilter, touch);
            if (tick >= art.announcementTick) {
                Rectangle area = layout.stage;
                batch.begin();
                if (touch) {
                    // The central announcement already contains the source dimmer.
                    float right = area.x + area.width;
                    float bottom = area.y + area.height;
                    rectangle(0, 0, width, area.y, art.announcementDimmer);
                    rectangle(0, bottom, width, height - bottom, art.announcementDimmer);
                    rectangle(0, area.y, area.x, area.height, art.announcementDimmer);
                    rectangle(right, area.y, width - right, area.height, art.announcementDimmer);
                }
                image(art.announcement, area.x, area.y, area.width, area.height);
                float fade = art.fadeAt(tick);
                if (fade > 0) {
                    batch.setColor(0, 0, 0, fade);
                    batch.draw(white, 0, 0, width, height);
                    batch.setColor(Color.WHITE);
                }
                batch.end();
            }
            return;
        }

        Rectangle area = layout.stage;
        float scale = layout.scale;
        batch.begin();
        if (touch) {
            drawMenuPortrait(art.rankingBackdrop, area);
        } else {
            batch.setColor(Color.WHITE);
            int sourceHeight = art.rankingForeground.getHeight();
            int sourceTop = (art.rankingBackdrop.getHeight() - sourceHeight) / 2;
            batch.draw(art.rankingBackdrop, area.x, height - area.y - area.height, area.width, area.height,
                    0, sourceTop, art.rankingBackdrop.getWidth(), sourceHeight, false, false);
        }
        if (scores.page() != HighScores.Page.CLOSED) {
            scoreArtwork.overlay(layout, assets.menuDetails(), height, menuGlintTime);
            batch.end();
            return;
        }
        image(art.rankingForeground, area.x, area.y, area.width, area.height);
        drawPortal(input, area, scale);
        Rectangle retry = art.retryPlacement;
        boolean active = buttonOver(input, RaidenXGame.Action.RETRY, art.retryHit, area, scale);
        image(active ? art.retryActive : art.retryIdle, area.x + retry.x * scale, area.y + retry.y * scale,
                retry.width * scale, retry.height * scale);
        long levels = game.stageNumber() + 8L * (game.missionNumber() - 1);
        String[] values = {Integer.toString(game.score()), game.difficulty().name(), Integer.toString(game.missionNumber()),
                Long.toString(levels), Integer.toString(game.bombsUsed()), Integer.toString(game.itemsCollected())};
        MenuDetailsArtwork.Field[] stats = assets.menuDetails().ranking;
        stats[0].drawScore(batch, assets.hudCounters, area, scale, height, values[0]);
        for (int i = 1; i < values.length; i++) {
            stats[i].draw(batch, area, scale, height, values[i], Color.YELLOW);
        }
        scoreArtwork.result(layout, height, menuGlintTime);
        batch.end();
    }

    private void drawTitle(StartScreenArtwork art, TitleAnimation animation, GameInput input, boolean showStart) {
        Rectangle area = layout.menu;
        float scale = area.width / ViewportLayout.WORLD_WIDTH;
        batch.begin();
        if (touch) {
            drawMenuPortrait(art.backdrop, area);
        } else {
            batch.setColor(Color.WHITE);
            int sourceHeight = art.foreground.getHeight();
            int sourceTop = (art.backdrop.getHeight() - sourceHeight) / 2;
            batch.draw(art.backdrop, area.x, height - area.y - area.height, area.width, area.height,
                    0, sourceTop, art.backdrop.getWidth(), sourceHeight, false, false);
        }
        batch.end();

        Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST);
        HdpiUtils.glScissor(Math.round(area.x), touch ? 0 : Math.round(height - area.y - area.height),
                Math.round(area.width), touch ? Math.round(height) : Math.round(area.height));
        batch.begin();
        if (touch) {
            drawStars(animation.portrait.stars, art.star, area, scale);
            for (PortraitTitle.Drift rock : animation.portrait.distant)
                drawTitleDrift(art, area, scale, rock, 0.58f);
            for (PortraitTitle.Drift rock : animation.portrait.incoming)
                drawTitleDrift(art, area, scale, rock, 1);
            for (PortraitTitle.Drift drift : animation.portrait.outgoing)
                drawTitleDrift(art, area, scale, drift, 1);
        } else drawStars(animation.stars, art.star, area, scale);
        for (TitleAnimation.Body asteroid : animation.asteroids) {
            drawTitleEffect(art.asteroid(asteroid.asteroidFrame, asteroid.asteroidPose), area, scale,
                    asteroid.x, asteroid.y, asteroid.asteroidScaleX(), asteroid.asteroidScaleY(), 1);
        }
        drawTitleLasers(art, animation, area, scale, 0, 3);
        for (TitleAnimation.Body missile : animation.missiles) {
            if (missile.active()) titleActor(art.homing, area, scale, missile.x, missile.y, 1, missile.angle, 1);
        }
        drawTitleLasers(art, animation, area, scale, 3, animation.lasers.length);
        for (TitleAnimation.Impact impact : animation.impacts) {
            drawTitleEffect(art.impact(impact), area, scale, impact.x, impact.y, 1);
        }
        float planeScale = touch ? PORTRAIT_PLANE_SCALE : 1;
        if (animation.muzzleVisible()) {
            drawTitleEffect(art.muzzle(), area, scale, animation.planeX, animation.planeY, planeScale);
        }
        Texture jet = art.plane[animation.exhaustPose()];
        float jetScale = scale * planeScale;
        batch.setColor(Color.WHITE);
        batch.draw(jet, area.x + animation.planeX * scale - StartScreenArtwork.PLANE_PIVOT_X * jetScale,
                height - area.y - animation.planeY * scale - (jet.getHeight() - StartScreenArtwork.PLANE_PIVOT_Y) * jetScale,
                StartScreenArtwork.PLANE_WIDTH * jetScale, jet.getHeight() * jetScale);
        if (showStart) {
            boolean startOver = buttonOver(input, RaidenXGame.Action.START, art.startHit, area, scale);
            assets.menuButtons().start.draw(batch, area, scale, height, animation.startFrame(startOver));
        }
        image(art.foreground, area.x, area.y, area.width, area.height);
        drawPortal(input, area, scale);
        batch.end();
        Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);
    }

    private void drawTitleDrift(StartScreenArtwork art, Rectangle area, float scale,
                                PortraitTitle.Drift drift, float opacity) {
        if (drift.kind == PortraitTitle.Kind.ROCK) {
            drawTitleEffect(art.asteroid(2, drift.pose), area, scale, drift.x, drift.y,
                    drift.scaleX, drift.scaleY, opacity);
        } else if (drift.kind == PortraitTitle.Kind.LASER) {
            drawTitleBeam(art, area, scale, drift.x, drift.y);
        } else {
            titleActor(art.homing, area, scale, drift.x, drift.y, 1, drift.angle, opacity);
        }
    }

    private void drawTitleLasers(StartScreenArtwork art, TitleAnimation animation, Rectangle area, float scale,
                                 int first, int end) {
        for (int index = first; index < end; index++) {
            TitleAnimation.Body shot = animation.lasers[index];
            if (shot.laserVisible()) drawTitleBeam(art, area, scale, shot.x, shot.laserDrawY());
        }
    }

    private void drawTitleBeam(StartScreenArtwork art, Rectangle area, float scale, float x, float y) {
        // Widen the paired beams to the new wing spacing without stretching their length.
        MenuArtwork.OptionFrame beam = art.laser;
        float sx = scale * (touch ? PORTRAIT_PLANE_SCALE : 1);
        batch.setColor(Color.WHITE);
        batch.draw(beam.texture, area.x + x * scale - beam.pivotX * sx,
                height - area.y - (y + beam.height - beam.pivotY) * scale,
                beam.width * sx, beam.height * scale);
    }

    private void drawTitleEffect(RegisteredAtlasFrame art, Rectangle area, float scale, float x, float y, float size) {
        drawTitleEffect(art, area, scale, x, y, size, size, 1);
    }

    private void drawTitleEffect(RegisteredAtlasFrame art, Rectangle area, float scale, float x, float y,
                                 float sizeX, float sizeY, float opacity) {
        if (art == null) return;
        float scaleX = scale * sizeX;
        float scaleY = scale * sizeY;
        batch.setColor(1, 1, 1, opacity);
        batch.draw(art.region, area.x + x * scale - art.pivotX * scaleX,
                height - area.y - y * scale - (art.height - art.pivotY) * scaleY,
                art.width * scaleX, art.height * scaleY);
    }

    private void titleActor(MenuArtwork.OptionFrame frame, Rectangle area, float scale, float x, float y,
                            float size, float angle, float opacity) {
        float s = scale * size;
        float w = frame.width * s;
        float h = frame.height * s;
        float ox = frame.pivotX * s;
        float oy = h - frame.pivotY * s;
        batch.setColor(1, 1, 1, opacity);
        batch.draw(frame.texture, area.x + x * scale - ox, height - area.y - y * scale - oy,
                ox, oy, w, h, 1, 1, -angle, 0, 0, frame.texture.getWidth(), frame.texture.getHeight(), false, false);
    }

    private void drawStartup(int sourceFrame, TitleAnimation animation, GameInput input) {
        if (StartupArtwork.isTitleFade(sourceFrame)) {
            drawTitle(assets.startScreen(), animation, input, false);
            batch.begin();
            batch.setColor(0, 0, 0, StartupArtwork.titleFadeOpacity(sourceFrame));
            batch.draw(white, 0, 0, width, height);
            batch.setColor(Color.WHITE);
            batch.end();
            return;
        }
        StartupArtwork artwork = assets.startup();
        Rectangle area = layout.menu;
        float scale = area.width / ViewportLayout.WORLD_WIDTH;
        batch.begin();
        rectangle(0, 0, width, height, Color.BLACK);
        if (artwork.showsStarfield(sourceFrame)) {
            MenuArtwork.OptionFrame star = assets.startScreen().star;
            if (touch) {
                drawStars(sponsorStars.above, star, area, scale);
                drawStars(sponsorStars.below, star, area, scale);
            } else {
                batch.flush();
                Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST);
                HdpiUtils.glScissor(Math.round(area.x), Math.round(height - area.y - area.height),
                        Math.round(area.width), Math.round(area.height));
            }
            drawStars(sponsorStars.authored, star, area, scale);
            if (!touch) {
                batch.flush();
                Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);
            }
        }
        artwork.draw(batch, sourceFrame, area, width, height, touch);
        batch.end();
    }

    private void drawStars(StarMotion[] stars, MenuArtwork.OptionFrame artwork, Rectangle area, float scale) {
        for (StarMotion star : stars) {
            titleActor(artwork, area, scale, star.x, star.y, star.width / artwork.width, 0, star.opacity);
        }
    }

    private void drawMenu(String[] checkpointLabels, int menuFrame, OriginalMenuNavigation originalMenu) {
        Rectangle area = layout.menu;
        float scale = area.width / ViewportLayout.WORLD_WIDTH;
        MenuArtwork animated = assets.animatedMenu();
        TextureRegion scenery = animated.scenery.atFrame(menuFrame);
        MenuArtwork.OptionFrame option = animated.options[originalMenu.sourceFrame()];
        // Root frame 351 uses its own MEDIUM-quality controller while the menu is open.
        setFilter(scenery.getTexture(), Texture.TextureFilter.Linear);
        batch.begin();
        batch.disableBlending();
        drawMenuScene(scenery, area, scale);
        batch.enableBlending();
        if (scores.page() != HighScores.Page.CLOSED) {
            scoreArtwork.overlay(layout, assets.menuDetails(), height, menuGlintTime);
            batch.end();
            return;
        }
        if (originalMenu.page() == OriginalMenuNavigation.Page.MENU) {
            scoreArtwork.main(animated, assets.menuDetails(), area, height, menuGlintTime, originalMenu.selection());
        } else {
            drawRegisteredOption(option, area, scale, animated.optionsX, animated.optionsY);
            drawMenuGlint(MenuDetailsArtwork.Selector.MAIN, originalMenu.sourceFrame(), area, scale, animated.optionsX, animated.optionsY);
        }
        drawMenuBranding(animated, area, scale);
        if (originalMenu.page() == OriginalMenuNavigation.Page.LOAD) {
            drawSlotLabels(assets.menuDetails().load, area, scale, checkpointLabels, originalMenu.selection());
        } else if (originalMenu.page() == OriginalMenuNavigation.Page.VOLUME) {
            drawRegisteredOption(animated.volumeThumb, area, scale, 104.6f + originalMenu.volume(), 248.1f);
        }
        batch.end();
    }

    private void drawMenuBranding(MenuArtwork art, Rectangle area, float scale) {
        batch.setColor(Color.WHITE);
        float logoHeight = art.logo.getRegionHeight() * .5f * scale;
        batch.draw(art.logo, area.x, height - area.y - logoHeight, area.width, logoHeight);
        Rectangle credit = layout.menuCredit;
        batch.draw(art.credit, credit.x, height - credit.y - credit.height, credit.width, credit.height);
    }

    private void drawMenuLaunch(MenuLaunchSequence launch, int stage) {
        MenuLaunchArtwork art = assets.menuLaunch();
        if (launch.confirmFrame() > 0) {
            Rectangle area = layout.menu;
            float scale = area.width / ViewportLayout.WORLD_WIDTH;
            MenuArtwork menu = assets.animatedMenu();
            TextureRegion scenery = menu.scenery.atFrame(launch.sceneryFrame());
            setFilter(scenery.getTexture(), Texture.TextureFilter.Linear);
            batch.begin();
            drawMenuScene(scenery, area, scale);
            art.confirm.draw(batch, area, scale, height, launch.confirmFrame());
            drawMenuBranding(menu, area, scale);
        } else {
            batch.begin();
            rectangle(0, 0, width, height, Color.BLACK);
            if (touch && stage == 1) art.mosaic.drawPortraitDoors(batch, width, height, launch.mosaicFrame());
            else art.mosaic.draw(batch, layout.stage, layout.scale, height, launch.mosaicFrame());
        }
        batch.end();
    }

    private void drawPortal(GameInput input, Rectangle area, float scale) {
        boolean over = buttonOver(input, RaidenXGame.Action.CRAZY_MONKEY, MenuButtonArtwork.PORTAL_HIT, area, scale);
        assets.menuButtons().portal.draw(batch, area, scale, height, over ? 1 : 0);
    }

    private boolean buttonOver(GameInput input, RaidenXGame.Action action, Rectangle hit, Rectangle area, float scale) {
        int pointer = input.buttonPointer(action);
        if (pointer < 0 && touch) return false;
        int x = pointer < 0 ? Gdx.input.getX() : Gdx.input.getX(pointer);
        int y = pointer < 0 ? Gdx.input.getY() : Gdx.input.getY(pointer);
        return hit.contains((x - area.x) / scale, (y - area.y) / scale);
    }

    private void drawRegisteredOption(MenuArtwork.OptionFrame frame, Rectangle area, float scale, float x, float y) {
        image(frame.texture, area.x + (x - frame.pivotX) * scale,
                area.y + (y - frame.pivotY) * scale, frame.width * scale, frame.height * scale);
    }

    private void drawMenuGlint(MenuDetailsArtwork.Selector panel, int sourceFrame, Rectangle area, float scale, float x, float y) {
        MenuDetailsArtwork details = assets.menuDetails();
        float[] position = details.glintOrigin(panel, sourceFrame);
        MenuArtwork.OptionFrame art = details.glintAt(menuGlintTime);
        if (position != null && art != null) drawRegisteredOption(art, area, scale, x + position[0], y + position[1]);
    }

    private void drawSlotLabels(MenuDetailsArtwork.Field[] fields, Rectangle area, float scale, String[] labels, int selection) {
        for (int row = 0; row < fields.length; row++) {
            fields[row].draw(batch, area, scale, height, labels[row], row == selection ? Color.YELLOW : Color.WHITE);
        }
    }

    private void drawMenuScene(TextureRegion scenery, Rectangle area, float scale) {
        float sceneHeight = scenery.getRegionHeight() * scale;
        float top = area.y + (area.height - sceneHeight) / 2;
        float bottom = top + sceneHeight;
        Texture texture = scenery.getTexture();
        int srcX = scenery.getRegionX();
        int srcY = scenery.getRegionY();
        int srcWidth = scenery.getRegionWidth();
        int srcHeight = scenery.getRegionHeight();
        batch.setColor(Color.WHITE);
        if (!touch) {
            int stageHeight = (int) ViewportLayout.WORLD_HEIGHT;
            int stageTop = srcY + (srcHeight - stageHeight) / 2;
            drawMenuSlice(texture, area.x, height - area.y - area.height, area.width, area.height,
                    srcX, stageTop, srcWidth, stageHeight);
            return;
        }
        // Insets can shift a 670-unit frame just below the camera cutout.
        // Expand only its outer scenery, keeping the central stage at 1:1.
        int margin = Math.max(0, (srcHeight - (int) ViewportLayout.WORLD_HEIGHT) / 2);
        int band = Math.min(80, Math.max(1, margin));
        int upper = top > 0 ? band : 0;
        int lower = bottom < height ? band : 0;
        if (upper > 0) {
            float edge = top + upper * scale;
            drawMenuSlice(texture, 0, height - edge, width, edge, srcX, srcY, srcWidth, upper);
        }
        if (lower > 0) {
            drawMenuSlice(texture, 0, 0, width, height - bottom + lower * scale,
                    srcX, srcY + srcHeight - lower, srcWidth, lower);
        }
        if (area.x > 0) {
            drawMenuSlice(texture, 0, height - bottom, area.x, sceneHeight, srcX, srcY, 1, srcHeight);
        }
        float right = area.x + area.width;
        if (right < width) {
            drawMenuSlice(texture, right, height - bottom, width - right, sceneHeight,
                    srcX + srcWidth - 1, srcY, 1, srcHeight);
        }
        drawMenuSlice(texture, area.x, height - bottom + lower * scale, area.width,
                sceneHeight - (upper + lower) * scale, srcX, srcY + upper, srcWidth, srcHeight - upper - lower);
    }

    private void drawMenuSlice(Texture texture, float x, float y, float width, float height,
                               int srcX, int srcY, int srcWidth, int srcHeight) {
        // A linear sample at a tile boundary would pick up the neighboring animation frame.
        float inset = texture.getMinFilter() == Texture.TextureFilter.Linear ? 0.5f : 0;
        float left = (srcX + inset) / texture.getWidth();
        float right = (srcX + srcWidth - inset) / texture.getWidth();
        float top = (srcY + inset) / texture.getHeight();
        float bottom = (srcY + srcHeight - inset) / texture.getHeight();
        batch.draw(texture, x, y, width, height, left, bottom, right, top);
    }

    private void drawMenuPortrait(Texture portrait, Rectangle area) {
        float artHeight = area.width * portrait.getHeight() / portrait.getWidth();
        float top = area.y + (area.height - artHeight) / 2;
        float bottom = top + artHeight;
        float right = area.x + area.width;
        int sourceWidth = portrait.getWidth();
        int sourceHeight = portrait.getHeight();
        batch.setColor(Color.WHITE);
        if (top > 0) {
            batch.draw(portrait, 0, height - top, width, top, 0, 0, sourceWidth, 1, false, false);
        }
        if (bottom < height) {
            batch.draw(portrait, 0, 0, width, height - bottom, 0, sourceHeight - 1, sourceWidth, 1, false, false);
        }
        if (area.x > 0) {
            batch.draw(portrait, 0, height - bottom, area.x, artHeight, 0, 0, 1, sourceHeight, false, false);
        }
        if (right < width) {
            batch.draw(portrait, right, height - bottom, width - right, artHeight,
                    sourceWidth - 1, 0, 1, sourceHeight, false, false);
        }
        image(portrait, area.x, top, area.width, artHeight);
    }

    void drawRun(GameSimulation game, Texture.TextureFilter filter, boolean batchSprites) {
        Rectangle area = layout.stage;
        float scale = layout.scale;
        float scroll = (float) game.scrollY();
        GameAssets.StageArtwork art = assets.stage(game.stageNumber());
        Texture underlay = art.underlayAt(game.stageFrame());
        setFilter(underlay, filter);
        setFilter(art.factoryInterior, filter);
        for (Texture strip : art.strips) setFilter(strip, filter);
        for (Texture transition : art.transition) setFilter(transition, filter);
        boolean takingOff = game.phase() == GameSimulation.Phase.TAKEOFF;
        TextureRegion takeoff = takingOff ? assets.factoryTakeoff().atFrame(game.takeoffFrame()) : null;
        batch.begin();
        if (touch && art.number >= 6 && underlay != null) {
            extendSpaceBackdrop(underlay, area);
        }
        boolean shaking = applyStageShake(game);
        drawScenery(art, underlay, game, area, scale, scroll);
        batch.end();

        Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST);
        int clipX = Math.round(area.x);
        int clipY = Math.round(height - area.y - area.height);
        boolean portraitLaunch = touch && game.phase() == GameSimulation.Phase.LAUNCHING;
        if (touch) HdpiUtils.glScissor(clipX, 0, Math.round(area.width), Math.round(height));
        else HdpiUtils.glScissor(clipX, clipY, Math.round(area.width), Math.round(area.height));
        if (batchSprites) batch.beginSprites();
        else batch.begin();
        if (portraitLaunch) {
            float y = PortraitLaunch.carrierY(assets.launcherY, game.stageTick());
            float halfHeight = assets.launcher.getHeight() / 4f;
            if (area.y + (y - halfHeight) * scale < height) {
                sprite(assets.launcher, 150, y, 0);
                PortraitLaunch.runway(batch, assets.launcher, area.x + area.width / 2,
                        height - area.y - (y + halfHeight) * scale, scale);
            }
        } else if (game.phase() == GameSimulation.Phase.LAUNCHING && game.stageTick() < assets.launcherY.length) {
            sprite(assets.launcher, 150, assets.launcherY[game.stageTick()] / 20.0, 0);
        }
        if (takeoff != null) {
            batch.setColor(Color.WHITE);
            batch.setBlendFunction(GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
            batch.draw(takeoff, area.x, height - area.y - area.height, area.width, area.height);
            batch.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
        }
        for (GameSimulation.TankDefeat defeat : game.tankDefeats()) {
            if (defeat.wreckVisible()) {
                drawRegisteredFrame(assets.stageOneTank().wreck(defeat.wreckAge()), defeat.x(), defeat.wreckY());
            }
        }
        for (DesertDefeat defeat : desertDefeats) {
            StageFourEffectsArtwork effects = assets.stageFourEffects();
            if (defeat.wreckVisible()) drawRegisteredFrame(effects.wreck(defeat), defeat.x, defeat.wreckY);
            drawBossBurst(effects.burst(defeat), defeat.x, defeat.y, 0, 1);
        }
        if (walkerDefeat != null) {
            drawStageOneBoss(walkerDefeat.symbolId(), walkerDefeat.actorFrame(), walkerDefeat.x(),
                    walkerDefeat.y() + (walkerDefeatAge + 1) * 0.8, (float) walkerDefeat.turretRotation(),
                    walkerDefeat.actorAge() + walkerDefeatAge, false, -1, walkerDefeatAge);
        }
        if (basaltDefeat != null) drawBasaltDefeat(basaltDefeat);
        for (FactoryBossDefeat defeat : factoryDefeats) drawFactoryDefeat(defeat);
        for (FactoryFuel fuel : factoryFuel) drawRegisteredFrame(assets.factoryBoss().fuel(fuel.age), fuel.x, fuel.y);
        if (rockyDefeat != null) drawRockyDefeat(rockyDefeat);
        if (!Double.isNaN(game.asteroidWreckY())) {
            drawRegisteredFrame(assets.asteroidBoss().wreck(), game.asteroidWreckX(), game.asteroidWreckY());
        }
        if (game.stageNumber() == 8) drawRaidenHqBosses(game);
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.visible()) {
                if (enemy.type() == GameSimulation.EnemyType.RTANK2) continue;
                if (RaidenHqBossArtwork.matches(enemy.type().symbolId())
                        || RaidenHqDiamondArtwork.matches(enemy.type().symbolId())) continue;
                if (FactoryBossArtwork.matches(enemy.type().symbolId())) {
                    drawFactoryBoss(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS6) {
                    drawAsteroidBoss(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS7) {
                    drawBattleshipBoss(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.ASTEROID) {
                    drawBattleshipAsteroid(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS2) {
                    drawBasaltBoss(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.PLANE_APPEAR) {
                    drawRegisteredFrame(assets.basaltCity().fighterAppear(enemy.frame()), enemy.x(), enemy.y());
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS3) {
                    drawRockyBoss(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.BOSS1A || enemy.type() == GameSimulation.EnemyType.BOSS1B) {
                    drawStageOneBoss(enemy.type().symbolId(), enemy.positionFrame(), enemy.x(), enemy.y(),
                            (float) enemy.rotation(), enemy.age(), enemy.walkerHitFlash(), enemy.walkerDamageAge(), -1);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.TANK) {
                    drawStageOneTank(enemy);
                    continue;
                }
                if (enemy.type() == GameSimulation.EnemyType.FLY3) {
                    RockyFlyerArtwork flyer = assets.rockyFlyer();
                    drawRockyFlyerHull(flyer, flyer.live(), enemy.x(), enemy.y(), enemy.rotation());
                    continue;
                }
                sprite(assets.enemy(enemy.type().symbolId(), enemy.damagedAppearance()), enemy.x(), enemy.y(), (float) enemy.rotation(),
                        (float) enemy.visualScale(), (float) enemy.visualHeightScale(), 1);
                if (enemy.satelliteSmokeAge() >= 0) {
                    drawActorSmoke(enemy, assets.satellites().emitters, enemy.satelliteSmokeAge());
                } else if (enemy.desertDamageAge() >= 0) {
                    int age = enemy.desertDamageAge();
                    if (enemy.type() == GameSimulation.EnemyType.BOSS4B) {
                        StageFourEffectsArtwork effects = assets.stageFourEffects();
                        drawRegisteredFrame(effects.light(age), enemy.x(), enemy.y());
                        drawRegisteredFrame(effects.flash(age), enemy.x(), enemy.y());
                    }
                    SatelliteArtwork.Emitter[] emitters = assets.desertSmoke(enemy.type().symbolId());
                    if (emitters != null) drawActorSmoke(enemy, emitters, age);
                }
            }
        }
        for (GameSimulation.FlyerDefeat defeat : game.flyerDefeats()) {
            if (defeat.symbolId() == GameSimulation.EnemyType.FLY3.symbolId()) {
                drawRockyFlyerDefeat(defeat);
            } else {
                drawStageOneFlyerDefeat(defeat);
            }
        }
        for (GameSimulation.TankDefeat defeat : game.tankDefeats()) {
            if (defeat.fadeVisible()) drawStageOneTankFade(defeat);
        }
        for (Explosion explosion : explosions) {
            if (explosion.satellite == null) continue;
            RegisteredAtlasFrame frame = explosion.satellite.destruction[explosion.age];
            drawRegisteredFrame(frame.region, explosion.x, explosion.y, frame.pivotX, frame.pivotY, frame.width, frame.height);
        }
        for (GameSimulation.Projectile shot : game.projectiles()) {
            if (shot.type() == GameSimulation.ProjectileType.ENEMY) {
                drawWeaponFrame(assets.weapons().enemyProjectile(shot.symbolId()), shot.x(), shot.y(),
                        (float) shot.rotation(), 1, 1, 1);
            } else {
                drawPlayerProjectile(shot);
            }
        }
        drawPlasma(game);
        for (GameSimulation.Pickup pickup : game.pickups()) {
            if (!pickup.visible()) continue;
            WeaponArtwork.Frame artFrame = assets.weapons().pickup(pickup);
            if (artFrame == null) sprite(assets.pickup(pickup.type().assetName()), pickup.x(), pickup.y(), 0);
            else drawWeaponFrame(artFrame, pickup.x(), pickup.y(), (float) pickup.rotation(), 1, 1, 1);
        }
        for (DesertDefeat defeat : desertDefeats) drawDebris(assets.stageFourEffects().debris, defeat.debris);
        for (FactoryBossDefeat defeat : factoryDefeats) drawDebris(assets.factoryBoss().debris(defeat.symbol), defeat.debris);
        if (!spaceBossDebris.isEmpty()) {
            RegisteredAtlasFrame debris = game.stageNumber() == 7 ? assets.battleshipBoss().debris()
                    : assets.asteroidBoss().debris();
            drawDebris(debris, spaceBossDebris);
        }
        for (HqDebris burst : hqDebris) {
            drawDebris(assets.raidenHqBoss().debris(burst.form), burst.pieces);
        }
        if (basaltDefeat != null) drawDebris(assets.basaltCity().debris(), basaltDefeat.debris);
        if (rockyDefeat != null) drawDebris(assets.rockyHarbour().debris(), rockyDefeat.debris);
        for (ShipDestruction destruction : shipDestructions) {
            drawDebris(assets.shipDestruction().debris[destruction.primary.ordinal()], destruction.debris);
        }
        drawFairyClips(game);
        if (game.shipVisible()) {
            if (!game.plasmaArcs().isEmpty()) {
                drawPlasmaGlare(game.plasmaLevel(), game.shipX(), game.shipY(), game.plasmaGlareAngle());
            }
            drawShip(game, game.stageTick());
        }
        for (ShipDestruction destruction : shipDestructions) {
            if (destruction.burstVisible()) drawShipDestruction(destruction);
        }
        drawEffects(game);
        int bannerEnd = art.numberCard == null ? 112 : art.numberCardTicks + art.bannerTicks;
        if (game.phase() == GameSimulation.Phase.PLAYING && game.phaseTick() < bannerEnd) {
            boolean numberOnly = art.numberCard != null && game.phaseTick() < art.numberCardTicks;
            Texture banner = numberOnly ? art.numberCard : art.banner;
            if (banner != null) {
                sprite(banner, art.cardX, art.cardY, 0);
            } else {
                text("STAGE " + game.stageNumber(), area.x, area.y + 66 * scale, area.width, 16 * scale, HIGHLIGHT);
            }
        }
        if (game.phase() == GameSimulation.Phase.LAUNCHING || checkpointDoors && game.stageTick() <= 50) {
            drawDoors(game.stageTick() + (checkpointDoors ? 2 : 1), touch);
        } else if (!takingOff) {
            drawHud(game);
        }
        batch.end();
        Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);
        if (shaking) batch.setTransformMatrix(stageShakeTransform.idt());
    }

    private boolean applyStageShake(GameSimulation game) {
        float shift = game.redBombShakeX() * layout.scale;
        if (shift == 0) return false;
        batch.setTransformMatrix(stageShakeTransform.setToTranslation(shift, 0, 0));
        return true;
    }

    private static void setFilter(Texture texture, Texture.TextureFilter filter) {
        if (texture != null && texture.getMinFilter() != filter) {
            texture.setFilter(filter, filter);
        }
    }

    private void drawFairyClips(GameSimulation game) {
        if (game.fairyDepartureFrame() == 0 && game.fairyReturnFrame() == 0 && game.pickupAwards().isEmpty()) return;
        FairyArtwork art = assets.fairies();
        for (GameSimulation.PickupAward award : game.pickupAwards()) {
            FairyArtwork.Clip clip = award.type() == GameSimulation.PickupAward.Type.MAXED ? art.maxed : art.fullPower;
            drawRegisteredClip(clip, award.frame(), award.x(), award.y(), 1);
        }
        drawRegisteredClip(art.departure, game.fairyDepartureFrame(), game.fairyDepartureX(), game.fairyDepartureY(), 1);
        drawRegisteredClip(art.returning, game.fairyReturnFrame(), art.returnX, art.returnY, 1);
    }

    private void drawActorSmoke(GameSimulation.Enemy enemy, SatelliteArtwork.Emitter[] emitters, int age) {
        SatelliteArtwork art = assets.satellites();
        for (int index = 0; index < emitters.length; index++) {
            SatelliteArtwork.Emitter emitter = emitters[index];
            // Vary emitter phases without drawing from the gameplay random stream.
            int phase = Integer.rotateLeft((enemy.id() * 31 + index) * 0x9E3779B9, 13) >>> 1;
            int frame = art.smokeFirstFrame + Math.floorMod(phase + age, art.smokeFrameCount);
            drawRegisteredClip(art.smoke, frame, enemy.x() + emitter.x, enemy.y() + emitter.y, emitter.scale);
        }
    }

    private void drawRegisteredClip(FairyArtwork.Clip clip, int frame, double x, double y, float size) {
        TextureRegion region = clip.timeline.atFrame(frame);
        if (region == null) return;
        drawRegisteredFrame(region, x, y, clip.pivotX * size, clip.pivotY * size, clip.width * size, clip.height * size);
    }

    private void drawRegisteredFrame(TextureRegion region, double x, double y, float pivotX, float pivotY,
                                     float spriteWidth, float spriteHeight) {
        Rectangle area = layout.stage;
        float scale = layout.scale;
        batch.setColor(Color.WHITE);
        batch.draw(region, area.x + ((float) x - pivotX) * scale,
                height - area.y - ((float) y - pivotY + spriteHeight) * scale,
                spriteWidth * scale, spriteHeight * scale);
    }

    private void drawBasaltBoss(GameSimulation.Enemy enemy) {
        BasaltCityArtwork art = assets.basaltCity();
        drawScaledStageFrame(art.shell(enemy.age(), enemy.damagedAppearance(), enemy.basaltHitFlash()),
                enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
        if (enemy.basaltDamageAge() >= 0) {
            drawSmokeParticles(art.smoke.frame(), art.smoke.particles(enemy.basaltDamageAge()),
                    enemy.x(), enemy.y(), art.stageScaleY);
        }
    }

    private void drawBattleshipAsteroid(GameSimulation.Enemy enemy) {
        BattleshipAsteroidArtwork art = assets.battleshipAsteroids();
        float scaleX = enemy.asteroidVisualScaleX();
        float scaleY = enemy.asteroidVisualScaleY();
        int defeat = enemy.asteroidDefeatFrame();
        boolean live = defeat == 0;
        float opacity = live ? 1 : art.rockOpacity(defeat);
        if (opacity > 0) {
            drawRotatedAtlasFrame(art.rock(enemy.asteroidPose(), live && enemy.asteroidContactFlash()),
                    enemy.x(), enemy.y(), scaleX, scaleY, 0, opacity);
        }
        if (!live) drawRotatedAtlasFrame(art.burst(defeat), enemy.x(), enemy.y(), scaleX, scaleY, 0, 1);
    }

    private void drawFactoryBoss(GameSimulation.Enemy enemy) {
        FactoryBossArtwork art = assets.factoryBoss();
        int symbol = enemy.type().symbolId();
        drawBossBurst(art.transition(symbol, enemy.frame()), enemy.factoryOriginX(), enemy.factoryOriginY(),
                0, art.stageScaleY);
        drawScaledStageFrame(art.shell(symbol, enemy.age(), enemy.factoryHitFlash()),
                enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
        if (enemy.factoryHatchAge() >= 0) {
            drawScaledStageFrame(art.hatch(enemy.factoryHatchAge()), enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
        }
        if (enemy.factoryDamageAge() >= 0) drawFactorySmoke(art, symbol, enemy.x(), enemy.y(), enemy.factoryDamageAge());
    }

    private void drawFactoryDefeat(FactoryBossDefeat defeat) {
        FactoryBossArtwork art = assets.factoryBoss();
        if (defeat.isGround()) {
            double worldY = defeat.localY * art.stageScaleY;
            if (defeat.age < FactoryBossDefeat.WRECK_TICK) {
                drawScaledStageFrame(art.fallingBody(), defeat.x, worldY, 0, art.stageScaleY, 1);
                drawFactorySmoke(art, defeat.symbol, defeat.x, worldY, Math.max(0, defeat.smokeAge) + defeat.age);
            } else if (defeat.wreckVisible()) {
                drawRegisteredFrame(art.wreck(), defeat.x, defeat.localY);
            }
            drawFactoryFlash(art, art.groundFade, defeat.x, worldY, defeat.age);
            drawFactoryFlash(art, art.groundCore, defeat.x, worldY, defeat.age);
        } else {
            if (defeat.age < 18) {
                drawScaledStageFrame(art.shell(defeat.symbol, defeat.shellAge + defeat.age, false),
                        defeat.x, defeat.y, 0, art.stageScaleY, 1);
            }
            drawBossBurst(art.defeat(defeat.symbol, defeat.age), defeat.x, defeat.y, 0, art.stageScaleY);
            RegisteredAtlas.FlashTrack track = defeat.symbol == FactoryBossArtwork.AIR ? art.airCore : art.finalCore;
            drawFactoryFlash(art, track, defeat.x, defeat.y, defeat.age);
        }
    }

    private void drawFactorySmoke(FactoryBossArtwork factory, int symbol, double x, double y, int age) {
        drawRegisteredSmoke(factory.smoke(symbol), factory.stageScaleY, symbol, x, y, age);
    }

    private void drawRegisteredSmoke(SatelliteArtwork.Emitter[] emitters, float scaleY,
                                     int symbol, double x, double y, int age) {
        drawRegisteredSmoke(emitters, scaleY, symbol, x, y, age, 0);
    }

    private void drawRegisteredSmoke(SatelliteArtwork.Emitter[] emitters, float scaleY,
                                     int symbol, double x, double y, int age, float rotation) {
        SatelliteArtwork art = assets.satellites();
        for (int i = 0; i < emitters.length; i++) {
            SatelliteArtwork.Emitter emitter = emitters[i];
            int phase = Integer.rotateLeft((symbol * 31 + i) * 0x9E3779B9, 13) >>> 1;
            int frame = art.smokeFirstFrame + Math.floorMod(phase + age, art.smokeFrameCount);
            FairyArtwork.Clip clip = art.smoke;
            TextureRegion region = clip.timeline.atFrame(frame);
            if (region == null) continue;
            Affine2 transform = stageTransform(x, y, rotation, scaleY)
                    .translate(emitter.x, -emitter.y).scale(emitter.scale, emitter.scale)
                    .translate(-clip.pivotX, clip.pivotY - clip.height);
            batch.setColor(Color.WHITE);
            batch.draw(region, clip.width, clip.height, transform);
        }
    }

    private void drawFactoryFlash(FactoryBossArtwork art, RegisteredAtlas.FlashTrack track,
                                  double x, double y, int age) {
        float[] pose = track.pose(age);
        if (pose == null || pose[2] <= 0) return;
        drawRotatedAtlasFrame(art.flash(track), x, y, pose[0], pose[1] * art.stageScaleY, 0, pose[2]);
    }

    private void drawAsteroidBoss(GameSimulation.Enemy enemy) {
        AsteroidBossArtwork art = assets.asteroidBoss();
        int defeatAge = enemy.asteroidDefeatAge();
        if (defeatAge < art.retainedBodyTicks) {
            boolean hit = enemy.asteroidHitFlash() && defeatAge == 0;
            drawScaledStageFrame(art.body(hit), enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
            for (AsteroidBossArtwork.Turret turret : art.turrets) {
                drawScaledStageFrame(art.turret(turret, hit), enemy.x() + turret.x,
                        enemy.y() + turret.y * art.stageScaleY,
                        (float) enemy.turretRotation() + turret.rotationOffset, art.stageScaleY, 1);
            }
            drawScaledStageFrame(art.foreground(enemy.asteroidHullDamaged(), hit, enemy.age() + defeatAge - 1),
                    enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
        }
        if (defeatAge == 0 && enemy.asteroidDamageAge() >= 0) {
            drawRegisteredSmoke(art.smoke, art.stageScaleY, enemy.type().symbolId(), enemy.x(), enemy.y(),
                    enemy.asteroidDamageAge());
        }
        if (defeatAge > 0) {
            drawSpaceBossFlash(art.flash(art.fadeFlash), art.fadeFlash, enemy, art.stageScaleY, defeatAge);
            drawSpaceBossFlash(art.flash(art.coreFlash), art.coreFlash, enemy, art.stageScaleY, defeatAge);
        }
    }

    private void drawBattleshipBoss(GameSimulation.Enemy enemy) {
        BattleshipBossArtwork art = assets.battleshipBoss();
        int defeatAge = enemy.battleshipDefeatAge();
        if (defeatAge < art.retainedBodyTicks) {
            boolean hit = enemy.battleshipHitFlash();
            drawScaledStageFrame(art.hull(hit), enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
            drawScaledStageFrame(art.light(hit, enemy.age() + defeatAge - 1),
                    enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
            int deploymentAge = enemy.battleshipDeploymentAge();
            if (deploymentAge >= 0) {
                drawScaledStageFrame(art.exhaust("exhaust_inner", hit, deploymentAge),
                        enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
                drawScaledStageFrame(art.exhaust("exhaust_outer", hit, deploymentAge),
                        enemy.x(), enemy.y(), 0, art.stageScaleY, 1);
            }
        }
        if (defeatAge == 0 && enemy.battleshipDamageAge() >= 0) {
            drawRegisteredSmoke(art.smoke, art.stageScaleY, enemy.type().symbolId(), enemy.x(), enemy.y(),
                    enemy.battleshipDamageAge());
        }
        if (defeatAge > 0) {
            drawSpaceBossFlash(art.flash(art.fadeFlash), art.fadeFlash, enemy, art.stageScaleY, defeatAge);
            drawSpaceBossFlash(art.flash(art.coreFlash), art.coreFlash, enemy, art.stageScaleY, defeatAge);
        }
    }

    private void drawRaidenHqBosses(GameSimulation game) {
        if (!Double.isNaN(game.hqMidWreckY())) {
            drawRegisteredFrame(assets.raidenHqBoss().middleWreck(), game.hqMidWreckX(), game.hqMidWreckY());
        }
        if (!Double.isNaN(game.hqCoreWreckY())) {
            drawRegisteredFrame(assets.raidenHqBoss().coreWreck(), game.hqCoreWreckX(), game.hqCoreWreckY());
        }
        for (GameSimulation.HqTankWreck wreck : game.hqTankWrecks()) {
            drawRegisteredFrame(assets.raidenHqSupportTank().wreck(wreck.age()), wreck.x(), wreck.y());
        }
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.type() == GameSimulation.EnemyType.RTANK2 && (enemy.visible() || enemy.frame() == 1)) {
                drawRaidenHqSupportTank(enemy);
            }
        }
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.type() == GameSimulation.EnemyType.DIAMOND2 && enemy.visible()) drawRaidenHqDiamond(enemy);
        }
        for (int symbol : RaidenHqBossArtwork.DRAW_ORDER) {
            for (GameSimulation.Enemy enemy : game.enemies()) {
                if (enemy.type().symbolId() == symbol) drawRaidenHqBoss(assets.raidenHqBoss(), enemy);
            }
        }
        for (GameSimulation.Enemy enemy : game.enemies()) {
            if (enemy.type() == GameSimulation.EnemyType.DIAMOND && enemy.visible()) drawRaidenHqDiamond(enemy);
        }
    }

    private void drawRaidenHqDiamond(GameSimulation.Enemy enemy) {
        RaidenHqDiamondArtwork art = assets.raidenHqDiamonds();
        int symbol = enemy.type().symbolId();
        int frame = enemy.frame();
        double x = enemy.x();
        double y = enemy.y();
        if (symbol == RaidenHqDiamondArtwork.INNER && frame < RaidenHqDiamondArtwork.INNER_ACTIVE_FRAME) {
            drawScaledStageFrame(art.arrival(frame), x, y, 0, art.stageScaleY, 1);
            return;
        }
        int healthFrame = enemy.hqDiamondHealthFrame();
        float opacity = art.bodyOpacity(symbol, healthFrame);
        if (opacity > 0) {
            drawScaledStageFrame(art.hull(symbol, enemy.hqDiamondHitFlash()), x, y,
                    (float) enemy.hqDiamondRotation(), art.stageScaleY, opacity);
        }
        drawScaledStageFrame(art.defeat(symbol, healthFrame), x, y, 0, art.stageScaleY, 1);
    }

    private void drawStageOneFlyerDefeat(GameSimulation.FlyerDefeat defeat) {
        StageOneFlyerArtwork art = assets.stageOneFlyer();
        int frame = defeat.frame();
        double x = defeat.x();
        double y = defeat.y() * art.stageScaleY;
        drawScaledStageFrame(art.hull(frame), x + art.hullX, y + art.hullY * art.stageScaleY,
                (float) defeat.rotation(), art.stageScaleY, 1);
        drawScaledStageFrame(art.burst(frame), x, y, 0, art.stageScaleY, 1);
    }

    private void drawRockyFlyerHull(RockyFlyerArtwork art, RegisteredAtlasFrame frame,
                                    double x, double y, double rotation) {
        drawScaledStageFrame(frame, x + art.hullX, (y + art.hullY) * art.stageScaleY,
                (float) rotation, art.stageScaleY, 1);
    }

    private void drawRockyFlyerDefeat(GameSimulation.FlyerDefeat defeat) {
        RockyFlyerArtwork art = assets.rockyFlyer();
        int frame = defeat.frame();
        drawRockyFlyerHull(art, art.hull(frame), defeat.x(), defeat.y(), defeat.rotation());
        drawScaledStageFrame(art.burst(frame), defeat.x(), defeat.y() * art.stageScaleY, 0, art.stageScaleY, 1);
    }

    private void drawStageOneBoss(int symbol, int frame, double x, double unscaledY, float rotation,
                                  int age, boolean hit, int damageAge, int defeatAge) {
        StageOneBossArtwork art = assets.stageOneBoss();
        int variant = symbol == GameSimulation.EnemyType.BOSS1A.symbolId() ? 0 : 1;
        StageOneBossArtwork.Pose pose = art.pose(variant, frame);
        double y = unscaledY * art.scaleY;
        float bodyScale = art.scaleY * pose.bodyScaleY;
        float opacity = art.legOpacity(defeatAge);
        if (opacity > 0) {
            batch.setColor(1, 1, 1, opacity);
            for (int i = 0; i < 4; i++) {
                drawWalkerLimb(art.atlas.frame("shaft", 0), pose.shafts[i], x, y, art.scaleY);
                drawWalkerLimb(art.atlas.frame("foot", variant), pose.feet[i], x, y, art.scaleY);
            }
            batch.setColor(Color.WHITE);
        }
        int index = variant * 4 + (damageAge >= 0 || defeatAge >= 0 ? 2 : 0) + (hit ? 1 : 0);
        if (defeatAge < StageOneBossArtwork.BASE_REMOVED) {
            drawScaledStageFrame(art.atlas.frame("base", index), x, y, 0, bodyScale, 1);
        }
        double gunX = x + art.turret.x;
        double gunY = y + art.turret.y * bodyScale;
        if (defeatAge < StageOneBossArtwork.GUN_REMOVED) {
            drawScaledStageFrame(art.atlas.frame("turret", index * 2 + art.light(age)),
                    gunX, gunY, rotation, bodyScale, 1);
        }
        if (damageAge >= 0) {
            drawSmokeParticles(art.atlas.frame("smoke", 0), art.damageSmoke[damageAge % art.damageSmoke.length],
                    x + art.damage.x, y + art.damage.y * bodyScale, bodyScale);
        }
        if (defeatAge >= 0) {
            drawWalkerFlash(art, art.gunBlast, gunX, gunY, bodyScale, rotation, defeatAge);
            int smoke = defeatAge - StageOneBossArtwork.WRECK_SMOKE;
            if (smoke >= 0 && defeatAge < StageOneBossArtwork.BASE_REMOVED) {
                drawSmokeParticles(art.atlas.frame("smoke", 1), art.wreckSmoke[smoke % art.wreckSmoke.length],
                        x + art.wreck.x, y + art.wreck.y * bodyScale, bodyScale);
            }
            int fade = defeatAge - StageOneBossArtwork.FADE_START;
            drawWalkerFlash(art, art.baseBlast, x, y, bodyScale, 0, fade);
            drawWalkerFlash(art, art.core, x, y, bodyScale, 0, fade);
        }
    }

    private void drawWalkerLimb(RegisteredAtlasFrame frame, Affine2 local, double x, double y, float scaleY) {
        Affine2 transform = stageTransform(x, y, 0, scaleY).mul(local)
                .translate(-frame.pivotX, frame.pivotY - frame.height);
        batch.draw(frame.region, frame.width, frame.height, transform);
    }

    private void drawSmokeParticles(RegisteredAtlasFrame frame, float[] row, double x, double y, float scaleY) {
        for (int i = 0; i < row.length; i += 4) {
            drawScaledStageFrame(frame, x + row[i], y + row[i + 1] * scaleY,
                    0, scaleY, row[i + 2], row[i + 3]);
        }
    }

    private void drawWalkerFlash(StageOneBossArtwork art, RegisteredAtlas.FlashTrack track,
                                 double x, double y, float scaleY, float rotation, int age) {
        float[] pose = track.pose(age);
        if (pose == null || pose[2] <= 0) return;
        RegisteredAtlasFrame frame = art.atlas.frame(track.group, 0);
        Affine2 transform = stageTransform(x, y, rotation, scaleY).scale(pose[0], pose[1])
                .translate(-frame.pivotX, frame.pivotY - frame.height);
        batch.setColor(1, 1, 1, pose[2]);
        batch.draw(frame.region, frame.width, frame.height, transform);
        batch.setColor(Color.WHITE);
    }

    private void drawStageOneTank(GameSimulation.Enemy enemy) {
        StageOneTankArtwork art = assets.stageOneTank();
        double y = enemy.y() * art.stageScaleY;
        boolean hit = enemy.tankHitFlash();
        drawScaledStageFrame(art.hull(hit), enemy.x(), y, 0, art.stageScaleY, 1);
        drawScaledStageFrame(art.turret(enemy.tankMuzzleFlash(), hit), enemy.x() + art.turretX,
                y + art.turretY * art.stageScaleY, (float) enemy.rotation() + art.turretRotationOffset,
                art.stageScaleY, 1);
    }

    private void drawStageOneTankFade(GameSimulation.TankDefeat defeat) {
        StageOneTankArtwork art = assets.stageOneTank();
        double y = defeat.y() * art.stageScaleY;
        int fade = defeat.fadeIndex();
        drawScaledStageFrame(art.defeatHull(fade), defeat.x(), y, 0, art.stageScaleY, 1);
        drawScaledStageFrame(art.defeatTurret(fade), defeat.x() + art.turretX,
                y + art.turretY * art.stageScaleY, (float) defeat.heading() + art.turretRotationOffset,
                art.stageScaleY, 1);
        drawScaledStageFrame(art.defeat(fade), defeat.x(), y, 0, art.stageScaleY, 1);
    }

    private void drawRaidenHqSupportTank(GameSimulation.Enemy enemy) {
        RaidenHqSupportTankArtwork art = assets.raidenHqSupportTank();
        int frame = enemy.frame();
        RaidenHqSupportTankArtwork.ShellPose pose = art.shellPose(frame);
        double x = enemy.x();
        // The portal appears before the first moving-shell update.
        double y = frame == 1 ? enemy.y() * art.stageScaleY : enemy.y();
        double portalY = y - pose.yOffset * art.stageScaleY;
        drawScaledStageFrame(art.portal(frame), x, portalY, 0, art.stageScaleY, 1);
        int healthFrame = enemy.hqTankHealthFrame();
        float hullOpacity = pose.opacity * art.bodyOpacity(healthFrame);
        if (hullOpacity > 0) {
            boolean hit = enemy.hqTankHitFlash();
            drawScaledStageFrame(art.hull(hit), x, y, 0, art.stageScaleY, pose.scale, hullOpacity);
            drawScaledStageFrame(art.turret(enemy.hqTankTurretFrame(), hit),
                    x + art.turretX * pose.scale, y + art.turretY * pose.scale * art.stageScaleY,
                    (float) enemy.rotation() + art.turretRotationOffset, art.stageScaleY, pose.scale, hullOpacity);
        }
        drawScaledStageFrame(art.defeat(healthFrame), x, y, 0, art.stageScaleY, pose.scale, pose.opacity);
    }

    private void drawRaidenHqBoss(RaidenHqBossArtwork art, GameSimulation.Enemy enemy) {
        int symbol = enemy.type().symbolId();
        RaidenHqBossArtwork.Form form = art.form(symbol);
        int defeatAge = enemy.hqDefeatAge();
        float opacity = form.bodyOpacity(defeatAge);
        float rotation = (float) enemy.rotation();
        if (opacity > 0) {
            drawScaledStageFrame(art.hull(form, enemy.age() + defeatAge, enemy.hqHitFlash()),
                    enemy.x(), enemy.y(), rotation, art.stageScaleY, opacity);
        }
        if ((defeatAge == 0 || defeatAge < form.retainedSmokeTicks) && enemy.hqDamageAge() >= 0) {
            drawRegisteredSmoke(form.smoke, art.stageScaleY, symbol, enemy.x(), enemy.y(),
                    enemy.hqDamageAge() + defeatAge, rotation);
        }
        if (defeatAge == 0) return;
        if (symbol == RaidenHqBossArtwork.OUTER) {
            drawHqOuterFlash(art, art.outerFade, enemy, defeatAge);
            drawHqOuterFlash(art, art.outerCore, enemy, defeatAge);
        } else {
            drawBossBurst(art.defeat(form, defeatAge), enemy.x(), enemy.y(), rotation, art.stageScaleY);
        }
    }

    private void drawHqOuterFlash(RaidenHqBossArtwork art, RegisteredAtlas.FlashTrack flash,
                                  GameSimulation.Enemy enemy, int age) {
        float[] pose = flash.pose(age);
        if (pose == null || pose[2] <= 0) return;
        drawRotatedAtlasFrame(art.flash(flash), enemy.x(), enemy.y(), pose[0], pose[1] * art.stageScaleY, 0, pose[2]);
    }

    private void drawSpaceBossFlash(RegisteredAtlasFrame frame, RegisteredAtlas.FlashTrack flash,
                                    GameSimulation.Enemy enemy, float scaleY, int age) {
        float[] pose = flash.pose(age);
        if (pose == null || pose[2] <= 0) return;
        drawRotatedAtlasFrame(frame, enemy.x(), enemy.y(), pose[0], pose[1] * scaleY, 0, pose[2]);
    }

    private void drawBasaltDefeat(BasaltCityDefeat defeat) {
        BasaltCityArtwork art = assets.basaltCity();
        if (defeat.age < art.retainedBodyTicks) {
            drawScaledStageFrame(art.shell(defeat.shellAge + defeat.age, true, false),
                    defeat.x, defeat.y, 0, art.stageScaleY, 1);
            drawSmokeParticles(art.smoke.frame(), art.smoke.particles(defeat.smokeAge + defeat.age),
                    defeat.x, defeat.y, art.stageScaleY);
        }
        drawBossBurst(art.defeat(defeat.age), defeat.x, defeat.y, 0, art.stageScaleY);
    }

    private void drawRockyBoss(GameSimulation.Enemy enemy) {
        RockyHarbourArtwork art = assets.rockyHarbour();
        RockyHarbourArtwork.Shell shell = art.shell(enemy.damagedAppearance(), enemy.rockyHitFlash());
        int age = enemy.damagedAppearance() ? enemy.rockyDamageAge() : enemy.age() - 1;
        drawRockyShell(art, shell, enemy.x(), enemy.y(), (float) enemy.turretRotation(), age, 1);
        if (enemy.rockyDamageAge() >= 0) {
            drawSmokeParticles(art.smoke.frame(), art.smoke.particles(enemy.rockyDamageAge()),
                    enemy.x(), enemy.y(), art.stageScaleY);
        }
    }

    private void drawRockyDefeat(RockyHarbourDefeat defeat) {
        RockyHarbourArtwork art = assets.rockyHarbour();
        if (defeat.wreckVisible()) drawScaledStageFrame(art.wreck(), defeat.x, defeat.wreckY, 0, 1, art.wreckOpacity);
        float opacity = art.defeatOpacity(defeat.age);
        if (opacity > 0) {
            drawRockyShell(art, art.shell(false, false), defeat.x, defeat.y,
                    (float) defeat.turretRotation, defeat.age, opacity);
        }
        drawBossBurst(art.defeat(defeat.age), defeat.x, defeat.y, 0, art.stageScaleY);
    }

    private void drawRockyShell(RockyHarbourArtwork art, RockyHarbourArtwork.Shell shell,
                                double x, double y, float rotation, int age, float opacity) {
        drawScaledStageFrame(shell.hull, x, y, 0, art.stageScaleY, opacity);
        drawScaledStageFrame(shell.turret, x + art.turretOffsetX, y + art.turretOffsetY * art.stageScaleY,
                rotation, art.stageScaleY, opacity);
        drawScaledStageFrame(shell.foreground(age), x, y, 0, art.stageScaleY, opacity);
    }

    private void drawBossBurst(BossEffects.Burst burst, double x, double y, float rotation, float heightScale) {
        if (burst != null) burst.draw(batch, stageTransform(x, y, rotation, heightScale), burstTransform);
    }

    private void drawScaledStageFrame(RegisteredAtlasFrame frame, double x, double y, float rotation,
                                      float heightScale, float opacity) {
        drawScaledStageFrame(frame, x, y, rotation, heightScale, 1, opacity);
    }

    private void drawScaledStageFrame(RegisteredAtlasFrame frame, double x, double y, float rotation,
                                      float heightScale, float localScale, float opacity) {
        if (frame == null) return;
        Affine2 transform = stageTransform(x, y, rotation, heightScale)
                .scale(localScale, localScale).translate(-frame.pivotX, frame.pivotY - frame.height);
        batch.setColor(1, 1, 1, opacity);
        batch.draw(frame.region, frame.width, frame.height, transform);
        batch.setColor(Color.WHITE);
    }

    private Affine2 stageTransform(double x, double y, float rotation, float heightScale) {
        Rectangle area = layout.stage;
        float scale = layout.scale;
        return stageFrameTransform.setToTranslation(area.x + (float) x * scale, height - area.y - (float) y * scale)
                .scale(scale, scale * heightScale).rotate(-rotation);
    }

    private void drawEnding(GameSimulation game, int selection) {
        CampaignEndingArtwork art = assets.campaignEnding();
        Rectangle area = layout.stage;
        float scale = layout.scale;
        int sourceFrame = game.endingFrame();
        int bonusFrame = game.endingBonusFrame();
        boolean inMenu = sourceFrame >= art.menuFrame;
        TextureRegion scene = inMenu ? null : art.cinematic.atFrame(sourceFrame);
        TextureRegion bonus = inMenu ? null : art.bonusOverlay.atFrame(bonusFrame);
        if (inMenu) {
            art.cinematic.releasePage();
            art.bonusOverlay.releasePage();
        }

        if (touch && sourceFrame >= art.portraitFirstFrame) {
            batch.begin();
            if (inMenu) image(art.galaxy, area.x, area.y, area.width, area.height);
            // The opaque central cinema is drawn over this portrait plate until the menu opens.
            drawMenuPortrait(art.postlude, area);
            batch.end();
        }
        Gdx.gl.glEnable(GL20.GL_SCISSOR_TEST);
        HdpiUtils.glScissor(Math.round(area.x), Math.round(height - area.y - area.height),
                Math.round(area.width), Math.round(area.height));
        batch.begin();
        if (!inMenu || !touch) image(art.galaxy, area.x, area.y, area.width, area.height);
        if (inMenu) {
            if (!touch) {
                batch.draw(art.postludeStage, area.x, height - area.y - area.height, area.width, area.height);
            }
            CampaignEndingArtwork.MenuFrame choice = art.options[selection];
            image(choice.texture, area.x + (art.menuX - choice.pivotX) * scale,
                    area.y + (art.menuY - choice.pivotY) * scale, choice.width * scale, choice.height * scale);
            MenuArtwork.OptionFrame glint = assets.menuDetails().glintAt(menuGlintTime);
            if (glint != null) {
                float[] position = art.glintOrigins[selection];
                drawRegisteredOption(glint, area, scale, position[0], position[1]);
            }
        } else {
            if (sourceFrame >= art.groundFirstFrame && sourceFrame <= art.groundLastFrame) {
                for (int top = art.groundY(game.endingGroundTick()); top < ViewportLayout.WORLD_HEIGHT;
                     top += art.groundTileHeight) {
                    image(art.ground, area.x, area.y + top * scale, area.width, art.groundTileHeight * scale);
                }
            }
            drawFairyClips(game);
            drawShip(game, game.phaseTick());
            if (scene != null) {
                batch.setColor(Color.WHITE);
                batch.setBlendFunction(GL20.GL_ONE, GL20.GL_ONE_MINUS_SRC_ALPHA);
                batch.draw(scene, area.x, height - area.y - area.height, area.width, area.height);
                batch.setBlendFunction(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);
            }
            if (bonus != null) {
                batch.setColor(Color.WHITE);
                batch.draw(bonus, area.x, height - area.y - area.height, area.width, area.height);
            }
            if (bonusFrame >= art.bonusNumberFirst && bonusFrame <= art.bonusNumberLast) {
                String value = (game.missionNumber() * 1_000_000L) + " pts";
                assets.menuDetails().endingBonus.draw(batch, area, scale, height, value, Color.YELLOW);
            }
        }
        drawHud(game);
        batch.end();
        Gdx.gl.glDisable(GL20.GL_SCISSOR_TEST);
    }

    private void extendSpaceBackdrop(Texture backdrop, Rectangle area) {
        int firstColumn = (int) Math.floor(-area.x / area.width);
        int pastColumn = (int) Math.ceil((width - area.x) / area.width);
        int firstRow = (int) Math.floor(-area.y / area.height);
        int pastRow = (int) Math.ceil((height - area.y) / area.height);
        batch.setColor(Color.WHITE);
        for (int row = firstRow; row < pastRow; row++) {
            for (int column = firstColumn; column < pastColumn; column++) {
                if (column == 0 && row == 0) continue;
                float x = area.x + column * area.width;
                float y = height - area.y - (row + 1) * area.height;
                batch.draw(backdrop, x, y, area.width, area.height, 0, 0, backdrop.getWidth(), backdrop.getHeight(),
                        (column & 1) != 0, (row & 1) != 0);
            }
        }
    }

    private void drawScenery(GameAssets.StageArtwork art, Texture underlay, GameSimulation game,
                             Rectangle area, float scale, float scroll) {
        boolean drawStrips = art.number != 5 || game.stageFiveBackdropVisible();
        boolean covered = drawStrips && scroll >= 0 && art.opaqueStripHeight >= scroll + ViewportLayout.WORLD_HEIGHT;
        if (!covered) {
            rectangle(area.x, area.y, area.width, area.height, art.number == 1 ? FOREST_UNDERLAY : Color.BLACK);
        }
        if (underlay != null) {
            image(underlay, area.x, area.y, area.width, area.height);
        }
        if (art.factoryInterior != null && game.stageFiveInteriorVisible()) {
            image(art.factoryInterior, area.x, area.y, area.width, area.height);
        }
        if (!art.transitionAbove) {
            drawPreviousTerrain(art, area, scale, scroll);
        }
        if (drawStrips) {
            if (art.opaqueStripHeight > 0) batch.disableBlending();
            drawTerrainStrips(art, area, scale, scroll);
            if (art.opaqueStripHeight > 0) batch.enableBlending();
        }
        if (art.transitionAbove) {
            drawPreviousTerrain(art, area, scale, scroll);
        }
    }

    private void drawTerrainStrips(GameAssets.StageArtwork art, Rectangle area, float scale, float scroll) {
        float edge = area.y + area.height + scroll * scale;
        boolean forest = touch && art.number == 1;
        if (forest && edge < height) {
            Texture start = assets.launchForest;
            setFilter(start, art.strips[0].getMinFilter());
            float h = start.getHeight() * scale;
            if (edge + h < height) rectangle(0, edge + h, width, height - edge - h, FOREST_UNDERLAY);
            drawForestStrip(start, area, height - edge - h, h);
        }
        for (Texture strip : art.strips) {
            if (strip == null) continue;
            float stripHeight = strip.getHeight() * scale;
            edge -= stripHeight;
            if (edge + stripHeight > 0 && edge < height) {
                if (forest) drawForestStrip(strip, area, height - edge - stripHeight, stripHeight);
                else image(strip, area.x, edge, area.width, stripHeight);
            }
        }
    }

    private void drawForestStrip(Texture strip, Rectangle area, float bottom, float h) {
        if (area.width <= 0) return;
        batch.setColor(Color.WHITE);
        int first = (int) Math.floor(-area.x / area.width);
        for (int i = first; area.x + i * area.width < width; i++) {
            batch.draw(strip, area.x + i * area.width, bottom, area.width, h,
                    0, 0, strip.getWidth(), strip.getHeight(), i % 2 != 0, false);
        }
    }

    private void drawPreviousTerrain(GameAssets.StageArtwork art, Rectangle area, float scale, float scroll) {
        if (scroll >= ViewportLayout.WORLD_HEIGHT) {
            return;
        }
        float top = area.y + scroll * scale;
        for (Texture previousTerrain : art.transition) {
            if (previousTerrain != null && top < height) {
                float stripHeight = previousTerrain.getHeight() * scale;
                image(previousTerrain, area.x, top, area.width, stripHeight);
                top += stripHeight;
            }
        }
    }

    private void drawDoors(int tick, boolean portraitLaunch) {
        if (assets.introDoors == null || tick > 52) {
            return;
        }
        int cell = Math.max(0, tick - 30);
        if (portraitLaunch) {
            PortraitLaunch.doors(batch, assets.introDoors, (cell % 6) * 300, (cell / 6) * 350, width, height);
            return;
        }
        Rectangle area = layout.stage;
        batch.setColor(Color.WHITE);
        batch.draw(assets.introDoors, area.x, height - area.y - area.height, area.width, area.height,
                (cell % 6) * 300, (cell / 6) * 350, 300, 350, false, false);
    }

    void openCheckpointDoors() {
        checkpointDoors = true;
    }

    private void drawShip(GameSimulation game, int tick) {
        drawShip(game.weaponPrimary(), game.shipX(), game.shipY(), tick, game.shipHullOpacity());
    }

    private void drawShip(Primary primary, double x, double y, int animationTick, float hullOpacity) {
        WeaponArtwork weapons = assets.weapons();
        drawWeaponFrame(weapons.shipShadow(), x, y, 0, 1, 1, 1);
        drawWeaponFrame(weapons.ship(primary, animationTick), x, y, 0, 1, 1, hullOpacity);
    }

    private void drawDebris(RegisteredAtlasFrame art, List<ShipDestruction.Debris> pieces) {
        for (ShipDestruction.Debris piece : pieces) {
            drawRotatedAtlasFrame(art, piece.x, piece.y, (float) piece.scaleX, (float) piece.scaleY,
                    (float) piece.angle, piece.opacity);
        }
    }

    private void drawShipDestruction(ShipDestruction destruction) {
        ShipDestructionArtwork art = assets.shipDestruction();
        double x = destruction.x;
        double y = destruction.y;
        int age = destruction.age;
        if (age <= 1) {
            if (destruction.glareLevel > 0) {
                drawPlasmaGlare(destruction.glareLevel, x, y, destruction.glareAngle);
            }
            drawShip(age == 0 ? destruction.primary : Primary.VULCAN,
                    x, y, destruction.launchTick + age, 1);
        } else if (age < 2 + art.hull.length) {
            drawRegisteredFrame(art.hull[age - 2], x, y);
        }
        if (age == 1 || age == 2) drawRegisteredFrame(art.wash, x, y);
        drawRegisteredFrame(art.burst[age], x, y);
    }

    private void drawRegisteredFrame(RegisteredAtlasFrame frame, double x, double y) {
        if (frame != null) drawRegisteredFrame(frame.region, x, y, frame.pivotX, frame.pivotY, frame.width, frame.height);
    }

    private void drawPlasmaGlare(int level, double x, double y, float angle) {
        RegisteredAtlasFrame glare = assets.shipDestruction().plasmaGlare[level - 1];
        drawRotatedAtlasFrame(glare, x, y - 12, 1, 1, angle, 1);
    }

    private void drawRotatedAtlasFrame(RegisteredAtlasFrame art, double x, double y,
                                       float scaleX, float scaleY, float angle, float opacity) {
        Rectangle area = layout.stage;
        float scale = layout.scale;
        float width = art.width * scaleX * scale;
        float height = art.height * scaleY * scale;
        float originX = art.pivotX * scaleX * scale;
        float originY = height - art.pivotY * scaleY * scale;
        batch.setColor(1, 1, 1, opacity);
        batch.draw(art.region, area.x + (float) x * scale - originX,
                this.height - area.y - (float) y * scale - originY,
                originX, originY, width, height, 1, 1, -angle);
        batch.setColor(Color.WHITE);
    }

    private void drawPlayerProjectile(GameSimulation.Projectile shot) {
        // The level-one Nuclear slot exists one tick before its child appears at the ship.
        if (shot.nuclearAwaitingAnchor()) return;
        WeaponArtwork.Frame frame = assets.weapons().projectile(shot);
        if (shot.type() != GameSimulation.ProjectileType.HOMING) {
            drawWeaponFrame(frame, shot.x(), shot.y(), (float) shot.rotation(), 1, 1, 1);
            return;
        }
        WeaponPatterns.HomingFlight flight = WeaponPatterns.homingFlight(shot.level());
        double angle = Math.toRadians(shot.rotation());
        double dx = flight.visualOffsetX() * Math.cos(angle);
        double dy = flight.visualOffsetX() * Math.sin(angle);
        drawWeaponFrame(frame, shot.x() + dx, shot.y() + dy, (float) shot.rotation(),
                (float) flight.visualScaleX(), (float) flight.visualScaleY(), 1);
    }

    private void drawWeaponFrame(WeaponArtwork.Frame frame, double x, double y, float rotation,
                                 float scaleX, float scaleY, float opacity) {
        Rectangle area = layout.stage;
        float sx = layout.scale * scaleX;
        float sy = layout.scale * scaleY;
        float w = frame.width * sx;
        float h = frame.height * sy;
        float ox = frame.pivotX * sx;
        float oy = h - frame.pivotY * sy;
        batch.setColor(1, 1, 1, opacity);
        batch.draw(frame.region, area.x + (float) x * layout.scale - ox,
                height - area.y - (float) y * layout.scale - oy, ox, oy, w, h, 1, 1, -rotation);
        batch.setColor(Color.WHITE);
    }

    private void drawPlasma(GameSimulation game) {
        if (game.plasmaArcs().isEmpty()) return;
        WeaponPatterns.PlasmaPattern pattern = WeaponPatterns.plasma(game.plasmaLevel());
        Rectangle area = layout.stage;
        float scale = layout.scale;
        for (int layer = 0; layer < pattern.layers(); layer++) {
            int color = pattern.color(layer, game.plasmaBright());
            batch.setColor((color >>> 16) / 255f, (color >>> 8 & 255) / 255f, (color & 255) / 255f,
                    (float) pattern.opacity(layer, game.plasmaLocked()));
            float strokeWidth = (float) pattern.width(layer) * scale;
            for (GameSimulation.PlasmaArc arc : game.plasmaArcs()) {
                float x = area.x + (float) arc.x(0) * scale;
                float y = height - area.y - (float) arc.y(0) * scale;
                for (int point = 1; point <= 16; point++) {
                    double fraction = point / 16.0;
                    float nextX = area.x + (float) arc.x(fraction) * scale;
                    float nextY = height - area.y - (float) arc.y(fraction) * scale;
                    float dx = nextX - x;
                    float dy = nextY - y;
                    float length = (float) Math.hypot(dx, dy);
                    if (length > 0) {
                        batch.draw(white, x, y - strokeWidth / 2, 0, strokeWidth / 2, length, strokeWidth,
                                1, 1, (float) Math.toDegrees(Math.atan2(dy, dx)), 0, 0, 1, 1, false, false);
                    }
                    x = nextX;
                    y = nextY;
                }
            }
        }
        batch.setColor(Color.WHITE);
    }

    private void drawEffects(GameSimulation game) {
        WeaponArtwork weapons = assets.weapons();
        Rectangle area = layout.stage;
        float scale = layout.scale;
        for (WeaponImpact impact : impacts) {
            WeaponArtwork.Frame frame = weapons.impact(impact.event, impact.age);
            if (frame == null) continue;
            if (impact.event == GameSimulation.Event.LASER_HIT) {
                for (float dx : weapons.laserHitOffsets(impact.symbolId)) {
                    drawWeaponFrame(frame, impact.x + dx, impact.y, 0, 1, 1, 1);
                }
            } else if (impact.event == GameSimulation.Event.VULCAN_BLAST && impact.symbolId == 1388) {
                drawWeaponFrame(frame, impact.x - 6, impact.y, 0, 1, 1, 1);
                drawWeaponFrame(frame, impact.x + 6, impact.y, 0, 1, 1, 1);
            } else if (impact.event == GameSimulation.Event.PLASMA_LOCK) {
                drawWeaponFrame(frame, impact.x, impact.y, 0, 0.625f, 0.625f, 0.75f);
            } else {
                drawWeaponFrame(frame, impact.x, impact.y, impact.rotation, 1, 1, 1);
            }
        }
        for (Explosion explosion : explosions) {
            if (explosion.satellite != null) continue;
            sprite(assets.explosion, explosion.x, explosion.y, 0,
                    0.65f + explosion.age / 24f, 1 - explosion.age / 24f);
        }
        for (GameSimulation.Bomb bomb : game.activeBombs()) {
            weapons.bomb(bomb.type()).draw(batch, area, scale, height, bomb);
        }
    }

    private void drawHud(GameSimulation game) {
        Rectangle area = layout.stage;
        float scale = layout.scale;
        assets.hudCounters.drawScore(batch, area.x, height - area.y, scale, game.score());
        if (assets.hudBomb != null) {
            sprite(assets.hudBomb, 13, 313, 0);
        }
        if (assets.hudLife != null) {
            sprite(assets.hudLife, 13, 337, 0);
        }
        assets.hudCounters.draw(batch, area.x, height - area.y, scale, game.bombs(), game.credits());
    }

    private void drawControls(GameInput input, GameSimulation game, boolean showMovement) {
        controls.draw(input, height, layout.stage.x + (float) game.shipX() * layout.scale,
                layout.stage.y + (float) game.shipY() * layout.scale, showMovement);
    }

    private void drawRunOverlay(RaidenXGame.Screen screen, GameSimulation game,
                                PauseMenuNavigation pauseMenu, SaveMenuNavigation saveMenu, String[] labels,
                                boolean pauseOpening) {
        boolean shaking = screen == RaidenXGame.Screen.STAGE_CLEAR && applyStageShake(game);
        batch.begin();
        if (screen == RaidenXGame.Screen.PAUSED) {
            drawPauseMenu(game, pauseMenu, pauseOpening);
        } else if (screen == RaidenXGame.Screen.STAGE_CLEAR) {
            drawStageClear(game, saveMenu, labels);
        }
        batch.end();
        if (shaking) batch.setTransformMatrix(stageShakeTransform.idt());
    }

    private void drawPauseMenu(GameSimulation game, PauseMenuNavigation navigation, boolean opening) {
        SecondaryMenuArtwork art = assets.secondaryMenus();
        Rectangle area = layout.stage;
        float scale = layout.scale;
        if (touch) {
            // Extend the flat SWF dimmer over the portrait scenery at its authored opacity.
            Texture backdrop = art.pauseBackdrop.texture;
            batch.setColor(Color.WHITE);
            batch.draw(backdrop, 0, 0, width, height, backdrop.getWidth() / 4,
                    backdrop.getHeight() * 3 / 4, 1, 1, false, false);
        } else {
            drawRegisteredOption(art.pauseBackdrop, area, scale, art.pauseBackdropX, art.pauseBackdropY);
        }
        if (opening) {
            drawRegisteredOption(art.pauseOpening, area, scale, art.pauseBackdropX, art.pauseBackdropY);
            MenuArtwork.OptionFrame glint = assets.menuDetails().glintAt(menuGlintTime);
            if (glint != null) {
                drawRegisteredOption(glint, area, scale, art.pauseOpeningGlint[0], art.pauseOpeningGlint[1]);
            }
            return;
        }
        drawRegisteredOption(art.pause.frames[navigation.sourceFrame()], area, scale, art.pause.x, art.pause.y);
        drawMenuGlint(MenuDetailsArtwork.Selector.PAUSE, navigation.sourceFrame(), area, scale, art.pause.x, art.pause.y);
        if (navigation.page() == PauseMenuNavigation.Page.INFORMATION) {
            String[] values = {game.difficulty().name() + " MODE", "MISSION " + game.missionNumber(),
                    game.itemsCollected() + (game.itemsCollected() == 1 ? " ITEM USED" : " ITEMS USED"),
                    game.bombsUsed() + (game.bombsUsed() == 1 ? " BOMB USED" : " BOMBS USED")};
            MenuDetailsArtwork.Field[] information = assets.menuDetails().information;
            for (int i = 0; i < values.length; i++) {
                information[i].draw(batch, area, scale, height, values[i], i == navigation.selection() ? Color.YELLOW : Color.WHITE);
            }
        } else if (navigation.page() == PauseMenuNavigation.Page.VOLUME) {
            drawRegisteredOption(assets.animatedMenu().volumeThumb, area, scale, 104.8f + navigation.volume(), 86.2f);
        }
    }

    private void drawStageClear(GameSimulation game, SaveMenuNavigation navigation, String[] labels) {
        int frame = game.stageResultsFrame();
        if (frame < 4) return;
        Rectangle area = layout.stage;
        float scale = layout.scale;
        MenuDetailsArtwork details = assets.menuDetails();
        StageClearArtwork results = assets.stageClear();
        batch.setColor(Color.WHITE);
        results.plate.draw(batch, area, scale, height, frame, game.weaponPrimary().ordinal());
        details.drawHeading(batch, area, scale, height, game.stageNumber());
        results.medals.draw(batch, area, scale, height, frame, 0);
        if (frame >= 145) {
            details.results[0].draw(batch, area, scale, height, Integer.toString(game.stageResultsBombs()), Color.YELLOW);
        }
        if (frame >= 155) {
            details.results[1].draw(batch, area, scale, height, Integer.toString(game.stageResultsCommonMedals()), Color.YELLOW);
        }
        if (frame >= 165) {
            details.results[2].draw(batch, area, scale, height, Integer.toString(game.stageResultsRareMedals()), Color.YELLOW);
        }
        if (frame >= 195) {
            details.results[3].draw(batch, area, scale, height, game.stageResultsPoints() + " pts", Color.GREEN);
        }
        if (!game.stageResultsReady()) return;
        SecondaryMenuArtwork art = assets.secondaryMenus();
        drawRegisteredOption(art.save.frames[navigation.sourceFrame()], area, scale, art.save.x, art.save.y);
        drawMenuGlint(MenuDetailsArtwork.Selector.SAVE, navigation.sourceFrame(), area, scale, art.save.x, art.save.y);
        if (navigation.page() == SaveMenuNavigation.Page.SLOTS) {
            drawSlotLabels(details.save, area, scale, labels, navigation.selection());
        } else if (navigation.page() == SaveMenuNavigation.Page.INITIALS) {
            String initials = navigation.initials();
            for (int i = 0; i < initials.length(); i++) {
                details.initials[i].draw(batch, area, scale, height, initials.substring(i, i + 1), Color.YELLOW);
            }
            if (initials.length() < art.initialsOrigins.length) {
                float[] next = art.initialsOrigins[initials.length()];
                drawRegisteredOption(art.initialsCursor, area, scale, next[0], next[1]);
            }
        }
    }

    private void sprite(Texture texture, double x, double y, float rotation) {
        sprite(texture, x, y, rotation, 1, 1);
    }

    private void sprite(Texture texture, double x, double y, float rotation, float scale, float opacity) {
        sprite(texture, x, y, rotation, scale, scale, opacity);
    }

    private void sprite(Texture texture, double x, double y, float rotation, float scaleX, float scaleY, float opacity) {
        if (texture == null) {
            return;
        }
        float w = texture.getWidth() * layout.scale / 2;
        float h = texture.getHeight() * layout.scale / 2;
        float centerX = layout.stage.x + (float) x * layout.scale;
        float centerY = height - layout.stage.y - (float) y * layout.scale;
        batch.setColor(1, 1, 1, opacity);
        batch.draw(texture, centerX - w / 2, centerY - h / 2, w / 2, h / 2, w, h,
                scaleX, scaleY, -rotation, 0, 0, texture.getWidth(), texture.getHeight(), false, false);
        batch.setColor(Color.WHITE);
    }

    private void image(Texture texture, float x, float y, float w, float h) {
        batch.setColor(Color.WHITE);
        batch.draw(texture, x, height - y - h, w, h);
    }

    private void rectangle(float x, float y, float w, float h, Color color) {
        batch.setColor(color);
        batch.draw(white, x, height - y - h, w, h);
        batch.setColor(Color.WHITE);
    }

    private void text(String value, float x, float top, float w, float cap, Color color) {
        font.getData().setScale(cap / capHeight);
        font.setColor(color);
        font.draw(batch, value, x, height - top, w, Align.center, false);
    }

    void acceptEvents(GameSimulation game, float volume) {
        advanceShipDestruction(game);
        advanceDesertDefeats(game.scrolling(), volume);
        advanceFactoryEffects(game.scrolling(), volume);
        spaceBossDebris.removeIf(ShipDestruction.Debris::moveOutsideStage);
        hqDebris.removeIf(HqDebris::advance);
        if (walkerDefeat != null && ++walkerDefeatAge >= StageOneBossArtwork.END) walkerDefeat = null;
        if (basaltDefeat != null && basaltDefeat.advance()) basaltDefeat = null;
        advanceRockyDefeat(game);
        if (game.stageNumber() == 4) {
            for (GameSimulation.Enemy enemy : game.enemies()) {
                if (enemy.type() == GameSimulation.EnemyType.BOSS4B && enemy.desertDamageAge() == 0) {
                    play(assets.stageFourEffects().damageCue, volume);
                }
            }
        }
        WeaponArtwork weapons = assets.weapons();
        int bombTypes = 0;
        for (GameSimulation.Bomb bomb : game.activeBombs()) {
            bombTypes |= 1 << bomb.type().ordinal();
            WeaponArtwork.BombArt art = weapons.bomb(bomb.type());
            if (bomb.frame() == art.blastFrame) play(weapons.sound(art.blastSound), volume);
            for (int frame : art.crackleFrames) {
                if (bomb.frame() == frame) play(weapons.sound(art.crackleSound), volume);
            }
        }
        int finishedBombs = displayedBombTypes & ~bombTypes;
        for (GameSimulation.BombType type : GameSimulation.BombType.values()) {
            if ((finishedBombs & 1 << type.ordinal()) != 0) weapons.bomb(type).releasePage();
        }
        displayedBombTypes = bombTypes;
        recycleEffects(volume, false);
        for (GameSimulation.EventPosition position : game.eventPositions()) {
            switch (position.event()) {
                case FIRE:
                    play(assets.fireSound, volume);
                    break;
                case LASER_FIRE:
                    play(assets.laserFireSound, volume);
                    break;
                case ENDING_BONUS_SOUND:
                    play(assets.endingBonusSound, volume);
                    break;
                case BOMB:
                    play(weapons.sound(weapons.bomb(GameSimulation.BombType.values()[position.level()]).launchSound), volume);
                    break;
                case ENEMY_VOLLEY:
                    play(assets.startupEnemyShot, volume); // Shared eneshot (1058)
                    break;
                case BOSS1_CHARGE:
                    play(assets.boss1Charge, volume);
                    break;
                case BOSS1_TURN:
                    play(assets.boss1Turn, volume);
                    break;
                case BOSS1_RETURN:
                    play(assets.boss1Return, volume);
                    break;
                case BASALT_SWARM:
                    play(assets.basaltCity().swarmCue, volume);
                    break;
                case BASALT_SWARM_TRANSITION:
                    play(assets.basaltCity().transitionCue, volume);
                    break;
                case BASALT_BURST:
                    play(assets.basaltCity().burstCue, volume);
                    break;
                case BASALT_ENEMY_SHOT:
                    play(assets.basaltCity().shotCue, volume);
                    break;
                case FACTORY_WARNING:
                    play(assets.factoryBoss().warningCue, volume);
                    break;
                case FACTORY_TAKEOFF:
                    play(assets.factoryBoss().takeoffCue, volume);
                    break;
                case FACTORY_AIR_LAUNCH:
                    play(assets.factoryBoss().airLaunchCue, volume);
                    break;
                case FACTORY_FINAL_TRANSITION:
                    play(assets.factoryBoss().transitionCue, volume);
                    break;
                case FACTORY_SHOT:
                    play(assets.factoryBoss().shotCue, volume);
                    break;
                case FACTORY_FUEL:
                    factoryFuel.add(new FactoryFuel(position.x(), position.y()));
                    break;
                case ASTEROID_ENGAGE:
                    play(assets.asteroidBoss().engageCue, volume);
                    break;
                case ASTEROID_BLAST:
                    play(assets.asteroidBoss().blastCue, volume);
                    break;
                case ASTEROID_SHOT:
                    play(assets.asteroidBoss().shotCue, volume);
                    break;
                case BATTLESHIP_DEPLOY:
                    play(assets.battleshipBoss().engageCue, volume);
                    break;
                case BATTLESHIP_BLAST:
                    play(assets.battleshipBoss().blastCue, volume);
                    break;
                case BATTLESHIP_SHOT:
                    play(assets.battleshipBoss().shotCue, volume);
                    break;
                case HQ_BLAST:
                    play(assets.raidenHqBoss().blastCue, volume);
                    break;
                case HQ_TRANSITION:
                    play(assets.raidenHqBoss().transitionCue, volume);
                    break;
                case HQ_LARGE_BLAST:
                    play(assets.raidenHqBoss().largeBlastCue, volume);
                    break;
                case HQ_SHOT:
                case HQ_SUPPORT_SHOT:
                    play(assets.raidenHqBoss().shotCue, volume);
                    break;
                case ROCKY_OPENING_VOLLEY:
                    play(assets.rockyHarbour().openingVolleyCue, volume);
                    break;
                case ROCKY_ENEMY_SHOT:
                    play(assets.rockyHarbour().enemyShotCue, volume);
                    break;
                case PICKUP:
                    playPickupCue(weapons, position, volume);
                    break;
                case PLASMA_LOCK:
                    addImpact(position);
                    break;
                case VULCAN_BLAST:
                case LASER_HIT:
                case HOMING_HIT:
                    addImpact(position);
                    play(weapons.impactSound(position.event()), volume);
                    break;
                case NUCLEAR_HIT:
                case PLASMA_ACTIVE:
                case PLASMA_HIT_SOUND:
                    play(weapons.impactSound(position.event()), volume);
                    break;
                case SHIP_DESTROYED:
                    long seed = ((long) game.stageNumber() << 32) | game.stageTick();
                    shipDestructions.add(new ShipDestruction(position.x(), position.y(), game.weaponPrimary(),
                            game.shipDeathPlasmaLevel(), game.shipDeathPlasmaAngle(), game.stageTick(), new Random(seed)));
                    play(assets.shipDestruction().cue, volume);
                    break;
                case ENEMY_DESTROYED:
                    int symbol = position.symbolId();
                    if (symbol == GameSimulation.EnemyType.BOSS1A.symbolId() || symbol == GameSimulation.EnemyType.BOSS1B.symbolId()) {
                        walkerDefeat = position;
                        walkerDefeatAge = 0;
                        play(assets.explosionSound, volume);
                        break;
                    }
                    if (StageOneFlyerArtwork.matches(symbol) || symbol == GameSimulation.EnemyType.FLY3.symbolId()
                            || symbol == GameSimulation.EnemyType.ASTEROID.symbolId()) {
                        play(assets.stageOneFlyer().defeatCue, volume);
                        break;
                    }
                    if (symbol == GameSimulation.EnemyType.TANK.symbolId()) {
                        play(assets.stageOneTank().defeatCue, volume);
                        break;
                    }
                    if (RaidenHqDiamondArtwork.matches(symbol)) {
                        play(assets.raidenHqDiamonds().defeatCue, volume);
                        break;
                    }
                    if (symbol == GameSimulation.EnemyType.RTANK2.symbolId()) {
                        play(assets.explosionSound, volume);
                        break;
                    }
                    if (RaidenHqBossArtwork.matches(symbol)) {
                        RaidenHqBossArtwork.Form form = assets.raidenHqBoss().form(symbol);
                        hqDebris.add(new HqDebris(form, position,
                                new Random(((long) game.stageTick() << 32) ^ symbol)));
                        break;
                    }
                    if (symbol == GameSimulation.EnemyType.BOSS6.symbolId()
                            || symbol == GameSimulation.EnemyType.BOSS7.symbolId()) {
                        Random random = new Random(((long) game.stageNumber() << 32) | game.stageTick());
                        for (int i = 0; i < 32; i++) {
                            ShipDestruction.Debris piece = new ShipDestruction.Debris(
                                    position.attachmentX(), position.attachmentY(), random);
                            if (!piece.moveOutsideStage()) spaceBossDebris.add(piece);
                        }
                        break;
                    }
                    if (FactoryBossArtwork.matches(symbol)) {
                        FactoryBossArtwork art = assets.factoryBoss();
                        factoryDefeats.add(new FactoryBossDefeat(position, art.stageScaleY,
                                new Random(((long) game.stageTick() << 32) ^ symbol)));
                        play(symbol == FactoryBossArtwork.FINAL ? art.largeDefeatCue : art.defeatCue, volume);
                        break;
                    }
                    if (symbol == GameSimulation.EnemyType.BOSS2.symbolId()) {
                        BasaltCityArtwork art = assets.basaltCity();
                        basaltDefeat = new BasaltCityDefeat(position, art.defeatLength(),
                                new Random(((long) game.stageNumber() << 32) | game.stageTick()));
                        play(art.defeatCue, volume);
                        break;
                    }
                    if (symbol == GameSimulation.EnemyType.BOSS3.symbolId()) {
                        RockyHarbourArtwork art = assets.rockyHarbour();
                        rockyDefeat = new RockyHarbourDefeat(position, art.defeatLength(), game.scrolling(),
                                new Random(((long) game.stageNumber() << 32) | game.stageTick()));
                        play(art.defeatCue, volume);
                        break;
                    }
                    if (DesertDefeat.matches(symbol)) {
                        StageFourEffectsArtwork effects = assets.stageFourEffects();
                        long visualSeed = ((long) game.stageTick() << 32) ^ Double.doubleToLongBits(position.x());
                        DesertDefeat defeat = new DesertDefeat(symbol, position.x(), position.y(),
                                effects.burstLength(symbol == GameSimulation.EnemyType.ENGINE.symbolId()),
                                game.scrolling(), new Random(visualSeed));
                        desertDefeats.add(defeat);
                        effects.playDefeatCue(defeat, volume);
                        break;
                    }
                    boolean satellite = position.symbolId() == GameSimulation.EnemyType.SATELLITE.symbolId()
                            || position.symbolId() == GameSimulation.EnemyType.SATELLITE1.symbolId();
                    SatelliteArtwork art = satellite ? assets.satellites() : null;
                    Explosion explosion = spareExplosions.pollLast();
                    if (explosion == null) explosion = new Explosion();
                    explosion.start(position.x(), position.y(), art);
                    explosions.add(explosion);
                    if (satellite) art.playDestructionCues(0, volume);
                    else play(assets.explosionSound, volume);
                    break;
                case RESULTS_REVEAL:
                    play(assets.stageClear().reveal, volume);
                    break;
                case RESULTS_ROW:
                    play(assets.stageClear().row, volume);
                    break;
                case RESULTS_COUNT:
                    play(assets.stageClear().count, volume);
                    break;
                case RESULTS_TRANSFER:
                    assets.stageClear().beginTransfer(volume);
                    break;
                case RESULTS_READY:
                    assets.stopResultsTransfer();
                    break;
                default:
                    break;
            }
        }
    }

    void acceptGameOverEvents(GameSimulation game, float volume) {
        advanceShipDestruction(game);
        advanceDesertDefeats(game.scrolling(), volume);
        advanceFactoryEffects(game.scrolling(), volume);
        hqDebris.removeIf(HqDebris::advance);
        if (walkerDefeat != null && ++walkerDefeatAge >= StageOneBossArtwork.END) walkerDefeat = null;
        if (basaltDefeat != null && basaltDefeat.advance()) basaltDefeat = null;
        advanceRockyDefeat(game);
        for (GameSimulation.EventPosition position : game.eventPositions()) {
            if (position.event() == GameSimulation.Event.PICKUP) playPickupCue(assets.weapons(), position, volume);
        }
    }

    private void advanceShipDestruction(GameSimulation game) {
        if (shipDestructions.isEmpty()) return;
        ShipDestruction latest = shipDestructions.get(shipDestructions.size() - 1);
        if (latest.age == 0) {
            for (GameSimulation.EventPosition position : game.eventPositions()) {
                if (position.event() == GameSimulation.Event.SHIP_DEATH_CONTROL_CLOSED) {
                    latest.recordShutdownPosition(position.x(), position.y());
                    break;
                }
            }
        }
        shipDestructions.removeIf(ShipDestruction::advance);
    }

    private void advanceRockyDefeat(GameSimulation game) {
        if (rockyDefeat != null && rockyDefeat.advance(game.scrolling(), game.phase() == GameSimulation.Phase.STAGE_CLEAR)) {
            rockyDefeat = null;
        }
    }

    private void advanceDesertDefeats(boolean scrolling, float volume) {
        if (desertDefeats.isEmpty()) return;
        StageFourEffectsArtwork effects = assets.stageFourEffects();
        desertDefeats.removeIf(defeat -> {
            boolean done = defeat.advance(scrolling);
            effects.playDefeatCue(defeat, volume);
            return done;
        });
    }

    private void advanceFactoryEffects(boolean scrolling, float volume) {
        factoryFuel.removeIf(fuel -> ++fuel.age >= 11);
        factoryDefeats.removeIf(defeat -> {
            boolean finished = defeat.advance(scrolling);
            if (defeat.isGround() && defeat.age == 60) play(assets.factoryBoss().largeDefeatCue, volume);
            return finished;
        });
    }

    private static final class FactoryFuel {
        final double x;
        final double y;
        int age;

        FactoryFuel(double x, double y) {
            this.x = x;
            this.y = y;
        }
    }

    private static final class HqDebris {
        final RaidenHqBossArtwork.Form form;
        final List<ShipDestruction.Debris> pieces;

        HqDebris(RaidenHqBossArtwork.Form form, GameSimulation.EventPosition position, Random random) {
            this.form = form;
            pieces = new ArrayList<>(form.debrisCount);
            for (int i = 0; i < form.debrisCount; i++) {
                ShipDestruction.Debris piece = new ShipDestruction.Debris(position.attachmentX(),
                        position.attachmentY(), random);
                if (!piece.moveOutsideStage()) pieces.add(piece);
            }
        }

        boolean advance() {
            pieces.removeIf(ShipDestruction.Debris::moveOutsideStage);
            return pieces.isEmpty();
        }
    }

    private void playPickupCue(WeaponArtwork weapons, GameSimulation.EventPosition position, float volume) {
        com.badlogic.gdx.audio.Sound cue = weapons.pickupSound(position.pickup(), position.bonus());
        play(cue == null ? assets.pickupSound : cue, volume);
    }

    private static void play(com.badlogic.gdx.audio.Sound sound, float volume) {
        if (volume > 0 && sound != null) {
            sound.play(volume);
        }
    }

    void resetEffects(boolean keepShipDestructions) {
        checkpointDoors = false;
        displayedBombTypes = 0;
        assets.releaseBombPages();
        recycleEffects(0, true);
        desertDefeats.clear();
        factoryDefeats.clear();
        factoryFuel.clear();
        spaceBossDebris.clear();
        hqDebris.clear();
        basaltDefeat = null;
        walkerDefeat = null;
        rockyDefeat = null;
        if (!keepShipDestructions) shipDestructions.clear();
    }

    private void addImpact(GameSimulation.EventPosition position) {
        WeaponImpact impact = spareImpacts.pollLast();
        if (impact == null) impact = new WeaponImpact();
        impact.start(position);
        impacts.add(impact);
    }

    private void recycleEffects(float volume, boolean all) {
        explosions.removeIf(explosion -> {
            if (!all && !explosion.advance(volume)) return false;
            explosion.satellite = null;
            if (spareExplosions.size() < 32) spareExplosions.addLast(explosion);
            return true;
        });
        impacts.removeIf(impact -> {
            int lifetime = impact.event == GameSimulation.Event.VULCAN_BLAST
                    || impact.event == GameSimulation.Event.LASER_HIT ? 5 : 7;
            if (!all && ++impact.age < lifetime) return false;
            if (spareImpacts.size() < 64) spareImpacts.addLast(impact);
            return true;
        });
    }

    void replaceShipHull() {
        for (ShipDestruction destruction : shipDestructions) destruction.removeHull();
    }

    private static final class WeaponImpact {
        float rotation;
        GameSimulation.Event event;
        int symbolId;
        double x;
        double y;
        int age;

        void start(GameSimulation.EventPosition source) {
            age = 0;
            rotation = (float) source.rotation();
            event = source.event();
            symbolId = source.symbolId();
            x = source.x();
            y = source.y();
        }
    }

    private static final class Explosion {
        double x;
        double y;
        SatelliteArtwork satellite;
        int age;

        void start(double x, double y, SatelliteArtwork satellite) {
            age = 0;
            this.x = x;
            this.y = y;
            this.satellite = satellite;
        }

        boolean advance(float volume) {
            age++;
            if (satellite == null) return age >= 24;
            if (age >= satellite.destruction.length) return true;
            satellite.playDestructionCues(age, volume);
            return false;
        }
    }

    @Override
    public void dispose() {
        batch.dispose();
        if (controls != null) controls.dispose();
        font.dispose();
        scoreArtwork.dispose();
        white.dispose();
    }
}
