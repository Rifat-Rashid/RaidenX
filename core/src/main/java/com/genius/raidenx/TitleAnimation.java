package com.genius.raidenx;

import com.genius.raidenx.sim.WeaponPatterns;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Actors displayed by the original title screen's idle demonstration. */
final class TitleAnimation {
    final PortraitTitle portrait = new PortraitTitle();
    final StarMotion[] stars = StarMotion.create(12);
    final Body[] asteroids = bodies(6);
    final Body[] lasers = bodies(6);
    final Body[] missiles = bodies(4);
    final List<Impact> impacts = new ArrayList<>();
    float planeX;
    float planeY;
    int planeFrame;
    boolean laserHit;
    boolean missileHit;

    private static final float[] PARKED_MISSILE_ANGLES = {-25.00015f, 25.00015f, -45, 45};
    private static final int[] MISSILE_ANGLES = {-45, 25, -25, 45};
    private static final int HOLDER_IDLE = 1;
    private static final int HOLDER_LAUNCH = 2;
    private static final int LASER_FLIGHT = 3;
    static final int LASER_STEP = 20;
    private static final int LAST_VOLLEY_TICK = 10;
    private static final float LASER_HALF_WIDTH = 7.5f;
    private static final float LASER_TOP = -43.75f;
    private static final float LASER_BOTTOM = 1.75f;
    // Root depth 956 places the original shared impact container at (2, 2).
    private static final float IMPACT_OFFSET = 2;
    // Sprite 39 holds each of its eleven hull poses for two frames.
    private static final int ASTEROID_POSES = 22;
    private static final double ASTEROID_HEIGHT = 48.0 / 65;
    // Sprite 40 frame 6 places shape 20 at 0.703125 scale. Its bounds round to 338 twips on each side.
    private static final double ASTEROID_INITIAL_BURST_HEIGHT = 33.8;
    private static final double[][] ASTEROID_HULL = {
        {-19.5, 19.5, -14.35, 14.4}, {-20.05, 19.95, -12.7, 12.75}, {-20, 20, -14.45, 15.05},
        {-22.124989318847653, 22.124989318847653, -14.6, 14.65},
        {-19.524993896484375, 19.6251220703125, -11.95, 12.05}, {-19.15, 19.2, -12.7, 12.8},
        {-19.7, 19.75, -13.25, 13.4}, {-20.1, 20.15, -14.45, 14.55}, {-19.9, 19.95, -14.1, 14.2},
        {-20.45, 20.55, -13.95, 14.05}, {-19.7, 19.75, -14.5, 14.6},
    };
    private final Random random;
    private final List<Body> asteroidRoster = new ArrayList<>(asteroids.length);
    private boolean firstTick;
    private double planeSpeed;
    private double movementLength;
    private int movementProgress;
    private boolean returning;
    private int volleyTick;
    private int muzzleEndTick;
    private int titleTick;
    private int startOverTick = -1;

    TitleAnimation() { this(new Random()); }

    TitleAnimation(Random random) { this.random = random; }

    void resetPortrait(long seed, float x, float y) {
        random.setSeed(seed);
        reset(x, y);
        portrait.prepareEntries(seed, x, y);
    }

    void reset(float x, float y) {
        planeX = x;
        planeY = y;
        planeFrame = 0;
        firstTick = true;
        volleyTick = -1;
        muzzleEndTick = 0;
        titleTick = 0;
        startOverTick = -1;
        impacts.clear();
        portrait.reset();
        asteroidRoster.clear();
        for (StarMotion star : stars) star.place(random, -100, 350);
        for (Body asteroid : asteroids) {
            asteroid.cachedX = asteroid.cachedY = Float.NaN;
            asteroid.asteroidTargetIndex = -1;
            resetAsteroid(asteroid, false, 1, false);
        }
        for (int slot = 0; slot < lasers.length; slot++) {
            Body laser = lasers[slot];
            laser.parkX = slot < 3 ? 140 : 160;
            laser.parkY = 120 + 10 * (slot % 3);
            parkLaser(laser);
        }
        for (int slot = 0; slot < missiles.length; slot++) {
            Body missile = missiles[slot];
            missile.angle = PARKED_MISSILE_ANGLES[slot];
            missile.target = null;
            parkMissile(missile, x, y);
        }
        beginPlaneMovement();
    }

    // Button 1085 places the spark sprite only in its Over and Down states.
    int startFrame(boolean over) {
        if (!over) {
            startOverTick = -1;
            return 0;
        }
        if (startOverTick < 0) startOverTick = titleTick;
        return 1 + titleTick - startOverTick;
    }

    void tick() {
        portrait.tick();
        titleTick++;
        float previousPlaneX = planeX;
        boolean planeLegEnded = stepPlaneMovement();
        float firstPlaneX = planeX;
        laserHit = false;
        missileHit = false;
        // The laser controller polls before the laser children move. Missiles move before their controller polls.
        boolean lasersReady = allIdle(lasers);
        // Sprite 44 publishes the holder at the plane before asteroid hitTest.
        // Its child then moves 20 units after those callbacks.
        for (Body laser : lasers) {
            if (laser.holderFrame == HOLDER_LAUNCH) {
                laser.launchTick = titleTick;
                laser.parkX = laser.x = previousPlaneX;
                laser.parkY = laser.y = planeY + 4;
                laser.holderFrame = LASER_FLIGHT;
            }
        }
        moveMissiles(previousPlaneX, firstPlaneX);
        boolean missilesReady = allIdle(missiles);
        impacts.removeIf(Impact::advance);
        int weaponContacts = moveAsteroids();
        if (!firstTick) moveStars();
        // Queued asteroid frame actions run after the movement callbacks, including the lower star depths.
        for (int slot = asteroids.length - 1; slot >= 0; slot--) {
            advanceAsteroidTimeline(asteroids[slot]);
        }
        if (planeLegEnded) finishPlaneMovement();
        firstTick = false;
        advanceLasers(weaponContacts);
        resolveMissileImpacts(weaponContacts >>> lasers.length);
        dispatchLasers(lasersReady);
        if (missilesReady) {
            for (Body missile : missiles) missile.holderFrame = HOLDER_LAUNCH;
        }
    }

    // Sprite 58 repeats two ticks of each exhaust image independently of
    // sprite 59's movement loop. The first rendered frame is tick one.
    int exhaustPose() { return (Math.max(0, titleTick - 1) / 2) % 2; }

    boolean muzzleVisible() { return titleTick < muzzleEndTick; }

    private void beginPlaneMovement() {
        planeSpeed = random.nextDouble() * 2 + 1;
        if (random.nextInt(2) == 1) planeSpeed = -planeSpeed;
        movementLength = random.nextDouble() * 30;
        movementProgress = 0;
        returning = false;
    }

    private boolean stepPlaneMovement() {
        float moved = writeCoordinate(readCoordinate(planeX) + (returning ? -planeSpeed : planeSpeed));
        planeX = Math.max(50, Math.min(250, moved));
        planeFrame = returning ? 4 : 2;
        return ++movementProgress >= movementLength;
    }

    private void finishPlaneMovement() {
        // A leg boundary queues its next action after the missile, star and asteroid draws.
        do {
            if (returning) {
                beginPlaneMovement();
            } else {
                returning = true;
                movementProgress = 0;
            }
        } while (stepPlaneMovement());
    }

    private void moveStars() {
        for (int slot = stars.length - 1; slot >= 0; slot--) stars[slot].move(random, 365, 0);
    }

    private void resetAsteroid(Body asteroid, boolean register, int basisPose, boolean initialBurstBounds) {
        asteroid.recycled = register;
        asteroid.health = 1 + random.nextInt(3);
        asteroid.width = asteroid.health * 13;
        asteroid.x = writeCoordinate(50 + random.nextDouble() * 200);
        asteroid.y = -192 * asteroid.health / 20f;
        asteroid.vx = random.nextDouble() * 4 - 2;
        asteroid.vy = random.nextDouble() * 4 + 1;
        asteroid.asteroidFrame = 2;
        asteroid.asteroidPose = nextAsteroidPose(basisPose);
        asteroid.asteroidGone = false;
        double[] hull = asteroidHull(basisPose);
        asteroid.asteroidWidthBasis = measuredSpan(hull[0], hull[1]);
        asteroid.asteroidHeightBasis = initialBurstBounds ? ASTEROID_INITIAL_BURST_HEIGHT : measuredSpan(hull[2], hull[3]);
        if (register) {
            asteroid.asteroidTargetIndex = asteroidRoster.size();
            asteroidRoster.add(asteroid);
        }
    }

    private int moveAsteroids() {
        int hitSlots = 0;
        for (int slot = asteroids.length - 1; slot >= 0; slot--) {
            Body rock = asteroids[slot];
            rock.recycled = false;
            if (!firstTick) {
                rock.cachedX = rock.x;
                rock.cachedY = rock.y;
                rock.x = writeCoordinate(readCoordinate(rock.x) + rock.vx);
                rock.y = writeCoordinate(readCoordinate(rock.y) + rock.vy);
            }
            if (!rock.asteroidGone) hitSlots |= checkWeaponContacts(rock);
        }
        return hitSlots;
    }

    private int checkWeaponContacts(Body rock) {
        int hits = 0;
        double[] hull = asteroidHull(rock.asteroidPose);
        double sx = rock.asteroidScaleX();
        double sy = rock.asteroidScaleY();
        double left = rock.x + hull[0] * sx;
        double right = rock.x + hull[1] * sx;
        double top = rock.y + hull[2] * sy;
        double bottom = rock.y + hull[3] * sy;
        for (int slot = 0; slot < lasers.length; slot++) {
            Body laser = lasers[slot];
            if (laser.active()
                    && overlapsInTwips(left, right, laser.x - LASER_HALF_WIDTH, laser.x + LASER_HALF_WIDTH)
                    && overlapsInTwips(top, bottom, laser.y + LASER_TOP, laser.y + LASER_BOTTOM)) {
                rock.health -= 3;
                // The last three sprite-40 hit branches play the third gun's child.
                hits |= 1 << Math.min(slot, 2);
            }
        }
        for (int slot = 0; slot < missiles.length; slot++) {
            Body missile = missiles[slot];
            if (missile.active() && missileOverlapsRock(missile, left, right, top, bottom)) {
                rock.health--;
                hits |= 1 << (lasers.length + slot);
            }
        }
        rock.asteroidHit = hits != 0;
        return hits;
    }

    private void advanceAsteroidTimeline(Body rock) {
        if (rock.x < -30 || rock.x > 330 || rock.y > 390) {
            if (rock.y > 390 && !rock.asteroidGone && rock.health > 0)
                portrait.carry(rock, PortraitTitle.Kind.ROCK);
            // The border action addresses lv1.planeArray. The title roster keeps the previous index.
            boolean queueDefeat = rock.health <= 0;
            boolean finalExplosionFrame = rock.asteroidFrame == 14;
            if (queueDefeat && !rock.asteroidGone) defeatAsteroid(rock);
            int basisPose = rock.asteroidFrame >= 11 ? 1 : rock.asteroidPose;
            // The pending frame-14 rewind restores hull-only bounds before the first queued reset.
            resetAsteroid(rock, true, basisPose, queueDefeat && !finalExplosionFrame);
            // Old HP queues a second defeat after the rewind. It removes the new roster entry.
            if (queueDefeat) defeatAsteroid(rock);
            if (finalExplosionFrame) resetAsteroid(rock, true, basisPose, false);
        } else if (rock.asteroidFrame == 14) {
            resetAsteroid(rock, true, 1, false);
        } else {
            if (rock.health <= 0 && rock.asteroidFrame < 6) {
                defeatAsteroid(rock);
                // The queued frame-five rewind can replace the first published defeat frame.
                rock.asteroidFrame = rock.asteroidFrame == 5 ? 2 : 7;
            } else if (rock.asteroidFrame == 5) {
                rock.asteroidFrame = 2;
            } else if (rock.asteroidFrame > 2 || rock.asteroidHit) {
                rock.asteroidFrame++;
            }
            if (!firstTick) rock.asteroidPose = nextAsteroidPose(rock.asteroidPose);
        }
        rock.asteroidHit = false;
    }

    private void defeatAsteroid(Body rock) {
        int index = rock.asteroidTargetIndex;
        if (index >= 0 && index < asteroidRoster.size()) asteroidRoster.remove(index);
        for (int slot = 0; slot < asteroidRoster.size(); slot++) asteroidRoster.get(slot).asteroidTargetIndex = slot;
        rock.asteroidGone = true;
    }

    private static double[] asteroidHull(int pose) { return ASTEROID_HULL[(pose - 1) / 2]; }

    private static int nextAsteroidPose(int pose) { return pose % ASTEROID_POSES + 1; }

    private static boolean missileOverlapsRock(Body missile, double left, double right, double top, double bottom) {
        // Sprite 48 uses the same child transform as the level-three homing missile.
        return WeaponPatterns.homingFlight(3).collisionBounds(missile.angle)
                .overlapsInTwips(missile.x, missile.y, 0, (left + right) / 2, (top + bottom) / 2,
                        (right - left) / 2, (bottom - top) / 2);
    }

    private static boolean overlapsInTwips(double lowA, double highA, double lowB, double highB) {
        // Object hitTest compares twip bounds and accepts a shared edge.
        return Math.round(lowA * 20) <= Math.round(highB * 20)
                && Math.round(lowB * 20) <= Math.round(highA * 20);
    }

    private void advanceLasers(int hitSlots) {
        for (int slot = 0; slot < lasers.length; slot++) {
            Body laser = lasers[slot];
            if (!laser.active()) continue;
            laser.y -= LASER_STEP;
            if (laser.y < -42) {
                portrait.carry(laser, PortraitTitle.Kind.LASER);
                parkLaser(laser);
            } else if ((hitSlots & (1 << slot)) != 0) {
                float x = laser.x + IMPACT_OFFSET;
                float y = laser.y - 24 + IMPACT_OFFSET;
                addImpact(x - 6, y, false, laser.launchTick);
                addImpact(x + 6, y, false, laser.launchTick);
                laserHit = true;
                parkLaser(laser);
            }
        }
    }

    private void dispatchLasers(boolean ready) {
        if (volleyTick < 0) {
            if (!ready) return;
            volleyTick = 0;
            // The paired flash occupies frames 3 through 14 of sprite 52.
            muzzleEndTick = titleTick + 12;
        } else if (++volleyTick > LAST_VOLLEY_TICK) {
            volleyTick = -1;
            return;
        }
        if ((volleyTick & 1) == 0) {
            lasers[volleyTick / 2].holderFrame = HOLDER_LAUNCH;
        }
    }

    private void moveMissiles(float previousPlaneX, float firstPlaneX) {
        for (int slot = missiles.length - 1; slot >= 0; slot--) {
            Body missile = missiles[slot];
            if (missile.parkPending) {
                // A queued flight action can still update the heading before the parked frame resets position.
                if (steeringFrame(missile.parkFlightFrame)) steerMissile(missile);
                parkMissile(missile, previousPlaneX, planeY);
            }
            if (!missile.active()) continue;
            if (missile.holderFrame == HOLDER_LAUNCH) {
                missile.launchTick = titleTick;
                missile.angle = MISSILE_ANGLES[slot];
                missile.target = drawAsteroidTarget();
                missile.holderFrame = 3;
            } else if (steeringFrame(missile.holderFrame)) {
                steerMissile(missile);
            }
            double bearing = Math.toRadians(missile.angle);
            missile.vx = (missile.vx + Math.sin(bearing) * 20) / 2;
            missile.vy = (missile.vy - Math.cos(bearing) * 20) / 2;
            missile.x = writeCoordinate(readCoordinate(missile.x) + missile.vx);
            missile.y = writeCoordinate(readCoordinate(missile.y) + missile.vy);
            if (++missile.holderFrame > 93 || missile.x < -10 || missile.x > 310 || missile.y < -18 || missile.y > 350) {
                if (missile.y < -18 || missile.y > 350)
                    portrait.carry(missile, PortraitTitle.Kind.MISSILE);
                // Border parking runs after the plane's first movement action and before a nested change of leg.
                parkMissile(missile, firstPlaneX, planeY);
            }
        }
    }

    private void resolveMissileImpacts(int hitSlots) {
        for (int slot = 0; slot < missiles.length; slot++) {
            Body missile = missiles[slot];
            if (missile.active() && (hitSlots & (1 << slot)) != 0) {
                addImpact(missile.x + IMPACT_OFFSET, missile.y + IMPACT_OFFSET, true, missile.launchTick);
                missileHit = true;
                missile.parkFlightFrame = missile.holderFrame;
                missile.holderFrame = HOLDER_IDLE;
                missile.parkPending = true;
            }
        }
    }

    private void addImpact(float x, float y, boolean missile, int launchTick) {
        // Newer child clips run their attachment actions first. Keep ties in slot order.
        int index = impacts.size();
        while (index > 0) {
            Impact previous = impacts.get(index - 1);
            if (previous.frame != 1 || previous.launchTick >= launchTick) break;
            index--;
        }
        impacts.add(index, new Impact(x, y, missile, launchTick));
    }

    private static void parkLaser(Body laser) {
        laser.holderFrame = HOLDER_IDLE;
        laser.x = laser.parkX;
        laser.y = laser.parkY;
    }

    private static void parkMissile(Body missile, float x, float y) {
        missile.holderFrame = HOLDER_IDLE;
        missile.parkPending = false;
        missile.parkFlightFrame = HOLDER_IDLE;
        missile.x = x;
        missile.y = y;
        missile.vx = 0;
        missile.vy = 0;
    }

    private static boolean allIdle(Body[] holders) {
        for (Body holder : holders) {
            if (holder.active()) return false;
        }
        return true;
    }

    private static boolean steeringFrame(int frame) { return frame >= 6 && frame <= 63; }

    private void steerMissile(Body missile) {
        Body target = missile.target;
        if (!validTarget(target)) {
            Body candidate = drawAsteroidTarget();
            double offset = candidate == null ? 0 : positiveBearing(bearingTo(missile, candidate) - missile.angle);
            missile.target = offset > 105 && offset < 255 ? null : candidate;
            return;
        }
        double bearing = positiveBearing(bearingTo(missile, target));
        double rotation = positiveBearing(missile.angle);
        double offset = positiveBearing(bearing - rotation);
        double turned = rotation > bearing - 13.5 && rotation < bearing + 13.5
                ? bearing : rotation + (offset <= 180 ? 27 : -27);
        turned = positiveBearing(turned);
        missile.angle = (float) (turned > 180 ? turned - 360 : turned);
    }

    private Body drawAsteroidTarget() {
        return asteroidRoster.isEmpty() ? null : asteroidRoster.get(random.nextInt(asteroidRoster.size()));
    }

    private static boolean validTarget(Body target) {
        return target != null && !target.asteroidGone && !Float.isNaN(target.cachedX);
    }

    private static double bearingTo(Body missile, Body target) {
        double dy = readCoordinate(target.cachedY) - readCoordinate(missile.y);
        return Math.toDegrees(Math.atan((readCoordinate(missile.x) - readCoordinate(target.cachedX)) / dy))
                + (dy < 0 ? 0 : 180);
    }

    private static double positiveBearing(double rotation) {
        if (rotation < 0) return rotation + 360;
        if (rotation >= 360) return rotation - 360;
        return rotation;
    }

    private static double readCoordinate(float value) { return Math.round(value * 20) / 20.0; }

    private static float writeCoordinate(double value) { return (long) (value * 20) / 20f; }

    private static double measuredSpan(double low, double high) {
        return (Math.round(high * 20) - Math.round(low * 20)) / 20.0;
    }

    private static Body[] bodies(int count) {
        Body[] result = new Body[count];
        for (int i = 0; i < count; i++) result[i] = new Body();
        return result;
    }

    static final class Body {
        float x;
        float y;
        double vx;
        double vy;
        float width;
        float angle;
        float parkX;
        float parkY;
        float cachedX = Float.NaN;
        float cachedY = Float.NaN;
        int health;
        int asteroidFrame;
        int asteroidPose;
        int asteroidTargetIndex;
        boolean asteroidGone;
        boolean recycled;
        boolean asteroidHit;
        double asteroidWidthBasis;
        double asteroidHeightBasis;
        int holderFrame = HOLDER_IDLE;
        int launchTick;
        boolean parkPending;
        int parkFlightFrame;
        Body target;

        boolean active() { return holderFrame != HOLDER_IDLE; }
        boolean laserVisible() { return holderFrame == LASER_FLIGHT; }
        // The trace samples the next enterFrame callback. Draw the published
        // position before that child step, never the previous volley's parked X.
        float laserDrawY() { return y + LASER_STEP; }
        float asteroidScaleX() { return (float) (width / asteroidWidthBasis); }
        float asteroidScaleY() { return (float) (width * ASTEROID_HEIGHT / asteroidHeightBasis); }
    }

    static final class Impact {
        final float x;
        final float y;
        final boolean missile;
        final int launchTick;
        int frame = 1;

        Impact(float x, float y, boolean missile, int launchTick) {
            this.launchTick = launchTick;
            this.x = x;
            this.y = y;
            this.missile = missile;
        }

        boolean advance() { return ++frame > (missile ? 7 : 5); }
    }
}
