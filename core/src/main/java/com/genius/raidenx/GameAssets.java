package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Music;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.TextureData;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.util.HashMap;
import java.util.Map;

final class GameAssets implements Disposable {
    final Texture explosion;
    final Texture hudBomb;
    final Texture hudLife;
    final HudCounterArtwork hudCounters;
    final Texture launcher;
    final Texture launchForest;
    final Texture introDoors;
    final int[] launcherY;
    final Music titleMusic;
    final boolean continuousMenu;
    final Music titleIdleLoop;
    final Music menuMusic;
    final Music menuReprise;
    final Music stageOneBoss;
    final Music stageOneBossLoop;
    final Sound fireSound;
    final Sound laserFireSound;
    final Sound endingBonusSound;
    final Sound boss1Charge;
    final Sound boss1Turn;
    final Sound boss1Return;
    final Sound explosionSound;
    final Sound enemyFireSound;
    final Sound confirmSound;
    final Sound menuMoveSound;
    final Sound menuBackSound;
    final Sound menuTypeSound;
    final Sound menuLoadErrorSound;
    final Sound pauseSound;
    final Sound pickupSound;
    final Sound startupBurst;
    final Sound startupEnemyShot;
    final Sound titleMissileHit;
    private final Map<String, Texture> textures = new HashMap<>();
    private final Map<Integer, Texture> enemies = new HashMap<>();
    private final Map<Integer, SatelliteArtwork.Emitter[]> desertSmoke = new HashMap<>();
    private final JsonValue manifest;
    private StageArtwork stage;
    private TimelineArtwork factoryTakeoff;
    private CampaignEndingArtwork campaignEnding;
    private MenuArtwork animatedMenu;
    private MenuLaunchArtwork menuLaunch;
    private StartupArtwork startup;
    private StartScreenArtwork startScreen;
    private MenuButtonArtwork menuButtons;
    private SecondaryMenuArtwork secondaryMenus;
    private MenuDetailsArtwork menuDetails;
    private GameOverArtwork gameOver;
    private WeaponArtwork weapons;
    private FairyArtwork fairyArtwork;
    private SatelliteArtwork satelliteArtwork;
    private StageOneTankArtwork stageOneTank;
    private StageOneBossArtwork stageOneBossArt;
    private StageOneFlyerArtwork stageOneFlyer;
    private RockyFlyerArtwork rockyFlyer;
    private BossEffects bossEffects;
    private StageFourEffectsArtwork stageFourEffects;
    private BasaltCityArtwork basaltCity;
    private FactoryBossArtwork factoryBoss;
    private AsteroidBossArtwork asteroidBoss;
    private BattleshipBossArtwork battleshipBoss;
    private RaidenHqBossArtwork raidenHqBoss;
    private RaidenHqSupportTankArtwork raidenHqSupportTank;
    private RaidenHqDiamondArtwork raidenHqDiamonds;
    private BattleshipAsteroidArtwork battleshipAsteroids;
    private RockyHarbourArtwork rockyHarbour;
    private ShipDestructionArtwork shipDestructionArtwork;
    private StageClearArtwork stageClearArtwork;

    GameAssets() {
        manifest = new JsonReader().parse(Gdx.files.internal("asset-manifest.json"));
        for (JsonValue actor : manifest.require("stage4_damage_smoke")) {
            desertSmoke.put(Integer.parseInt(actor.name()), SatelliteArtwork.readEmitters(actor.require("emitters")));
        }
        explosion = texture("explosion");
        hudBomb = texture("hud-bomb");
        hudLife = texture("hud-life");
        hudCounters = new HudCounterArtwork(manifest.require("hud_counter_font"));
        launcher = texture("launcher");
        launchForest = texture("forest-launch");
        introDoors = texture("intro-doors");
        launcherY = parseYPositions(Gdx.files.internal("gfx/launcher-y.txt"));
        Music cycle = music("menu-cycle.mp3");
        continuousMenu = cycle != null;
        titleMusic = continuousMenu ? cycle : music("title.mp3");
        titleIdleLoop = music("title-idle-loop.mp3");
        if (titleMusic != null) {
            titleMusic.setLooping(continuousMenu);
        }
        menuMusic = continuousMenu ? null : music("menu.mp3");
        menuReprise = continuousMenu ? null : music("title.mp3");
        if (menuMusic != null && menuReprise != null) {
            menuMusic.setLooping(false);
            menuReprise.setLooping(false);
        }
        stageOneBoss = music("stage-1-boss.mp3");
        stageOneBossLoop = music("stage-1-boss-loop.mp3");
        if (stageOneBoss != null && stageOneBossLoop != null) {
            stageOneBoss.setLooping(false);
        }
        fireSound = sound("vulcan.wav");
        laserFireSound = sound("laser-fire.wav");
        endingBonusSound = sound("ending-bonus.wav");
        boss1Charge = sound("boss1-charge.wav");
        boss1Turn = sound("stage2-boss-swarm-transition.wav"); // 140
        boss1Return = sound("stage3-boss-opening-volley.wav"); // 141
        explosionSound = sound("explosion.wav");
        enemyFireSound = sound("projectile.wav"); // 42, used for the title's laser impact
        confirmSound = sound("menu-confirm.wav");
        menuMoveSound = sound("menu-move.wav");
        menuBackSound = sound("menu-back.wav");
        menuTypeSound = sound("menu-type.wav");
        menuLoadErrorSound = sound("menu-load-error.wav");
        pauseSound = sound("pause.wav");
        pickupSound = sound("item.wav");
        startupBurst = sound("startup-burst.wav");
        startupEnemyShot = sound("startup-enemy-shot.wav");
        titleMissileHit = sound("title-missile-hit.wav");
    }

    Texture enemy(int symbol) {
        if (!enemies.containsKey(symbol)) {
            Texture image = texture("enemies/" + symbol);
            if (image == null && symbol == 169) {
                image = texture("fighter");
            } else if (image == null && symbol == 198) {
                image = texture("tank");
            }
            enemies.put(symbol, image);
        }
        return enemies.get(symbol);
    }

    Texture enemy(int symbol, boolean damaged) {
        Texture variant = damaged ? texture("enemies/" + symbol + "-damaged") : null;
        return variant == null ? enemy(symbol) : variant;
    }

    SatelliteArtwork.Emitter[] desertSmoke(int symbol) {
        return desertSmoke.get(symbol);
    }

    StageOneTankArtwork stageOneTank() {
        if (stageOneTank == null) stageOneTank = new StageOneTankArtwork();
        return stageOneTank;
    }

    StageOneBossArtwork stageOneBoss() {
        if (stageOneBossArt == null) stageOneBossArt = new StageOneBossArtwork();
        return stageOneBossArt;
    }

    StageOneFlyerArtwork stageOneFlyer() {
        if (stageOneFlyer == null) stageOneFlyer = new StageOneFlyerArtwork();
        return stageOneFlyer;
    }

    RockyFlyerArtwork rockyFlyer() {
        if (rockyFlyer == null) rockyFlyer = new RockyFlyerArtwork();
        return rockyFlyer;
    }

    Texture pickup(String name) {
        Texture image = texture("pickups/" + name);
        return image == null && name.startsWith("274-") ? texture("pickups/274") : image;
    }

    TimelineArtwork factoryTakeoff() {
        if (factoryTakeoff == null) {
            factoryTakeoff = new TimelineArtwork(manifest.require("factory_takeoff"));
        }
        return factoryTakeoff;
    }

    MenuArtwork animatedMenu() {
        if (animatedMenu == null) {
            animatedMenu = new MenuArtwork();
        }
        return animatedMenu;
    }

    void releaseMenuPage() {
        if (animatedMenu != null) {
            animatedMenu.scenery.releasePage();
        }
    }

    MenuLaunchArtwork menuLaunch() {
        if (menuLaunch == null) menuLaunch = new MenuLaunchArtwork();
        return menuLaunch;
    }

    void releaseMenuLaunchPages() {
        if (menuLaunch != null) menuLaunch.releasePages();
    }

    StartupArtwork startup() {
        if (startup == null) {
            startup = new StartupArtwork();
            if (Gdx.app instanceof AndroidArtwork) ((AndroidArtwork) Gdx.app).prepareMenu();
        }
        return startup;
    }

    void releaseStartupPage() {
        if (startup != null) {
            startup.dispose();
            startup = null;
        }
    }

    StartScreenArtwork startScreen() {
        if (startScreen == null) {
            startScreen = new StartScreenArtwork();
        }
        return startScreen;
    }

    MenuButtonArtwork menuButtons() {
        if (menuButtons == null) {
            menuButtons = new MenuButtonArtwork();
        }
        return menuButtons;
    }

    void releaseStartButton() {
        if (menuButtons != null) {
            menuButtons.start.release();
        }
    }

    SecondaryMenuArtwork secondaryMenus() {
        if (secondaryMenus == null) {
            secondaryMenus = new SecondaryMenuArtwork();
        }
        return secondaryMenus;
    }

    MenuDetailsArtwork menuDetails() {
        if (menuDetails == null) {
            menuDetails = new MenuDetailsArtwork();
        }
        return menuDetails;
    }

    GameOverArtwork gameOver() {
        if (gameOver == null) {
            gameOver = new GameOverArtwork();
        }
        return gameOver;
    }

    WeaponArtwork weapons() {
        if (weapons == null) weapons = new WeaponArtwork();
        return weapons;
    }

    FairyArtwork fairies() {
        if (fairyArtwork == null) fairyArtwork = new FairyArtwork();
        return fairyArtwork;
    }

    SatelliteArtwork satellites() {
        if (satelliteArtwork == null) satelliteArtwork = new SatelliteArtwork();
        return satelliteArtwork;
    }

    private BossEffects bossEffects() {
        if (bossEffects == null) bossEffects = new BossEffects();
        return bossEffects;
    }

    StageFourEffectsArtwork stageFourEffects() {
        if (stageFourEffects == null) stageFourEffects = new StageFourEffectsArtwork(bossEffects());
        return stageFourEffects;
    }

    BasaltCityArtwork basaltCity() {
        if (basaltCity == null) basaltCity = new BasaltCityArtwork(bossEffects());
        return basaltCity;
    }

    void releaseBasaltCity() {
        if (basaltCity != null) {
            basaltCity.dispose();
            basaltCity = null;
        }
    }

    FactoryBossArtwork factoryBoss() {
        if (factoryBoss == null) factoryBoss = new FactoryBossArtwork(bossEffects());
        return factoryBoss;
    }

    void releaseFactoryBoss() {
        if (factoryBoss != null) {
            factoryBoss.dispose();
            factoryBoss = null;
        }
    }

    AsteroidBossArtwork asteroidBoss() {
        if (asteroidBoss == null) asteroidBoss = new AsteroidBossArtwork();
        return asteroidBoss;
    }

    void releaseAsteroidBoss() {
        if (asteroidBoss != null) {
            asteroidBoss.dispose();
            asteroidBoss = null;
        }
    }

    BattleshipBossArtwork battleshipBoss() {
        if (battleshipBoss == null) battleshipBoss = new BattleshipBossArtwork();
        return battleshipBoss;
    }

    void releaseBattleshipBoss() {
        if (battleshipBoss != null) {
            battleshipBoss.dispose();
            battleshipBoss = null;
        }
        if (battleshipAsteroids != null) {
            battleshipAsteroids.dispose();
            battleshipAsteroids = null;
        }
    }

    RaidenHqBossArtwork raidenHqBoss() {
        if (raidenHqBoss == null) raidenHqBoss = new RaidenHqBossArtwork(bossEffects());
        return raidenHqBoss;
    }

    RaidenHqSupportTankArtwork raidenHqSupportTank() {
        if (raidenHqSupportTank == null) raidenHqSupportTank = new RaidenHqSupportTankArtwork();
        return raidenHqSupportTank;
    }

    RaidenHqDiamondArtwork raidenHqDiamonds() {
        if (raidenHqDiamonds == null) raidenHqDiamonds = new RaidenHqDiamondArtwork();
        return raidenHqDiamonds;
    }

    void releaseRaidenHqBoss() {
        if (raidenHqBoss != null) {
            raidenHqBoss.dispose();
            raidenHqBoss = null;
        }
        if (raidenHqSupportTank != null) {
            raidenHqSupportTank.dispose();
            raidenHqSupportTank = null;
        }
        if (raidenHqDiamonds != null) {
            raidenHqDiamonds.dispose();
            raidenHqDiamonds = null;
        }
    }

    BattleshipAsteroidArtwork battleshipAsteroids() {
        if (battleshipAsteroids == null) battleshipAsteroids = new BattleshipAsteroidArtwork();
        return battleshipAsteroids;
    }

    RockyHarbourArtwork rockyHarbour() {
        if (rockyHarbour == null) rockyHarbour = new RockyHarbourArtwork(bossEffects());
        return rockyHarbour;
    }

    void releaseRockyHarbour() {
        if (rockyHarbour != null) {
            rockyHarbour.dispose();
            rockyHarbour = null;
        }
    }

    ShipDestructionArtwork shipDestruction() {
        if (shipDestructionArtwork == null) shipDestructionArtwork = new ShipDestructionArtwork();
        return shipDestructionArtwork;
    }

    void releaseBombPages() {
        if (weapons != null) weapons.releaseBombPages();
    }

    void releaseTakeoffPage() {
        if (factoryTakeoff != null) {
            factoryTakeoff.releasePage();
        }
    }

    CampaignEndingArtwork campaignEnding() {
        if (campaignEnding == null) {
            campaignEnding = new CampaignEndingArtwork();
        }
        return campaignEnding;
    }

    void releaseCampaignEnding() {
        if (campaignEnding != null) {
            campaignEnding.dispose();
            campaignEnding = null;
        }
    }

    void prepareStage(int number) {
        if (number < 1 || number > 8 || (stage != null && number == stage.number)) return;
        JsonValue data = stageEntry(number);
        if (Gdx.app instanceof AndroidArtwork) {
            JsonValue strips = data.require("strips_bottom_first");
            for (int i = 0; i < Math.min(2, strips.size); i++) {
                ((AndroidArtwork) Gdx.app).prepareTerrain(strips.get(i).getString("path"));
            }
        }
        if (Gdx.audio instanceof AudioCatalog) {
            AudioCatalog catalog = (AudioCatalog) Gdx.audio;
            for (JsonValue track : data.require("tracks")) {
                FileHandle file = Gdx.files.internal(track.asString());
                if (catalog.hasAudio(file.name())) catalog.prepareMusic(file);
            }
        }
    }

    void clearStagePreparation() {
        if (Gdx.app instanceof AndroidArtwork) ((AndroidArtwork) Gdx.app).clearTerrain();
        if (Gdx.audio instanceof AudioCatalog) ((AudioCatalog) Gdx.audio).clearPreparedMusic();
    }

    StageArtwork stage(int stageNumber) {
        if (stage == null || stage.number != stageNumber) {
            if (stage != null) {
                stage.dispose();
            }
            JsonValue entry = stageEntry(stageNumber);
            int previousNumber = entry.getInt("previous_stage", stageNumber == 2 || stageNumber == 3 ? stageNumber - 1 : 0);
            JsonValue previous = previousNumber > 0 ? stageEntry(previousNumber) : null;
            stage = new StageArtwork(stageNumber, entry, previous);
            if (stageNumber == 1 || stageNumber == 7) stageOneFlyer();
            if (stageNumber == 7) battleshipAsteroids();
        }
        return stage;
    }

    private JsonValue stageEntry(int stageNumber) {
        for (JsonValue entry : manifest) {
            if (entry.isObject() && entry.getInt("stage", 0) == stageNumber) {
                return entry;
            }
        }
        throw new IllegalArgumentException("Stage " + stageNumber + " is missing its artwork manifest");
    }

    private Texture texture(String name) {
        Texture loaded = textures.get(name);
        if (loaded != null) {
            return loaded;
        }
        Texture texture = imageFile("gfx/" + name + ".png");
        if (texture != null) {
            textures.put(name, texture);
        }
        return texture;
    }

    interface AndroidArtwork {
        void prepareMenu();
        void prepareTerrain(String path);
        void clearTerrain();
        void disposeTerrain();
        Texture loadWebp(FileHandle file);
        TextureData vectorData(String path);
    }

    static Texture requireTexture(String path) {
        Texture texture = imageFile(path);
        if (texture == null) throw new IllegalArgumentException("Missing artwork " + path);
        return texture;
    }

    private static Texture imageFile(String path) {
        if (path == null) {
            return null;
        }
        FileHandle file = Gdx.files.internal(path);
        if (file.exists()) return new Texture(file);
        if (Gdx.app instanceof AndroidArtwork && path.endsWith(".png")) {
            AndroidArtwork artwork = (AndroidArtwork) Gdx.app;
            String stem = path.substring(0, path.length() - 4);
            FileHandle webp = Gdx.files.internal(stem + ".webp");
            if (webp.exists()) return artwork.loadWebp(webp);
            FileHandle indexed = Gdx.files.internal(stem + ".pal.png");
            if (indexed.exists()) return new Texture(indexed);
            TextureData data = artwork.vectorData(path);
            return data == null ? null : new Texture(data);
        }
        return null;
    }

    private static Music music(String name) {
        return musicFile("audio/" + name);
    }

    /** Android resolves duplicate sounds and the joined title/menu through its audio index. */
    interface AudioCatalog {
        boolean hasAudio(String name);
        void prepareMusic(FileHandle file);
        void clearPreparedMusic();
    }

    private static boolean hasAudio(FileHandle file) {
        return Gdx.audio instanceof AudioCatalog
                ? ((AudioCatalog) Gdx.audio).hasAudio(file.name()) : file.exists();
    }

    private static Music musicFile(String path) {
        if (path == null) {
            return null;
        }
        FileHandle file = Gdx.files.internal(path);
        if (!hasAudio(file)) {
            return null;
        }
        Music music = Gdx.audio.newMusic(file);
        music.setLooping(true);
        return music;
    }

    private static int[] parseYPositions(FileHandle file) {
        if (!file.exists()) {
            return new int[0];
        }
        String[] lines = file.readString("UTF-8").trim().split("\\s+");
        int[] positions = new int[lines.length];
        for (int i = 0; i < lines.length; i++) {
            positions[i] = Integer.parseInt(lines[i]);
        }
        return positions;
    }

    private static Sound sound(String name) {
        FileHandle file = Gdx.files.internal("audio/" + name);
        return hasAudio(file) ? Gdx.audio.newSound(file) : null;
    }

    StageClearArtwork stageClear() {
        if (stageClearArtwork == null) stageClearArtwork = new StageClearArtwork();
        return stageClearArtwork;
    }

    void stopResultsTransfer() {
        if (stageClearArtwork != null) stageClearArtwork.stopTransfer();
    }

    @Override
    public void dispose() {
        if (Gdx.app instanceof AndroidArtwork) ((AndroidArtwork) Gdx.app).disposeTerrain();
        releaseCampaignEnding();
        if (animatedMenu != null) {
            animatedMenu.dispose();
        }
        if (menuLaunch != null) menuLaunch.dispose();
        if (startup != null) {
            startup.dispose();
        }
        if (startScreen != null) {
            startScreen.dispose();
        }
        if (menuButtons != null) {
            menuButtons.dispose();
        }
        if (secondaryMenus != null) {
            secondaryMenus.dispose();
        }
        if (menuDetails != null) {
            menuDetails.dispose();
        }
        if (gameOver != null) {
            gameOver.dispose();
        }
        if (weapons != null) weapons.dispose();
        if (fairyArtwork != null) fairyArtwork.dispose();
        if (satelliteArtwork != null) satelliteArtwork.dispose();
        if (stageOneTank != null) stageOneTank.dispose();
        if (stageOneBossArt != null) stageOneBossArt.dispose();
        if (stageOneFlyer != null) stageOneFlyer.dispose();
        if (rockyFlyer != null) rockyFlyer.dispose();
        if (bossEffects != null) bossEffects.dispose();
        if (stageFourEffects != null) stageFourEffects.dispose();
        releaseBasaltCity();
        releaseFactoryBoss();
        releaseAsteroidBoss();
        releaseBattleshipBoss();
        releaseRaidenHqBoss();
        releaseRockyHarbour();
        if (shipDestructionArtwork != null) shipDestructionArtwork.dispose();
        if (stageClearArtwork != null) stageClearArtwork.dispose();
        hudCounters.dispose();
        if (factoryTakeoff != null) {
            factoryTakeoff.dispose();
        }
        if (stage != null) {
            stage.dispose();
        }
        for (Texture texture : textures.values()) {
            texture.dispose();
        }
        for (Disposable sound : new Disposable[] {titleMusic, titleIdleLoop, menuMusic, menuReprise, stageOneBoss, stageOneBossLoop, fireSound,
                explosionSound, enemyFireSound, confirmSound, menuMoveSound, menuBackSound, menuTypeSound, menuLoadErrorSound,
                pauseSound, pickupSound, laserFireSound, endingBonusSound, boss1Charge, boss1Turn, boss1Return,
                startupBurst, startupEnemyShot, titleMissileHit}) {
            if (sound != null) {
                sound.dispose();
            }
        }
    }

    static final class StageArtwork implements Disposable {
        final int number;
        final Texture[] strips;
        final int opaqueStripHeight;
        final Texture[] transition;
        final Texture underlay;
        final Texture factoryInterior;
        final Texture banner;
        final Texture numberCard;
        final int numberCardTicks;
        final int bannerTicks;
        final float cardX;
        final float cardY;
        final Music intro;
        final Music loop;
        final boolean transitionAbove;
        private final Texture[] galaxyVariants = new Texture[5];

        StageArtwork(int number, JsonValue data, JsonValue previous) {
            this.number = number;
            JsonValue segments = data.require("strips_bottom_first");
            strips = new Texture[segments.size];
            // The exporter composites a source base into RGB strips when the transition goes above them.
            JsonValue sourceBase = data.get("source_base_rgb");
            boolean stripsOpaque = sourceBase != null && sourceBase.isArray()
                    && !"below".equals(data.getString("transition_order", ""));
            int stripHeight = 0;
            for (int i = 0; i < strips.length; i++) {
                Texture strip = imageFile(segments.get(i).getString("path"));
                if (i + 2 < strips.length && Gdx.app instanceof AndroidArtwork) {
                    ((AndroidArtwork) Gdx.app).prepareTerrain(segments.get(i + 2).getString("path"));
                }
                strips[i] = strip;
                if (strip == null) {
                    stripsOpaque = false;
                } else {
                    stripHeight += strip.getHeight();
                }
            }
            opaqueStripHeight = stripsOpaque ? stripHeight : 0;
            if (number >= 6 && Gdx.app instanceof AndroidArtwork) {
                AndroidArtwork android = (AndroidArtwork) Gdx.app;
                if (number > 6) android.prepareTerrain("gfx/galaxy-" + (number - 5) + ".png");
                android.prepareTerrain("gfx/galaxy-" + (number - 4) + ".png");
            }
            JsonValue previousSegments = previous == null ? null : previous.require("strips_bottom_first");
            transition = new Texture[previousSegments == null ? 0 : Math.min(2, previousSegments.size)];
            for (int i = 0; i < transition.length; i++) {
                transition[i] = imageFile(previousSegments.get(previousSegments.size - i - 1).getString("path"));
            }
            transitionAbove = "above".equals(data.getString("transition_order", number == 2 ? "above" : "below"));
            underlay = imageFile(data.getString("underlay", null));
            factoryInterior = number == 5 ? imageFile("gfx/factory-underlay.png") : null;
            banner = imageFile(data.getString("banner", null));
            numberCard = number >= 6 ? imageFile(data.getString("number_card", null)) : null;
            numberCardTicks = data.getInt("number_card_ticks", number == 6 ? 31 : 0);
            bannerTicks = data.getInt("banner_ticks", 106);
            JsonValue cardOrigin = data.get("card_origin");
            cardX = cardOrigin == null ? 150 : cardOrigin.getFloat(0);
            cardY = cardOrigin == null ? 96 : cardOrigin.getFloat(1);
            String[] tracks = data.require("tracks").asStringArray();
            loop = tracks.length > 0 ? musicFile(tracks[tracks.length - 1]) : null;
            intro = tracks.length > 1 ? musicFile(tracks[0]) : null;
            if (intro != null) {
                intro.setLooping(false);
            }
        }

        Texture underlayAt(int waveFrame) {
            int galaxyFrame;
            switch (number) {
                case 6: galaxyFrame = waveFrame < 59 ? 1 : 2; break;
                case 7: galaxyFrame = waveFrame < 52 ? 2 : 3; break;
                case 8: galaxyFrame = waveFrame < 46 ? 3 : (waveFrame < 182 ? 4 : 1); break;
                default: return underlay;
            }
            if (galaxyFrame == 1) {
                return underlay;
            }
            if (galaxyVariants[galaxyFrame] == null) {
                galaxyVariants[galaxyFrame] = imageFile("gfx/galaxy-" + galaxyFrame + ".png");
            }
            return galaxyVariants[galaxyFrame];
        }

        @Override
        public void dispose() {
            for (Texture part : strips) {
                if (part != null) part.dispose();
            }
            for (Texture part : transition) {
                if (part != null) part.dispose();
            }
            for (Texture part : galaxyVariants) {
                if (part != null) part.dispose();
            }
            for (Disposable part : new Disposable[] {underlay, factoryInterior, banner, numberCard, intro, loop}) {
                if (part != null) part.dispose();
            }
        }
    }
}
