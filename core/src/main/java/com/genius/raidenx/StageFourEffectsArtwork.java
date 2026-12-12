package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered boss damage and defeat timelines from the Golden Desert display list. */
final class StageFourEffectsArtwork implements Disposable {
    private static final int TANK_WRECK_LOOP_START = 4;

    final RegisteredAtlasFrame debris;
    final Sound damageCue;
    private final RegisteredAtlasFrame[] damageLight;
    private final RegisteredAtlasFrame[] damageFlash;
    private final BossEffects.Burst[] bossBurst;
    private final BossEffects.Burst[] engineBurst;
    private final RegisteredAtlasFrame bossWreck;
    private final RegisteredAtlasFrame[] tankWreck;
    private final Cue bossCue;
    private final Cue engineCue;

    StageFourEffectsArtwork(BossEffects effects) {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage4-effects-manifest.json"));
        damageLight = effects.atlas.frames("4/damage_light");
        damageFlash = effects.atlas.frames("4/damage_flash");
        bossBurst = effects.sequence("4/boss_burst");
        engineBurst = effects.sequence("4/engine_burst");
        bossWreck = effects.atlas.frames("4/boss_wreck")[0];
        tankWreck = effects.atlas.frames("4/tank_wreck");
        debris = effects.atlas.frames("4/debris")[0];
        JsonValue sounds = manifest.require("sounds");
        damageCue = Gdx.audio.newSound(Gdx.files.internal(sounds.require("damage_flash").getString("path")));
        bossCue = new Cue(sounds.require("boss_burst"));
        engineCue = new Cue(sounds.require("engine_burst"));
    }

    RegisteredAtlasFrame light(int age) {
        return damageLight[(age + 1) % damageLight.length];
    }

    RegisteredAtlasFrame flash(int age) {
        int frame = age + 1;
        return frame < damageFlash.length ? damageFlash[frame] : null;
    }

    int burstLength(boolean engine) {
        return (engine ? engineBurst : bossBurst).length;
    }

    BossEffects.Burst burst(DesertDefeat defeat) {
        BossEffects.Burst[] sequence = defeat.engine ? engineBurst : bossBurst;
        int frame = defeat.timelineFrame();
        return frame < sequence.length ? sequence[frame] : null;
    }

    RegisteredAtlasFrame wreck(DesertDefeat defeat) {
        if (defeat.bossWreck) return bossWreck;
        int frame = defeat.timelineFrame();
        if (frame >= tankWreck.length) {
            frame = TANK_WRECK_LOOP_START + (frame - tankWreck.length) % (tankWreck.length - TANK_WRECK_LOOP_START);
        }
        return tankWreck[frame];
    }

    void playDefeatCue(DesertDefeat defeat, float volume) {
        Cue cue = defeat.engine ? engineCue : bossCue;
        if (volume > 0 && defeat.timelineFrame() == cue.offset) cue.sound.play(volume);
    }

    @Override
    public void dispose() {
        damageCue.dispose();
        bossCue.sound.dispose();
        engineCue.sound.dispose();
    }

    private static final class Cue {
        final Sound sound;
        final int offset;

        Cue(JsonValue definition) {
            sound = Gdx.audio.newSound(Gdx.files.internal(definition.getString("path")));
            offset = definition.getInt("tick_offset");
        }
    }
}
