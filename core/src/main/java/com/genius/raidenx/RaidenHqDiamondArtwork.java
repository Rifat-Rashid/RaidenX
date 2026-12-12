package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered hull and timeline effects for both Stage 8 diamond actors. */
final class RaidenHqDiamondArtwork implements Disposable {
    static final int OUTER = 999;
    static final int INNER = 1004;
    static final int INNER_ACTIVE_FRAME = 11;

    final float stageScaleY;
    final Sound defeatCue;

    private final RegisteredAtlas atlas;
    private final int defeatFirstFrame;
    private final float[] outerBodyOpacity;
    private final float[] innerBodyOpacity;

    RaidenHqDiamondArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage8-diamonds-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        defeatFirstFrame = data.getInt("defeat_first_frame");
        JsonValue opacity = data.require("body_opacity");
        outerBodyOpacity = opacity.require("998").asFloatArray();
        innerBodyOpacity = opacity.require("1003").asFloatArray();
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        defeatCue = Gdx.audio.newSound(Gdx.files.internal(data.require("defeat_sound").getString("path")));
    }

    static boolean matches(int symbol) { return symbol == OUTER || symbol == INNER; }

    RegisteredAtlasFrame arrival(int frame) { return atlas.frame("1004_arrival", frame - 1); }

    RegisteredAtlasFrame hull(int symbol, boolean hit) {
        if (symbol == INNER) return atlas.frame(hit ? "1004_hit" : "1004_hull", 0);
        return atlas.frame(hit ? "999_hit" : "999_hull", 0);
    }

    RegisteredAtlasFrame defeat(int symbol, int healthFrame) {
        int age = healthFrame - defeatFirstFrame;
        String group = symbol == INNER ? "1003_defeat" : "998_defeat";
        return age >= 0 && age < atlas.length(group) ? atlas.frame(group, age) : null;
    }

    float bodyOpacity(int symbol, int healthFrame) {
        int age = healthFrame - defeatFirstFrame;
        if (age < 0) return 1;
        float[] opacity = symbol == INNER ? innerBodyOpacity : outerBodyOpacity;
        return age < opacity.length ? opacity[age] : 0;
    }

    @Override
    public void dispose() {
        atlas.dispose();
        defeatCue.dispose();
    }
}
