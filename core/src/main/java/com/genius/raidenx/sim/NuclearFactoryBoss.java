package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.EnemyType;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** The authored outer timelines and independent weapon callbacks for Factory sprites 790, 797, and 810. */
final class NuclearFactoryBoss {
    static final double STAGE_Y_SCALE = CombatHitboxes.BOSS5A_STAGE_Y_SCALE;
    static final int AIR_DETECTOR_FRAME = 12;
    static final int FUEL = 804;
    static final int AIR_HANDOFF_DELAY = 14;
    private static final int GROUND_APPROACH_END = 120;
    private static final int FIRST_VOLLEY_INTERVAL = 91;

    final List<EnemyShotCast.Launch> casts = new ArrayList<>(8);
    final EnemyType type;
    double cachedX;
    double cachedY;
    int healthFrame;
    int hitTicks;
    int damageAge = -1;
    int hatchAge = -1;
    int spawnTick;
    int shotCues;
    private int sprayTick;
    private int fuelTick;
    private int currentFrame = 1;
    private double leftAim;
    private double rightAim;

    NuclearFactoryBoss(EnemyType type) {
        this.type = type;
        healthFrame = type == EnemyType.BOSS5C ? 1 : 2;
    }

    static boolean matches(EnemyType type) {
        return type == EnemyType.BOSS5A || type == EnemyType.BOSS5B || type == EnemyType.BOSS5C;
    }

    int nextFrame(int frame, double originY, double hp, double difficulty) {
        if (type == EnemyType.BOSS5A) {
            if (frame == 1) return 3;
            if (frame >= 5) return 6;
            return originY < GROUND_APPROACH_END ? 2 : 5;
        }
        if (frame == 421) return type == EnemyType.BOSS5B || hp > difficulty * 4000 ? 62 : 423;
        return type == EnemyType.BOSS5C && frame == 782 ? 543 : frame + 1;
    }

    double groundY(int frame, double y, boolean scrolling) {
        if (frame >= 5) return GROUND_APPROACH_END;
        if (frame == 2 && scrolling) return (long) ((y + 5.0 / 6.0) * 20) / 20.0;
        return y;
    }

    boolean updateDamage(int previousFrame, double hp, double halfHealth, double originY, boolean timedTakeoff) {
        if (healthFrame == 1) healthFrame = 2;
        if (hitTicks > 0) hitTicks--;
        if (healthFrame == 2 && hp <= halfHealth) damage();
        else if (damageAge >= 0) damageAge++;
        if (type == EnemyType.BOSS5A && (timedTakeoff || healthFrame == 4 && hp <= 0 && originY >= GROUND_APPROACH_END)) {
            healthFrame = 6;
            return true;
        }
        if (type == EnemyType.BOSS5B && previousFrame == 300 && hp <= 0) {
            healthFrame = 5;
            return true;
        }
        if (type == EnemyType.BOSS5C && healthFrame == 4 && hp <= 0) {
            healthFrame = 6;
            return true;
        }
        if (type == EnemyType.BOSS5C && previousFrame == 423 && healthFrame == 2) damage();
        return false;
    }

    private void damage() {
        healthFrame = 4;
        damageAge = 0;
    }

    int detectorParentFrame() {
        int active = type == EnemyType.BOSS5A || currentFrame >= AIR_DETECTOR_FRAME - 1 ? 2 : 1;
        if (type == EnemyType.BOSS5A) return hitTicks == 0 ? 1 : 4 - hitTicks;
        return hitTicks == 0 ? active : 5 - hitTicks;
    }

    void updateCasts(int previousFrame, int frame, int age, double hp, double previousX, double previousY,
                     double shipX, double shipY, Random random) {
        currentFrame = frame;
        casts.clear();
        shotCues = 0;
        if (type == EnemyType.BOSS5A) {
            if (frame == 5) hatchAge = 0;
            else if (hatchAge >= 0) hatchAge++;
            fireGroundGuns(previousFrame, age, previousX, previousY, shipX, shipY, random);
        } else if (type == EnemyType.BOSS5B) {
            fireSecondForm(frame, shipX, shipY);
            if (frame == 300 && hp <= 0) healthFrame = 5;
        } else {
            fireFinalForm(previousFrame, frame, previousX, previousY, random);
        }
    }

    private void fireGroundGuns(int previousFrame, int age, double previousX, double previousY,
                                double shipX, double shipY, Random random) {
        if (previousFrame >= 5) {
            if (++sprayTick < 30) {
                cast(EnemyShotCast.SPINNING, previousX, previousY, random.nextDouble() * 360);
                shotCues++;
            }
            if (sprayTick > 120) sprayTick = 0;
        }
        if (age % FIRST_VOLLEY_INTERVAL == 0) {
            double muzzleY = cachedY + 56;
            double denominator = shipY - cachedY + 56;
            cast(EnemyShotCast.STANDARD, cachedX - 68, muzzleY,
                    aim(cachedX - 68, muzzleY, shipX, shipY, denominator));
            cast(EnemyShotCast.STANDARD, cachedX + 68, muzzleY,
                    aim(cachedX + 68, muzzleY, shipX, shipY, denominator));
        }
    }

    private void fireSecondForm(int frame, double shipX, double shipY) {
        if (between(frame, 91, 133, 6) || between(frame, 202, 214, 6) || between(frame, 373, 385, 6)) {
            cast(EnemyShotCast.STANDARD, cachedX - 72, cachedY + 8, 205);
            cast(EnemyShotCast.STANDARD, cachedX - 78, cachedY + 8, 205);
            cast(EnemyShotCast.STANDARD, cachedX + 72, cachedY + 8, 155);
            cast(EnemyShotCast.STANDARD, cachedX + 78, cachedY + 8, 155);
        } else if (frame == 165 || frame == 390) {
            double muzzleY = cachedY + 24;
            leftAim = aim(cachedX - 20, muzzleY, shipX, shipY, shipY - muzzleY);
            rightAim = aim(cachedX + 20, muzzleY, shipX, shipY, shipY - muzzleY);
        } else if (between(frame, 166, 187, 3) || between(frame, 391, 412, 3)) {
            largePair(20, 24, leftAim, rightAim);
        } else if (between(frame, 265, 343, 2)) {
            int index = ((frame - 265) / 2) % 10;
            double angle = 260 - 32 * Math.min(index, 10 - index);
            largePair(20, -26, angle, 360 - angle);
        }
    }

    private void fireFinalForm(int previousFrame, int frame, double previousX, double previousY, Random random) {
        if (previousFrame >= 668 && previousFrame < 728 && frame < 728) {
            cast(EnemyShotCast.SPINNING, previousX, previousY, random.nextDouble() * 360);
            shotCues++;
        }
        if (previousFrame >= 31 && ++fuelTick == 5) {
            fuelTick = 0;
            cast(FUEL, previousX - 14, previousY - 22, 0);
            cast(FUEL, previousX + 14, previousY - 22, 0);
        }
        if (between(frame, 63, 113, 2)) {
            int spin = ((frame - 63) / 2 + 1) * 10;
            spinPair(225 - spin, 135 + spin);
        } else if (between(frame, 257, 309, 2)) {
            int spin = ((frame - 257) / 2 + 1) * 10;
            spinPair(spin, 180 + spin);
        } else if (between(frame, 143, 167, 6) || between(frame, 337, 361, 6)) {
            largePair(24, 22, 180, 180);
        } else if (between(frame, 544, 608, 8)) {
            double spin = ((frame - 544) / 8 + 1) * 22.5;
            spinFan(67.5 + spin);
            spinFan(292.5 - spin);
        }
    }

    private void largePair(int dx, int dy, double first, double second) {
        cast(EnemyShotCast.LARGE, cachedX - dx, cachedY + dy, first);
        cast(EnemyShotCast.LARGE, cachedX + dx, cachedY + dy, second);
        shotCues++;
    }

    private void spinPair(double first, double second) {
        cast(EnemyShotCast.SPINNING, cachedX, cachedY, first);
        cast(EnemyShotCast.SPINNING, cachedX, cachedY, second);
        shotCues++;
    }

    private void spinFan(double angle) {
        for (int spread = -15; spread <= 15; spread += 15) {
            cast(EnemyShotCast.SPINNING, cachedX, cachedY, angle + spread);
        }
        shotCues++;
    }

    private void cast(int symbol, double x, double y, double angle) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, angle));
    }

    private static double aim(double x, double y, double shipX, double shipY, double denominator) {
        return Math.atan((x - shipX) / denominator) * 180 / Math.PI + (shipY < y ? 0 : 180);
    }

    private static boolean between(int frame, int start, int end, int interval) {
        return frame >= start && frame <= end && (frame - start) % interval == 0;
    }
}
