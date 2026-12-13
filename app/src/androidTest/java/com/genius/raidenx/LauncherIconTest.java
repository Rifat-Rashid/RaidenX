package com.genius.raidenx;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.io.FileOutputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class LauncherIconTest {
    @Test public void launcherShowsTheRedXAndFighter() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.genius.raidenx", app.getPackageName());
        assertEquals(Build.VERSION_CODES.N, app.getApplicationInfo().minSdkVersion);
        Drawable icon = app.getPackageManager().getApplicationIcon(app.getPackageName());
        if (Build.VERSION.SDK_INT >= 26) {
            assertTrue(icon instanceof AdaptiveIconDrawable);
            if (Build.VERSION.SDK_INT >= 33) {
                assertNotNull(((AdaptiveIconDrawable) icon).getMonochrome());
            }
        }
        Bitmap preview = Bitmap.createBitmap(288, 288, Bitmap.Config.ARGB_8888);
        try {
            icon.setBounds(0, 0, preview.getWidth(), preview.getHeight());
            icon.draw(new Canvas(preview));
            try (FileOutputStream file = new FileOutputStream(new File(app.getCacheDir(), "launcher.png"))) {
                assertTrue(preview.compress(Bitmap.CompressFormat.PNG, 100, file));
            }
            // The upper right contains the X. The lower left contains the red wing.
            assertTrue("Missing red X", redPixels(preview, 201, 89) > 220);
            assertTrue("Missing red fighter", redPixels(preview, 85, 182) > 100);
        } finally {
            preview.recycle();
        }
    }

    private static int redPixels(Bitmap image, int left, int top) {
        int count = 0;
        for (int y = top; y < top + 40; y++) {
            for (int x = left; x < left + 40; x++) {
                int pixel = image.getPixel(x, y);
                if (Color.red(pixel) > 140 && Color.red(pixel) > Color.blue(pixel) + 60) count++;
            }
        }
        return count;
    }
}
