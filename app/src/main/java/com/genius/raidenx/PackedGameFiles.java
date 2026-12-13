package com.genius.raidenx;

import android.content.ContextWrapper;
import android.content.res.AssetManager;
import com.badlogic.gdx.Files.FileType;
import com.badlogic.gdx.backends.android.DefaultAndroidFiles;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.GdxRuntimeException;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.tukaani.xz.LZMAInputStream;

/** Keep the desktop asset paths and decode only the requested Android asset. */
final class PackedGameFiles extends DefaultAndroidFiles {
    PackedGameFiles(ContextWrapper context) {
        super(context.getAssets(), context, true);
    }

    @Override public FileHandle internal(String name) {
        if (!name.endsWith(".json") && !name.endsWith(".layers") && !name.endsWith(".rxv")) {
            return super.internal(name);
        }
        FileHandle packed = super.internal(name + ".lzma");
        return new FileHandle(name, FileType.Internal) {
            @Override public boolean exists() { return packed.exists(); }

            @Override public long length() {
                try (DataInputStream in = new DataInputStream(packed.read())) {
                    in.readByte();
                    in.readInt();
                    return unpackedLength(in);
                } catch (IOException e) {
                    throw new GdxRuntimeException("Invalid asset header " + name, e);
                }
            }

            @Override public InputStream read() {
                return new ByteArrayInputStream(readBytes());
            }

            @Override public byte[] readBytes() {
                try (InputStream input = packed.read()) {
                    return decode(input);
                } catch (IOException e) {
                    throw new GdxRuntimeException("Cannot unpack " + name, e);
                }
            }
        };
    }

    // The audio backend starts before libGDX installs its global file service.
    static byte[] load(AssetManager assets, String name) throws IOException {
        try (InputStream input = assets.open(name + ".lzma")) {
            return decode(input);
        }
    }

    private static int unpackedLength(DataInputStream in) throws IOException {
        long length = Long.reverseBytes(in.readLong());
        if (length < 0 || length > 8 * 1024 * 1024) throw new IOException("Invalid game asset size");
        return (int) length;
    }

    static byte[] decode(InputStream stream) throws IOException {
        // Read the standard .lzma header up front to allocate the final RXV buffer just once.
        DataInputStream in = new DataInputStream(new BufferedInputStream(stream, 32768));
        byte properties = in.readByte();
        int dictionary = Integer.reverseBytes(in.readInt());
        if (dictionary < 4096 || dictionary > 1024 * 1024) throw new IOException("Invalid LZMA dictionary");
        byte[] data = new byte[unpackedLength(in)];
        try (LZMAInputStream decoded = new LZMAInputStream(in, data.length, properties, dictionary)) {
            new DataInputStream(decoded).readFully(data);
            if (decoded.read() != -1 || in.read() != -1) throw new IOException("Trailing game asset data");
        }
        return data;
    }
}
