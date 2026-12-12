package com.genius.raidenx;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

/** Rebuild the portrait margins from the same strips as the desktop artwork exporters. */
final class PortraitEdges {
    private PortraitEdges() {}

    static void cinema(Bitmap page, int x, int y, int w, int h, int depth, int crown) {
        if (depth > 1) {
            Canvas canvas = new Canvas(page);
            Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
            if (crown > 0) {
                extend(canvas, filter, page, x, y, w, Math.min(39, h), y - crown, crown, true);
            }
            extend(canvas, filter, page, x, y + h - depth, w, depth, y + h, 210, false);
            h += crown + 210;
            y -= crown;
        }
        // One texel of padding prevents linear sampling from leaking between neighboring tiles.
        int[] line = new int[Math.max(h, w + 2)];
        for (int side = 0; side < 2; side++) {
            page.getPixels(line, 0, 1, x + side * (w - 1), y, 1, h);
            page.setPixels(line, 0, 1, x - 1 + side * (w + 1), y, 1, h);
        }
        for (int side = 0; side < 2; side++) {
            page.getPixels(line, 0, w + 2, x - 1, y + side * (h - 1), w + 2, 1);
            page.setPixels(line, 0, w + 2, x - 1, y - 1 + side * (h + 1), w + 2, 1);
        }
    }

    private static void extend(Canvas canvas, Paint paint, Bitmap page, int x, int y, int w,
                               int depth, int top, int height, boolean fade) {
        Bitmap strip = Bitmap.createBitmap(page, x, y, w, depth);
        canvas.save();
        canvas.translate(x, top + height);
        canvas.scale(1, -1);
        canvas.drawBitmap(strip, null, new Rect(0, 0, w, height), paint);
        canvas.restore();
        strip.recycle();
        if (fade) {
            int[] line = new int[w];
            for (int i = 0; i * 2 < height; i++) {
                page.getPixels(line, 0, w, x, top + i, w, 1);
                for (int j = 0; j < w; j++) {
                    int a = (line[j] >>> 24) * 2 * i / (height - 1);
                    line[j] = (line[j] & 0xffffff) | (a << 24);
                }
                page.setPixels(line, 0, w, x, top + i, w, 1);
            }
        }
    }

    static void galaxy(Bitmap image, int margin, int height) {
        int width = image.getWidth();
        int[] line = new int[width], seam = new int[width];
        int overlap = 58;
        for (int side : new int[] {-1, 1}) {
            int edge = side == -1 ? margin : margin + height - 1;
            for (int i = 0; i < margin; i++) {
                image.getPixels(line, 0, width, 0, edge - side * (height - 1 - i), width, 1);
                if (i < overlap) image.getPixels(seam, 0, width, 0, edge - side * i, width, 1);
                for (int j = 0; j < width / 2; j++) {
                    int k = width - 1 - j;
                    int p = line[j];
                    line[j] = i < overlap ? mix(seam[j], line[k], i, overlap - 1) : line[k];
                    line[k] = i < overlap ? mix(seam[k], p, i, overlap - 1) : p;
                }
                image.setPixels(line, 0, width, 0, edge + side * (i + 1), width, 1);
            }
        }
    }

    private static int mix(int a, int b, int amount, int total) {
        int color = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int left = (a >>> shift) & 255, right = (b >>> shift) & 255;
            color |= ((left * (total - amount) + right * amount + total / 2) / total) << shift;
        }
        return color;
    }
}
