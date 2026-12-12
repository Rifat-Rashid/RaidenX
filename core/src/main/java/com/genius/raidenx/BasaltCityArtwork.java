package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered shell, smoke and defeat poses for Basalt City's carrier. */
final class BasaltCityArtwork implements Disposable {
    final float stageScaleY;
    final int retainedBodyTicks;
    final Sound defeatCue;
    final Sound swarmCue;
    final Sound transitionCue;
    final Sound burstCue;
    final Sound shotCue;

    private final RegisteredAtlas live;
    private final RegisteredAtlas smoke;
    private final RegisteredAtlas effects;
    private final RegisteredAtlasFrame[] intact;
    private final RegisteredAtlasFrame[] intactHit;
    private final RegisteredAtlasFrame[] damaged;
    private final RegisteredAtlasFrame[] damagedHit;
    private RegisteredAtlasFrame[] smokeFrames;
    private RegisteredAtlasFrame[] defeatFrames;
    private RegisteredAtlasFrame[] fighterAppearFrames;
    private RegisteredAtlasFrame debris;

    BasaltCityArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage2-boss-manifest.json"));
        float density = manifest.getFloat("pixels_per_unit");
        stageScaleY = manifest.getFloat("stage_scale_y");
        retainedBodyTicks = manifest.getInt("defeat_retained_body_ticks");
        live = new RegisteredAtlas(manifest.require("live"), density);
        smoke = new RegisteredAtlas(manifest.require("smoke"), density);
        effects = new RegisteredAtlas(manifest.require("effects"), density);
        intact = live.frames("intact");
        intactHit = live.frames("intact_hit");
        damaged = live.frames("damaged");
        damagedHit = live.frames("damaged_hit");

        JsonValue sounds = manifest.require("sounds");
        defeatCue = sound(sounds.require("defeat"));
        swarmCue = sound(sounds.require("swarm"));
        transitionCue = sound(sounds.require("swarm_transition"));
        burstCue = sound(sounds.require("burst"));
        shotCue = sound(sounds.require("enemy_shot"));
    }

    RegisteredAtlasFrame shell(int age, boolean damaged, boolean hit) {
        RegisteredAtlasFrame[] poses = damaged ? (hit ? damagedHit : this.damaged) : (hit ? intactHit : intact);
        // Two jet poses alternate every two ticks. The light changes at tick 10 of a 21-tick loop.
        return poses[2 * (age / 2 % 2) + (age % 21 >= 10 ? 1 : 0)];
    }

    RegisteredAtlasFrame smoke(int age) {
        if (smokeFrames == null) smokeFrames = smoke.frames("smoke");
        return smokeFrames[age % smokeFrames.length];
    }

    RegisteredAtlasFrame fighterAppear(int frame) {
        if (fighterAppearFrames == null) fighterAppearFrames = live.frames("fighter_appear");
        return fighterAppearFrames[frame - 1];
    }

    RegisteredAtlasFrame defeat(int age) {
        if (age >= defeatLength()) return null;
        if (defeatFrames == null) defeatFrames = effects.frames("defeat");
        return defeatFrames[age];
    }

    int defeatLength() { return effects.length("defeat"); }

    RegisteredAtlasFrame debris() {
        if (debris == null) debris = effects.frames("debris")[0];
        return debris;
    }

    private static Sound sound(JsonValue definition) {
        return Gdx.audio.newSound(Gdx.files.internal(definition.getString("path")));
    }

    @Override
    public void dispose() {
        live.dispose();
        smoke.dispose();
        effects.dispose();
        defeatCue.dispose();
        swarmCue.dispose();
        transitionCue.dispose();
        burstCue.dispose();
        shotCue.dispose();
    }

}
