package com.genius.raidenx;

import java.util.ArrayList;
import java.util.Random;

/** Decorative depth and outgoing flight paths. Never feeds the SWF target roster or RNG. */
final class PortraitTitle {
    static final int TOP = -300, BOTTOM = 650;
    final StarMotion[] stars = StarMotion.create(34);
    final ArrayList<Drift> outgoing = new ArrayList<>();
    final ArrayList<Drift> incoming = new ArrayList<>();
    private static final int LEAD = 54;
    private TitleAnimation future;
    final Drift[] distant = new Drift[12];
    private final Random random = new Random(1188);

    enum Kind { ROCK, LASER, MISSILE }

    static final class Drift {
        final Kind kind;
        float x, y, dx, dy, angle, scaleX, scaleY;
        int pose, remaining;
        float entryX, entryY;

        Drift(Kind kind) { this.kind = kind; }

        void advance() {
            x += dx;
            y += dy;
            pose = pose % 22 + 1;
        }
    }

    void reset() {
        future = null;
        incoming.clear();
        outgoing.clear();
        for (StarMotion star : stars) star.place(random, TOP, BOTTOM);
        for (int i = 0; i < distant.length; i++) {
            Drift rock = distant[i] = new Drift(Kind.ROCK);
            placeRock(rock);
            rock.y += (BOTTOM - TOP) * (i + random.nextFloat()) / distant.length;
        }
    }

    // Replay the same seeded timeline ahead of the visible one. Newly recycled
    // rocks can then enter from above the phone and meet their original pose
    // and velocity exactly when Flash registers them as targets.
    void prepareEntries(long seed, float x, float y) {
        future = new TitleAnimation(new Random(seed));
        future.reset(x, y);
        for (int i = 1; i <= LEAD; i++) forecast(i);
    }

    private void forecast(int lead) {
        future.tick();
        for (TitleAnimation.Body rock : future.asteroids) {
            if (!rock.recycled || rock.asteroidGone) continue;
            Drift entry = new Drift(Kind.ROCK);
            entry.entryX = rock.x;
            entry.entryY = rock.y;
            entry.dx = (float) rock.vx;
            entry.dy = (float) rock.vy;
            entry.pose = Math.floorMod(rock.asteroidPose - 1 - lead, 22) + 1;
            entry.scaleX = rock.asteroidScaleX();
            entry.scaleY = rock.asteroidScaleY();
            entry.remaining = lead;
            approach(entry);
            incoming.add(entry);
        }
    }

    private static void approach(Drift entry) {
        float t = entry.remaining / (float) LEAD;
        entry.x = entry.entryX - entry.remaining * entry.dx;
        entry.y = entry.entryY - entry.remaining * entry.dy
                + (TOP - entry.entryY + LEAD * entry.dy) * t * t;
    }

    private void placeRock(Drift rock) {
        rock.x = random.nextFloat() * 300;
        rock.y = TOP;
        rock.scaleX = rock.scaleY = 0.16f + random.nextFloat() * 0.26f;
        rock.dy = 0.6f + rock.scaleX * 3;
        rock.dx = random.nextFloat() * 0.7f - 0.35f;
        rock.pose = 1 + random.nextInt(22);
    }

    void carry(TitleAnimation.Body body, Kind kind) {
        Drift drift = new Drift(kind);
        drift.x = body.x;
        drift.y = kind == Kind.LASER ? body.laserDrawY() : body.y;
        drift.dx = (float) body.vx;
        drift.dy = kind == Kind.LASER ? -TitleAnimation.LASER_STEP : (float) body.vy;
        drift.angle = body.angle;
        if (kind == Kind.ROCK) {
            drift.scaleX = body.asteroidScaleX();
            drift.scaleY = body.asteroidScaleY();
            drift.pose = body.asteroidPose % 22 + 1;
        }
        outgoing.add(drift);
    }

    void tick() {
        if (future != null) {
            for (int i = incoming.size() - 1; i >= 0; i--) {
                Drift entry = incoming.get(i);
                if (--entry.remaining == 0) incoming.remove(i);
                else {
                    entry.pose = entry.pose % 22 + 1;
                    approach(entry);
                }
            }
            forecast(LEAD);
        }
        for (StarMotion star : stars) star.move(random, BOTTOM, TOP);
        for (Drift rock : distant) {
            rock.advance();
            if (rock.y > BOTTOM) placeRock(rock);
            if (rock.x < -12) rock.x += 324;
            if (rock.x > 312) rock.x -= 324;
        }
        for (int i = outgoing.size() - 1; i >= 0; i--) {
            Drift drift = outgoing.get(i);
            drift.advance();
            if (drift.y < TOP || drift.y > BOTTOM || drift.x < -40 || drift.x > 340)
                outgoing.remove(i);
        }
    }
}
