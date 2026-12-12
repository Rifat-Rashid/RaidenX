package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RockyFlyerArtworkTest {
    @Test
    public void registersTheTintedHullAndFourBurstFramesWithTheOriginalCue() throws Exception {
        Path assets = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");
        JsonReader reader = new JsonReader();
        JsonValue flyer = reader.parse(Files.readString(assets.resolve("stage3-flyer-manifest.json")));
        JsonValue stageOne = reader.parse(Files.readString(assets.resolve("stage1-flyer-manifest.json")));
        JsonValue atlas = flyer.require("atlas");
        BufferedImage artwork = ImageIO.read(assets.resolve(atlas.getString("path")).toFile());
        JsonValue frames = atlas.require("frames");
        JsonValue live = frames.require("live").get(0);
        JsonValue hull = frames.require("hull");
        JsonValue burst = frames.require("burst");

        assertEquals(634, flyer.getInt("source_symbol"));
        assertEquals(65229f / 65536, flyer.getFloat("stage_scale_y"), 0);
        assertEquals(-0.25f, flyer.require("hull_origin").getFloat(0), 0);
        assertEquals(0.15f, flyer.require("hull_origin").getFloat(1), 0);
        assertEquals(2, flyer.getInt("defeat_first_frame"));
        assertEquals(167, flyer.getInt("defeat_audio_symbol"));
        assertEquals(stageOne.getString("defeat_audio"), flyer.getString("defeat_audio"));

        for (int i = 0; i < live.size; i++) assertEquals(hull.get(0).getFloat(i), live.getFloat(i), 0);
        assertEquals(22.5f, live.getFloat(4), 0);
        assertEquals(33.3f, live.getFloat(5), 0);
        assertEquals(0xFFB9D1BC, centerPixel(artwork, live));
        assertEquals(0x7FB9D1BD, centerPixel(artwork, hull.get(1)));
        assertEquals(5, hull.size);
        for (int i = 2; i < hull.size; i++) assertTrue(hull.get(i).isNull());

        assertEquals(5, burst.size);
        for (int i = 0; i < 4; i++) {
            JsonValue pose = burst.get(i);
            assertEquals(72 + 18 * i, pose.getInt(2));
            assertEquals(pose.getInt(2) / 2, pose.getInt(4));
            assertEquals(pose.getInt(3) / 2, pose.getInt(5));
            assertEquals(255 - i * 64, centerPixel(artwork, pose) >>> 24);
        }
        assertTrue(burst.get(4).isNull());
    }

    private static int centerPixel(BufferedImage atlas, JsonValue row) {
        return atlas.getRGB(row.getInt(0) + row.getInt(2) / 2, row.getInt(1) + row.getInt(3) / 2);
    }
}
