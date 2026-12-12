package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.util.HashMap;
import java.util.Map;

/** Registered boss damage and defeat timelines from the Golden Desert display list. */
final class StageFourEffectsArtwork implements Disposable {
    private static final int TANK_WRECK_LOOP_START = 4;

    final RegisteredAtlasFrame debris;
    final Sound damageCue;
    private final RegisteredAtlasFrame[] damageLight;
    private final RegisteredAtlasFrame[] damageFlash;
    private final RegisteredAtlasFrame[] bossBurst;
    private final RegisteredAtlasFrame[] engineBurst;
    private final RegisteredAtlasFrame bossWreck;
    private final RegisteredAtlasFrame[] tankWreck;
    private final Cue bossCue;
    private final Cue engineCue;
    private final Map<String, Texture> pages = new HashMap<>();

    StageFourEffectsArtwork() {
        JsonValue manifest = new JsonReader().parse(Gdx.files.internal("stage4-effects-manifest.json"));
        damageLight = frames(manifest.require("damage_light"));
        damageFlash = frames(manifest.require("damage_flash"));
        bossBurst = frames(manifest.require("boss_burst"));
        engineBurst = frames(manifest.require("engine_burst"));
        bossWreck = frames(manifest.require("boss_wreck"))[0];
        tankWreck = frames(manifest.require("tank_wreck"));
        debris = frames(manifest.require("debris"))[0];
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

    RegisteredAtlasFrame burst(DesertDefeat defeat) {
        RegisteredAtlasFrame[] sequence = defeat.engine ? engineBurst : bossBurst;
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

    private RegisteredAtlasFrame[] frames(JsonValue definition) {
        Texture page = pages.computeIfAbsent(definition.getString("path"), path -> {
            Texture texture = new Texture(Gdx.files.internal(path));
            texture.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
            return texture;
        });
        float density = definition.getFloat("pixels_per_unit");
        JsonValue rows = definition.require("frames");
        RegisteredAtlasFrame[] result = new RegisteredAtlasFrame[rows.size];
        for (int index = 0; index < result.length; index++) {
            JsonValue row = rows.get(index);
            if (!row.isNull()) result[index] = new RegisteredAtlasFrame(page, row, density);
        }
        return result;
    }

    @Override
    public void dispose() {
        for (Texture page : pages.values()) page.dispose();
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
