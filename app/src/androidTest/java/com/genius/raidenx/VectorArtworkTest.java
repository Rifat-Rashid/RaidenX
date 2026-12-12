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
        Context game = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context tests = InstrumentationRegistry.getInstrumentation().getContext();
        boolean export = "true".equals(InstrumentationRegistry.getArguments().getString("exportVectors"));
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream file = game.getAssets().open(VectorArtwork.FILE)) {
            byte[] buffer = new byte[32768];
            for (int n; (n = file.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
        }
        VectorArtwork artwork = new VectorArtwork(bytes.toByteArray());
        artwork.prepareMenu();
        artwork.prepareMenu(); // Entering the intro again must reuse any work already in progress.
        int count = 0;
        long total = 0;
        StringBuilder failures = new StringBuilder();
        for (String reference : tests.getAssets().list("gfx")) {
            if (!reference.endsWith(".ref")) continue;
            String file = reference.substring(0, reference.length() - 4);
            String path = "gfx/" + file;
            assertTrue(path, artwork.contains(path));
            long start = System.nanoTime();
            Bitmap actual = artwork.render(path);
            long elapsed = (System.nanoTime() - start) / 1000000;
            total += elapsed;
            try (InputStream input = tests.getAssets().open("gfx/" + reference)) {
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
                double error = visibleError(original, actual);
                original.recycle();
                Log.i("VectorTest", file + " error=" + error + " ms=" + elapsed);
                // A one-pixel edge change accounts for more of the tiny missile and fading bonus outlines.
                double limit = file.equals("start-screen-homing.png") || file.startsWith("ending-bonus-")
                        ? 0.12 : 0.04;
                if (error > limit) failures.append(file).append(' ').append(error).append('\n');
                if (export) {
                    File dir = new File(game.getCacheDir(), "vectors");
                    assertTrue(dir.isDirectory() || dir.mkdirs());
                    try (FileOutputStream png = new FileOutputStream(new File(dir, file))) {
                        assertTrue(actual.compress(Bitmap.CompressFormat.PNG, 100, png));
                    }
                }
                count++;
            } finally {
                actual.recycle();
            }
        }
        Log.i("VectorTest", "Rendered " + count + " pages in " + total + " ms");
        assertEquals(108, count);
        assertEquals("", failures.toString());
    }

    // Compare visible colors and coverage. Transparent margins must not hide a missing drawing.
    private static double visibleError(Bitmap reference, Bitmap actual) {
        int w = reference.getWidth();
        int[] left = new int[w], right = new int[w];
        long error = 0, coverage = 0;
        for (int y = 0; y < reference.getHeight(); y++) {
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
        }
        return error / (4.0 * Math.max(1, coverage));
    }
}
