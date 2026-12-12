package com.genius.raidenx.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.genius.raidenx.sim.EnemyShotCast.FAN;
import static com.genius.raidenx.sim.EnemyShotCast.SPINNING;
import static com.genius.raidenx.sim.EnemyShotCast.STANDARD;
import static com.genius.raidenx.sim.EnemyShotCast.TURRET;

/** The hull, weapon actions and detector-driven turret on source sprite 887. */
final class AsteroidBeltBoss {
    static final double STAGE_Y_SCALE = CombatHitboxes.BOSS6_STAGE_Y_SCALE;
    static final int APPROACH_END = 80;
    static final int SHELL_END_AGE = 17;
    static final int REMOVAL_AGE = 41;

    final List<EnemyShotCast.Launch> casts = new ArrayList<>(11);
    double cachedX;
    double cachedY;
    double rotation = 180;
    double aimLeft = Double.NaN;
    double aimRight = Double.NaN;
    int healthFrame = 2;
    int damageAge = -1;
    int hitTicks;
    int openingRepeats;
    int approachDraw = -1;
    int spawnTick;
    int defeatAge;
    boolean afterApproach;
    boolean hullDamaged;
    boolean shotCue;
    boolean engageCue;
    boolean damageCue;
    private double fanDirection;
    private int turning;
    private boolean queuedFrameAction;

    int detectorParentFrame() {
        if (defeatAge > 0) return defeatAge >= SHELL_END_AGE ? 0 : 1;
        return hitTicks == 0 ? 2 : 5 - hitTicks;
    }

    void start(Random random) {
        approachDraw = random.nextInt(12);
    }

    void turnTurret(double shipX, double shipY, boolean dying) {
        double dx = dying ? 0 : shipX - cachedX;
        double dy = cachedY - (dying ? 400 : shipY);
        double target = Math.toDegrees(Math.asin(dx / Math.sqrt(dx * dx + dy * dy)));
        if (dy < 0) target = 180 - target;
        double distance = Math.abs(target - rotation);
        if (distance < 10 || distance > 350) {
            rotation = target;
            turning = 0;
        }
        if (rotation < target) turning = Math.min(5, turning + 1);
        else if (rotation > target) turning = Math.max(-5, turning - 1);
        rotation += turning;
    }

    boolean updateHealth(double hp, double halfHealth) {
        if (hitTicks > 0) hitTicks--;
        if (healthFrame == 2 && hp <= halfHealth) {
            healthFrame = 4;
            damageAge = 0;
        } else if (damageAge >= 0) {
            damageAge++;
        }
        return hp <= 0 && afterApproach;
    }

    void beginDefeat() {
        defeatAge = 1;
        healthFrame = 7;
    }

    int advanceDefeat(int frame) {
        defeatAge++;
        if (defeatAge == REMOVAL_AGE - 1) return 403;
        healthFrame++;
        return frame;
    }

    int advance(int frame, int age, double originY, double hp, double halfHealth,
                double shipX, double shipY, Random random, boolean defeated) {
        casts.clear();
        shotCue = engageCue = damageCue = false;
        if (frame == 2) {
            if (age > 1) approachDraw = random.nextInt(12);
            if (originY <= APPROACH_END) {
                afterApproach = true;
                engageCue = true;
                return 4;
            }
            if (approachDraw == 1) cast(FAN, cachedX, cachedY, rotation);
            return 2;
        }

        if (queuedFrameAction) frameAction(frame, shipX, shipY, defeated);
        queuedFrameAction = frame == 34 || frame == 168 || frame == 401;
        if (queuedFrameAction) {
            if (frame == 34) return openingRepeats >= 3 ? 36 : 5;
            if (frame == 168) {
                damageCue = hp <= halfHealth && !defeated;
                return hp > halfHealth ? 36 : 170;
            }
            return 259;
        }
        int next = frame + 1;
        frameAction(next, shipX, shipY, defeated);
        return next;
    }

    private void frameAction(int frame, double shipX, double shipY, boolean defeated) {
        if (frame == 5 || frame == 166) {
            aimPair(16, -61, shipX, shipY);
            openingRepeats++;
        } else if (frame == 36 || frame == 41 || frame == 46 || frame == 372 || frame == 377 || frame == 382) {
            aimPair(30, -16, shipX, shipY);
        } else if (frame == 170) {
            hullDamaged = true;
        } else if (frame == 259) {
            fanDirection = rotation;
        }
        if (defeated) return;
        if (frame == 6 || frame == 167) {
            firePair(FAN, 16, -61);
        } else if (frame == 37 || frame == 42 || frame == 47 || frame == 373 || frame == 378 || frame == 383) {
            firePair(SPINNING, 30, -16);
            shotCue = true;
        } else if (frame == 137 || frame == 341) {
            cast(TURRET, cachedX, cachedY, rotation);
            for (int angle = 50; angle >= 38; angle -= 3) cast(STANDARD, cachedX, cachedY, rotation + angle);
            for (int angle = 50; angle >= 38; angle -= 3) cast(STANDARD, cachedX, cachedY, rotation - angle);
            shotCue = true;
        } else if (frame >= 260 && frame <= 300 && (frame - 260) % 4 == 0) {
            int spread = frame <= 280 ? 28 : frame <= 292 ? 14 : 0;
            for (int angle = -spread; angle <= spread; angle += 14) {
                cast(SPINNING, cachedX, cachedY + 28, fanDirection + angle);
            }
            shotCue = true;
        }
    }

    private void aimPair(double span, double offsetY, double shipX, double shipY) {
        double muzzleY = cachedY + offsetY;
        double quadrant = shipY < muzzleY ? 0 : 180;
        aimLeft = Math.toDegrees(Math.atan((cachedX - span - shipX) / (shipY + muzzleY))) + quadrant;
        aimRight = Math.toDegrees(Math.atan((cachedX + span - shipX) / (shipY + muzzleY))) + quadrant;
    }

    private void firePair(int symbol, double span, double offsetY) {
        cast(symbol, cachedX - span, cachedY + offsetY, aimLeft);
        cast(symbol, cachedX + span, cachedY + offsetY, aimRight);
    }

    private void cast(int symbol, double x, double y, double heading) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, heading));
    }
}
