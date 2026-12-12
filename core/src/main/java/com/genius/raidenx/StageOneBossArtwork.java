package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** The legs are siblings of the hull on timelines 142 and 319. Only the gun aims. */
final class StageOneBossArtwork implements Disposable {
    // In the SWF, clip 131 releases the damaged base. Sound completion in 123
    // then advances the controller to frame 7, starting the leg fade.
    static final int GUN_REMOVED = 20;
    static final int WRECK_SMOKE = 52;
    // 123 starts boss1exp on its second frame. Ruffle reached frame 7 at
    // defeat ticks 177–178 depending on audio callback timing.
    static final int FADE_START = 178;
    static final int BASE_REMOVED = FADE_START + 15;
    static final int END = FADE_START + 39;
    final float scaleY;
    final Vector2 turret, damage, wreck;
    private final int[] lights;
    final RegisteredAtlas atlas;
    final RegisteredAtlas.FlashTrack gunBlast, baseBlast, core;
    final float[][] damageSmoke, wreckSmoke;
    private final float[] opacity;
    private final Pose[] poses;
    private final int[] first, second;

    StageOneBossArtwork() {
        this(new JsonReader().parse(Gdx.files.internal("stage1-boss-manifest.json")));
    }

    StageOneBossArtwork(JsonValue data) {
        scaleY = data.getFloat("stage_scale_y");
        JsonValue pivots = data.require("pivots");
        Vector2 shaft = pivot(pivots, "shaft");
        Vector2 foot = pivot(pivots, "foot");
        turret = pivot(pivots, "turret");
        damage = pivot(pivots, "damage");
        wreck = pivot(pivots, "wreck");
        lights = data.require("lights").asIntArray();
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        first = data.require("tracks").require("142").asIntArray();
        second = data.require("tracks").require("319").asIntArray();
        JsonValue rows = data.require("poses");
        poses = new Pose[rows.size];
        int i = 0;
        for (JsonValue row : rows) poses[i++] = new Pose(row.asFloatArray(), shaft, foot);
        opacity = data.require("leg_fade").asFloatArray();
        damageSmoke = particles(data.require("damage_smoke"));
        wreckSmoke = particles(data.require("wreck_smoke"));
        gunBlast = new RegisteredAtlas.FlashTrack("blast", data.require("gun_blast"));
        baseBlast = new RegisteredAtlas.FlashTrack("blast", data.require("base_blast").require("blast"));
        core = new RegisteredAtlas.FlashTrack("core", data.require("base_blast").require("core"));
    }

    private static Vector2 pivot(JsonValue pivots, String name) {
        JsonValue xy = pivots.require(name);
        return new Vector2(xy.getFloat(0), xy.getFloat(1));
    }

    int light(int age) {
        return lights[Math.max(0, age - 1) % lights.length];
    }

    private static float[][] particles(JsonValue clip) {
        float[][] result = new float[clip.size][];
        int i = 0;
        for (JsonValue row : clip) result[i++] = row.asFloatArray();
        return result;
    }

    Pose pose(int variant, int frame) {
        return poses[(variant == 0 ? first : second)[frame - 1]];
    }

    float legOpacity(int defeatAge) {
        int frame = Math.max(0, defeatAge - FADE_START);
        return frame < opacity.length ? opacity[frame] : 0;
    }

    static final class Pose {
        final float bodyScaleY;
        final Affine2[] shafts = new Affine2[4];
        final Affine2[] feet = new Affine2[4];

        Pose(float[] row, Vector2 shaft, Vector2 foot) {
            bodyScaleY = row[0];
            for (int i = 0; i < 4; i++) {
                int p = 1 + i * 6;
                // Convert the source matrix from Flash's downwards Y to SpriteBatch's upwards Y.
                Affine2 limb = new Affine2();
                limb.m00 = row[p];
                limb.m10 = -row[p + 1];
                limb.m01 = -row[p + 2];
                limb.m11 = row[p + 3];
                limb.m02 = row[p + 4];
                limb.m12 = -row[p + 5];
                shafts[i] = new Affine2(limb).translate(shaft.x, -shaft.y);
                // Clip 117 inside 118 counter-rotates by the leg angle on every frame.
                double angle = -Math.atan2(limb.m10, limb.m00);
                Affine2 counter = new Affine2();
                counter.m00 = counter.m11 = (float) Math.cos(angle);
                counter.m10 = (float) Math.sin(angle);
                counter.m01 = -counter.m10;
                feet[i] = limb.translate(foot.x, -foot.y).mul(counter);
            }
        }
    }

    @Override public void dispose() {
        atlas.dispose();
    }
}
