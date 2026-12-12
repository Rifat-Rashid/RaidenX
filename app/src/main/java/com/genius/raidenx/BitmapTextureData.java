package com.genius.raidenx;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLUtils;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.TextureData;
import com.badlogic.gdx.utils.GdxRuntimeException;
import java.io.IOException;
import java.io.InputStream;

/** Decode straight RGBA into a temporary bitmap, including after GL context loss. */
final class BitmapTextureData implements TextureData {
    private final FileHandle file;
    private final VectorArtwork artwork;
    private final StagePreloader<Bitmap> scenery;
    private Bitmap bitmap;
    private int width, height;

    BitmapTextureData(FileHandle file, VectorArtwork artwork) {
        this(file, artwork, null);
    }

    BitmapTextureData(FileHandle file, VectorArtwork artwork, StagePreloader<Bitmap> scenery) {
        this.file = file;
        this.artwork = artwork;
        this.scenery = scenery;
    }

    static Bitmap decode(InputStream stream) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        options.inPremultiplied = false;
        options.inScaled = false;
        Bitmap image = BitmapFactory.decodeStream(stream, null, options);
        if (image == null || image.getConfig() != Bitmap.Config.ARGB_8888) {
            throw new GdxRuntimeException("Could not decode lossless WebP as RGBA8888");
        }
        return image;
    }

    @Override public void prepare() {
        if (isPrepared()) throw new GdxRuntimeException("Already prepared " + file);
        if (artwork != null) {
            if (scenery != null) bitmap = scenery.take(file.path());
            if (bitmap == null) bitmap = artwork.render(file.path());
        } else {
            try (InputStream stream = file.read()) {
                bitmap = decode(stream);
            } catch (IOException e) {
                throw new GdxRuntimeException("Cannot read " + file, e);
            }
        }
        width = bitmap.getWidth();
        height = bitmap.getHeight();
    }

    @Override public void consumeCustomData(int target) {
        try {
            GLUtils.texImage2D(target, 0, bitmap, 0);
        } finally {
            bitmap.recycle();
            bitmap = null;
        }
    }

    @Override public boolean isPrepared() { return bitmap != null; }
    @Override public TextureDataType getType() { return TextureDataType.Custom; }
    @Override public int getWidth() { return width; }
    @Override public int getHeight() { return height; }
    @Override public Pixmap.Format getFormat() { return Pixmap.Format.RGBA8888; }
    @Override public boolean useMipMaps() { return false; }
    @Override public boolean isManaged() { return true; }
    @Override public boolean disposePixmap() { return false; }
    @Override public Pixmap consumePixmap() { throw new UnsupportedOperationException(); }
}
