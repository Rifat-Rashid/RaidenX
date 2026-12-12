package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.*;

public class StartupArtworkTest {
    private static final Path ASSETS = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");

    private static JsonValue read(String path) throws IOException {
        return new JsonReader().parse(Files.readString(ASSETS.resolve(path)));
    }

    @Test
    public void keepsTheLiveTitleStarAndMusicClocks() throws IOException {
        StartupArtwork intro = new StartupArtwork(read("startup-intro-manifest.json"), read("startup-layers.json"));
        assertEquals(6, intro.frameBeforeMusic(0));
        assertEquals(135, intro.frameBeforeMusic(intro.secondsBeforeMusic));
        assertEquals(136, intro.frameWithMusic(0));
        assertEquals(243, intro.frameWithMusic(7.183f / 2));
        assertEquals(350, intro.frameWithMusic(7.183f));
        assertFalse(intro.showsStarfield(114));
        assertTrue(intro.showsStarfield(115));
        assertTrue(intro.showsStarfield(347));
        assertFalse(intro.showsStarfield(348));
        assertEquals(71, intro.starfieldTick(3));
        assertTrue(StartupArtwork.isTitleFade(34));
        assertFalse(StartupArtwork.isTitleFade(35));
        for (int frame = 6; frame < 35; frame++) assertEquals(0, intro.layersAt(frame).length);
        assertEquals(0, intro.layersAt(136).length);
        // The logo remains in place while two separate lines fade in.
        assertSame(intro.layersAt(196)[0], intro.layersAt(301)[0]);
        assertEquals(4, intro.layersAt(301).length);
    }

    @Test
    public void reconstructsEveryPortraitFrameIncludingStarfieldTransparency() throws IOException {
        JsonValue manifest = read("startup-intro-manifest.json");
        JsonValue plan = read("startup-layers.json");
        StartupArtwork intro = new StartupArtwork(manifest, plan);
        BufferedImage atlas = ImageIO.read(ASSETS.resolve(plan.getString("atlas")).toFile());
        assertTrue(atlas.getWidth() <= 2048 && atlas.getHeight() <= 2048);
        int width = manifest.getInt("tile_width"), height = manifest.getInt("tile_height");
        int margin = (height - (int) ViewportLayout.WORLD_HEIGHT) / 2;
        int columns = manifest.getInt("columns"), perPage = columns * manifest.getInt("rows");
        int[] tiles = manifest.require("tiles_by_source_frame").asIntArray();
        String[] paths = manifest.require("atlas_paths").asStringArray();
        int[] expected = new int[width * height], actual = new int[width * height];
        int page = -1;
        BufferedImage original = null;
        for (int frame = 35; frame <= intro.lastFrame; frame++) {
            int tile = tiles[frame];
            if (page != tile / perPage) {
                page = tile / perPage;
                original = ImageIO.read(ASSETS.resolve(paths[page]).toFile());
            }
            original.getRGB(tile % columns * width, tile % perPage / columns * height,
                    width, height, expected, 0, width);
            Arrays.fill(actual, 0);
            for (StartupArtwork.Layer layer : intro.layersAt(frame)) {
                if (layer.backdrop) {
                    assertEquals(1, layer.width * layer.height);
                    Arrays.fill(actual, atlas.getRGB(layer.x, layer.y));
                } else {
                    atlas.getRGB(layer.x, layer.y, layer.width, layer.height, actual,
                            (margin + layer.top) * width + layer.left, width);
                }
            }
            assertArrayEquals("Root frame " + frame, expected, actual);
        }
    }
}
