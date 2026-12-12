package com.genius.raidenx;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.audio.Sound;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.Disposable;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;

final class GameOverArtwork implements Disposable {
    final Texture announcement;
    final Color announcementDimmer;
    final Texture rankingBackdrop;
    final Texture rankingForeground;
    final Texture retryIdle;
    final Texture retryActive;
    final Rectangle retryPlacement;
    final Rectangle retryHit;
    final Sound cue;
    final int announcementTick;
    final int fadeStartTick;
    final int rankingTick;
    private final int[] fade;

    GameOverArtwork() {
        JsonValue data = new JsonReader().parse(Gdx.files.internal("game-over-manifest.json"));
        announcement = texture(data.getString("announcement_path"));
        announcementDimmer = new Color(0, 0, 0, data.getInt("announcement_dimmer_alpha") / 255f);
        rankingBackdrop = texture(data.getString("ranking_backdrop_path"));
        rankingForeground = texture(data.getString("ranking_foreground_path"));
        JsonValue retry = data.require("retry");
        retryIdle = texture(retry.getString("idle_path"));
        retryActive = texture(retry.getString("active_path"));
        retryPlacement = rectangle(retry.require("rect"));
        retryHit = rectangle(retry.require("hit_rect"));
        cue = Gdx.audio.newSound(Gdx.files.internal(data.getString("cue_path")));
        announcementTick = data.getInt("announcement_tick");
        fadeStartTick = data.getInt("fade_start_tick");
        rankingTick = data.getInt("ranking_tick");
        fade = data.require("fade_alpha_255").asIntArray();
    }

    float fadeAt(int tick) {
        return tick < fadeStartTick ? 0 : fade[Math.min(fade.length - 1, tick - fadeStartTick)] / 255f;
    }

    private static Texture texture(String path) {
        return new Texture(Gdx.files.internal(path));
    }

    private static Rectangle rectangle(JsonValue data) {
        return new Rectangle(data.getFloat(0), data.getFloat(1), data.getFloat(2), data.getFloat(3));
    }

    @Override
    public void dispose() {
        announcement.dispose();
        rankingBackdrop.dispose();
        rankingForeground.dispose();
        retryIdle.dispose();
        retryActive.dispose();
        cue.dispose();
    }
}
