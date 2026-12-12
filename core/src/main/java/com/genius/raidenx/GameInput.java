package com.genius.raidenx;

import com.badlogic.gdx.Application.ApplicationType;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.Input.Keys;
import com.badlogic.gdx.InputAdapter;
import com.badlogic.gdx.math.Rectangle;
import com.genius.raidenx.sim.GameSimulation;
import java.util.HashSet;
import java.util.Set;

final class GameInput extends InputAdapter {
    private static final int FREE = -1;
    static final float DEAD_ZONE = 0.34f;

    private final RaidenXGame game;
    private final Set<Integer> keys = new HashSet<>();
    private final MenuKeyGate menuKeys = new MenuKeyGate();
    private final SaveNameKeys saveNameKeys = new SaveNameKeys();
    private final ViewportLayout layout;
    private int steering = FREE;
    private int firing = FREE;
    private int bombing = FREE;
    private int uiPointer = FREE;
    private int menuRow = FREE;
    private Enum<?> pressedMenuPanel;
    private int initialsOpeningKey = FREE;
    private boolean draggingVolume;
    private RaidenXGame.Action uiAction = RaidenXGame.Action.NONE;
    private float axisX;
    private float axisY;
    private int lastVerticalKey;
    private int lastHorizontalKey;
    private boolean queuedFire;
    private boolean queuedBomb;

    GameInput(RaidenXGame game, ViewportLayout layout) {
        this.game = game;
        this.layout = layout;
    }

    GameSimulation.Input sample() {
        boolean firePressed = queuedFire || isFiring();
        // A held thumb lights BOMB but must not spend another when the blast ends.
        boolean bombPressed = queuedBomb || keys.contains(Keys.X);
        queuedFire = false;
        queuedBomb = false;
        int vertical = direction(axisY, Keys.UP, Keys.DOWN, lastVerticalKey);
        int horizontal = direction(axisX, Keys.LEFT, Keys.RIGHT, lastHorizontalKey);
        return new GameSimulation.Input(vertical < 0, vertical > 0, horizontal < 0, horizontal > 0,
                firePressed, bombPressed);
    }

    private int direction(float axis, int negative, int positive, int latest) {
        // During a reversal the new press can arrive before the previous release.
        if (keys.contains(negative)) return latest == positive && keys.contains(positive) ? 1 : -1;
        if (keys.contains(positive)) return 1;
        return axis < -DEAD_ZONE ? -1 : axis > DEAD_ZONE ? 1 : 0;
    }

    boolean isFiring() {
        return firing != FREE || keys.contains(Keys.Z);
    }

    boolean isBombing() {
        return bombing != FREE || keys.contains(Keys.X);
    }

    boolean isPressing(RaidenXGame.Action action) {
        return buttonPointer(action) != FREE;
    }

    int buttonPointer(RaidenXGame.Action action) {
        return uiAction == action ? uiPointer : FREE;
    }

    boolean keyHeld(int keycode) {
        return keys.contains(keycode);
    }

    boolean blocksMenuKey(int keycode) {
        return menuKeys.blocks(keycode, game.menuKeyGroup(), keys);
    }

    void latchMenuKeys() { menuKeys.latch(); }

    float axisX() {
        return axisX;
    }

    float axisY() {
        return axisY;
    }

    void clear() {
        keys.clear();
        menuKeys.reset(MenuKeyGate.Group.NONE, keys);
        clearPointers();
        initialsOpeningKey = FREE;
        saveNameKeys.reset();
    }

    private void clearPointers() {
        steering = FREE;
        firing = FREE;
        bombing = FREE;
        clearUiPointer();
        queuedFire = false;
        queuedBomb = false;
        axisX = 0;
        axisY = 0;
    }

    private void clearUiPointer() {
        uiPointer = FREE;
        menuRow = FREE;
        pressedMenuPanel = null;
        draggingVolume = false;
        uiAction = RaidenXGame.Action.NONE;
    }

    private boolean menuPanelChanged() {
        return menuRow != FREE && pressedMenuPanel != game.originalMenuPanel();
    }

    private void routeKey(int keycode) {
        if (keycode == Keys.BACK) game.back();
        else game.onKey(keycode);
        if (menuPanelChanged()) clearUiPointer();
    }

    void clearForScreenChange() {
        keys.removeIf(key -> !MenuKeyGate.Group.ALL.includes(key));
        clearPointers();
        initialsOpeningKey = FREE;
        saveNameKeys.reset();
        menuKeys.reset(game.menuKeyGroup(), keys);
    }

    @Override
    public boolean keyDown(int keycode) {
        if (keycode == Keys.BACK) {
            // Android's predictive Back callback has no matching key-up event.
            routeKey(keycode);
            return true;
        }
        if (keys.add(keycode)) {
            if (keycode == Keys.UP || keycode == Keys.DOWN) lastVerticalKey = keycode;
            if (keycode == Keys.LEFT || keycode == Keys.RIGHT) lastHorizontalKey = keycode;
            boolean editingInitials = game.isEnteringSaveName();
            if (!editingInitials || keycode == initialsOpeningKey) initialsOpeningKey = FREE;
            saveNameKeys.reset();
            char initial = editingInitials ? SaveNameKeys.character(keycode) : 0;
            if (initial != 0) {
                if (SaveNameKeys.acceptsPress(keycode, keys)) {
                    if (initial == '\b') routeKey(keycode);
                    else game.typeInitial(initial);
                }
                return true;
            }
            routeKey(keycode);
            if (!editingInitials && game.isEnteringSaveName()) initialsOpeningKey = keycode;
        }
        return keycode == Keys.ESCAPE || game.isPlaying();
    }

    @Override
    public boolean keyUp(int keycode) {
        if (!keys.remove(keycode)) {
            return false;
        }
        if (game.isEnteringSaveName()) saveNameKeys.release(keycode, Gdx.app.getType() == ApplicationType.Android);
        menuKeys.released(game.menuKeyGroup(), keys);
        game.onKeyReleased(keycode);
        return true;
    }

    @Override
    public boolean keyTyped(char character) {
        if (initialsOpeningKey != FREE) {
            // Android sends the opening key's character after keyUp. Desktop may send it while held.
            if (keyHeld(initialsOpeningKey)) return true;
            boolean openingCharacter = initialsOpeningKey == Keys.SPACE
                    ? character == ' ' : character == '\n' || character == '\r';
            initialsOpeningKey = FREE;
            if (openingCharacter) {
                saveNameKeys.reset();
                return true;
            }
        }
        if (game.isEnteringSaveName() && saveNameKeys.consumesTyped(character, keys)) return true;
        boolean handled = game.typeInitial(character);
        if (menuPanelChanged()) clearUiPointer();
        return handled;
    }

    @Override
    public boolean touchDown(int x, int y, int pointer, int button) {
        // A duplicate down must not leave a second control held after one release.
        if (pointer == steering || pointer == firing || pointer == bombing || pointer == uiPointer) {
            return false;
        }
        int row = game.originalMenuRowAt(x, y);
        if (row >= 0 && uiPointer == FREE) {
            uiPointer = pointer;
            menuRow = row;
            pressedMenuPanel = game.originalMenuPanel();
            draggingVolume = game.beginVolumeDrag(row, x);
            return true;
        }
        RaidenXGame.Action action = game.actionAt(x, y);
        if (action != RaidenXGame.Action.NONE && uiPointer == FREE) {
            uiPointer = pointer;
            uiAction = action;
            return true;
        }
        if (!game.hasTouchControls()) {
            return false;
        }
        if (firing == FREE && inCircle(layout.fire, x, y)) {
            firing = pointer;
            queuedFire = true;
        } else if (bombing == FREE && inCircle(layout.bomb, x, y)) {
            bombing = pointer;
            queuedBomb = true;
        } else if (steering == FREE && Math.hypot(x - layout.padX, y - layout.padY) <= layout.padRadius * 1.15f) {
            steering = pointer;
            steer(x, y);
        } else {
            return false;
        }
        return true;
    }

    @Override
    public boolean touchDragged(int x, int y, int pointer) {
        if (pointer == steering) {
            steer(x, y);
            return true;
        }
        if (pointer == uiPointer && draggingVolume) {
            if (menuPanelChanged()) clearUiPointer();
            else game.dragVolume(x);
            return true;
        }
        return pointer == firing || pointer == bombing || pointer == uiPointer;
    }

    @Override
    public boolean touchUp(int x, int y, int pointer, int button) {
        if (pointer == uiPointer) {
            RaidenXGame.Action action = uiAction;
            int row = menuRow;
            boolean volume = draggingVolume;
            boolean stale = menuPanelChanged();
            clearUiPointer();
            if (stale) return true;
            if (volume) {
                game.dragVolume(x);
                return true;
            }
            if (row != FREE) {
                if (row == game.originalMenuRowAt(x, y)) {
                    game.confirmOriginalMenuAt(x, y);
                }
            } else if (action == game.actionAt(x, y)) {
                game.activate(action);
            }
            return true;
        }
        return release(pointer);
    }

    @Override
    public boolean touchCancelled(int x, int y, int pointer, int button) {
        if (Gdx.app.getType() == ApplicationType.Android) {
            // LibGDX forwards one cancellation and drops every pointer in the Android gesture.
            boolean handled = steering != FREE || firing != FREE || bombing != FREE || uiPointer != FREE;
            clearPointers();
            return handled;
        }
        if (pointer == firing) {
            queuedFire = false;
        } else if (pointer == bombing) {
            queuedBomb = false;
        }
        if (pointer == uiPointer) {
            clearUiPointer();
            return true;
        }
        return release(pointer);
    }

    private boolean release(int pointer) {
        if (pointer == steering) {
            steering = FREE;
            axisX = 0;
            axisY = 0;
        } else if (pointer == firing) {
            firing = FREE;
        } else if (pointer == bombing) {
            bombing = FREE;
        } else {
            return false;
        }
        return true;
    }

    private void steer(float x, float y) {
        // Detect each direction independently. Only the drawn thumb has a circular travel limit.
        float travel = layout.padRadius * 0.56f;
        axisX = (x - layout.padX) / travel;
        axisY = (y - layout.padY) / travel;
    }

    private static boolean inCircle(Rectangle bounds, float x, float y) {
        return Math.hypot(x - bounds.x - bounds.width / 2, y - bounds.y - bounds.height / 2) <= bounds.width / 2;
    }
}
