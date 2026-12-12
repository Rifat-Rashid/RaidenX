package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered art from the Rocky Harbour boss display list. */
final class RockyHarbourArtwork implements Disposable {
    final float stageScaleY;
    final float turretOffsetX;
    final float turretOffsetY;
    final float wreckOpacity;
    final Sound defeatCue;
    final Sound openingVolleyCue;
    final Sound enemyShotCue;

    private final Texture livePage;
    private final JsonValue smokeDefinition;
    private final JsonValue effectsDefinition;
    private final float density;
    private final Shell intact;
    private final Shell damaged;
    private final Shell intactHit;
    private final Shell damagedHit;
    private final float[] defeatOpacity;
    private Texture smokePage;
    private Texture effectsPage;
    private RegisteredAtlasFrame[] smoke;
    private RegisteredAtlasFrame[] defeat;
    private RegisteredAtlasFrame wreck;
    private RegisteredAtlasFrame debris;

    RockyHarbourArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage3-boss-manifest.json"));
        density = manifest.getFloat("pixels_per_unit");
        stageScaleY = manifest.getFloat("stage_scale_y");
        JsonValue turretOffset = manifest.require("turret_offset");
        turretOffsetX = turretOffset.getFloat(0);
        turretOffsetY = turretOffset.getFloat(1);
        wreckOpacity = manifest.getFloat("wreck_opacity");

        JsonValue live = manifest.require("live");
        livePage = page(live);
        JsonValue liveFrames = live.require("frames");
        JsonValue lightFrames = manifest.require("light_frames");
        intact = new Shell(frames(livePage, liveFrames.require("intact"), density), lightFrames);
        damaged = new Shell(frames(livePage, liveFrames.require("damaged"), density), lightFrames);
        intactHit = new Shell(frames(livePage, liveFrames.require("intact_hit"), density), lightFrames);
        damagedHit = new Shell(frames(livePage, liveFrames.require("damaged_hit"), density), lightFrames);
        smokeDefinition = manifest.require("smoke");
        effectsDefinition = manifest.require("effects");
        defeatOpacity = manifest.require("defeat_shell_opacity").asFloatArray();

        JsonValue sounds = manifest.require("sounds");
        defeatCue = sound(sounds.require("defeat"));
        openingVolleyCue = sound(sounds.require("opening_volley"));
        enemyShotCue = sound(sounds.require("enemy_shot"));
    }

    Shell shell(boolean damaged, boolean hit) {
        if (damaged) return hit ? damagedHit : this.damaged;
        return hit ? intactHit : intact;
    }

    RegisteredAtlasFrame smoke(int age) {
        if (smokePage == null) {
            smokePage = page(smokeDefinition);
            smoke = frames(smokePage, smokeDefinition.require("frames").require("smoke"), density);
        }
        return smoke[age % smoke.length];
    }

    RegisteredAtlasFrame defeat(int age) {
        if (age >= defeatLength()) return null;
        loadEffects();
        return defeat[age];
    }

    RegisteredAtlasFrame wreck() {
        loadEffects();
        return wreck;
    }

    RegisteredAtlasFrame debris() {
        loadEffects();
        return debris;
    }

    private void loadEffects() {
        if (effectsPage != null) return;
        effectsPage = page(effectsDefinition);
        JsonValue effectsFrames = effectsDefinition.require("frames");
        defeat = frames(effectsPage, effectsFrames.require("defeat"), density);
        wreck = frames(effectsPage, effectsFrames.require("wreck"), density)[0];
        debris = frames(effectsPage, effectsFrames.require("debris"), density)[0];
    }

    float defeatOpacity(int age) {
        return age < defeatOpacity.length ? defeatOpacity[age] : 0;
    }

    int defeatLength() {
        return defeatOpacity.length;
    }

    private static Texture page(JsonValue definition) {
        Texture page = new Texture(Gdx.files.internal(definition.getString("path")));
        page.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        return page;
    }

    private static Sound sound(JsonValue definition) {
        return Gdx.audio.newSound(Gdx.files.internal(definition.getString("path")));
    }

    private static RegisteredAtlasFrame[] frames(Texture page, JsonValue rows, float density) {
        RegisteredAtlasFrame[] result = new RegisteredAtlasFrame[rows.size];
        for (int index = 0; index < result.length; index++) {
            JsonValue row = rows.get(index);
            if (!row.isNull()) result[index] = new RegisteredAtlasFrame(page, row, density);
        }
        return result;
    }

    @Override
    public void dispose() {
        livePage.dispose();
        if (smokePage != null) smokePage.dispose();
        if (effectsPage != null) effectsPage.dispose();
        defeatCue.dispose();
        openingVolleyCue.dispose();
        enemyShotCue.dispose();
    }

    static final class Shell {
        final RegisteredAtlasFrame hull;
        final RegisteredAtlasFrame turret;
        private final RegisteredAtlasFrame firstForeground;
        private final RegisteredAtlasFrame secondForeground;
        private final int firstLightTicks;
        private final int lightLoopTicks;

        Shell(RegisteredAtlasFrame[] frames, JsonValue lightFrames) {
            hull = frames[0];
            turret = frames[1];
            firstForeground = frames[2];
            secondForeground = frames[3];
            firstLightTicks = lightFrames.getInt(0);
            lightLoopTicks = firstLightTicks + lightFrames.getInt(1);
        }

        RegisteredAtlasFrame foreground(int age) {
            return age % lightLoopTicks < firstLightTicks ? firstForeground : secondForeground;
        }
    }
}
