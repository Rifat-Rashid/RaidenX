package com.genius.raidenx.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Carrier callbacks and nested damage timeline from SWF sprites 598 and 596. */
final class BasaltCityBoss {
    static final int DETECTOR_FRAME = 11;
    static final int FIGHTER_APPEAR = 603;
    private static final int[] FIGHTER_ANGLES = {15, 345, 35, 325, 55, 305};

    final List<EnemyShotCast.Launch> casts = new ArrayList<>(6);
    double cachedX;
    double cachedY;
    int detectorFrame = 2;
    int spawnTick;
    int damageAge = -1;
    int hitTicks;
    int chargeTicks;
    double slide;
    private double slideStep = -0.5;
    private boolean firstChargeRepeat;
    private int sprayTicks;
    private boolean detectorActive;

    int nextFrame(int frame, double hp, double halfHealth) {
        switch (frame) {
            case 360:
                return hp > halfHealth ? 121 : 362;
            case 479:
                chargeTicks = 0;
                return 480;
            case 480:
                chargeTicks = 1;
                firstChargeRepeat = true;
                return 481;
            case 481:
                if (firstChargeRepeat) {
                    firstChargeRepeat = false;
                    return 481;
                }
                return ++chargeTicks >= 75 ? 483 : 481;
            case 541:
                return 421;
            default:
                return frame + 1;
        }
    }

    boolean updateDamage(double hp, double halfHealth) {
        if (hitTicks > 0) hitTicks--;
        if (detectorFrame == 2 && hp <= halfHealth) {
            detectorFrame = 4;
            damageAge = 0;
        } else if (detectorFrame == 4 && hp <= 0) {
            detectorFrame = 6;
            return true;
        } else if (damageAge >= 0) {
            damageAge++;
        }
        return false;
    }

    int detectorParentFrame() {
        if (!detectorActive) return 1;
        return hitTicks > 0 ? 5 - hitTicks : 2;
    }

    void updateSlide(int previousFrame) {
        if (previousFrame < 421) return;
        slide += slideStep;
        if (slide < -45 || slide > 45) {
            slide = Math.copySign(45, slide);
            slideStep = -slideStep;
        }
    }

    void updateCasts(int previousFrame, int frame, double previousX, double previousY, Random random) {
        casts.clear();
        detectorActive = frame >= DETECTOR_FRAME;
        if (frame >= 31 && frame <= 58 && (frame - 31) % 3 == 0) {
            if (frame <= 46) pair(24, 24, 180);
            if (frame >= 37) pair(99, 12, 180);
        } else if (frame >= 121 && frame <= 321 && (frame - 121) % 40 == 0
                || frame >= 362 && frame <= 412 && (frame - 362) % 10 == 0) {
            for (int angle : FIGHTER_ANGLES) cast(FIGHTER_APPEAR, cachedX, cachedY, angle);
        } else if (frame >= 483 && frame <= 537 && (frame - 483) % 6 == 0) {
            int spread = 80 - (frame - 483) / 6 * 32;
            cast(EnemyShotCast.STANDARD, cachedX - 25, cachedY + 42, 180 - spread);
            cast(EnemyShotCast.STANDARD, cachedX - 25, cachedY + 42, 180 + spread);
            cast(EnemyShotCast.STANDARD, cachedX + 25, cachedY + 42, 180 - spread);
            cast(EnemyShotCast.STANDARD, cachedX + 25, cachedY + 42, 180 + spread);
        }
        if (frame == 421) sprayTicks = 0;
        if (previousFrame >= 421 && frame > 421 && frame < 481 && ++sprayTicks == 2) {
            sprayTicks = 0;
            cast(EnemyShotCast.SPINNING, previousX + 1, previousY - 12, random.nextDouble() * 360);
        }
    }

    private void pair(int dx, int dy, int angle) {
        cast(EnemyShotCast.STANDARD, cachedX - dx, cachedY + dy, angle);
        cast(EnemyShotCast.STANDARD, cachedX + dx, cachedY + dy, angle);
    }

    private void cast(int symbol, double x, double y, double angle) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, angle));
    }
}
