package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.Test;

import static org.junit.Assert.*;

public final class BossDamageSmokeTest {
    private static final Path ASSETS = Files.isDirectory(Path.of("assets")) ? Path.of("assets") : Path.of("core", "assets");

    private static JsonValue read(String path) throws IOException {
        return new JsonReader().parse(Files.readString(ASSETS.resolve(path)));
    }

    @Test public void bothBossesRetainTheOriginalParticleOrderAndLoop() throws IOException {
        JsonValue data = read("boss-damage-smoke.json");
        assertEquals(60, data.getInt("source_frame_rate"));
        // The walkers use the same sprite 135, without the boss registration transforms.
        JsonValue rows = read("stage1-boss-manifest.json").require("damage_smoke");
        assertEquals(41, rows.size);
        for (int parent : new int[] {596, 657}) {
            BossDamageSmoke smoke = new BossDamageSmoke(parent, data);
            float x = parent == 596 ? -18 / 20f : -199 / 20f;
            float y = parent == 596 ? -108 / 20f : 548 / 20f;
            float scale = parent == 596 ? 1 : 1.25f;
            for (int age = 0; age < rows.size; age++) {
                float[] row = rows.get(age).asFloatArray();
                float[] actual = smoke.particles(age);
                int pos = 0;
                for (int i = 0; i < row.length; i += 4) {
                    if (row[i + 3] == 0) continue;
                    assertEquals(x + scale * row[i], actual[pos++], .00001);
                    assertEquals(y + scale * row[i + 1], actual[pos++], .00001);
                    assertEquals(scale * row[i + 2], actual[pos++], .000001);
                    assertEquals(row[i + 3], actual[pos++], 0);
                }
                assertEquals(pos, actual.length);
                assertSame(actual, smoke.particles(age + 41));
            }
            assertEquals(0, smoke.particles(40).length);
        }
    }

    @Test public void composedSmokeMatchesTheRegisteredSourceMasks() throws IOException {
        JsonValue data = read("boss-damage-smoke.json");
        JsonValue atlas = data.require("atlas");
        BufferedImage texture = ImageIO.read(ASSETS.resolve(atlas.getString("path")).toFile());
        JsonValue tile = atlas.require("frames").require("smoke").get(0);
        BufferedImage particle = texture.getSubimage(tile.getInt(0), tile.getInt(1), tile.getInt(2), tile.getInt(3));
        assertEquals(0xff333333, particle.getRGB(tile.getInt(4), tile.getInt(5)));
        for (int stage = 2; stage <= 3; stage++) {
            BossDamageSmoke smoke = new BossDamageSmoke(stage == 2 ? 596 : 657, data);
            JsonValue original = read("stage" + stage + "-boss-manifest.json");
            int density = original.getInt("pixels_per_unit");
            JsonValue old = original.require("smoke");
            BufferedImage source = ImageIO.read(ASSETS.resolve(old.getString("path")).toFile());
            JsonValue poses = old.require("frames").require("smoke");
            for (int age = 0; age < poses.size; age++) {
                JsonValue pose = poses.get(age);
                float[] row = smoke.particles(age);
                if (pose.isNull()) {
                    assertEquals(0, row.length);
                    continue;
                }
                int w = pose.getInt(2), h = pose.getInt(3);
                BufferedImage frame = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
                Graphics2D g = frame.createGraphics();
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                for (int i = 0; i < row.length; i += 4) {
                    double scale = row[i + 2] * density / data.getFloat("pixels_per_unit");
                    AffineTransform transform = AffineTransform.getTranslateInstance(
                            pose.getInt(4) + row[i] * density, pose.getInt(5) + row[i + 1] * density);
                    transform.scale(scale, scale);
                    transform.translate(-tile.getInt(4), -tile.getInt(5));
                    g.setComposite(AlphaComposite.SrcOver.derive(row[i + 3]));
                    g.drawImage(particle, transform, null);
                }
                g.dispose();
                int[] expected = source.getRGB(pose.getInt(0), pose.getInt(1), w, h, null, 0, w);
                int[] actual = frame.getRGB(0, 0, w, h, null, 0, w);
                long error = 0;
                for (int i = 0; i < expected.length; i++) {
                    error += Math.abs((expected[i] >>> 24) - (actual[i] >>> 24));
                }
                // Linear filtering the shared gradient differs slightly from rasterizing the vectors per pose.
                double mean = (double) error / expected.length;
                assertTrue("Stage " + stage + ", tick " + age + ", mean alpha deviation " + mean, mean < 2);
            }
        }
    }
}
