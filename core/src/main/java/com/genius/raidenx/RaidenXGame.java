package com.genius.raidenx;

import com.badlogic.gdx.ApplicationAdapter;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.Preferences;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.math.Rectangle;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameplayProfile;
import java.util.function.Consumer;

public final class RaidenXGame extends ApplicationAdapter {
    private static final double STEP = 1.0 / 60.0;
    private static final int MAX_UI_STEPS = 8;
    // Frames on each original wave timeline where sctrl2 starts the boss track.
    private static final int[] BOSS_MUSIC_FRAME = {97, 88, 141, 105, 197, 194, 87, 169};

    enum Screen { TITLE, STARTUP, MENU, SETTINGS, LOAD, MENU_LAUNCH, RUN, PAUSED, LOST, STAGE_CLEAR, ENDING }

    enum Action {
        NONE, START, NEW_GAME, HIGH_SCORES, PREVIOUS_BOARD, NEXT_BOARD, SAVE_SCORE, CLOSE_SCORES, PAUSE, RESUME, RETRY, MENU,
        RAIDAR, CRAZY_MONKEY, RAIDEN_FAQ, MOSS, NEXT_MISSION
    }

    private static final Action[] ENDING_ACTIONS = {
            Action.RAIDAR, Action.CRAZY_MONKEY, Action.RAIDEN_FAQ, Action.MOSS, Action.NEXT_MISSION
    };

    private final boolean touch;
    private final Consumer<Boolean> saveKeyboard;
    private final ViewportLayout layout = new ViewportLayout();
    private final GameSimulation simulation = new GameSimulation();
    private final SimulationClock simulationClock = new SimulationClock();
    private final TitleAnimation titleAnimation = new TitleAnimation();
    private final SponsorStarfield sponsorStars = new SponsorStarfield();
    private final SaveMenuNavigation saveNavigation = new SaveMenuNavigation();
    private GameAssets assets;
    private GameInput input;
    private GameRenderer renderer;
    private Preferences settings;
    private CheckpointStore checkpoints;
    HighScores scores;
    private OriginalMenuNavigation menuNavigation;
    private PauseMenuNavigation pauseNavigation;
    private MenuLaunchSequence menuLaunch;
    private final String[] checkpointLabels = new String[CheckpointStore.SLOT_COUNT];
    private Music currentMusic;
    private GameSimulation.Difficulty difficulty;
    private Screen screen = Screen.TITLE;
    private boolean sound;
    private Consumer<Boolean> audioEnabled = enabled -> {};
    private boolean windowActive = true;
    private boolean audioFocus = true;
    // The Android UI thread saves this immutable value without waiting on the GL thread.
    private volatile String recovery;
    private int selection;
    private int endingConfirmKey = -1;
    private boolean pauseOpening;
    private boolean resultsContinuePending;
    private int saveKeyboardInset;
    private boolean bossMusicStarted;
    private boolean pendingStageMusic;
    private double pendingTitleTime;
    private double volumeRepeatTime;
    private boolean discardFrameElapsed;
    private float startupElapsed;
    private int startupFrame;
    private boolean startupMusicStarted;
    private int gameOverTick;

    public RaidenXGame(boolean touch) {
        this(touch, visible -> Gdx.input.setOnscreenKeyboardVisible(visible));
    }

    RaidenXGame(boolean touch, Consumer<Boolean> saveKeyboard) {
        this.touch = touch;
        this.saveKeyboard = saveKeyboard;
    }

    @Override
    public void create() {
        settings = Gdx.app.getPreferences("raidenx-settings-v1");
        scores = new HighScores(Gdx.app.getPreferences(HighScores.FILE));
        checkpoints = new CheckpointStore(Gdx.app.getPreferences("raidenx-checkpoints"));
        difficulty = difficultyFrom(settings.getString("difficulty", "NORMAL"));
        int volume = settings.getInteger("volume", settings.getBoolean("sound", true) ? 100 : 0);
        menuNavigation = new OriginalMenuNavigation(difficulty, qualityFrom(settings.getString("quality", "LOW")),
                Math.max(0, Math.min(100, volume)));
        pauseNavigation = new PauseMenuNavigation(menuNavigation.quality(), menuNavigation.volume());
        sound = menuNavigation.volume() > 0;
        audioEnabled.accept(sound);
        assets = new GameAssets();
        input = new GameInput(this, layout);
        renderer = new GameRenderer(layout, assets, touch, sponsorStars, scores);
        resetTitleAnimation();
        if (!assets.continuousMenu && assets.titleMusic != null) {
            assets.titleMusic.setOnCompletionListener(music -> {
                if (screen == Screen.STARTUP && music == currentMusic) {
                    enterMenu();
                }
            });
        }
        if (assets.menuMusic != null && assets.menuReprise != null) {
            assets.menuMusic.setOnCompletionListener(music -> continueTrack(music, assets.menuReprise));
            assets.menuReprise.setOnCompletionListener(music -> continueTrack(music, assets.menuMusic));
        }
        // SoundPool needs the launch cue ready even when Load goes straight to the mosaic.
        assets.menuLaunch();
        if (assets.stageOneBoss != null && assets.stageOneBossLoop != null) {
            assets.stageOneBoss.setOnCompletionListener(music -> continueTrack(music, assets.stageOneBossLoop));
        }
        Gdx.input.setInputProcessor(input);
        Gdx.input.setCatchKey(Keys.BACK, true);
        resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        CheckpointStore.Checkpoint checkpoint = CheckpointStore.decode(recovery);
        if (checkpoint == null) {
            selectMusic(assets.titleIdleLoop);
        } else {
            loadProgress(checkpoint);
            if (checkpoint.stage == 9) enterEnding();
            else enterRun();
            lostFocus(); // Never start a restored stage behind a lock screen.
        }
    }

    private static GameSimulation.Difficulty difficultyFrom(String value) {
        for (GameSimulation.Difficulty candidate : GameSimulation.Difficulty.values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        return GameSimulation.Difficulty.NORMAL;
    }

    private static OriginalMenuNavigation.Quality qualityFrom(String value) {
        for (OriginalMenuNavigation.Quality candidate : OriginalMenuNavigation.Quality.values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        return OriginalMenuNavigation.Quality.LOW;
    }

    @Override
    public void resize(int width, int height) {
        if (width == 0 || height == 0) {
            return;
        }
        layout.resize(width, height, Gdx.graphics.getDensity(), touch,
                Gdx.graphics.getSafeInsetLeft(), Gdx.graphics.getSafeInsetTop(),
                Gdx.graphics.getSafeInsetRight(), Gdx.graphics.getSafeInsetBottom());
        if (touch && layout.scale > 0) simulation.setPortraitFlightBounds(layout.flightTop(), layout.flightBottom());
        updateSaveViewport();
        renderer.resize(width, height);
    }

    @Override
    public void render() {
        float elapsed = discardFrameElapsed || !windowActive ? 0 : Gdx.graphics.getDeltaTime();
        repeatVolumeAdjustment(elapsed);
        if (screen == Screen.MENU_LAUNCH) {
            advanceMenuLaunch(elapsed);
        } else if (advancesSimulation()) {
            step(elapsed);
        } else if (screen == Screen.TITLE) {
            stepTitle(elapsed);
        }
        startupFrame = screen == Screen.STARTUP ? advanceStartup(elapsed) : 0;
        if (screen == Screen.STARTUP) {
            if (StartupArtwork.isTitleFade(startupFrame)) stepTitle(elapsed);
            StartupArtwork startup = assets.startup();
            if (startup.showsStarfield(startupFrame)) sponsorStars.showTick(startup.starfieldTick(startupElapsed));
        }
        long drawStart = GameplayProfile.begin();
        renderer.draw(screen, simulation, input, selection, checkpointLabels,
                menuSourceFrame(), menuNavigation, startupFrame, titleAnimation, pauseNavigation, saveNavigation,
                gameOverTick, menuLaunch, pauseOpening);
        GameplayProfile.end(GameplayProfile.Phase.DRAW, drawStart);
        discardFrameElapsed = false;
    }

    boolean rankingAvailable() {
        return screen == Screen.LOST && gameOverTick >= assets.gameOver().rankingTick;
    }

    private void advanceGameOver() {
        GameOverArtwork art = assets.gameOver();
        gameOverTick++;
        if (gameOverTick == art.announcementTick) {
            play(art.cue);
        }
        if (gameOverTick == art.rankingTick) {
            if (scores.newRecord()) play(assets.pickupSound);
            selectMusic(assets.titleIdleLoop);
        }
    }

    private void resetTitleAnimation() {
        StartScreenArtwork title = assets.startScreen();
        if (touch) titleAnimation.resetPortrait(System.nanoTime(), title.planeX, title.planeY);
        else titleAnimation.reset(title.planeX, title.planeY);
    }

    private void stepTitle(float elapsed) {
        pendingTitleTime += Math.min(elapsed, STEP * MAX_UI_STEPS);
        while (pendingTitleTime >= STEP) {
            pendingTitleTime -= STEP;
            titleAnimation.tick();
            if (sound && titleAnimation.laserHit && assets.enemyFireSound != null && gain() > 0) {
                assets.enemyFireSound.play(0.56f * gain());
            }
            if (sound && titleAnimation.missileHit && assets.titleMissileHit != null && gain() > 0) {
                assets.titleMissileHit.play(0.58f * gain());
            }
        }
    }

    int menuSourceFrame() {
        if (!usesOriginalMenu()) {
            return 0;
        }
        MenuArtwork menu = assets.animatedMenu();
        if (assets.continuousMenu && currentMusic == assets.titleMusic) {
            return menu.cycleFrameAt(currentMusic.getPosition());
        }
        return currentMusic == null ? 1 : menu.frameAt(currentMusic.getPosition(), currentMusic == assets.menuReprise);
    }

    int displayedMenuSourceFrame() {
        return usesOriginalMenu() ? assets.animatedMenu().scenery.displayedFrame() : 0;
    }

    private int advanceStartup(float elapsed) {
        StartupArtwork startup = assets.startup();
        startupElapsed += elapsed;
        if (startupElapsed < startup.secondsBeforeMusic) {
            return startup.frameBeforeMusic(startupElapsed);
        }
        if (!startupMusicStarted) {
            startupMusicStarted = true;
            selectMusic(assets.titleMusic);
        }
        float musicElapsed = startupElapsed - startup.secondsBeforeMusic;
        float position = currentMusic == null ? musicElapsed : currentMusic.getPosition();
        if ((assets.continuousMenu && position >= startup.musicDuration)
                || musicElapsed > startup.musicDuration + 0.25f) {
            enterMenu();
            return 0;
        }
        return startup.frameWithMusic(position);
    }

    private void step(float elapsed) {
        for (int ticks = simulationClock.advance(elapsed); ticks > 0 && advancesSimulation(); ticks--) {
            int previousStage = simulation.stageNumber();
            long tickStart = GameplayProfile.begin();
            simulation.tick(input.sample());
            GameplayProfile.end(GameplayProfile.Phase.SIMULATION, tickStart);
            if (screen == Screen.LOST) {
                renderer.acceptGameOverEvents(simulation, gain());
                advanceGameOver();
                continue;
            }
            if (screen == Screen.STAGE_CLEAR) {
                renderer.acceptEvents(simulation, gain());
                if (simulation.events().contains(GameSimulation.Event.RESULTS_READY)) rememberStage(previousStage + 1);
                if (simulation.phase() == GameSimulation.Phase.GAME_OVER) {
                    changeScreen(Screen.LOST);
                    break;
                }
                continue;
            }
            if (simulation.stageNumber() != previousStage) {
                enterRun(true);
                break;
            }
            renderer.acceptEvents(simulation, gain());
            if (screen == Screen.RUN) {
                if (pendingStageMusic && simulation.controlsEnabled()) {
                    startStageMusic();
                }
                detectBossMusic();
            }
            if (simulation.phase() == GameSimulation.Phase.GAME_OVER) {
                changeScreen(Screen.LOST);
                break;
            } else if (simulation.phase() == GameSimulation.Phase.STAGE_CLEAR) {
                saveNavigation.reset(true);
                readSlotLabels();
                changeScreen(Screen.STAGE_CLEAR);
                assets.prepareStage(simulation.stageNumber() + 1);
                break;
            }
        }
    }

    private boolean advancesSimulation() {
        return shouldStep() || screen == Screen.STAGE_CLEAR || screen == Screen.LOST && !rankingAvailable();
    }

    private boolean shouldStep() {
        return screen == Screen.RUN || (screen == Screen.ENDING && !simulation.endingContinueAvailable());
    }

    private void detectBossMusic() {
        if (bossMusicStarted || simulation.phase() == GameSimulation.Phase.TAKEOFF) {
            return;
        }
        int bossFrame = BOSS_MUSIC_FRAME[simulation.stageNumber() - 1];
        if (simulation.stageFrame() >= bossFrame) {
            bossMusicStarted = true;
            if (assets.stageOneBoss != null) selectMusic(assets.stageOneBoss);
        }
    }

    boolean isPlaying() {
        return screen == Screen.RUN;
    }

    Screen screen() {
        return screen;
    }

    ViewportLayout viewport() {
        return layout;
    }

    GameSimulation session() {
        return simulation;
    }

    boolean hasTouchControls() {
        return touch && isPlaying() && simulation.phase() != GameSimulation.Phase.TAKEOFF;
    }

    private boolean usesOriginalMenu() {
        return screen == Screen.MENU || screen == Screen.SETTINGS || screen == Screen.LOAD;
    }

    HighScores.Page scorePage() {
        return scores == null ? HighScores.Page.CLOSED : scores.page();
    }

    Enum<?> originalMenuPanel() {
        if (scorePage() != HighScores.Page.CLOSED) return null;
        if (screen == Screen.PAUSED) return pauseOpening ? null : pauseNavigation.page();
        if (screen == Screen.STAGE_CLEAR) {
            return simulation.stageResultsReady() && !resultsContinuePending ? saveNavigation.page() : null;
        }
        return usesOriginalMenu() ? menuNavigation.page() : null;
    }

    int originalMenuRowAt(int x, int y) {
        if (originalMenuPanel() == null) return -1;
        boolean paused = screen == Screen.PAUSED;
        boolean results = screen == Screen.STAGE_CLEAR;
        Rectangle area = paused || results ? layout.stage : layout.menu;
        if (!area.contains(x, y)) return -1;
        float worldX = (x - area.x) * ViewportLayout.WORLD_WIDTH / area.width;
        float worldY = (y - area.y) * ViewportLayout.WORLD_HEIGHT / area.height;
        if (results) return saveNavigation.rowAt(worldX, worldY);
        return paused ? pauseNavigation.rowAt(worldX, worldY) : menuNavigation.rowAt(worldX, worldY);
    }

    void confirmOriginalMenuAt(int x, int y) {
        int row = originalMenuRowAt(x, y);
        if (row < 0) return;
        if (screen == Screen.STAGE_CLEAR) {
            if (saveNavigation.page() != SaveMenuNavigation.Page.INITIALS) {
                play(saveNavigation.backsOutOnConfirm(row) ? assets.menuBackSound : assets.confirmSound);
            }
            Rectangle area = layout.stage;
            activateSaveChoice(saveNavigation.tap((x - area.x) * ViewportLayout.WORLD_WIDTH / area.width,
                    (y - area.y) * ViewportLayout.WORLD_HEIGHT / area.height, this::slotOccupied));
        } else if (screen == Screen.PAUSED) {
            playPauseConfirm(row);
            activatePauseChoice(pauseNavigation.confirmAt(row));
        } else if (usesOriginalMenu()) {
            playMainConfirm(row);
            activateOriginalMenu(menuNavigation.confirmAt(row));
        }
    }

    boolean beginVolumeDrag(int row, int x) {
        boolean paused = screen == Screen.PAUSED;
        float worldX = menuX(paused ? layout.stage : layout.menu, x);
        boolean slider = paused ? pauseNavigation.sliderAt(row, worldX)
                : usesOriginalMenu() && menuNavigation.sliderAt(row, worldX);
        if (slider) dragVolume(x);
        return slider;
    }

    void dragVolume(int x) {
        if (screen == Screen.PAUSED && pauseNavigation.page() == PauseMenuNavigation.Page.VOLUME) {
            pauseNavigation.setVolumeAt(menuX(layout.stage, x));
            applyPauseSettings(false);
        } else if (usesOriginalMenu() && menuNavigation.page() == OriginalMenuNavigation.Page.VOLUME) {
            menuNavigation.setVolumeAt(menuX(layout.menu, x));
            applyMenuSettings(false);
        }
    }

    private static float menuX(Rectangle area, int x) {
        return (x - area.x) * ViewportLayout.WORLD_WIDTH / area.width;
    }

    private boolean adjustsVolume() {
        return screen == Screen.PAUSED ? pauseNavigation.adjustsVolume()
                : usesOriginalMenu() && menuNavigation.adjustsVolume();
    }

    private void adjustVolume(boolean left, boolean right) {
        int previous = menuNavigation.volume();
        if (screen == Screen.PAUSED) {
            if (left) pauseNavigation.adjust(-1);
            if (right) pauseNavigation.adjust(1);
            if (pauseNavigation.volume() != previous) applyPauseSettings(false);
        } else {
            if (left) menuNavigation.adjust(-1);
            if (right) menuNavigation.adjust(1);
            if (menuNavigation.volume() != previous) applyMenuSettings(false);
        }
    }

    private void repeatVolumeAdjustment(float elapsed) {
        boolean left = input.keyHeld(Keys.LEFT);
        boolean right = input.keyHeld(Keys.RIGHT);
        if (!adjustsVolume() || (!left && !right)) {
            volumeRepeatTime = 0;
            return;
        }
        volumeRepeatTime += Math.min(elapsed, STEP * MAX_UI_STEPS);
        while (volumeRepeatTime >= STEP) {
            volumeRepeatTime -= STEP;
            adjustVolume(left, right);
        }
    }

    Action actionAt(int x, int y) {
        if (scorePage() != HighScores.Page.CLOSED) {
            Rectangle bounds = scorePage() == HighScores.Page.NAME ? layout.stage : layout.menu;
            float sx = menuX(bounds, x);
            float sy = (y - bounds.y) * ViewportLayout.WORLD_HEIGHT / bounds.height;
            if (scorePage() == HighScores.Page.NAME) {
                if (sy >= 211 && sy < 260 && sx >= 42 && sx < 258) {
                    return sx < 150 ? Action.CLOSE_SCORES : Action.SAVE_SCORE;
                }
                return Action.NONE;
            }
            if (sy >= 35 && sy < 74 && sx >= 40 && sx <= 260) {
                return sx < 150 ? Action.PREVIOUS_BOARD : Action.NEXT_BOARD;
            }
            return sy >= 302 && sy <= 350 && sx >= 80 && sx <= 220 ? Action.CLOSE_SCORES : Action.NONE;
        }
        if (rankingAvailable()) {
            float sx = menuX(layout.stage, x);
            float sy = (y - layout.stage.y) / layout.scale;
            if (sx > 22 && sx < 278 && (Math.abs(sy - layout.scoreButtonY()) <= 16 || Math.abs(sy - 155) < 10)) {
                return Action.HIGH_SCORES;
            }
        }
        if (screen == Screen.RUN || (screen == Screen.ENDING && !simulation.endingContinueAvailable())) {
            return touch && layout.pause.contains(x, y) ? Action.PAUSE : Action.NONE;
        }
        if (screen == Screen.PAUSED || screen == Screen.STAGE_CLEAR) {
            return Action.NONE;
        }
        Rectangle area = isRunScreen() ? layout.stage : layout.menu;
        boolean launchConfirm = screen == Screen.MENU_LAUNCH && menuLaunch.confirmFrame() > 0;
        if (usesOriginalMenu() || launchConfirm) {
            return layout.menuCredit.contains(x, y) ? Action.RAIDAR : Action.NONE;
        }
        if (!area.contains(x, y)) {
            return Action.NONE;
        }
        float localX = menuX(area, x);
        float localY = (y - area.y) * ViewportLayout.WORLD_HEIGHT / area.height;
        boolean ranking = screen == Screen.LOST && rankingAvailable();
        boolean titleFade = screen == Screen.STARTUP && StartupArtwork.isTitleFade(startupFrame);
        if (screen == Screen.TITLE || ranking || titleFade) {
            if (MenuButtonArtwork.PORTAL_HIT.contains(localX, localY)
                    || ranking && MenuButtonArtwork.RANKING_PROMO_HIT.contains(localX, localY)) {
                return Action.CRAZY_MONKEY;
            }
            if (MenuButtonArtwork.CREDIT_HIT.contains(localX, localY)) return Action.RAIDAR;
        }
        if (screen == Screen.STARTUP && startupFrame >= 136 && startupFrame < 350
                && MenuButtonArtwork.SPONSOR_HIT.contains(localX, localY)) {
            return Action.CRAZY_MONKEY;
        }
        if (screen == Screen.ENDING) {
            int option = CampaignEndingArtwork.optionAt(localX, localY);
            return option >= 0 ? ENDING_ACTIONS[option] : Action.NONE;
        }
        if (screen == Screen.TITLE) {
            return assets.startScreen().startHit.contains(localX, localY) ? Action.START : Action.NONE;
        }
        if (screen == Screen.LOST) {
            return ranking && assets.gameOver().retryHit.contains(localX, localY) ? Action.RETRY : Action.NONE;
        }
        return Action.NONE;
    }

    void onKey(int key) {
        boolean confirm = key == Keys.ENTER || key == Keys.SPACE;
        if (confirm && !isEnteringSaveName() && input.keyHeld(key == Keys.ENTER ? Keys.SPACE : Keys.ENTER)) return;
        if (key == Keys.ESCAPE) {
            back();
            return;
        }
        if (input.blocksMenuKey(key)) return;
        if (scorePage() == HighScores.Page.NAME) {
            if (key == Keys.BACKSPACE) typeInitial('\b');
            if (key == Keys.ENTER) activate(Action.SAVE_SCORE);
            return;
        }
        if (scorePage() == HighScores.Page.TABLE) {
            if (key == Keys.LEFT) activate(Action.PREVIOUS_BOARD);
            if (key == Keys.RIGHT) activate(Action.NEXT_BOARD);
            if (confirm) activate(Action.CLOSE_SCORES);
            return;
        }
        if (rankingAvailable() && confirm) {
            activate(Action.HIGH_SCORES);
            return;
        }
        if (confirm && shouldStep()) {
            if (simulation.phase() == GameSimulation.Phase.PLAYING || screen == Screen.ENDING) {
                activate(Action.PAUSE);
                pauseOpening = true;
            }
            return;
        }
        if ((key == Keys.LEFT || key == Keys.RIGHT) && adjustsVolume()) {
            adjustVolume(input.keyHeld(Keys.LEFT), input.keyHeld(Keys.RIGHT));
            return;
        }
        if (screen == Screen.PAUSED) {
            if (pauseOpening) return;
            if (key == Keys.UP || key == Keys.DOWN) {
                pauseNavigation.move(key == Keys.UP ? -1 : 1);
                playMenuMove();
            } else if (confirm) {
                input.latchMenuKeys();
                playPauseConfirm(pauseNavigation.selection());
                activatePauseChoice(pauseNavigation.confirm());
            }
            return;
        }
        if (screen == Screen.STAGE_CLEAR) {
            if (!simulation.stageResultsReady() || resultsContinuePending) return;
            if (key == Keys.UP || key == Keys.DOWN) {
                if (saveNavigation.move(key == Keys.UP ? -1 : 1)) playMenuMove();
            } else if (key == Keys.LEFT || key == Keys.RIGHT) {
                if (saveNavigation.adjust(key == Keys.LEFT ? -1 : 1)) playMenuMove();
            } else if (key == Keys.ENTER || (key == Keys.SPACE && saveNavigation.page() != SaveMenuNavigation.Page.INITIALS)) {
                if (saveNavigation.page() != SaveMenuNavigation.Page.INITIALS) {
                    input.latchMenuKeys();
                    play(saveNavigation.backsOutOnConfirm(saveNavigation.selection()) ? assets.menuBackSound : assets.confirmSound);
                }
                if (saveNavigation.continuesOnConfirm()) {
                    resultsContinuePending = true;
                } else {
                    activateSaveChoice(saveNavigation.confirm(this::slotOccupied));
                }
            } else if (key == Keys.BACKSPACE) {
                if (saveNavigation.backspace()) {
                    play(assets.menuBackSound);
                    if (saveNavigation.page() != SaveMenuNavigation.Page.INITIALS) hideSaveKeyboard();
                }
            }
            return;
        }
        if (usesOriginalMenu()) {
            if (key == Keys.UP || key == Keys.DOWN) {
                menuNavigation.move(key == Keys.UP ? -1 : 1);
                playMenuMove();
            } else if (key == Keys.LEFT || key == Keys.RIGHT) {
                int selection = menuNavigation.selection();
                menuNavigation.adjust(key == Keys.LEFT ? -1 : 1);
                if (menuNavigation.selection() != selection) playMenuMove();
            } else if (key == Keys.SPACE || key == Keys.ENTER) {
                input.latchMenuKeys();
                playMainConfirm(menuNavigation.selection());
                activateOriginalMenu(menuNavigation.confirm());
            }
            return;
        }
        if (endingConfirmKey != -1) return;
        Action[] actions = actions();
        if (actions.length == 0) {
            return;
        }
        if (key == Keys.UP || key == Keys.DOWN) {
            if (screen == Screen.ENDING) playMenuMove();
            selection = Math.max(0, Math.min(actions.length - 1, selection + (key == Keys.UP ? -1 : 1)));
        } else if (key == Keys.SPACE || key == Keys.ENTER) {
            if (screen == Screen.ENDING) input.latchMenuKeys();
            Action selected = actions[selection];
            if (selected == Action.NEXT_MISSION) {
                play(assets.confirmSound);
                endingConfirmKey = key;
            } else {
                activate(selected);
            }
        }
    }

    MenuKeyGate.Group menuKeyGroup() {
        if (scorePage() != HighScores.Page.CLOSED) return MenuKeyGate.Group.NONE;
        if (usesOriginalMenu()) {
            OriginalMenuNavigation.Page page = menuNavigation.page();
            return page == OriginalMenuNavigation.Page.SETTINGS || page == OriginalMenuNavigation.Page.LOAD
                    ? MenuKeyGate.Group.ALL : MenuKeyGate.Group.VERTICAL;
        }
        if (screen == Screen.PAUSED || (screen == Screen.ENDING && simulation.endingContinueAvailable())) {
            return MenuKeyGate.Group.VERTICAL;
        }
        if (screen == Screen.STAGE_CLEAR && simulation.stageResultsReady()) {
            switch (saveNavigation.page()) {
                case SLOTS: return MenuKeyGate.Group.ALL;
                case RESULTS: case OVERWRITE: return MenuKeyGate.Group.HORIZONTAL;
                default: break;
            }
        }
        return MenuKeyGate.Group.NONE;
    }

    private void playMenuMove() {
        input.latchMenuKeys();
        play(assets.menuMoveSound);
    }

    boolean isEnteringSaveName() {
        return scorePage() == HighScores.Page.NAME
                || screen == Screen.STAGE_CLEAR && saveNavigation.page() == SaveMenuNavigation.Page.INITIALS;
    }

    boolean typeInitial(char character) {
        if (!isEnteringSaveName()) return false;
        if (scorePage() == HighScores.Page.NAME) {
            if (character == '\n' || character == '\r') activate(Action.SAVE_SCORE);
            else if (scores.type(character)) play(assets.menuTypeSound);
            return true;
        }
        if (character == '\n' || character == '\r') {
            activateSaveChoice(saveNavigation.confirm(this::slotOccupied));
        } else if (saveNavigation.type(character)) {
            play(assets.menuTypeSound);
        }
        return true;
    }

    private boolean slotOccupied(int slot) {
        return checkpoints.read(slot) != null;
    }

    private void activateSaveChoice(SaveMenuNavigation.Choice choice) {
        switch (choice) {
            case CONTINUE:
                advanceAfterResults();
                break;
            case SAVE:
                hideSaveKeyboard();
                writeCheckpoint();
                play(assets.stageClear().saveComplete);
                break;
            case EDIT_INITIALS:
                if (touch) saveKeyboard.accept(true);
                break;
            case NONE:
                break;
        }
    }

    private void hideSaveKeyboard() {
        if (touch) {
            updateSaveKeyboardInset(0);
            saveKeyboard.accept(false);
        }
    }

    void updateGestureInsets(int left, int right, int bottom) {
        if (layout.setGestureInsets(left, right, bottom)) {
            resize(Gdx.graphics.getWidth(), Gdx.graphics.getHeight());
        }
    }

    void updateSaveKeyboardInset(int inset) {
        saveKeyboardInset = inset;
        updateSaveViewport();
    }

    private void updateSaveViewport() {
        layout.fitSaveStageAboveKeyboard(Gdx.graphics.getHeight(), isEnteringSaveName() ? saveKeyboardInset : 0);
    }

    private void activatePauseChoice(PauseMenuNavigation.Choice choice) {
        applyPauseSettings(true);
        switch (choice) {
            case RESUME:
                activate(Action.RESUME);
                break;
            case MAIN_MENU:
                beginStartup(36);
                break;
            case RESTART:
                simulation.start(simulation.difficulty());
                beginMenuLaunch(new MenuLaunchSequence(0), assets.confirmSound);
                break;
            case SPONSOR:
                Gdx.net.openURI("http://www.crazymonkeygames.com");
                break;
            case NONE:
                break;
        }
    }

    private void playPauseConfirm(int row) {
        PauseMenuNavigation.Page page = pauseNavigation.page();
        if (row != 0 || (page != PauseMenuNavigation.Page.MENU && page != PauseMenuNavigation.Page.RESTART)) {
            play(pauseNavigation.backsOutOnConfirm(row) ? assets.menuBackSound : assets.confirmSound);
        }
    }

    private void applyPauseSettings(boolean persist) {
        menuNavigation.setPreferences(menuNavigation.difficulty(), pauseNavigation.quality(), pauseNavigation.volume());
        applyMenuSettings(persist);
    }

    private void playMainConfirm(int row) {
        if (menuNavigation.backsOutOnConfirm(row)) {
            play(assets.menuBackSound);
        } else if (menuNavigation.page() != OriginalMenuNavigation.Page.LOAD
                && (menuNavigation.page() != OriginalMenuNavigation.Page.MENU || row != 0)) {
            play(assets.confirmSound);
        }
    }

    private void activateOriginalMenu(OriginalMenuNavigation.Choice choice) {
        applyMenuSettings(true);
        switch (choice) {
            case HIGH_SCORES:
                scores.browse(difficulty);
                return;
            case NEW_GAME:
                MenuLaunchSequence launch = MenuLaunchSequence.newGame(displayedMenuSourceFrame(), menuSourceFrame());
                simulation.start(difficulty, launch.grantsBombBonus());
                beginMenuLaunch(launch, assets.menuLaunch().cue);
                return;
            case LOAD_SLOT:
                chooseSlot(menuNavigation.selection());
                return;
            case SPONSOR:
                Gdx.net.openURI("http://www.crazymonkeygames.com");
                return;
            case TITLE:
                changeScreen(Screen.TITLE);
                selectMusic(assets.titleIdleLoop);
                assets.releaseMenuPage();
                resetTitleAnimation();
                return;
            default:
                break;
        }
        Screen next = Screen.SETTINGS;
        if (menuNavigation.page() == OriginalMenuNavigation.Page.MENU) {
            next = Screen.MENU;
        } else if (menuNavigation.page() == OriginalMenuNavigation.Page.LOAD) {
            if (screen != Screen.LOAD) {
                readSlotLabels();
            }
            next = Screen.LOAD;
        }
        if (screen != next) {
            changeScreen(next);
        }
    }

    private void applyMenuSettings(boolean persist) {
        difficulty = menuNavigation.difficulty();
        boolean enabled = menuNavigation.volume() > 0;
        if (sound != enabled) {
            sound = enabled;
            audioEnabled.accept(enabled);
        }
        if (persist && (!difficulty.name().equals(settings.getString("difficulty", "NORMAL"))
                || !menuNavigation.quality().name().equals(settings.getString("quality", "LOW"))
                || menuNavigation.volume() != settings.getInteger("volume", settings.getBoolean("sound", true) ? 100 : 0))) {
            settings.putString("difficulty", difficulty.name());
            settings.putString("quality", menuNavigation.quality().name());
            settings.putInteger("volume", menuNavigation.volume());
            settings.flush();
        }
        updateMusic();
    }

    void onKeyReleased(int key) {
        if ((key != Keys.ENTER && key != Keys.SPACE) || input.keyHeld(Keys.ENTER) || input.keyHeld(Keys.SPACE)) return;
        pauseOpening = false;
        if (resultsContinuePending) {
            resultsContinuePending = false;
            if (screen == Screen.STAGE_CLEAR && saveNavigation.continuesOnConfirm()) {
                activateSaveChoice(saveNavigation.confirm(this::slotOccupied));
            }
        }
        if (endingConfirmKey != -1) {
            endingConfirmKey = -1;
            if (screen == Screen.ENDING && ENDING_ACTIONS[selection] == Action.NEXT_MISSION) {
                continueMission();
            }
        }
    }

    void activate(Action action) {
        if (action == Action.RESUME) {
            play(assets.pauseSound);
        } else if (screen == Screen.ENDING && action != Action.NONE) {
            play(assets.confirmSound);
        }
        switch (action) {
            case HIGH_SCORES:
                scores.openResult();
                play(assets.confirmSound);
                if (touch && isEnteringSaveName()) saveKeyboard.accept(true);
                break;
            case PREVIOUS_BOARD:
            case NEXT_BOARD:
                scores.cycle(action == Action.NEXT_BOARD ? 1 : -1);
                play(assets.menuMoveSound);
                break;
            case SAVE_SCORE:
            case CLOSE_SCORES:
                if (scorePage() == HighScores.Page.NAME) {
                    scores.finishName(action == Action.SAVE_SCORE);
                    hideSaveKeyboard();
                } else {
                    scores.close();
                }
                play(action == Action.SAVE_SCORE ? assets.confirmSound : assets.menuBackSound);
                break;
            case START:
                beginStartupFromButton(assets.startup().firstFrame);
                break;
            case MENU:
                enterMenu();
                break;
            case NEW_GAME:
                simulation.start(difficulty);
                enterRun();
                break;
            case RETRY:
                beginStartupFromButton(36);
                break;
            case RAIDAR:
                Gdx.net.openURI("http://www.raidar.co.nr");
                break;
            case CRAZY_MONKEY:
                Gdx.net.openURI("http://www.crazymonkeygames.com");
                break;
            case RAIDEN_FAQ:
                Gdx.net.openURI("http://faqs.neoseeker.com/Games/Playstation/raiden_2.txt");
                break;
            case MOSS:
                Gdx.net.openURI("http://www.mossjp.co.jp/raiden/raiden.htm");
                break;
            case NEXT_MISSION:
                continueMission();
                break;
            case PAUSE:
                pauseNavigation.reset(menuNavigation.quality(), menuNavigation.volume());
                changeScreen(Screen.PAUSED);
                updateMusic();
                break;
            case RESUME:
                changeScreen(simulation.phase() == GameSimulation.Phase.ENDING ? Screen.ENDING : Screen.RUN);
                updateMusic();
                break;
            case NONE:
                break;
        }
    }

    private void continueMission() {
        if (simulation.continueCampaign()) {
            enterRun();
        }
    }

    public void back() {
        if (scorePage() != HighScores.Page.CLOSED) {
            activate(Action.CLOSE_SCORES);
            return;
        }
        if (usesOriginalMenu()) {
            play(assets.menuBackSound);
            activateOriginalMenu(menuNavigation.back());
            return;
        }
        switch (screen) {
            case RUN:
                activate(Action.PAUSE);
                break;
            case ENDING:
                activate(simulation.endingContinueAvailable() ? Action.MENU : Action.PAUSE);
                break;
            case PAUSED:
                if (pauseNavigation.page() != PauseMenuNavigation.Page.MENU) play(assets.menuBackSound);
                activatePauseChoice(pauseNavigation.back());
                break;
            case STARTUP:
                break;
            case LOST:
                activate(Action.MENU);
                break;
            case STAGE_CLEAR:
                if (!simulation.stageResultsReady()) break;
                if (saveNavigation.page() == SaveMenuNavigation.Page.RESULTS) {
                    activate(Action.MENU);
                } else {
                    if (saveNavigation.page() == SaveMenuNavigation.Page.INITIALS) hideSaveKeyboard();
                    saveNavigation.back();
                    play(assets.menuBackSound);
                }
                break;
            case TITLE:
                Gdx.app.exit();
                break;
        }
    }

    private void enterMenu() {
        assets.clearStagePreparation();
        menuNavigation.enterMainMenu();
        changeScreen(Screen.MENU);
        // Keep the intro player running across the screen change. Direct entry skips the intro.
        if (assets.continuousMenu) {
            if (currentMusic != assets.titleMusic) {
                assets.titleMusic.setPosition(assets.animatedMenu().mainStartSeconds());
                selectMusic(assets.titleMusic);
            }
        } else {
            selectMusic(assets.menuMusic);
        }
        assets.releaseStartupPage();
        assets.releaseTakeoffPage();
        assets.releaseCampaignEnding();
        assets.releaseBasaltCity();
        assets.releaseFactoryBoss();
        assets.releaseAsteroidBoss();
        assets.releaseBattleshipBoss();
        assets.releaseRaidenHqBoss();
        assets.releaseRockyHarbour();
    }

    private void beginStartupFromButton(int firstFrame) {
        beginStartup(firstFrame);
        // Root frames 6 (Start) and 398 (Try Again) both emit these sounds.
        play(assets.startupEnemyShot);
        play(assets.startupBurst);
    }

    private void beginStartup(int firstFrame) {
        startupElapsed = (firstFrame - assets.startup().firstFrame) / 60f;
        startupFrame = firstFrame;
        startupMusicStarted = false;
        sponsorStars.reset();
        changeScreen(Screen.STARTUP);
        assets.releaseStartButton();
        assets.releaseBasaltCity();
        assets.releaseFactoryBoss();
        assets.releaseAsteroidBoss();
        assets.releaseBattleshipBoss();
        assets.releaseRaidenHqBoss();
        assets.releaseRockyHarbour();
        selectMusic(null);
    }

    private void beginMenuLaunch(MenuLaunchSequence launch, Sound cue) {
        if (simulation.phase() != GameSimulation.Phase.ENDING) assets.prepareStage(simulation.stageNumber());
        rememberStage(simulation.phase() == GameSimulation.Phase.ENDING ? 9 : simulation.stageNumber());
        menuLaunch = launch;
        changeScreen(Screen.MENU_LAUNCH);
        selectMusic(null);
        if (launch.sceneryFrame() == 0) assets.releaseMenuPage();
        play(cue);
    }

    private void advanceMenuLaunch(float seconds) {
        boolean hadScenery = menuLaunch.confirmFrame() > 0;
        if (menuLaunch.advance(seconds)) {
            menuLaunch = null;
            assets.releaseMenuLaunchPages();
            if (simulation.phase() == GameSimulation.Phase.ENDING) {
                enterEnding();
            } else {
                enterRun();
                if (simulation.stageNumber() != 1) renderer.openCheckpointDoors();
            }
        } else if (hadScenery && menuLaunch.mosaicFrame() > 0) {
            assets.releaseMenuPage();
            assets.releaseMenuLaunchPages();
        }
    }

    private void enterRun() {
        enterRun(false);
    }

    private void enterRun(boolean keepShipDestructions) {
        assets.prepareStage(simulation.stageNumber());
        rememberStage(simulation.stageNumber());
        renderer.resetEffects(keepShipDestructions);
        // SoundPool loads asynchronously. Prepare the first results cue during stage entry.
        assets.stageClear();
        assets.shipDestruction();
        if (simulation.stageNumber() == 2) assets.basaltCity();
        else assets.releaseBasaltCity();
        if (simulation.stageNumber() == 3) assets.rockyHarbour();
        else assets.releaseRockyHarbour();
        if (simulation.stageNumber() != 5) assets.releaseFactoryBoss();
        if (simulation.stageNumber() != 6) assets.releaseAsteroidBoss();
        if (simulation.stageNumber() != 7) assets.releaseBattleshipBoss();
        if (simulation.stageNumber() != 8) assets.releaseRaidenHqBoss();
        if (simulation.stageNumber() == 4) assets.stageFourEffects();
        bossMusicStarted = false;
        changeScreen(Screen.RUN);
        selectMusic(null);
        assets.releaseMenuPage();
        assets.releaseTakeoffPage();
        assets.releaseCampaignEnding();
        pendingStageMusic = simulation.stageNumber() == 6 && !simulation.controlsEnabled();
        if (!pendingStageMusic) {
            startStageMusic();
        }
    }

    private void startStageMusic() {
        pendingStageMusic = false;
        GameAssets.StageArtwork stage = assets.stage(simulation.stageNumber());
        if (stage.intro != null) {
            stage.intro.setOnCompletionListener(track -> continueTrack(track, stage.loop));
            selectMusic(stage.intro);
        } else {
            selectMusic(stage.loop);
        }
    }

    private void advanceAfterResults() {
        if (!simulation.advanceStage()) {
            return;
        }
        if (simulation.phase() == GameSimulation.Phase.TAKEOFF) {
            renderer.resetEffects(true);
            renderer.replaceShipHull();
            pendingStageMusic = false;
            changeScreen(Screen.RUN);
            selectMusic(assets.factoryTakeoff().soundtrack());
        } else if (simulation.phase() == GameSimulation.Phase.ENDING) {
            enterEnding();
        } else {
            enterRun(true);
        }
    }

    private void enterEnding() {
        rememberStage(9);
        renderer.resetEffects(false);
        assets.releaseRaidenHqBoss();
        pendingStageMusic = false;
        changeScreen(Screen.ENDING);
        selectMusic(assets.campaignEnding().cinematic.soundtrack());
        assets.releaseMenuPage();
    }

    private void readSlotLabels() {
        for (int i = 0; i < CheckpointStore.SLOT_COUNT; i++) {
            CheckpointStore.Checkpoint checkpoint = checkpoints.read(i);
            if (checkpoint == null) {
                checkpointLabels[i] = "---";
            } else if (checkpoint.name == null) {
                checkpointLabels[i] = String.format(java.util.Locale.ROOT, "STG%02d", checkpoint.stage);
            } else {
                checkpointLabels[i] = checkpoint.name;
            }
        }
    }

    private void chooseSlot(int slot) {
        CheckpointStore.Checkpoint checkpoint = checkpoints.read(slot);
        if (checkpoint != null && GameSimulation.supportsCheckpoint(checkpoint.stage)) {
            restoreCheckpoint(checkpoint);
        } else {
            play(assets.menuLoadErrorSound);
            checkpointLabels[slot] = "ERROR!";
        }
    }

    private void restoreCheckpoint(CheckpointStore.Checkpoint checkpoint) {
        loadProgress(checkpoint);
        beginMenuLaunch(new MenuLaunchSequence(0), checkpoint.score == 0 ? assets.confirmSound : assets.menuLaunch().cue);
    }

    private void loadProgress(CheckpointStore.Checkpoint checkpoint) {
        menuNavigation.setPreferences(checkpoint.difficulty, menuNavigation.quality(), menuNavigation.volume());
        applyMenuSettings(false);
        simulation.startFromCheckpoint(checkpoint.difficulty, checkpoint.stage, checkpoint.score,
                checkpoint.bombs, checkpoint.credits, checkpoint.mission, checkpoint.bombsUsed,
                checkpoint.itemsCollected, checkpoint.weapons);
    }

    private void writeCheckpoint() {
        checkpoints.write(saveNavigation.slot(), CheckpointStore.snapshot(simulation,
                simulation.stageNumber() + 1, saveNavigation.initials()));
        readSlotLabels();
    }

    private void rememberStage(int stage) {
        if (touch) recovery = CheckpointStore.encode(CheckpointStore.snapshot(simulation, stage, ""));
    }

    String recoveryState() {
        return recovery;
    }

    void prepareAndroidLaunch(String savedState, Consumer<Boolean> audioEnabled) {
        recovery = savedState;
        this.audioEnabled = audioEnabled;
        windowActive = false;
        audioFocus = false;
    }

    void windowActive(boolean active) {
        if (windowActive == active) return;
        windowActive = active;
        if (active) resetFrameTiming();
        else lostFocus();
        updateMusic();
    }

    void audioFocus(boolean granted, boolean interrupt) {
        audioFocus = granted;
        if (interrupt) lostFocus();
        updateMusic();
    }

    private float gain() {
        return windowActive && audioFocus ? menuNavigation.volume() / 100f : 0;
    }

    @Override
    public void pause() {
        if (touch) windowActive = false;
        lostFocus();
        if (currentMusic != null) {
            currentMusic.pause();
        }
    }

    @Override
    public void resume() {
        resetFrameTiming();
        updateMusic();
    }

    public void lostFocus() {
        resetFrameTiming();
        endingConfirmKey = -1;
        pauseOpening = false;
        resultsContinuePending = false;
        if (input != null) {
            input.clear();
        }
        if (shouldStep()) {
            pauseNavigation.reset(menuNavigation.quality(), menuNavigation.volume());
            changeScreen(Screen.PAUSED);
            updateMusic();
        }
    }

    @Override
    public void dispose() {
        renderer.dispose();
        assets.dispose();
    }

    private void changeScreen(Screen next) {
        if (next == Screen.LOST || next == Screen.STARTUP || next == Screen.MENU || next == Screen.TITLE) {
            recovery = null;
        }
        if (screen == Screen.STAGE_CLEAR && next != Screen.STAGE_CLEAR) assets.stopResultsTransfer();
        if (next == Screen.PAUSED) {
            simulation.pauseTankWrecks();
            simulation.centerRedBombShake();
        }
        screen = next;
        selection = 0;
        endingConfirmKey = -1;
        pauseOpening = false;
        resultsContinuePending = false;
        resetFrameTiming();
        input.clearForScreenChange();
        if (next == Screen.LOST) {
            gameOverTick = 0;
            scores.record(simulation.difficulty(), simulation.score(), simulation.stageNumber(), simulation.missionNumber());
        }
        if (next == Screen.LOST || next == Screen.STAGE_CLEAR) {
            selectMusic(null);
        }
    }

    private void resetFrameTiming() {
        simulationClock.reset();
        pendingTitleTime = 0;
        volumeRepeatTime = 0;
        discardFrameElapsed = true;
    }

    private boolean isRunScreen() {
        return screen == Screen.PAUSED || screen == Screen.LOST || screen == Screen.STAGE_CLEAR || screen == Screen.ENDING;
    }

    private void selectMusic(Music next) {
        if (currentMusic == next) {
            return;
        }
        if (currentMusic != null) {
            currentMusic.stop();
        }
        currentMusic = next;
        updateMusic();
    }

    private void continueTrack(Music completed, Music next) {
        if (completed == currentMusic) {
            selectMusic(next);
        }
    }

    private void updateMusic() {
        if (currentMusic == null) {
            return;
        }
        boolean takeoffAtLastFrame = simulation.phase() == GameSimulation.Phase.TAKEOFF
                && simulation.takeoffFrame() >= 1486;
        // SWF volume changes the global gain. The sound clock still advances at zero.
        currentMusic.setVolume(gain());
        if (windowActive && screen != Screen.PAUSED && !takeoffAtLastFrame) {
            currentMusic.play();
        } else {
            currentMusic.pause();
        }
    }

    private void play(Sound cue) {
        if (cue != null && sound && gain() > 0) {
            cue.play(gain());
        }
    }

    private Action[] actions() {
        switch (screen) {
            case TITLE: return new Action[] {Action.START};
            case ENDING:
                if (simulation.endingContinueAvailable()) return ENDING_ACTIONS;
                return new Action[0];
            default: return new Action[0];
        }
    }
}
