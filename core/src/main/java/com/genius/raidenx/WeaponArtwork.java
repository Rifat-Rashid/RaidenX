package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.WeaponInventory;
import com.genius.raidenx.sim.WeaponPatterns;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class WeaponArtwork implements Disposable {
    private final JsonValue registrations;
    private final JsonValue projectileRegions;
    private final Texture projectileAtlas;
    private final String enemyProjectileFallback;
    private final Map<String, Frame> frames = new HashMap<>();
    private final Map<Integer, Frame> enemyProjectiles = new HashMap<>();
    private final Map<String, Sound> sounds = new HashMap<>();
    private final EnumMap<GameSimulation.BombType, BombArt> bombs = new EnumMap<>(GameSimulation.BombType.class);
    private final EnumMap<GameSimulation.PickupType, PickupArt> pickups = new EnumMap<>(GameSimulation.PickupType.class);
    private final JsonValue shipArt;
    private final String[] vulcanShots;
    private final String[] laserShots;
    private final String[] vulcanHits;
    private final String[] laserHits;
    private final String[] homingHits;
    private final String[] plasmaHits;
    private final String[][] nuclearFlights;
    private final String[][] nuclearBlasts;
    private final float[][] laserHitOffsets;
    private final String homingShot;
    private final String maxedPickupSound;
    private final String vulcanHitSound;
    private final String laserHitSound;
    private final String nuclearHitSound;
    private final String homingHitSound;
    private final String plasmaHitSound;
    private final String plasmaDischargeSound;

    WeaponArtwork() {
        JsonValue art = new JsonReader().parse(Gdx.files.internal("weapon-manifest.json"));
        registrations = art.require("graphics");
        JsonValue atlas = new JsonReader().parse(Gdx.files.internal("projectile-atlas.json"));
        projectileRegions = atlas.require("regions");
        projectileAtlas = texture(atlas.getString("texture"));
        enemyProjectileFallback = atlas.getString("enemy_fallback");
        shipArt = art.require("ships");
        JsonValue vulcan = art.require("vulcan");
        vulcanShots = new String[] {vulcan.getString("shot"), vulcan.getString("wide_shot"), vulcan.getString("narrow_shot")};
        vulcanHits = vulcan.require("impact_frames").asStringArray();
        vulcanHitSound = vulcan.getString("impact_sound");
        JsonValue laser = art.require("laser");
        laserShots = laser.require("shots_by_level").asStringArray();
        laserHits = laser.require("impact_frames").asStringArray();
        laserHitSound = laser.getString("impact_sound");
        JsonValue offsets = laser.require("impact_x_offsets_by_art");
        laserHitOffsets = new float[offsets.size][];
        for (int i = 0; i < offsets.size; i++) laserHitOffsets[i] = offsets.get(i).asFloatArray();
        JsonValue nuclear = art.require("nuclear_missile");
        nuclearFlights = arrays(nuclear.require("flight_frames_by_level"));
        nuclearBlasts = arrays(nuclear.require("impact_frames_by_level"));
        nuclearHitSound = nuclear.getString("impact_sound");
        JsonValue homing = art.require("homing_missile");
        homingShot = homing.getString("shot");
        homingHits = homing.require("impact_frames").asStringArray();
        homingHitSound = homing.getString("impact_sound");
        JsonValue plasma = art.require("plasma");
        plasmaHits = plasma.require("impact_frames").asStringArray();
        plasmaHitSound = plasma.getString("hit_sound");
        plasmaDischargeSound = plasma.getString("discharge_sound");

        JsonValue pickupArt = art.require("pickups");
        for (GameSimulation.PickupType type : GameSimulation.PickupType.values()) {
            String name = type == GameSimulation.PickupType.BOMB_STOCK ? "bomb" : type.name().toLowerCase(Locale.ROOT);
            JsonValue entry = pickupArt.get(name);
            if (entry != null) pickups.put(type, new PickupArt(entry));
        }
        maxedPickupSound = pickupArt.getString("maxed_sound");
        JsonValue bombArt = art.require("bombs");
        for (GameSimulation.BombType type : GameSimulation.BombType.values()) {
            bombs.put(type, new BombArt(bombArt.require(type.name().toLowerCase(Locale.ROOT))));
        }
    }

    private static String[][] arrays(JsonValue rows) {
        String[][] result = new String[rows.size][];
        int index = 0;
        for (JsonValue row : rows) result[index++] = row.asStringArray();
        return result;
    }

    Frame projectile(GameSimulation.Projectile shot) {
        switch (shot.type()) {
            case VULCAN:
                return frame(vulcanShots[shot.symbolId() == 1388 ? 1 : shot.symbolId() == 1392 ? 2 : 0]);
            case LASER: return frame(laserShots[laserIndex(shot.symbolId())]);
            case HOMING: return frame(homingShot);
            case NUCLEAR:
                return shot.impactTick() == 0 ? frame(nuclearFlights[shot.level() - 1]
                        [WeaponPatterns.nuclearFlightFrame(shot.level(), Math.max(0, shot.age() - 1))])
                        : clampedFrame(nuclearBlasts[shot.level() - 1], shot.impactTick() - 1);
            default: throw new IllegalArgumentException("Unexpected player projectile " + shot.type());
        }
    }

    Frame enemyProjectile(int symbol) {
        return enemyProjectiles.computeIfAbsent(symbol, id -> {
            JsonValue coordinates = projectileRegions.get("gfx/shots/" + id + ".png");
            if (coordinates == null) coordinates = projectileRegions.require(enemyProjectileFallback);
            TextureRegion region = atlasRegion(coordinates);
            return new Frame(region, 2, region.getRegionWidth() / 2f, region.getRegionHeight() / 2f);
        });
    }

    Frame pickup(GameSimulation.Pickup pickup) {
        PickupArt art = pickups.get(pickup.type());
        return art == null ? null : frame(art.frames[pickup.animationTick() / art.ticks % art.frames.length]);
    }

    Sound pickupSound(GameSimulation.PickupType type, boolean bonus) {
        if (bonus) return sound(maxedPickupSound);
        PickupArt art = pickups.get(type);
        return art == null ? null : sound(art.sound);
    }

    Frame ship(WeaponInventory.Primary type, int tick) {
        return frame(shipArt.require(type.name().toLowerCase(Locale.ROOT)).require("frames").getString(tick % 6));
    }

    Frame shipShadow() { return frame(shipArt.getString("shadow")); }
    BombArt bomb(GameSimulation.BombType type) { return bombs.get(type); }

    Frame impact(GameSimulation.Event event, int tick) {
        String[] sequence;
        switch (event) {
            case VULCAN_BLAST: sequence = vulcanHits; break;
            case LASER_HIT: sequence = laserHits; break;
            case HOMING_HIT: sequence = homingHits; break;
            case PLASMA_LOCK: sequence = plasmaHits; break;
            default: return null;
        }
        return tick < sequence.length ? frame(sequence[tick]) : null;
    }

    Sound impactSound(GameSimulation.Event event) {
        switch (event) {
            case VULCAN_BLAST: return sound(vulcanHitSound);
            case LASER_HIT: return sound(laserHitSound);
            case NUCLEAR_HIT: return sound(nuclearHitSound);
            case HOMING_HIT: return sound(homingHitSound);
            case PLASMA_HIT_SOUND: return sound(plasmaHitSound);
            case PLASMA_ACTIVE: return sound(plasmaDischargeSound);
            default: return null;
        }
    }

    float[] laserHitOffsets(int symbolId) { return laserHitOffsets[laserIndex(symbolId)]; }

    private static int laserIndex(int symbol) {
        switch (symbol) {
            case 1375: return 1;
            case 1377: return 2;
            case 1379: return 3;
            case 1382: return 4;
            default: return 0;
        }
    }

    private Frame clampedFrame(String[] paths, int tick) { return frame(paths[Math.min(tick, paths.length - 1)]); }

    private Frame frame(String path) {
        return frames.computeIfAbsent(path, name -> {
            JsonValue coordinates = projectileRegions.get(name);
            TextureRegion region = coordinates == null ? new TextureRegion(texture(name)) : atlasRegion(coordinates);
            JsonValue registration = registrations.require(name);
            JsonValue pivot = registration.require("pivot");
            return new Frame(region, registration.getFloat("pixels_per_unit"), pivot.getFloat(0), pivot.getFloat(1));
        });
    }

    private TextureRegion atlasRegion(JsonValue coordinates) {
        return new TextureRegion(projectileAtlas, coordinates.getInt(0), coordinates.getInt(1),
                coordinates.getInt(2), coordinates.getInt(3));
    }

    private static Texture texture(String path) {
        Texture texture = GameAssets.requireTexture(path);
        texture.setFilter(Texture.TextureFilter.Nearest, Texture.TextureFilter.Nearest);
        return texture;
    }

    Sound sound(String path) {
        return path == null ? null : sounds.computeIfAbsent(path, name -> Gdx.audio.newSound(Gdx.files.internal(name)));
    }

    void releaseBombPages() { for (BombArt art : bombs.values()) art.releasePage(); }

    @Override
    public void dispose() {
        for (Frame frame : frames.values()) {
            Texture texture = frame.region.getTexture();
            if (texture != projectileAtlas) texture.dispose();
        }
        projectileAtlas.dispose();
        for (Sound sound : sounds.values()) sound.dispose();
        for (BombArt art : bombs.values()) art.dispose();
    }

    static final class Frame {
        final TextureRegion region;
        final float width;
        final float height;
        final float pivotX;
        final float pivotY;

        Frame(TextureRegion region, float density, float pixelPivotX, float pixelPivotY) {
            this.region = region;
            width = region.getRegionWidth() / density;
            height = region.getRegionHeight() / density;
            pivotX = pixelPivotX / density;
            pivotY = pixelPivotY / density;
        }
    }

    static final class BombArt implements Disposable {
        private final TimelineArtwork timeline;
        private final RedBombArtwork red;
        private final float pivotX;
        private final float pivotY;
        private final float width;
        private final float height;
        final String launchSound;
        final String blastSound;
        final int blastFrame;
        final String crackleSound;
        final int[] crackleFrames;

        BombArt(JsonValue definition) {
            JsonValue data = definition.require("timeline");
            red = data.getInt("source_sprite") == 1355 ? new RedBombArtwork() : null;
            timeline = red == null ? new TimelineArtwork(data, null, true) : null;
            float density = data.getFloat("pixels_per_unit");
            JsonValue pivot = data.require("pivot");
            pivotX = pivot.getFloat(0) / density;
            pivotY = pivot.getFloat(1) / density;
            width = data.getFloat("tile_width") / density;
            height = data.getFloat("tile_height") / density;
            launchSound = definition.getString("launch_sound", null);
            blastSound = definition.getString("blast_sound", null);
            blastFrame = definition.getInt("blast_source_frame", -1);
            crackleSound = definition.getString("crackle_sound", null);
            JsonValue crackles = definition.get("crackle_source_frames");
            crackleFrames = crackles == null ? new int[0] : crackles.asIntArray();
        }

        void draw(SpriteBatch batch, Rectangle area, float scale, float screenHeight, GameSimulation.Bomb bomb) {
            if (red != null) {
                red.draw(batch, area.x + (float) bomb.x() * scale, screenHeight - area.y - (float) bomb.y() * scale,
                        scale, bomb.frame());
                return;
            }
            TextureRegion frame = timeline.atFrame(bomb.frame());
            if (frame != null) {
                batch.setColor(Color.WHITE);
                batch.draw(frame, area.x + (float) (bomb.x() - pivotX) * scale,
                        screenHeight - area.y - (float) (bomb.y() - pivotY + height) * scale,
                        width * scale, height * scale);
            }
        }

        void releasePage() {
            if (red != null) red.dispose();
            else timeline.releasePage();
        }

        @Override public void dispose() {
            if (red != null) red.dispose();
            else timeline.dispose();
        }
    }

    private static final class PickupArt {
        final String[] frames;
        final int ticks;
        final String sound;

        PickupArt(JsonValue entry) {
            frames = entry.require("frames").asStringArray();
            ticks = entry.getInt("frame_ticks");
            sound = entry.getString("sound");
        }
    }
}
