package com.genius.raidenx;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import com.badlogic.gdx.Input;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.backends.android.AndroidApplication;
import com.badlogic.gdx.backends.android.AndroidApplicationConfiguration;
import com.badlogic.gdx.backends.android.AndroidAudio;
import com.badlogic.gdx.backends.android.AndroidFiles;

public final class AndroidLauncher extends AndroidApplication implements GameAssets.AndroidArtwork {
    private VectorArtwork portraits;
    private VectorArtwork combat;
    private VectorArtwork terrain;
    private final StagePreloader<Bitmap> scenery = new StagePreloader<>("RaidenX scenery", Bitmap::recycle);

    private synchronized VectorArtwork terrain() {
        if (terrain == null) terrain = new VectorArtwork(getFiles().internal(VectorArtwork.TERRAIN).readBytes());
        return terrain;
    }

    @Override public void prepareTerrain(String path) {
        scenery.prepare(path, () -> terrain().render(path));
    }

    @Override public void clearTerrain() { scenery.clear(); }
    @Override public void disposeTerrain() { scenery.close(); }

    @Override public Texture loadWebp(FileHandle file) {
        return new Texture(new BitmapTextureData(file, null));
    }

    private VectorArtwork portraits() {
        if (portraits == null) portraits = new VectorArtwork(getFiles().internal(VectorArtwork.FILE).readBytes());
        return portraits;
    }

    @Override public void prepareMenu() {
        portraits().prepareMenu();
    }

    @Override public BitmapTextureData vectorData(String path) {
        VectorArtwork bank = portraits();
        if (!bank.contains(path)) {
            if (combat == null) combat = new VectorArtwork(getFiles().internal(VectorArtwork.COMBAT).readBytes());
            bank = combat;
        }
        if (!bank.contains(path)) {
            bank = terrain();
        }
        if (!bank.contains(path)) return null;
        return new BitmapTextureData(getFiles().internal(path), bank, bank == terrain ? scenery : null);
    }

    private static final String STAGE = "raidenx.stage";
    RaidenXGame game;
    private boolean saveKeyboardRequested;
    private boolean resumed;
    private boolean wantsAudio;
    private AudioManager manager;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private AudioFocusRequest request;
    private GameAudio gameAudio;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        manager = getSystemService(AudioManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        AndroidApplicationConfiguration config = new AndroidApplicationConfiguration();
        config.useImmersiveMode = true;
        config.renderUnderCutout = true;
        config.useAccelerometer = false;
        config.useCompass = false;
        game = new RaidenXGame(true, this::setSaveKeyboardVisible);
        game.prepareAndroidLaunch(savedInstanceState == null ? null : savedInstanceState.getString(STAGE),
                enabled -> runOnUiThread(() -> {
                    wantsAudio = enabled;
                    if (enabled && hasWindowFocus()) requestGameAudio();
                    if (!enabled) {
                        abandonGameAudio();
                        postRunnable(() -> {
                            stopEffects();
                            game.audioFocus(false, false);
                        });
                    }
                }));
        initialize(game, config);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            graphics.getView().setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets edges = Build.VERSION.SDK_INT >= 30
                        ? insets.getInsets(WindowInsets.Type.systemGestures()) : insets.getSystemGestureInsets();
                postRunnable(() -> game.updateGestureInsets(edges.left, edges.right, edges.bottom));
                if (Build.VERSION.SDK_INT >= 30) {
                    int inset = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    postRunnable(() -> game.updateSaveKeyboardInset(inset));
                }
                return view.onApplyWindowInsets(insets);
            });
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            getInput().setKeyboardHeightObserver(new Input.KeyboardHeightObserver() {
                @Override
                public void onKeyboardHeightChanged(int height) {
                    postRunnable(() -> game.updateSaveKeyboardInset(height));
                }

                @Override
                public void onKeyboardShow(int height) {
                    onKeyboardHeightChanged(height);
                }

                @Override
                public void onKeyboardHide() {
                    onKeyboardHeightChanged(0);
                }
            });
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(STAGE, game.recoveryState());
    }

    @Override
    protected AndroidFiles createFiles() {
        getFilesDir();
        return new PackedGameFiles(this);
    }

    @Override
    public AndroidAudio createAudio(Context context, AndroidApplicationConfiguration config) {
        gameAudio = new GameAudio(context, config);
        return gameAudio;
    }

    private void stopEffects() {
        if (gameAudio != null) gameAudio.stopEffects();
    }

    private void setSaveKeyboardVisible(boolean visible) {
        runOnUiThread(() -> {
            saveKeyboardRequested = visible;
            if (visible) {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    View view = graphics.getView();
                    view.requestFocus();
                    // Wait for the window manager to apply the IME focus flag before requesting the keyboard.
                    view.postDelayed(() -> {
                        if (saveKeyboardRequested && view.isAttachedToWindow()) {
                            view.getWindowInsetsController().show(WindowInsets.Type.ime());
                        }
                    }, 160);
                    view.postDelayed(() -> {
                        WindowInsets insets = view.getRootWindowInsets();
                        if (saveKeyboardRequested && view.hasWindowFocus() && insets != null
                                && !insets.isVisible(WindowInsets.Type.ime())) {
                            InputMethodManager input = getSystemService(InputMethodManager.class);
                            input.restartInput(view);
                            view.postDelayed(() -> {
                                if (saveKeyboardRequested && view.isAttachedToWindow()) {
                                    view.getWindowInsetsController().show(WindowInsets.Type.ime());
                                }
                            }, 160);
                        }
                    }, 650);
                } else {
                    graphics.getView().post(() -> {
                        if (saveKeyboardRequested) getInput().setOnscreenKeyboardVisible(true);
                    });
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    graphics.getView().getWindowInsetsController().hide(WindowInsets.Type.ime());
                } else {
                    getInput().setOnscreenKeyboardVisible(false);
                }
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
            }
        });
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (game == null) return;
        if (hasFocus && resumed) requestGameAudio();
        boolean active = hasFocus && resumed;
        postRunnable(() -> {
            if (!active) stopEffects();
            game.windowActive(active);
        });
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (hasWindowFocus()) {
            requestGameAudio();
            postRunnable(() -> game.windowActive(true));
        }
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
        abandonGameAudio();
    }

    @SuppressWarnings("deprecation")
    private void abandonGameAudio() {
        if (focusListener != null) {
            if (Build.VERSION.SDK_INT >= 26) manager.abandonAudioFocusRequest(request);
            else manager.abandonAudioFocus(focusListener);
            focusListener = null;
            request = null;
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) requestGameAudio();
        return super.dispatchTouchEvent(event);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0
                && !event.isSystem()) requestGameAudio();
        return super.dispatchKeyEvent(event);
    }

    @SuppressWarnings("deprecation")
    private void requestGameAudio() {
        if (!resumed || !wantsAudio || focusListener != null) return;
        focusListener = new AudioManager.OnAudioFocusChangeListener() {
            @Override public void onAudioFocusChange(int change) {
                if (focusListener != this) return;
                if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    // Wait for a new user action before competing for permanent focus again.
                    abandonGameAudio();
                }
                boolean granted = change == AudioManager.AUDIOFOCUS_GAIN;
                boolean interrupt = !granted && change != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK;
                postRunnable(() -> {
                    if (!granted) stopEffects();
                    game.audioFocus(granted, interrupt);
                });
            }
        };
        int result;
        if (Build.VERSION.SDK_INT >= 26) {
            request = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(focusListener).build();
            result = manager.requestAudioFocus(request);
        } else {
            result = manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        if (result == AudioManager.AUDIOFOCUS_REQUEST_FAILED) {
            focusListener = null;
            request = null;
        }
        postRunnable(() -> game.audioFocus(result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED, false));
    }
}
