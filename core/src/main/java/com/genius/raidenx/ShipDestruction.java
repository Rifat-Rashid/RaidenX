package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.WeaponInventory;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Fixed-tick presentation state for the ship burst and its detached debris. */
final class ShipDestruction {
    static final int BURST_TICKS = 10;
    private static final int DEBRIS_PER_PULSE = 16;
    double x;
    double y;
    final WeaponInventory.Primary primary;
    final int glareLevel;
    final int glareAngle;
    final int launchTick;
    final List<Debris> debris = new ArrayList<>(2 * DEBRIS_PER_PULSE);
    private final Random random;
    private int lastPulse = 2;
    private boolean hullRemoved;
    int age;

    ShipDestruction(double x, double y, WeaponInventory.Primary primary, int glareLevel, int glareAngle,
                    int launchTick, Random random) {
        this.x = x;
        this.y = y;
        this.primary = primary;
        this.glareLevel = glareLevel;
        this.glareAngle = glareAngle;
        this.launchTick = launchTick;
        this.random = random;
    }

    boolean advance() {
        age++;
        debris.removeIf(Debris::moveOutsideStage);
        // Sprite 316's children first appear one tick after their generator is attached.
        if (age <= lastPulse) {
            for (int i = 0; i < DEBRIS_PER_PULSE; i++) {
                Debris piece = new Debris(x, y, random);
                if (!piece.moveOutsideStage()) debris.add(piece);
            }
        }
        return !burstVisible() && age >= lastPulse && debris.isEmpty();
    }

    boolean burstVisible() { return !hullRemoved && age < BURST_TICKS; }

    void recordShutdownPosition(double x, double y) {
        if (age == 0 && burstVisible()) {
            this.x = x;
            this.y = y;
        }
    }

    void removeHull() {
        hullRemoved = true;
        // The old ship cannot schedule the second pulse if takeoff replaces its first burst pose.
        lastPulse = Math.min(lastPulse, age + 1);
    }

    static final class Debris {
        final double angle;
        final double scaleX;
        final double scaleY;
        final float opacity;
        private final double dx;
        private final double dy;
        double x;
        double y;

        Debris(double x, double y, Random random) {
            this.x = x;
            this.y = y;
            angle = random.nextDouble() * 360;
            double widthRatio = random.nextDouble();
            double heightRatio = random.nextDouble();
            int alpha = (75 + random.nextInt(26)) * 256 / 100;
            opacity = alpha / 256f;
            double speed = 2 + random.nextDouble() * 6;
            double bearing = Math.toRadians(angle);
            double sine = Math.sin(bearing);
            double cosine = Math.cos(bearing);
            double boundingScale = Math.abs(cosine) + Math.abs(sine);
            // Flash sets the width and then the height of an already-rotated square.
            // The height write also recomputes X scale from the current projected width.
            scaleX = (widthRatio / boundingScale * Math.abs(cosine) + Math.abs(sine)) / boundingScale;
            scaleY = heightRatio / boundingScale;
            dx = speed * sine;
            dy = -speed * cosine;
        }

        boolean moveOutsideStage() {
            x = (long) ((x + dx) * 20) / 20.0;
            y = (long) ((y + dy) * 20) / 20.0;
            return x < 0 || x > GameSimulation.WIDTH || y < 0 || y > GameSimulation.HEIGHT;
        }
    }
}
