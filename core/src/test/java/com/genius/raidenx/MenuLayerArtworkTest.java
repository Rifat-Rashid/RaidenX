package com.genius.raidenx;

import com.badlogic.gdx.math.Affine2;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.*;

public final class MenuLayerArtworkTest {
    private static MenuLayerArtwork read(String name, int length) throws Exception {
        Path assets = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");
        String prefix = "menu-" + name + "-layers";
        JsonValue data = new JsonReader().parse(Files.readString(assets.resolve(prefix + ".json")));
        assertEquals(length, data.require("frames").size);
        MenuLayerArtwork art = new MenuLayerArtwork(name, data);
        int textCount = data.require("text").size;
        int count = textCount + data.require("effects").size;
        for (String kind : new String[]{"text", "effects"}) {
            String suffix = kind.equals("text") ? "-text.png" : "-fx.png";
            BufferedImage page = ImageIO.read(assets.resolve("gfx/" + prefix + suffix).toFile());
            for (JsonValue entry : data.require(kind)) {
                int[] rect = entry.asIntArray();
                assertTrue(rect[0] + rect[2] < page.getWidth());
                assertTrue(rect[1] + rect[3] < page.getHeight());
            }
        }
        for (int i = 0; i < length; i++) {
            boolean effect = false;
            for (float[] layer : art.frame(i)) {
                assertEquals(11, layer.length);
                assertTrue(layer[0] >= 0 && layer[0] < count);
                if (layer[0] >= textCount) effect = true;
                else assertFalse("Text must precede the tint shader", effect);
                assertTrue(layer[10] > 0 && layer[10] <= 256);
            }
        }
        return art;
    }

    @Test public void startRestartsSparksOnEachHoldAndLoopsUntilRelease() throws Exception {
        MenuLayerArtwork art = read("start", 185);
        TitleAnimation title = new TitleAnimation();
        title.reset(150.05f, 245);
        assertEquals(0, title.startFrame(false));
        for (int i = 0; i < 150; i++) title.tick();
        assertEquals(0, title.startFrame(false));
        assertEquals(1, title.startFrame(true));
        assertEquals(1, art.frame(0).length);
        assertEquals(2, art.frame(1).length);
        assertEquals(3, art.frame(10).length);
        for (int tick = 1; tick <= 334; tick++) {
            title.tick();
            assertEquals(1 + tick, title.startFrame(true));
            float[][] layers = art.frame(title.startFrame(true));
            if (tick >= 109) {
                assertSame(art.frame(110 + (tick - 109) % 75), layers);
                assertTrue(layers.length > 1);
            }
        }
        assertNotEquals(art.frame(110)[1][1], art.frame(111)[1][1], .001f);
        assertEquals(0, title.startFrame(false));
        assertEquals(1, title.startFrame(true));
        title.tick();
        title.reset(150.05f, 245);
        assertEquals(1, title.startFrame(true));
        Affine2 pose = new Affine2();
        Rectangle viewport = new Rectangle(20, 30, 600, 700);
        MenuLayerArtwork.place(pose, art.frame(0)[0], viewport, 2, 760);
        assertEquals(233, pose.m02, .001);
        assertEquals(110, pose.m12, .001);
        assertEquals(175, pose.m00, .001);
        assertEquals(60, pose.m11, .001);
        // Upper-left corner of shape 1080 after the nested Flash rotations.
        MenuLayerArtwork.place(pose, art.frame(1)[1], viewport, 2, 760);
        assertEquals(437.8325, pose.m02 + pose.m01, .001);
        assertEquals(245.3699, pose.m12 + pose.m11, .001);
    }

    @Test public void launchRemovesLabelsAtTwelveAndEndsWithEmptyFrames() throws Exception {
        MenuLayerArtwork art = read("confirm", 38);
        assertEquals(0, art.frame(0).length);
        assertEquals(3, art.frame(1).length);
        assertEquals(7, art.frame(11).length);
        assertEquals(6, art.frame(12).length);
        assertEquals(1, art.frame(31).length);
        for (int i = 32; i <= 37; i++) assertEquals(0, art.frame(i).length);
        // First spark is placed at (3220 - 840, 5589 - 640) twips.
        float[] spark = art.frame(1)[2];
        assertEquals(119, spark[5] + spark[1] / 2, .001);
        assertEquals(247.45, spark[6] + spark[4] / 2, .001);
        assertEquals(13, art.frame(31)[0][10], 0);
    }
}
