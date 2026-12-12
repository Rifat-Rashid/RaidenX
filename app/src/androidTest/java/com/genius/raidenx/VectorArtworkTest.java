package com.genius.raidenx;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class VectorArtworkTest {
    @Test public void comparePortraitArtworkToOriginalPages() throws Exception {
        compareBank(VectorArtwork.FILE, 108);
    }

    @Test public void compareCombatArtworkToOriginalPages() throws Exception {
        compareBank(VectorArtwork.COMBAT, 233);
    }

    @Test public void compareTerrainArtworkToOriginalPages() throws Exception {
        compareBank(VectorArtwork.TERRAIN, 58);
    }

    private void compareBank(String bank, int expected) throws Exception {
        Context game = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context tests = InstrumentationRegistry.getInstrumentation().getContext();
        boolean export = "true".equals(InstrumentationRegistry.getArguments().getString("exportVectors"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream file = game.getAssets().open(bank)) {
            byte[] buffer = new byte[32768];
            for (int n; (n = file.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
        }
        VectorArtwork artwork = new VectorArtwork(bytes.toByteArray());
        if (bank.equals(VectorArtwork.FILE)) {
            artwork.prepareMenu();
            artwork.prepareMenu(); // Entering the intro again must reuse any work already in progress.
        }
        int count = 0;
        long total = 0;
        StringBuilder failures = new StringBuilder();
        for (String path : artwork.names()) {
            String file = path.substring("gfx/".length());
            assertTrue(path, artwork.contains(path));
            long start = System.nanoTime();
            Bitmap actual = artwork.render(path);
            long elapsed = (System.nanoTime() - start) / 1000000;
            total += elapsed;
            try (InputStream input = tests.getAssets().open(path + ".ref")) {
                Bitmap original = BitmapFactory.decodeStream(input);
                assertEquals(path, original.getWidth(), actual.getWidth());
                assertEquals(path, original.getHeight(), actual.getHeight());
                assertFalse(path, actual.isPremultiplied());
                if (file.equals("cinema-0.png")) {
                    Bitmap restored = artwork.render(path);
                    assertNotSame(actual, restored);
                    assertTrue("Regenerated menu differs from prefetched artwork", actual.sameAs(restored));
                    restored.recycle();
                }
                boolean terrain = bank.equals(VectorArtwork.TERRAIN);
                double error = visibleError(original, actual, terrain && actual.getWidth() == 300 ? path : null);
                original.recycle();
                Log.i("VectorTest", file + " error=" + error + " ms=" + elapsed);
                // Small sprites and fading outlines are sensitive to subpixel edge coverage.
                double limit = terrain ? 0.015 : 0.04;
                if (bank.equals(VectorArtwork.COMBAT) && (actual.getWidth() <= 100 ||
                        file.equals("projectile-atlas.png") || file.equals("stage1-flyer.png") ||
                        file.equals("weapons/bomb-blue-atlas-10.png"))) limit = 0.05;
                if (file.equals("start-screen-homing.png") || file.startsWith("ending-bonus-")) limit = 0.12;
                if (error > limit) failures.append(file).append(' ').append(error).append('\n');
                if (export) {
                    File target = new File(game.getCacheDir(), "vectors/" + file);
                    File dir = target.getParentFile();
                    assertTrue(dir.isDirectory() || dir.mkdirs());
                    try (FileOutputStream png = new FileOutputStream(target)) {
                        assertTrue(actual.compress(Bitmap.CompressFormat.PNG, 100, png));
                    }
                }
                count++;
            } finally {
                actual.recycle();
            }
        }
        Log.i("VectorTest", "Rendered " + count + " pages in " + total + " ms");
        assertEquals(expected, count);
        assertEquals("", failures.toString());
    }

    // Compare visible colors and coverage. Transparent margins must not hide a missing drawing.
    private static double visibleError(Bitmap reference, Bitmap actual, String strip) {
        int w = reference.getWidth();
        int[] left = new int[w], right = new int[w];
        long error = 0, coverage = 0;
        for (int y = 0; y < reference.getHeight(); y++) {
            long previous = error;
            reference.getPixels(left, 0, w, 0, y, w, 1);
            actual.getPixels(right, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int a = left[x] >>> 24, b = right[x] >>> 24;
                coverage += Math.max(a, b);
                error += Math.abs(a - b);
                for (int shift = 0; shift < 24; shift += 8) {
                    error += Math.abs(((left[x] >>> shift) & 255) * a - ((right[x] >>> shift) & 255) * b) / 255;
                }
            }
            // A single bad row at a strip boundary is easy to miss in a page average.
            if (strip != null && (y == 0 || y == reference.getHeight() - 1)) {
                double rowError = (error - previous) / (4.0 * 255 * w);
                assertTrue(strip + " row " + y + " error=" + rowError, rowError < 0.015);
            }
        }
        return error / (4.0 * Math.max(1, coverage));
    }
}
