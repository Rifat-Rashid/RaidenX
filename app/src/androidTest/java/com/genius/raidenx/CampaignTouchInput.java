package com.genius.raidenx;

import android.app.UiAutomation;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import com.genius.raidenx.sim.GameSimulation;

import static org.junit.Assert.assertTrue;

/** Sends the campaign pilot's commands through the same touch controls available to a player. */
final class CampaignTouchInput {
    private static final int STEERING = 0;
    private static final int FIRE = 1;
    private static final int BOMB = 2;
    private static final float STICK_TRAVEL = 0.7f;
    private static final float DEAD_ZONE = 0.34f;

    private final UiAutomation automation;
    private final int offsetX;
    private final int offsetY;
    private final MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[3];
    private final MotionEvent.PointerCoords[] coordinates = new MotionEvent.PointerCoords[3];
    private long downTime;
    private int pointers;
    private int submitted;

    CampaignTouchInput(UiAutomation automation, int offsetX, int offsetY) {
        this.automation = automation;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        for (int i = 0; i < properties.length; i++) {
            MotionEvent.PointerProperties pointer = new MotionEvent.PointerProperties();
            pointer.id = i;
            pointer.toolType = MotionEvent.TOOL_TYPE_FINGER;
            properties[i] = pointer;
            MotionEvent.PointerCoords position = new MotionEvent.PointerCoords();
            position.pressure = 1;
            position.size = 1;
            coordinates[i] = position;
        }
    }

    GameSimulation.Input read(GameInput applied) {
        return new GameSimulation.Input(applied.axisY() < -DEAD_ZONE, applied.axisY() > DEAD_ZONE,
                applied.axisX() < -DEAD_ZONE, applied.axisX() > DEAD_ZONE, applied.isFiring(), applied.isBombing());
    }

    void submit(GameSimulation.Input input, ViewportLayout layout) {
        assertTrue("The campaign touch pilot holds fire throughout the fight", input.fire());
        float x = offsetX + layout.padX
                + STICK_TRAVEL * layout.padRadius * ((input.right() ? 1 : 0) - (input.left() ? 1 : 0));
        float y = offsetY + layout.padY
                + STICK_TRAVEL * layout.padRadius * ((input.down() ? 1 : 0) - (input.up() ? 1 : 0));
        boolean moved = coordinates[STEERING].x != x || coordinates[STEERING].y != y;
        position(STEERING, x, y);
        if (pointers == 0) {
            downTime = SystemClock.uptimeMillis();
            send(MotionEvent.ACTION_DOWN, 1, false);
            pointers = 1;
            position(FIRE, offsetX + layout.fire.x + layout.fire.width / 2,
                    offsetY + layout.fire.y + layout.fire.height / 2);
            send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, FIRE), 2, false);
            pointers = 2;
            position(BOMB, offsetX + layout.bomb.x + layout.bomb.width / 2,
                    offsetY + layout.bomb.y + layout.bomb.height / 2);
        } else if (moved) {
            send(MotionEvent.ACTION_MOVE, pointers, false);
        }
        if (input.bomb() && pointers == 2) {
            send(pointerAction(MotionEvent.ACTION_POINTER_DOWN, BOMB), 3, false);
            pointers = 3;
        } else if (!input.bomb() && pointers == 3) {
            send(pointerAction(MotionEvent.ACTION_POINTER_UP, BOMB), 3, false);
            pointers = 2;
        }
    }

    void release() {
        if (pointers > 0) {
            send(MotionEvent.ACTION_CANCEL, pointers, true);
            pointers = 0;
        }
    }

    int submitted() {
        return submitted;
    }

    private static int pointerAction(int action, int index) {
        return action | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
    }

    private void position(int index, float x, float y) {
        coordinates[index].x = x;
        coordinates[index].y = y;
    }

    private void send(int action, int count, boolean synchronous) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count,
                properties, coordinates, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            assertTrue("Android rejected the campaign touch event", automation.injectInputEvent(event, synchronous));
            submitted++;
        } finally {
            event.recycle();
        }
    }
}
