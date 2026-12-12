package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.EnemyType;
import java.util.ArrayList;
import java.util.List;

import static com.genius.raidenx.sim.EnemyShotCast.LARGE;
import static com.genius.raidenx.sim.EnemyShotCast.SPINNING;
import static com.genius.raidenx.sim.EnemyShotCast.STANDARD;

/** The three core assemblies of the final boss and their authored callback clocks. */
final class RaidenHqBoss {
    static final double STAGE_Y_SCALE = CombatHitboxes.BOSS8_STAGE_Y_SCALE;
    static final int SPIRAL_START = 361;
    static final int SPIRAL_LAST_SHOT = 449;
    static final int SPIRAL_RESET = 451;

    final EnemyType form;
    final List<EnemyShotCast.Launch> casts = new ArrayList<>(8);
    double cachedX;
    double cachedY;
    double heading;
    double rotation;
    double detectorRotation;
    int spinClock;
    int spinAngle;
    int shotCues;
    int spawnTick;
    int healthFrame = 2;
    int hitTicks;
    int damageAge = -1;
    int defeatAge;
    int leftTankWait;
    int rightTankWait;

    RaidenHqBoss(EnemyType form) { this.form = form; }

    boolean updateHealth(double hp, double difficulty, boolean scrolling) {
        if (hitTicks > 0) hitTicks--;
        double halfHealth = form == EnemyType.BOSS8C ? 5000 : form == EnemyType.BOSS8 ? 1000 * difficulty : 1500 * difficulty;
        if (healthFrame == 2 && hp <= halfHealth) {
            healthFrame = 4;
            damageAge = 0;
        } else if (damageAge >= 0) {
            damageAge++;
        }
        return hp <= 0 && (form != EnemyType.BOSS8 || !scrolling);
    }

    void beginDefeat() {
        defeatAge = 1;
        healthFrame = 7;
        hitTicks = 0;
    }

    int removalAge() {
        if (form == EnemyType.BOSS8) return 41;
        return form == EnemyType.BOSS8B ? 13 : 38;
    }

    boolean detectorActive() {
        return defeatAge < (form == EnemyType.BOSS8 ? 18 : 9);
    }

    int detectorParentFrame() {
        if (!detectorActive()) return 0;
        return hitTicks == 0 ? 1 : 4 - hitTicks;
    }

    void updateAttacks(int age, double shipX, double shipY) {
        if (form == EnemyType.BOSS8) fireOuter(age, shipX, shipY);
        if (form == EnemyType.BOSS8C) fireCore();
    }

    private void fireOuter(int age, double shipX, double shipY) {
        updateAim(cachedX, cachedY, shipX, shipY);
        int clock = age % 121;
        if (clock == 0) {
            for (int spread = -30; spread <= 30; spread += 15) {
                cast(STANDARD, cachedX, cachedY, heading + spread);
            }
        } else if (age >= 151 && (clock == 30 || clock == 40 || clock == 50)) {
            double y = cachedY + (40 - clock) * 1.6;
            cast(LARGE, cachedX - 12, y, 240);
            cast(LARGE, cachedX + 12, y, 120);
            cast(LARGE, cachedX, y, 240);
            cast(LARGE, cachedX, y, 120);
            shotCues++;
        }
    }

    void updateAim(double originX, double originY, double shipX, double shipY) {
        if (form != EnemyType.BOSS8) return;
        double dy = shipY - originY;
        heading = Math.toDegrees(Math.atan((originX - shipX) / dy)) + (dy < 0 ? 0 : 180);
    }

    private void fireCore() {
        rotation = spinAngle % 360;
        if (rotation > 180) rotation -= 360;
        spinClock++;
        if (spinClock >= SPIRAL_START && spinClock <= SPIRAL_LAST_SHOT) {
            spinAngle += 24;
            cast(SPINNING, cachedX, cachedY, spinAngle + 175);
            shotCues++;
        } else if (spinClock == SPIRAL_RESET) {
            spinClock = 0;
            spinAngle = 0;
        }
    }

    private void cast(int symbol, double x, double y, double direction) {
        casts.add(new EnemyShotCast.Launch(symbol, x, y, direction));
    }
}
