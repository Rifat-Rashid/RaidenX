package com.genius.raidenx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Indexed Flash paths, paints and ordered draws. Decode only when libGDX needs a texture. */
final class VectorArtwork {
    static final String FILE = "gfx/portraits.rxv";
    static final String COMBAT = "gfx/combat.rxv";
    static final String TERRAIN = "gfx/terrain.rxv";
    private static final int HALF = 3, FOREST = 4, DESERT = 5;
    private static final int MARKER = 0xffff;
    private final byte[] data;
    private final Map<String, Integer> pages = new HashMap<>();
    private final int[] paths;
    private final int[] paints;
    private static final String MENU_PAGE = "gfx/cinema-0.png";
    private FutureTask<Bitmap> pendingMenu;

    VectorArtwork(byte[] data) {
        this.data = data;
        ByteBuffer in = ByteBuffer.wrap(data);
        if (in.getInt() != 0x52585631) throw new IllegalArgumentException("Unsupported RXV file");
        int count = in.getChar();
        for (int i = 0; i < count; i++) {
            byte[] name = new byte[in.getChar()];
            in.get(name);
            pages.put(new String(name, StandardCharsets.US_ASCII), in.position());
            in.getInt(); // width and height
            skipBlock(in);
        }
        paths = offsets(in);
        paints = offsets(in);
        if (in.hasRemaining()) throw new IllegalArgumentException("Trailing artwork data");
    }

    private static int[] offsets(ByteBuffer in) {
        int[] index = new int[in.getChar()];
        for (int i = 0; i < index.length; i++) {
            index[i] = in.position();
            skipBlock(in);
        }
        return index;
    }

    private static void skipBlock(ByteBuffer in) {
        int length = in.getInt();
        if (length < 0 || length > in.remaining()) throw new IllegalArgumentException("Invalid block size");
        in.position(in.position() + length);
    }

    boolean contains(String name) {
        return pages.containsKey(name);
    }

    Iterable<String> names() {
        return pages.keySet();
    }

    // Called on the GL thread at the start of the intro. Hold at most one page until upload.
    void prepareMenu() {
        if (pendingMenu != null) return;
        pendingMenu = new FutureTask<>(() -> rasterize(MENU_PAGE));
        Thread worker = new Thread(pendingMenu, "RaidenX menu art");
        worker.setPriority(Thread.MIN_PRIORITY);
        worker.start();
    }

    Bitmap render(String name) {
        if (pendingMenu == null || !MENU_PAGE.equals(name)) return rasterize(name);
        try {
            return pendingMenu.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Menu loading interrupted", interrupted);
        } catch (ExecutionException error) {
            throw new IllegalStateException("Could not prepare menu", error.getCause());
        } finally {
            pendingMenu = null;
        }
    }

    private Bitmap rasterize(String name) {
        Integer offset = pages.get(name);
        if (offset == null) throw new IllegalArgumentException("Missing vector artwork " + name);
        ByteBuffer in = ByteBuffer.wrap(data);
        in.position(offset);
        Bitmap image = Bitmap.createBitmap(in.getChar(), in.getChar(), Bitmap.Config.ARGB_8888);
        int length = in.getInt();
        in.limit(in.position() + length);
        int tint = new Page(image).draw(in);
        if (in.hasRemaining()) throw new IllegalArgumentException("Incomplete artwork " + name);
        straightAlpha(image, tint);
        return image;
    }

    // Canvas stores premultiplied pixels. libGDX and the tint shader expect straight RGBA.
    // Convert in strips to avoid a second full-size copy of a cinematic page.
    private static void straightAlpha(Bitmap image, int tint) {
        int width = image.getWidth();
        int[] pixels = new int[width * Math.min(image.getHeight(), 64)];
        for (int y = 0; y < image.getHeight(); y += 64) {
            int h = Math.min(64, image.getHeight() - y);
            image.getPixels(pixels, 0, width, 0, y, width, h);
            if (tint != 0) {
                for (int i = 0; i < width * h; i++) pixels[i] = terrainColor(pixels[i], tint);
            }
            image.setPremultiplied(false);
            image.setPixels(pixels, 0, width, 0, y, width, h);
            if (y + h < image.getHeight()) image.setPremultiplied(true);
        }
    }

    // Match the SWF's 50% stage tint after compositing. Harbour and factory stay
    // transparent so their previous stage can scroll over the first few rows.
    private static int terrainColor(int pixel, int tint) {
        int rgb = (pixel & 0x00fefefe) >>> 1;
        int alpha = pixel >>> 24;
        if (alpha == 255 || tint == HALF) return (alpha << 24) | rgb;
        int base = tint == FOREST ? 0x002000 : 0x484430;
        int result = 0xff000000;
        for (int shift = 0; shift < 24; shift += 8) {
            int foreground = (rgb >>> shift) & 255;
            int background = (base >>> shift) & 255;
            result |= ((foreground * alpha + background * (255 - alpha) + 127) / 255) << shift;
        }
        return result;
    }

    private static int delta(ByteBuffer in) {
        int value = 0;
        for (int shift = 0; shift < 32; shift += 7) {
            int b = in.get() & 255;
            value |= (b & 127) << shift;
            if (b < 128) return (value >>> 1) ^ -(value & 1);
        }
        throw new IllegalArgumentException("Invalid path delta");
    }

    private static Path path(ByteBuffer in) {
        Path shape = new Path();
        shape.setFillType(Path.FillType.EVEN_ODD);
        int x = 0, y = 0;
        while (in.hasRemaining()) {
            int op = in.get();
            if (op == 3) {
                shape.close();
                continue;
            }
            x += delta(in);
            y += delta(in);
            if (op == 0) shape.moveTo(x / 20f, y / 20f);
            else if (op == 1) shape.lineTo(x / 20f, y / 20f);
            else if (op == 2) {
                int cx = x, cy = y;
                x += delta(in);
                y += delta(in);
                shape.quadTo(cx / 20f, cy / 20f, x / 20f, y / 20f);
            } else throw new IllegalArgumentException("Unknown path command " + op);
        }
        return shape;
    }

    // Discard decoded Android objects after upload. The compact bank survives context loss.
    private final class Page {
        final Path[] shapes = new Path[paths.length];
        final Paint[] brushes = new Paint[paints.length];
        final ByteBuffer block = ByteBuffer.wrap(data);
        final Matrix matrix = new Matrix();
        final float[] values = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        final Bitmap image;
        final Canvas canvas;

        Page(Bitmap image) {
            this.image = image;
            canvas = new Canvas(image);
        }

        ByteBuffer read(int start) {
            block.clear();
            block.position(start);
            int length = block.getInt();
            block.limit(block.position() + length);
            return block;
        }

        Matrix transform(ByteBuffer in) {
            values[0] = in.getFloat();
            values[3] = in.getFloat();
            values[1] = in.getFloat();
            values[4] = in.getFloat();
            values[2] = in.getFloat();
            values[5] = in.getFloat();
            matrix.setValues(values);
            return matrix;
        }

        Paint paint(ByteBuffer in) {
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            float width = in.getFloat();
            if (width != 0) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(width);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeCap(Paint.Cap.ROUND);
            }
            int kind = in.get();
            if (kind == 0) {
                paint.setColor(in.getInt());
                return paint;
            }
            Matrix local = transform(in);
            Shader shader;
            if (kind == 1 || kind == 2) {
                int n = in.get() & 255;
                int[] colors = new int[n];
                float[] positions = new float[n];
                for (int i = 0; i < n; i++) {
                    positions[i] = in.getFloat();
                    colors[i] = in.getInt();
                }
                // Flash uses a fixed gradient square of +/- 16384 twips before its fill matrix.
                shader = kind == 1
                        ? new LinearGradient(-819.2f, 0, 819.2f, 0, colors, positions, Shader.TileMode.CLAMP)
                        : new RadialGradient(0, 0, 819.2f, colors, positions, Shader.TileMode.CLAMP);
            } else if (kind == 3 || kind == 4) {
                Bitmap source = BitmapFactory.decodeByteArray(data, in.position(), in.remaining());
                if (source == null) throw new IllegalArgumentException("Invalid bitmap fill");
                Shader.TileMode tile = kind == 3 ? Shader.TileMode.REPEAT : Shader.TileMode.CLAMP;
                shader = new BitmapShader(source, tile, tile);
            } else throw new IllegalArgumentException("Unknown paint " + kind);
            shader.setLocalMatrix(local);
            paint.setShader(shader);
            return paint;
        }

        int draw(ByteBuffer in) {
            int count = in.getChar();
            int tint = 0;
            for (int i = 0; i < count; i++) {
                int x = in.getChar(), y = in.getChar(), w = in.getChar(), h = in.getChar();
                int edge = in.get() & 255, crown = in.get() & 255;
                int level = canvas.save();
                canvas.clipRect(x, y, x + w, y + h);
                int draws = in.getChar();
                for (int j = 0; j < draws; j++) {
                    int id = in.getChar();
                    if (id == MARKER) {
                        canvas.restore();
                        continue;
                    }
                    if (shapes[id] == null) shapes[id] = path(read(paths[id]));
                    int brush = in.getChar();
                    canvas.save();
                    if (brush == MARKER) {
                        Path mask = new Path();
                        shapes[id].transform(transform(in), mask);
                        canvas.clipPath(mask);
                    } else {
                        if (brushes[brush] == null) brushes[brush] = paint(read(paints[brush]));
                        canvas.concat(transform(in));
                        canvas.drawPath(shapes[id], brushes[brush]);
                        canvas.restore();
                    }
                }
                canvas.restoreToCount(level);
                if (edge >= HALF && edge <= DESERT) {
                    if (count != 1 || x != 0 || y != 0 || w != image.getWidth() || h != image.getHeight())
                        throw new IllegalArgumentException("Tint requires a complete terrain page");
                    tint = edge;
                } else if (edge == 2) PortraitEdges.galaxy(image, y, h);
                else if (edge > 0) PortraitEdges.cinema(image, x, y, w, h, edge, crown);
            }
            return tint;
        }
    }
}
