# The release checks run in a separate APK compiled against the public libGDX API.
# R8 cannot see those calls or rewrite their names. Keep the entry points used by
# the runner in the shipped build too, so it tests the same optimized game.
-keep,allowoptimization class com.badlogic.gdx.Gdx { public static <fields>; }
-keep,allowoptimization interface com.badlogic.gdx.Application {
    *** getPreferences(...); void postRunnable(...);
}
-keep,allowoptimization interface com.badlogic.gdx.ApplicationListener { *; }
-keep,allowoptimization interface com.badlogic.gdx.Audio { *** newMusic(...); }
-keep,allowoptimization interface com.badlogic.gdx.Files { *** absolute(...); *** internal(...); }
-keep,allowoptimization interface com.badlogic.gdx.Graphics {
    int getBackBufferHeight(); int getBackBufferWidth(); int getHeight(); int getWidth(); long getFrameId();
}
-keep,allowoptimization interface com.badlogic.gdx.Input {
    long getCurrentEventTime(); *** getInputProcessor(); void setInputProcessor(...);
}
-keep,allowoptimization interface com.badlogic.gdx.InputProcessor { boolean keyDown(int); boolean keyUp(int); }
-keep,allowoptimization class com.badlogic.gdx.InputAdapter { public <init>(); }
-keep,allowoptimization class com.badlogic.gdx.InputMultiplexer { public <init>(com.badlogic.gdx.InputProcessor[]); }
-keep,allowoptimization interface com.badlogic.gdx.Preferences {
    void flush(); *** getString(...); *** putString(...); void remove(...);
}

# The battle profiler also replaces the listener via reflection.
-keep,allowoptimization class com.badlogic.gdx.backends.android.AndroidApplication {
    com.badlogic.gdx.ApplicationListener listener;
    *** getGraphics(); void postRunnable(...);
}
-keep,allowoptimization class com.badlogic.gdx.backends.android.AndroidGraphics { int getHeight(); *** getView(); }
-keep,allowoptimization class com.badlogic.gdx.backends.android.AndroidMusic { public <methods>; }
-keep,allowoptimization interface com.badlogic.gdx.audio.Music { *; }
-keep,allowoptimization interface com.badlogic.gdx.audio.Music$OnCompletionListener { *; }
-keep,allowoptimization interface com.badlogic.gdx.audio.Sound { long play(float); void stop(long); }
-keep,allowoptimization class com.badlogic.gdx.files.FileHandle

# Frame capture, texture comparison and batched rendering checks.
-keep,allowoptimization interface com.badlogic.gdx.graphics.GL20 {
    void glClear(...); void glClearColor(...); int glGetError();
}
-keep,allowoptimization interface com.badlogic.gdx.graphics.GL30
-keep,allowoptimization class com.badlogic.gdx.graphics.Pixmap {
    public <init>(int,int,com.badlogic.gdx.graphics.Pixmap$Format);
    *** createFromFrameBuffer(...); void dispose(); void fill(); void fillTriangle(...);
    int getHeight(); int getWidth(); int getPixel(...); *** getPixels(); void setColor(float,float,float,float);
}
-keep,allowoptimization enum com.badlogic.gdx.graphics.Pixmap$Format { *** RGBA8888; }
-keep,allowoptimization class com.badlogic.gdx.graphics.PixmapIO { void writePNG(...); }
-keep,allowoptimization class com.badlogic.gdx.graphics.Texture {
    public <init>(com.badlogic.gdx.graphics.Pixmap); void dispose();
}
-keep,allowoptimization enum com.badlogic.gdx.graphics.Texture$TextureFilter { *** Linear; *** Nearest; }
-keep,allowoptimization interface com.badlogic.gdx.graphics.g2d.Batch
-keep,allowoptimization class com.badlogic.gdx.graphics.g2d.RaidenSpriteBatch {
    public <init>(boolean); void beginSprites(); void dispose(); void end();
}
-keep,allowoptimization class com.badlogic.gdx.graphics.g2d.Sprite {
    public <init>(com.badlogic.gdx.graphics.Texture); void draw(com.badlogic.gdx.graphics.g2d.Batch); void setBounds(...);
}
-keep,allowoptimization class com.badlogic.gdx.graphics.g2d.SpriteBatch {
    public <init>(); void begin(); void dispose(); void draw(...); void end();
    void enableBlending(); void disableBlending(); *** getProjectionMatrix();
    void setColor(...); void setTransformMatrix(...); int totalRenderCalls;
}
-keep,allowoptimization class com.badlogic.gdx.graphics.g2d.TextureRegion
-keep,allowoptimization class com.badlogic.gdx.graphics.glutils.FrameBuffer {
    public <init>(com.badlogic.gdx.graphics.Pixmap$Format,int,int,boolean);
}
-keep,allowoptimization class com.badlogic.gdx.graphics.glutils.GLFrameBuffer { void begin(); void dispose(); void end(); }
-keep,allowoptimization class com.badlogic.gdx.math.Matrix4 { public <init>(); *** setToOrtho2D(...); *** setToTranslation(...); }
-keep,allowoptimization class com.badlogic.gdx.math.Rectangle { public <init>(...); float area(); public float *; }
-keep,allowoptimization class com.badlogic.gdx.utils.JsonReader { public <init>(); *** parse(...); }
-keep,allowoptimization class com.badlogic.gdx.utils.JsonValue {
    *** asIntArray(); *** asString(); *** getFloat(...); *** getInt(...);
    *** iterator(); *** require(...); java.lang.String name; int size;
}
-keep,allowoptimization class com.badlogic.gdx.utils.JsonValue$JsonIterator
