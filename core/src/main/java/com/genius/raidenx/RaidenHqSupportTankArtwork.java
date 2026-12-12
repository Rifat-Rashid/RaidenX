package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

/** Registered parts for the arriving, active, and defeated Stage 8 support tank. */
final class RaidenHqSupportTankArtwork implements Disposable {
    final float stageScaleY;
    final float turretX;
    final float turretY;
    final float turretRotationOffset;

    private final RegisteredAtlas atlas;
    private final ShellPose[] shellPoses;
    private final int portalFrames;
    private final int wreckFrames;
    private final int defeatFirstFrame;
    private final int defeatFrames;
    private final float[] defeatBodyOpacity;

    RaidenHqSupportTankArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("stage8-support-tank-manifest.json"));
        stageScaleY = data.getFloat("stage_scale_y");
        float[] turretOrigin = data.require("turret_origin").asFloatArray();
        turretX = turretOrigin[0];
        turretY = turretOrigin[1];
        turretRotationOffset = data.getFloat("turret_rotation_offset");
        JsonValue definitions = data.require("shell_frames");
        shellPoses = new ShellPose[definitions.size];
        int index = 0;
        for (JsonValue pose : definitions) shellPoses[index++] = new ShellPose(pose);
        defeatFirstFrame = data.getInt("defeat_first_frame");
        defeatBodyOpacity = data.require("defeat_body_opacity").asFloatArray();
        atlas = new RegisteredAtlas(data.require("atlas"), data.getFloat("pixels_per_unit"));
        portalFrames = atlas.length("portal");
        wreckFrames = atlas.length("wreck");
        defeatFrames = atlas.length("defeat");
    }

    ShellPose shellPose(int frame) { return shellPoses[Math.min(frame, shellPoses.length) - 1]; }
    RegisteredAtlasFrame portal(int frame) { return frame <= portalFrames ? atlas.frame("portal", frame - 1) : null; }
    RegisteredAtlasFrame hull(boolean hit) { return atlas.frame(hit ? "hull_hit" : "hull", 0); }
    RegisteredAtlasFrame turret(int frame, boolean hit) { return atlas.frame(hit ? "turret_hit" : "turret", frame - 1); }
    RegisteredAtlasFrame wreck(int age) { return atlas.frame("wreck", Math.min(age, wreckFrames - 1)); }

    RegisteredAtlasFrame defeat(int healthFrame) {
        int age = healthFrame - defeatFirstFrame;
        return age >= 0 && age < defeatFrames ? atlas.frame("defeat", age) : null;
    }

    float bodyOpacity(int healthFrame) {
        int age = healthFrame - defeatFirstFrame;
        if (age < 0) return 1;
        return age < defeatBodyOpacity.length ? defeatBodyOpacity[age] : 0;
    }

    @Override
    public void dispose() {
        atlas.dispose();
    }

    static final class ShellPose {
        final float yOffset;
        final float scale;
        final float opacity;

        ShellPose(JsonValue row) {
            yOffset = row.getFloat(0);
            scale = row.getFloat(1);
            opacity = row.getFloat(2);
        }
    }
}
