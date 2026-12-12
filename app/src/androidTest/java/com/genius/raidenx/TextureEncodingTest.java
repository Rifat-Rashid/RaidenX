package com.genius.raidenx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class TextureEncodingTest {
    @Test public void decodedPixelsMatchTheSourcePngs() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        int images = 0;
        try (BufferedReader rows = new BufferedReader(new InputStreamReader(
                instrumentation.getContext().getAssets().open("texture-hashes.txt"), StandardCharsets.US_ASCII))) {
            for (String line; (line = rows.readLine()) != null; ) {
                String[] row = line.split(" ");
                try (InputStream input = instrumentation.getTargetContext().getAssets().open(row[1])) {
                    Bitmap bitmap = BitmapTextureData.decode(input);
                    try {
                        ByteBuffer pixels = ByteBuffer.allocate(bitmap.getByteCount());
                        bitmap.copyPixelsToBuffer(pixels);
                        MessageDigest sha = MessageDigest.getInstance("SHA-256");
                        for (int y = 0; y < bitmap.getHeight(); y++) {
                            sha.update(pixels.array(), y * bitmap.getRowBytes(), bitmap.getWidth() * 4);
                        }
                        StringBuilder hex = new StringBuilder();
                        for (byte b : sha.digest()) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
                        assertEquals(row[1], row[0], hex.toString());
                        images++;
                    } finally {
                        bitmap.recycle();
                    }
                }
            }
        }
        assertTrue(images > 0);
    }
}
