package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.*;

public final class RedBombArtworkTest {
    private static final Path ASSETS = Files.isDirectory(Path.of("assets"))
            ? Path.of("assets") : Path.of("core", "assets");

    private static JsonValue read(String file) throws Exception {
        return new JsonReader().parse(Files.readString(ASSETS.resolve(file)));
    }

    @Test public void sourceFramesKeepTheOriginalBlanksAndClipBounds() throws Exception {
        JsonValue source = read("weapon-manifest.json").require("bombs").require("red").require("timeline");
        int[] cells = source.require("tiles_by_source_frame").asIntArray();
        JsonValue data = read("red-bomb-layers.json");
        assertEquals(cells.length, data.require("frames").size);
        RedBombArtwork art = new RedBombArtwork(data);
        assertEquals(31, data.getInt("last_launch"));
        for (int i = 0; i < cells.length; i++) {
            assertEquals("frame " + i, cells[i] < 0, art.frame(i).length == 0);
            for (float[] layer : art.frame(i)) {
                assertEquals(9, layer.length);
                assertTrue(layer[0] >= -141 && layer[1] >= -340);
                assertTrue(layer[0] + layer[2] <= 141.0001 && layer[1] + layer[3] <= 302.0001);
                assertTrue(layer[2] > 0 && layer[3] > 0 && layer[4] > 0 && layer[4] <= 256);
            }
        }
        assertEquals(0, art.frame(92).length);
        // The vertically stretched layer is cropped at *both* edges on frame 61.
        float[] column = art.frame(61)[4];
        assertEquals(-340, column[1], 0);
        assertEquals(642, column[3], 0);
        assertTrue(column[6] > 363 && column[8] < 723);
        assertEquals(4, art.frame(65).length);
    }

    @Test public void symbolOnlyMovesKeepTheirLastMatrixAndOpacity() throws Exception {
        RedBombArtwork art = new RedBombArtwork(read("red-bomb-layers.json"));
        // Sprite 1355 depth 4 changes from shape 1353 to 1354 without a new transform.
        float[] before = art.frame(43)[1];
        float[] after = art.frame(44)[1];
        for (int i = 0; i <= 4; i++) assertEquals(before[i], after[i], 0);
        assertEquals(128, after[4], 0);
        assertEquals(71, after[0] + after[2] / 2, .0001);
        assertEquals(-91.05, after[1] + after[3] / 2, .0001);
        assertEquals(362, after[5] - before[5], 0);
        assertEquals(2, art.frame(82).length);
    }

    @Test public void croppedLaunchRetainsItsRegisteredPixels() throws Exception {
        JsonValue source = read("weapon-manifest.json").require("bombs").require("red").require("timeline");
        RedBombArtwork art = new RedBombArtwork(read("red-bomb-layers.json"));
        BufferedImage launch = ImageIO.read(ASSETS.resolve("gfx/weapons/red-bomb-launch.png").toFile());
        BufferedImage page = null;
        int columns = source.getInt("columns");
        int rows = source.getInt("rows");
        for (int tick = 2; tick <= 31; tick++) {
            assertEquals(1, art.frame(tick).length);
            float[] layer = art.frame(tick)[0];
            int cell = source.require("tiles_by_source_frame").getInt(tick);
            if (cell % (columns * rows) == 0) {
                String path = source.require("atlas_paths").getString(cell / (columns * rows));
                page = ImageIO.read(ASSETS.resolve(path).toFile());
            }
            int left = cell % columns * source.getInt("tile_width") + 141 + (int) layer[0];
            int top = cell / columns % rows * source.getInt("tile_height") + 340 + (int) layer[1];
            for (int y = 0; y < layer[3]; y++) {
                for (int x = 0; x < layer[2]; x++) {
                    assertEquals(page.getRGB(left + x, top + y),
                            launch.getRGB((int) layer[5] + x, (int) layer[6] + y));
                }
            }
        }
    }
}
