package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StageOneFlyerArtworkTest {
    @Test
    public void packsOnlyTheFourAuthoredFlyerDefeatPosesAndTheirCue() throws Exception {
        Path assets = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");
        JsonValue manifest = new JsonReader().parse(Files.readString(assets.resolve("stage1-flyer-manifest.json")));
        JsonValue frames = manifest.require("atlas").require("frames");
        JsonValue hull = frames.require("hull");
        JsonValue burst = frames.require("burst");
        Path atlasPath = assets.resolve(manifest.require("atlas").getString("path"));
        BufferedImage atlas = ImageIO.read(atlasPath.toFile());

        assertTrue(StageOneFlyerArtwork.matches(169));
        assertTrue(StageOneFlyerArtwork.matches(170));
        assertFalse(StageOneFlyerArtwork.matches(634));
        assertEquals(2, manifest.getInt("defeat_first_frame"));
        assertEquals(5, hull.size);
        assertEquals(5, burst.size);
        assertEquals(255, centerAlpha(atlas, hull.get(0)));
        assertEquals(127, centerAlpha(atlas, hull.get(1)));
        assertEquals(22.5f, hull.get(0).getFloat(4), 0);
        assertEquals(33.3f, hull.get(0).getFloat(5), 0);
        for (int frame = 2; frame < hull.size; frame++) assertTrue(hull.get(frame).isNull());

        for (int frame = 0; frame < 4; frame++) {
            JsonValue pose = burst.get(frame);
            assertEquals(72 + frame * 18, pose.getInt(2));
            assertEquals(pose.getInt(2) / 2, pose.getInt(4));
            assertEquals(pose.getInt(3) / 2, pose.getInt(5));
            assertEquals(255 - frame * 64, centerAlpha(atlas, pose));
        }
        assertTrue(burst.get(4).isNull());

        try (AudioInputStream audio = AudioSystem.getAudioInputStream(assets.resolve(manifest.getString("defeat_audio")).toFile())) {
            assertEquals(8607, audio.getFrameLength());
            assertEquals(11025, audio.getFormat().getSampleRate(), 0);
            assertEquals(1, audio.getFormat().getChannels());
        }
    }

    private static int centerAlpha(BufferedImage atlas, JsonValue row) {
        return atlas.getRGB(row.getInt(0) + row.getInt(2) / 2, row.getInt(1) + row.getInt(3) / 2) >>> 24;
    }
}
