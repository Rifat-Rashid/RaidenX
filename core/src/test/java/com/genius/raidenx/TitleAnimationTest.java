package com.genius.raidenx;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class TitleAnimationTest {
    @Test
    public void portraitAsteroidsArriveAtTheirSourcePoseWithoutPoppingIn() {
        TitleAnimation title = new TitleAnimation();
        int count = 0;
        for (long seed : new long[]{21, 53}) {
            title.resetPortrait(seed, 150.05f, 245);
            TitleAnimation original = new TitleAnimation(new Random(seed));
            original.reset(150.05f, 245);
            for (int tick = 1; tick <= 1200; tick++) {
                var entries = new java.util.ArrayList<>(title.portrait.incoming);
                entries.removeIf(d -> d.remaining != 1);
                title.tick();
                original.tick();
                assertEquals(original.planeX, title.planeX, 0);
                for (int i = 0; i < title.asteroids.length; i++) {
                    TitleAnimation.Body rock = title.asteroids[i];
                    assertEquals(original.asteroids[i].y, rock.y, 0);
                    if (!rock.recycled || rock.asteroidGone) continue;
                    assertTrue(entries.removeIf(d -> d.entryX == rock.x && d.entryY == rock.y
                            && d.pose % 22 + 1 == rock.asteroidPose
                            && Math.abs(d.x + d.dx - rock.x) < .01
                            && Math.abs(d.y + d.dy - rock.y) < .12));
                    count++;
                }
                assertTrue(entries.isEmpty());
            }
        }
        assertTrue(count > 50);
    }

    @Test
    public void portraitFlightsCrossBothEdgesAndResetWithTheTitle() {
        TitleAnimation title = new TitleAnimation(new Random(21));
        title.reset(150.05f, 245);
        boolean above = false, below = false, missile = false;
        for (int tick = 0; tick < 1200; tick++) {
            title.tick();
            assertEquals(245f, title.planeY, 0);
            for (PortraitTitle.Drift drift : title.portrait.outgoing) {
                if (drift.kind == PortraitTitle.Kind.LASER && drift.y < -150) above = true;
                if (drift.kind == PortraitTitle.Kind.ROCK && drift.y > 500) below = true;
                if (drift.kind == PortraitTitle.Kind.MISSILE && drift.y < -80) missile = true;
            }
        }
        assertTrue("Laser past upper edge", above);
        assertTrue("Missile past upper edge", missile);
        assertTrue("Asteroid past lower edge", below);
        title.reset(150.05f, 245);
        assertTrue(title.portrait.outgoing.isEmpty());
    }

    private static final StackWalker CALLERS = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    @Test
    public void pairedLaserImpactsFollowTheOriginalRegistrationAndLifetime() {
        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body shot = fireLaser(title, 0, 150, 140);

        title.tick();
        assertTrue(title.laserHit);
        assertFalse(shot.active());
        assertEquals(7, title.asteroids[0].asteroidFrame);
        assertEquals(2, title.impacts.size());
        assertImpact(title.impacts.get(0), 146, 98, false, 1);
        assertImpact(title.impacts.get(1), 158, 98, false, 1);

        for (int tick = 1; tick <= 8; tick++) {
            tickWithoutMoreShots(title);
            int expectedRockFrame = tick < 8 ? 7 + tick : 2;
            assertEquals(expectedRockFrame, title.asteroids[0].asteroidFrame);
            assertEquals(tick < 5 ? 2 : 0, title.impacts.size());
            for (TitleAnimation.Impact impact : title.impacts) assertEquals(tick + 1, impact.frame);
        }
    }

    @Test
    public void missileImpactLastsSevenFramesAndTheAsteroidUntints() {
        TitleAnimation title = withIsolatedRock();
        fireMissile(title, 150, 130, 0);

        title.tick();
        assertTrue(title.missileHit);
        assertEquals(2, title.asteroids[0].health);
        assertEquals(1, title.impacts.size());
        assertImpact(title.impacts.get(0), 152, 122, true, 1);

        for (int tick = 0; tick <= 7; tick++) {
            assertEquals(tick < 3 ? 3 + tick : 2, title.asteroids[0].asteroidFrame);
            if (tick < 7) assertImpact(title.impacts.get(0), 152, 122, true, tick + 1);
            else assertTrue(title.impacts.isEmpty());
            tickWithoutMoreShots(title);
        }
    }

    @Test
    public void laserTestsItsPublishedLeadingEdgeAndAttachesAfterItMoves() {
        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body rock = title.asteroids[0];
        rock.width = 13;
        rock.y = 98;
        TitleAnimation.Body shot = fireLaser(title, 0, 150, 140);

        title.tick();
        assertEquals(7, rock.asteroidFrame);
        assertFalse(shot.active());
        assertImpact(title.impacts.get(0), 146, 98, false, 1);

        title = withIsolatedRock();
        rock = title.asteroids[0];
        rock.width = 13;
        rock.x = 167;
        shot = fireLaser(title, 0, 150, 140);

        title.tick();
        assertEquals(3, rock.health);
        assertTrue(shot.active());
        assertTrue(title.impacts.isEmpty());
    }

    @Test
    public void outerGunContactsOnlyPlayTheThirdGunImpact() {
        for (int slot = 3; slot <= 5; slot++) {
            TitleAnimation title = withIsolatedRock();
            TitleAnimation.Body outer = fireLaser(title, slot, 150, 140);
            TitleAnimation.Body third = fireLaser(title, 2, 90, 150);

            title.tick();
            assertEquals(7, title.asteroids[0].asteroidFrame);
            assertTrue(outer.active());
            assertFalse(third.active());
            assertEquals(2, title.impacts.size());
            assertImpact(title.impacts.get(0), 86, 108, false, 1);
            assertImpact(title.impacts.get(1), 98, 108, false, 1);
        }

        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body outer = fireLaser(title, 3, 150, 140);
        title.tick();
        assertEquals(7, title.asteroids[0].asteroidFrame);
        assertTrue(outer.active());
        assertFalse(title.laserHit);
        assertTrue(title.impacts.isEmpty());
    }

    @Test
    public void missileUsesItsTurnedBoundsAtThePositionAfterMoving() {
        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body rock = title.asteroids[0];
        rock.width = 13;
        rock.x = 174;
        rock.y = 129;
        fireMissile(title, 150, 130, 90);

        title.tick();
        assertEquals(2, rock.health);
        assertImpact(title.impacts.get(0), 162, 132, true, 1);

        title = withIsolatedRock();
        rock = title.asteroids[0];
        rock.width = 13;
        rock.x = 142;
        rock.y = 129;
        fireMissile(title, 150, 130, 90);

        title.tick();
        assertEquals(3, rock.health);
        assertTrue(title.impacts.isEmpty());
    }

    @Test
    public void oneAsteroidCallbackCountsTheMissileAfterALethalLaserHit() {
        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body rock = title.asteroids[0];
        rock.health = 2;
        fireLaser(title, 0, 150, 140);
        fireMissile(title, 150, 130, 0);

        title.tick();
        assertEquals(-2, rock.health);
        assertEquals(7, rock.asteroidFrame);
        assertTrue(title.laserHit);
        assertTrue(title.missileHit);
        assertEquals(3, title.impacts.size());
        assertImpact(title.impacts.get(2), 152, 122, true, 1);
    }

    @Test
    public void missileCanDamageTwoAsteroidsWithOneRegisteredImpact() {
        TitleAnimation title = withIsolatedRock();
        TitleAnimation.Body second = title.asteroids[1];
        second.x = 158;
        second.y = 120;
        second.width = 13;
        second.health = 3;
        fireMissile(title, 150, 140, 45);

        title.tick();
        assertEquals(2, title.asteroids[0].health);
        assertEquals(2, second.health);
        assertEquals(1, title.impacts.size());
        assertImpact(title.impacts.get(0), 159.05f, 134.9f, true, 1);
    }

    @Test
    public void exhaustAndFlashFollowTheirOwnTimelinesAcrossTwoBursts() {
        TitleAnimation title = withoutContacts();
        assertFalse(title.muzzleVisible());
        for (int tick = 1; tick <= 40; tick++) {
            title.tick();
            assertEquals("sprite 58 at " + tick, (tick - 1) % 4 < 2 ? 0 : 1, title.exhaustPose());
            assertEquals("sprite 52 at " + tick, tick <= 12 || tick >= 27 && tick <= 38,
                    title.muzzleVisible());
            if (tick == 16) {
                PortraitTitle.Drift beam = title.portrait.outgoing.stream()
                        .filter(drift -> drift.kind == PortraitTitle.Kind.LASER).findFirst().get();
                assertEquals(-31, beam.y, 0);
                assertEquals(-20, beam.dy, 0);
            }
        }
        title.reset(150.05f, 245);
        assertEquals(0, title.exhaustPose());
        assertFalse(title.muzzleVisible());
    }

    @Test
    public void sixLasersPublishTheParkedFrameThenMoveAndRearm() {
        TitleAnimation title = withoutContacts();
        float[] parkedX = {140, 140, 140, 160, 160, 160};
        float[] parkedY = {120, 130, 140, 120, 130, 140};
        for (int tick = 1; tick <= 38; tick++) {
            float previousPlaneX = title.planeX;
            title.tick();
            int volleyAge = tick >= 27 ? tick - 27 : tick - 1;
            for (int slot = 0; slot < title.lasers.length; slot++) {
                TitleAnimation.Body gun = title.lasers[slot];
                int age = volleyAge - slot * 2;
                if (age == 1) {
                    parkedX[slot] = previousPlaneX;
                    parkedY[slot] = 249;
                }
                if (age == 0) {
                    assertPose(gun, 2, parkedX[slot], parkedY[slot], 0);
                    assertFalse("A parked shot must not flash away from the jet", gun.laserVisible());
                } else if (age > 0 && age <= 14) {
                    assertPose(gun, 3, parkedX[slot], 249 - age * 20, 0);
                    assertTrue(gun.laserVisible());
                    assertEquals(249 - (age - 1) * 20, gun.laserDrawY(), 0);
                } else {
                    assertPose(gun, 1, parkedX[slot], parkedY[slot], 0);
                    assertFalse(gun.laserVisible());
                }
            }
        }
    }

    @Test
    public void homingFirstPublishesTheParkedCohortThenMovesOnTheAuthoredHeadings() {
        TitleAnimation title = withoutContacts();
        title.tick();
        float[] parkedAngles = {-25.00015f, 25.00015f, -45, 45};
        for (int slot = 0; slot < title.missiles.length; slot++) {
            assertPose(title.missiles[slot], 2, 150.05f, 245, parkedAngles[slot]);
        }

        title.tick();
        assertPose(title.missiles[0], 4, 142.95f, 237.9f, -45);
        assertPose(title.missiles[1], 4, 154.25f, 235.9f, 25);
        assertPose(title.missiles[2], 4, 145.8f, 235.9f, -25);
        assertPose(title.missiles[3], 4, 157.1f, 237.9f, 45);
    }

    @Test
    public void homingGateRearmsOnBorderExitAndAfterTheFinalImpactCallback() {
        TitleAnimation title = withoutContacts();
        fireMissile(title, 150, -10, 0);
        title.tick();
        for (TitleAnimation.Body missile : title.missiles) assertEquals(2, missile.holderFrame);

        title = withIsolatedRock();
        fireMissile(title, 150, 130, 0);
        title.tick();
        assertTrue(title.missileHit);
        for (TitleAnimation.Body missile : title.missiles) assertEquals(1, missile.holderFrame);

        float parkX = title.planeX;
        title.tick();
        for (TitleAnimation.Body missile : title.missiles) assertEquals(2, missile.holderFrame);
        assertEquals(parkX, title.missiles[0].x, 0);
    }

    @Test
    public void homingSteersOnlyDuringTheAuthoredFlightFrames() {
        int[] frames = {5, 6, 63, 64};
        float[] headingsAfterMove = {0, 27, 27, 0};
        for (int index = 0; index < frames.length; index++) {
            TitleAnimation title = withoutContacts();
            fireMissile(title, 150, 130, 0);
            TitleAnimation.Body missile = title.missiles[0];
            missile.holderFrame = frames[index];
            missile.target = title.asteroids[0];
            missile.target.cachedX = 200;
            missile.target.cachedY = 60;

            title.tick();
            assertEquals(headingsAfterMove[index], missile.angle, 0);
        }
    }

    @Test
    public void planeReplaysEverySourcePoseWithTheSameMovementDraws() throws Exception {
        JsonValue trace = sourceMotion();
        var movementDraws = new ArrayDeque<Double>();
        var signs = new ArrayDeque<Integer>();
        for (JsonValue row : trace) {
            if (row.getInt(0) != 1) continue;
            movementDraws.add(row.getDouble(2));
            signs.add(row.getInt(3));
            movementDraws.add(row.getDouble(4));
        }
        TitleAnimation title = new TitleAnimation(new Random(1) {
            @Override public double nextDouble() {
                return titleCallback().equals("beginPlaneMovement") ? movementDraws.removeFirst() : super.nextDouble();
            }
            @Override public int nextInt(int bound) {
                return titleCallback().equals("beginPlaneMovement") ? signs.removeFirst() : super.nextInt(bound);
            }
        });
        title.reset(150.05f, 245);
        int poses = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) != 0) continue;
            title.tick();
            assertEquals("plane X at tick " + row.getInt(1), row.getFloat(4), title.planeX, 0);
            assertEquals(row.getFloat(5), title.planeY, 0);
            assertEquals("plane frame at tick " + row.getInt(1), row.getInt(3), title.planeFrame + 1);
            poses++;
        }
        assertEquals(180, poses);
    }

    @Test
    public void liveHomingTargetsReplayTheSourceTurnsFromTheirCachedPose() throws Exception {
        JsonValue trace = sourceMotion();
        JsonValue turn = null;
        int checked = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) == 8 && row.getInt(3) >= 6 && row.getInt(3) <= 63) {
                turn = row;
            } else if (row.getInt(0) == 7 && turn != null) {
                assertEquals(turn.getInt(1), row.getInt(1));
                assertEquals(turn.getInt(2), row.getInt(2));
                assertEquals(turn.getInt(3), row.getInt(3));
                TitleAnimation title = withoutContacts();
                fireMissile(title, row.getFloat(4), row.getFloat(5), turn.getFloat(5));
                TitleAnimation.Body missile = title.missiles[0];
                missile.holderFrame = turn.getInt(3);
                missile.target = title.asteroids[0];
                missile.target.cachedX = turn.getFloat(8);
                missile.target.cachedY = turn.getFloat(9);
                title.tick();
                assertEquals("homing turn at raw tick " + row.getInt(1), turn.getFloat(6), missile.angle, 0.001f);
                turn = null;
                checked++;
            }
        }
        assertTrue("The reference has live homing turns", checked >= 100);
    }

    @Test
    public void aNewHomingTargetBehindTheMissileIsRejectedButAnExistingTargetKeepsTurning() {
        TitleAnimation title = withoutContacts();
        tickWithoutMoreShots(title);
        TitleAnimation.Body candidate = title.asteroids[0];
        candidate.x = 340;
        tickWithoutMoreShots(title);
        fireMissile(title, 150, 130, 0);
        TitleAnimation.Body missile = title.missiles[0];
        missile.holderFrame = 6;
        candidate.cachedX = 150;
        candidate.cachedY = 170;
        title.tick();
        assertNull(missile.target);
        assertEquals(0, missile.angle, 0);

        missile.target = candidate;
        candidate.cachedX = 150;
        candidate.cachedY = 170;
        title.tick();
        assertSame(candidate, missile.target);
        assertEquals(27, missile.angle, 0);
    }

    @Test
    public void asteroidBorderRecyclingAddsAnAliasAndDefeatRemovesTheLatestIndex() throws Exception {
        TitleAnimation title = withoutContacts();
        tickWithoutMoreShots(title);
        assertTrue(roster(title).isEmpty());
        TitleAnimation.Body rock = title.asteroids[0];
        rock.x = 340;
        tickWithoutMoreShots(title);
        assertEquals(List.of(rock), roster(title));
        rock.x = 340;
        tickWithoutMoreShots(title);
        assertEquals(List.of(rock, rock), roster(title));
        assertEquals(1, rock.asteroidTargetIndex);

        rock.x = 150;
        rock.y = 120;
        fireLaser(title, 0, 150, 140);
        title.tick();
        assertEquals(7, rock.asteroidFrame);
        assertEquals(0, rock.asteroidTargetIndex);
        assertEquals(List.of(rock), roster(title));
    }

    @Test
    public void explodingBorderRewindInheritsTheInitialBurstAndQueuesDefeatAgain() throws Exception {
        TitleAnimation title = withoutContacts(new TitleAnimation(new Random(1) {
            @Override public int nextInt(int bound) {
                return titleCallback().equals("resetAsteroid") ? 1 : super.nextInt(bound);
            }
        }));
        tickWithoutMoreShots(title);
        TitleAnimation.Body rock = title.asteroids[0];
        for (int crossing = 0; crossing < 2; crossing++) {
            rock.x = 340;
            tickWithoutMoreShots(title);
        }
        rock.x = 150;
        rock.y = 120;
        fireLaser(title, 0, 150, 140);
        title.tick();
        tickWithoutMoreShots(title);
        tickWithoutMoreShots(title);
        assertEquals(9, rock.asteroidFrame);
        assertTrue(rock.asteroidGone);
        assertEquals(List.of(rock), roster(title));

        // Raw source tick 826, depth 916. The border is crossed while this hull frame is still present.
        rock.asteroidPose = 15;
        rock.x = -29.2f;
        rock.y = 68.9f;
        rock.vx = -1.75;
        rock.vy = 1.7;
        tickWithoutMoreShots(title);
        assertEquals(2, rock.asteroidFrame);
        assertEquals(16, rock.asteroidPose);
        assertEquals(2, rock.health);
        assertTrue(rock.asteroidGone);
        assertEquals(26f / 40.25f, rock.asteroidScaleX(), 0.00001f);
        assertEquals(19.2f / 33.8f, rock.asteroidScaleY(), 0.00001f);
        assertEquals(-29.2f, rock.cachedX, 0);
        assertEquals(68.9f, rock.cachedY, 0);
        assertEquals(List.of(rock), roster(title));
        assertEquals(0, rock.asteroidTargetIndex);

        rock.x = 150;
        rock.y = 120;
        fireLaser(title, 0, 150, 140);
        title.tick();
        assertEquals(2, rock.health);
        assertFalse(title.laserHit);
        rock.x = 340;
        tickWithoutMoreShots(title);
        assertFalse(rock.asteroidGone);
        assertEquals(List.of(rock, rock), roster(title));
    }

    @Test
    public void sameDrawExplodingBorderRewindsMatchFramesSixThroughFourteen() throws Exception {
        int cases = 0;
        int published = 0;
        for (String fixture : List.of("early", "late")) {
            JsonValue trace = titleTrace("title-asteroid-explosion-border-" + fixture + ".json");
            TreeSet<Integer> borderTicks = new TreeSet<>();
            for (JsonValue row : trace) {
                if (row.getInt(0) == 5 && row.getInt(4) == 0) {
                    borderTicks.add(row.getInt(1));
                    cases++;
                }
            }
            for (int tick : borderTicks) published += assertExplodingBorderRewinds(trace, tick);
        }
        assertEquals(12, cases);
        assertEquals("Every border crossing has a matching publication", cases, published);
    }

    private static int assertExplodingBorderRewinds(JsonValue trace, int tick) throws Exception {
        ArrayDeque<Integer> widths = new ArrayDeque<>();
        ArrayDeque<Double> motion = new ArrayDeque<>();
        var random = new Random(1) {
            boolean replaying;

            @Override public int nextInt(int bound) {
                return replaying && titleCallback().equals("resetAsteroid") ? widths.removeFirst() : super.nextInt(bound);
            }

            @Override public double nextDouble() {
                return replaying && titleCallback().equals("resetAsteroid") ? motion.removeFirst() : super.nextDouble();
            }
        };
        TitleAnimation title = withoutContacts(new TitleAnimation(random));
        tickWithoutMoreShots(title);
        JsonValue[] actors = new JsonValue[title.asteroids.length];
        List<TitleAnimation.Body> roster = roster(title);
        boolean seeded = false;
        for (JsonValue row : trace) {
            if (row.getInt(1) != tick) continue;
            int kind = row.getInt(0);
            if ((kind == 5 || kind == 8) && row.getInt(4) == 0) {
                // Border callbacks come first. Include any ordinary frame-14 rewinds in the same queue.
                int slot = asteroidSlot(row.getInt(2));
                if (actors[slot] != null) continue;
                actors[slot] = row;
                if (!seeded) {
                    for (int i = 0; i < row.getInt(29); i++) {
                        TitleAnimation.Body rock = title.asteroids[asteroidSlot(row.getInt(30 + i))];
                        roster.add(rock);
                        rock.asteroidTargetIndex = i;
                    }
                    seeded = true;
                }
            } else if (kind == 1 && row.getInt(4) == 3) {
                widths.add(row.getInt(29));
                for (int field = 30; field <= 32; field++) motion.add(row.getDouble(field));
            }
        }
        for (int slot = 0; slot < actors.length; slot++) {
            JsonValue row = actors[slot];
            if (row == null) continue;
            TitleAnimation.Body rock = title.asteroids[slot];
            // The source records the mover's old X/Y as its cache before applying the recorded velocity.
            rock.x = row.getFloat(12);
            rock.y = row.getFloat(13);
            rock.vx = row.getDouble(14);
            rock.vy = row.getDouble(15);
            rock.asteroidFrame = row.getInt(5);
            rock.asteroidPose = row.get(6).isNull() ? 1 : row.getInt(6);
            rock.asteroidGone = row.getInt(7) == 1;
            rock.asteroidTargetIndex = row.get(8).isNull() ? -1 : row.getInt(8);
            rock.health = row.getInt(9);
        }
        random.replaying = true;
        tickWithoutMoreShots(title);
        assertTrue("All reset widths at raw tick " + tick, widths.isEmpty());
        assertTrue("All reset motion draws at raw tick " + tick, motion.isEmpty());
        int published = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) != 9 || row.getInt(1) != tick + 1) continue;
            int slot = asteroidSlot(row.getInt(2));
            if (actors[slot] == null) continue;
            TitleAnimation.Body rock = title.asteroids[slot];
            String context = "raw tick " + tick + ", depth " + row.getInt(2);
            assertEquals(context + " rock frame", row.getInt(5), rock.asteroidFrame);
            assertEquals(context + " spin frame", row.getInt(6), rock.asteroidPose);
            assertEquals(context + " gone", row.getInt(7) == 1, rock.asteroidGone);
            assertEquals(context + " roster index", row.getInt(8), rock.asteroidTargetIndex);
            assertEquals(context + " HP", row.getInt(9), rock.health);
            assertEquals(context + " X", row.getFloat(10), rock.x, 0);
            assertEquals(context + " Y", row.getFloat(11), rock.y, 0);
            assertEquals(context + " cached X", row.getFloat(12), rock.cachedX, 0);
            assertEquals(context + " cached Y", row.getFloat(13), rock.cachedY, 0);
            assertEquals(context + " velocity X", row.getDouble(14), rock.vx, 0.000000001);
            assertEquals(context + " velocity Y", row.getDouble(15), rock.vy, 0.000000001);
            assertEquals(context + " X scale", row.getFloat(18) / 100, rock.asteroidScaleX(), 0.000001f);
            assertEquals(context + " Y scale", row.getFloat(19) / 100, rock.asteroidScaleY(), 0.000001f);
            assertEquals(context + " roster size", row.getInt(29), roster.size());
            for (int i = 0; i < roster.size(); i++) {
                assertSame(context + " roster slot " + i, title.asteroids[asteroidSlot(row.getInt(30 + i))], roster.get(i));
            }
            published++;
        }
        return published;
    }

    private static int asteroidSlot(int depth) { return (depth - 912) / 4; }

    @Test
    public void sameDrawAsteroidsAndMissilesReplayTheNaturalSourceBattle() throws Exception {
        JsonValue trace = titleTrace("title-asteroid-trace.json");
        RecordedDraws draws = new RecordedDraws(trace);
        TitleAnimation title = new TitleAnimation(draws);
        title.reset(150.05f, 245);
        int poses = 0;
        int spinPoses = 0;
        for (JsonValue row : trace) {
            int kind = row.getInt(0);
            int tick = row.getInt(1);
            if (kind == 0) {
                draws.rawTick = tick - 1;
                title.tick();
            } else {
                assertSourceBattlePose(title, row);
                if (kind == 4) poses++;
                if (kind == 15 && !row.get(3).isNull()) spinPoses++;
            }
        }
        assertEquals(1080, poses);
        assertTrue("The reference includes rotating hull poses", spinPoses > 800);
        draws.requireConsumed();
    }

    private static void assertSourceBattlePose(TitleAnimation title, JsonValue row) throws Exception {
        int kind = row.getInt(0);
        int tick = row.getInt(1);
        if (kind == 4) {
            int depth = row.getInt(2);
            TitleAnimation.Body rock = title.asteroids[(depth - 912) / 4];
            String label = "asteroid " + depth + " at tick " + tick;
            assertEquals(label + " x", row.getFloat(4), rock.x, 0);
            assertEquals(label + " y", row.getFloat(5), rock.y, 0);
            assertEquals(label + " cached x", optionalFloat(row.get(6)), rock.cachedX, 0);
            assertEquals(label + " cached y", optionalFloat(row.get(7)), rock.cachedY, 0);
            assertEquals(label + " health", row.getInt(8), rock.health);
            assertEquals(label + " gone", row.getInt(9) == 1, rock.asteroidGone);
            assertEquals(label + " frame", row.getInt(3), rock.asteroidFrame);
            assertEquals(label + " target index", row.get(10).isNull() ? -1 : row.getInt(10), rock.asteroidTargetIndex);
        } else if (kind == 5) {
            List<?> targets = roster(title);
            assertEquals("target count at tick " + tick, row.getInt(2), targets.size());
            for (int slot = 0; slot < targets.size(); slot++) {
                assertEquals("target index " + slot + " at tick " + tick, row.getInt(3 + slot),
                        912 + 4 * Arrays.asList(title.asteroids).indexOf(targets.get(slot)));
            }
        } else if (kind == 9) {
            TitleAnimation.Body missile = title.missiles[row.getInt(2) - 1];
            String label = "missile " + row.getInt(2) + " at tick " + tick;
            assertEquals(label + " frame", row.getInt(3), missile.holderFrame);
            assertEquals(label + " x", row.getFloat(4), missile.x, 0);
            assertEquals(label + " y", row.getFloat(5), missile.y, 0);
            assertEquals(label + " angle", row.getFloat(6), missile.angle, 0.001f);
            int target = missile.target == null ? 16384 : 912 + 4 * Arrays.asList(title.asteroids).indexOf(missile.target);
            assertEquals(label + " target", row.getInt(9), target);
        } else if (kind == 11) {
            TitleAnimation.Body laser = title.lasers[row.getInt(2) - 1];
            String label = "laser " + row.getInt(2) + " at tick " + tick;
            assertEquals(label + " frame", row.getInt(3), laser.holderFrame);
            assertEquals(label + " x", row.getFloat(5), laser.x, 0);
            assertEquals(label + " y", row.getFloat(6), laser.y, 0);
        } else if (kind == 15 && !row.get(3).isNull()) {
            int depth = row.getInt(2);
            TitleAnimation.Body rock = title.asteroids[(depth - 912) / 4];
            String label = "asteroid " + depth + " art at tick " + tick;
            assertEquals(label + " rotation frame", row.getInt(3), rock.asteroidPose);
            assertEquals(label + " X scale", row.getFloat(4) / 100, rock.asteroidScaleX(), 0.0001f);
            assertEquals(label + " Y scale", row.getFloat(5) / 100, rock.asteroidScaleY(), 0.0001f);
        } else if (kind == 19) {
            assertSourceImpactPoses(title, row);
        }
    }

    private static void assertSourceImpactPoses(TitleAnimation title, JsonValue row) {
        String label = "impacts at title tick " + row.getInt(1);
        assertEquals(label + " count", row.getInt(2), title.impacts.size());
        for (int effect = 3; effect < row.size; effect += 4) {
            int depthIndex = (effect - 3) / 4;
            var impact = title.impacts.get(depthIndex);
            String pose = label + ", depth index " + depthIndex;
            assertEquals(pose + " missile", row.getInt(effect) == 1, impact.missile);
            assertEquals(pose + " frame", row.getInt(effect + 1), impact.frame);
            assertEquals(pose + " X in twips", Math.round(row.getDouble(effect + 2) * 20), Math.round(impact.x * 20));
            assertEquals(pose + " Y in twips", Math.round(row.getDouble(effect + 3) * 20), Math.round(impact.y * 20));
        }
    }

    @Test
    public void sharedTitleDrawsFollowTheSourceCallbackOrder() throws Exception {
        assertSharedTitleTrace("title-shared-random.json", 360);
    }

    @Test
    public void sharedTitleDrawsReplayAnIndependentSourceRun() throws Exception {
        assertSharedTitleTrace("title-shared-random-repeat.json", 420);
    }

    @Test
    public void sharedTitleDrawsReplayTwentySecondsOfSourceCombat() throws Exception {
        assertSharedTitleTrace("title-shared-random-long.json", 1200);
    }

    @Test
    public void sharedTitleDrawsReplayOneMinuteOfSourceCombat() throws Exception {
        assertSharedTitleTrace("title-shared-random-minute.json", 3600);
    }

    @Test
    public void sharedTitleDrawsReplayTheVisibleImpactPoses() throws Exception {
        assertSharedTitleTrace("title-shared-impact-poses.json", 600);
    }

    @Test
    public void titleImpactDepthAndRecyclingFollowAFullMinuteOfSourceCombat() throws Exception {
        assertSharedTitleTrace("title-minute-impacts.json", 3600);
    }

    @Test
    public void titleImpactDepthAndGrazingHitsMatchTwoMinutesOfSourceCombat() throws Exception {
        assertSharedTitleTrace("title-two-minute-impacts.json", 7200);
    }

    private static void assertSharedTitleTrace(String filename, int lastTick) throws Exception {
        JsonValue trace = titleTrace(filename);
        SharedTitleDraws draws = new SharedTitleDraws(trace, lastTick);
        TitleAnimation title = new TitleAnimation(draws);
        JsonValue[][] starPoses = new JsonValue[lastTick][title.stars.length];
        for (JsonValue row : trace) {
            if (row.getInt(0) == 18 && row.getInt(1) < lastTick) {
                starPoses[row.getInt(1)][(row.getInt(2) - 888) / 2] = row;
            }
        }
        title.reset(150.05f, 245);
        int moves = 0;
        for (JsonValue row : trace) {
            if (row.getInt(0) != 0) {
                assertSourceBattlePose(title, row);
                continue;
            }
            draws.rawTick = row.getInt(1) - 1;
            title.tick();
            String label = "title tick " + row.getInt(1);
            assertEquals(label + " plane frame", row.getInt(3), title.planeFrame + 1);
            assertEquals(label + " plane X", row.getFloat(4), title.planeX, 0);
            if (draws.rawTick == 0) continue;
            for (int slot = 0; slot < title.stars.length; slot++) {
                JsonValue pose = starPoses[draws.rawTick][slot];
                StarMotion star = title.stars[slot];
                String context = label + " star " + slot;
                assertEquals(context + " X", pose.getFloat(3), star.x, 0);
                assertEquals(context + " Y", pose.getFloat(4), star.y, 0);
                assertEquals(context + " speed", pose.getDouble(5), star.speed, 1e-10);
                assertEquals(context + " width", pose.getFloat(6), star.width, 1e-6f);
                assertEquals(context + " opacity", pose.getFloat(7) / 100, star.opacity, 1e-6f);
                moves++;
            }
        }
        assertEquals((lastTick - 1) * title.stars.length, moves);
        assertTrue("Every recorded random draw should be consumed", draws.pending.isEmpty());
    }

    @Test
    public void titleStarsMatchSourceSetupMovementAndRecycle() throws Exception {
        ArrayDeque<Double> starDraws = new ArrayDeque<>();
        Random random = new Random(2) {
            @Override public double nextDouble() {
                String callback = titleCallback();
                return callback.equals("reset") || callback.equals("moveStars")
                        ? starDraws.removeFirst() : super.nextDouble();
            }
        };
        TitleAnimation title = new TitleAnimation(random);
        JsonValue[][] published = new JsonValue[81][title.stars.length];
        int moves = 0;
        int recycles = 0;
        for (JsonValue row : titleTrace("title-stars.json")) {
            int kind = row.getInt(0);
            if (kind < 1 || kind > 3 || row.getInt(3) < 888) continue;
            int tick = row.getInt(1);
            int slot = (row.getInt(3) - 888) / 2;
            published[tick][slot] = row;
            recordStarDraws(row, starDraws);
            if (kind == 2) moves++;
            if (kind == 3) recycles++;
        }

        title.reset(150.05f, 245);
        for (int tick = 0; tick < published.length; tick++) {
            title.tick();
            for (int slot = 0; slot < title.stars.length; slot++) {
                assertRecordedStar(title.stars[slot], published[tick][slot], "title star " + slot + " at tick " + tick);
            }
        }
        assertEquals(960, moves);
        assertTrue(recycles > 0);
        assertTrue("Every initial and recycled star draw should be consumed", starDraws.isEmpty());
    }

    @Test
    public void sponsorStarsMatchSourceMovesIndependentOfTheCardFrame() throws Exception {
        ArrayDeque<Double> draws = new ArrayDeque<>();
        SponsorStarfield sponsor = new SponsorStarfield(new Random() {
            @Override public double nextDouble() { return draws.removeFirst(); }
        });
        JsonValue[][] published = new JsonValue[82][sponsor.authored.length];
        int startTick = -1;
        int moves = 0;
        int recycles = 0;
        for (JsonValue row : titleTrace("title-stars.json")) {
            int kind = row.getInt(0);
            if (kind < 1 || kind > 3 || row.getInt(2) < 115 || row.getInt(3) > 48) continue;
            if (startTick == -1) startTick = row.getInt(1);
            int tick = kind == 1 ? 0 : row.getInt(1) - startTick + 1;
            int slot = row.getInt(3) / 2 - 1;
            published[tick][slot] = row;
            recordStarDraws(row, draws);
            if (kind == 2) moves++;
            if (kind == 3) recycles++;
        }

        for (int tick = 0; tick < published.length; tick++) {
            sponsor.showTick(tick);
            sponsor.showTick(tick);
            for (int slot = 0; slot < sponsor.authored.length; slot++) {
                assertRecordedStar(sponsor.authored[slot], published[tick][slot], "sponsor star " + slot + " at tick " + tick);
            }
        }
        assertEquals(1944, moves);
        assertEquals(23, recycles);
        assertTrue(draws.isEmpty());
    }

    private static void recordStarDraws(JsonValue row, ArrayDeque<Double> draws) {
        int kind = row.getInt(0);
        if (kind == 2) return;
        int end = kind == 1 ? 10 : 9;
        for (int index = 5; index < end; index++) draws.addLast(row.getDouble(index));
    }

    private static void assertRecordedStar(StarMotion star, JsonValue row, String label) {
        int kind = row.getInt(0);
        int columnX = kind == 1 ? 10 : kind == 2 ? 5 : 9;
        int columnY = columnX + (kind == 2 ? 2 : 1);
        assertEquals(label + " X", row.getFloat(columnX), star.x, 0);
        assertEquals(label + " Y", row.getFloat(columnY), star.y, 0);
        assertEquals(label + " speed", row.getDouble(columnY + 1), star.speed, 0.000000000001);
        if (kind != 2) {
            assertEquals(label + " size", row.getFloat(columnY + 3), star.width, 0);
            assertEquals(label + " opacity", row.getFloat(columnY + 7) / 100, star.opacity, 0);
        }
    }

    private static float optionalFloat(JsonValue value) { return value.isNull() ? Float.NaN : value.asFloat(); }

    @SuppressWarnings("unchecked")
    private static List<TitleAnimation.Body> roster(TitleAnimation title) throws Exception {
        var field = TitleAnimation.class.getDeclaredField("asteroidRoster");
        field.setAccessible(true);
        return (List<TitleAnimation.Body>) field.get(title);
    }

    private static String titleCallback() {
        return CALLERS.walk(frames -> frames.filter(frame -> frame.getDeclaringClass() == TitleAnimation.class)
                .findFirst().orElseThrow().getMethodName());
    }

    private static final class SharedTitleDraws extends Random {
        private final ArrayDeque<Draw> pending = new ArrayDeque<>();
        private int rawTick;

        SharedTitleDraws(JsonValue trace, int lastTick) {
            for (JsonValue row : trace) {
                int tick = row.getInt(1);
                if (tick >= lastTick) continue;
                switch (row.getInt(0)) {
                    case 1:
                        pending.add(new Draw("beginPlaneMovement", tick, 0, row.getDouble(2)));
                        pending.add(new Draw("beginPlaneMovement", tick, 2, row.getInt(3)));
                        pending.add(new Draw("beginPlaneMovement", tick, 0, row.getDouble(4)));
                        break;
                    case 3:
                        pending.add(new Draw("resetAsteroid", tick, 3, row.getInt(4)));
                        addDoubles("resetAsteroid", row, 5, 7);
                        break;
                    case 6:
                        int rosterSize = row.get(5).isNull() ? 0 : row.getInt(5);
                        if (rosterSize > 0) {
                            pending.add(new Draw("drawAsteroidTarget", tick, rosterSize, row.getInt(6)));
                        }
                        break;
                    case 16:
                        addDoubles("reset", row, 3, 7);
                        break;
                    case 17:
                        addDoubles("moveStars", row, 3, 6);
                        break;
                    default:
                        break;
                }
            }
        }

        private void addDoubles(String callback, JsonValue row, int first, int last) {
            for (int field = first; field <= last; field++) {
                pending.add(new Draw(callback, row.getInt(1), 0, row.getDouble(field)));
            }
        }

        @Override public int nextInt(int bound) { return (int) consume(bound); }
        @Override public double nextDouble() { return consume(0); }

        private double consume(int bound) {
            String callback = titleCallback();
            String label = callback + " at raw tick " + rawTick;
            Draw draw = pending.poll();
            assertTrue("Unexpected draw from " + label, draw != null);
            assertEquals(label + " source tick", draw.tick, rawTick);
            assertEquals(label + " source callback", draw.callback, callback);
            assertEquals(label + " random bound", draw.bound, bound);
            return draw.value;
        }

        private static final class Draw {
            final String callback;
            final int tick;
            final int bound;
            final double value;

            Draw(String callback, int tick, int bound, double value) {
                this.callback = callback;
                this.tick = tick;
                this.bound = bound;
                this.value = value;
            }
        }
    }

    private static final class RecordedDraws extends Random {
        private final ArrayDeque<Double> aircraftMotion = new ArrayDeque<>();
        private final ArrayDeque<Integer> aircraftSign = new ArrayDeque<>();
        private final ArrayDeque<Double> rockMotion = new ArrayDeque<>();
        private final ArrayDeque<JsonValue> rockWidth = new ArrayDeque<>();
        private final ArrayDeque<JsonValue> targetDraw = new ArrayDeque<>();
        int rawTick;

        RecordedDraws(JsonValue trace) {
            super(1);
            for (JsonValue row : trace) {
                if (row.getInt(1) >= 180) continue;
                if (row.getInt(0) == 1) {
                    aircraftMotion.add(row.getDouble(2));
                    aircraftSign.add(row.getInt(3));
                    aircraftMotion.add(row.getDouble(4));
                } else if (row.getInt(0) == 3) {
                    rockWidth.add(row);
                    for (int field = 5; field <= 7; field++) rockMotion.add(row.getDouble(field));
                } else if (row.getInt(0) == 6 && !row.get(5).isNull() && row.getInt(5) > 0) {
                    targetDraw.add(row);
                }
            }
        }

        void requireConsumed() {
            assertTrue(aircraftMotion.isEmpty());
            assertTrue(aircraftSign.isEmpty());
            assertTrue(rockMotion.isEmpty());
            assertTrue(rockWidth.isEmpty());
            assertTrue(targetDraw.isEmpty());
        }

        @Override public double nextDouble() {
            switch (titleCallback()) {
                case "beginPlaneMovement": return aircraftMotion.removeFirst();
                case "resetAsteroid": return rockMotion.removeFirst();
                default: return super.nextDouble();
            }
        }

        @Override public int nextInt(int bound) {
            switch (titleCallback()) {
                case "beginPlaneMovement": return aircraftSign.removeFirst();
                case "resetAsteroid":
                    JsonValue rock = rockWidth.removeFirst();
                    assertEquals("rock " + rock.getInt(2) + " reset tick", rock.getInt(1), rawTick);
                    return rock.getInt(4);
                case "drawAsteroidTarget":
                    JsonValue draw = targetDraw.removeFirst();
                    assertEquals("missile " + draw.getInt(2) + " target draw tick", draw.getInt(1), rawTick);
                    assertEquals("missile " + draw.getInt(2) + " target draw bound", draw.getInt(5), bound);
                    return draw.getInt(6);
                default: return super.nextInt(bound);
            }
        }
    }

    private static JsonValue sourceMotion() throws Exception {
        return titleTrace("title-movement-trace.json");
    }

    private static JsonValue titleTrace(String filename) throws Exception {
        Path path = Path.of("reverse_engineering", "reference", "after-start-intro", filename);
        if (!Files.isRegularFile(path)) path = Path.of("..").resolve(path);
        return new JsonReader().parse(Files.readString(path)).require("trace");
    }

    private static void assertPose(TitleAnimation.Body body, int frame, float x, float y, float angle) {
        assertEquals(frame, body.holderFrame);
        assertEquals(x, body.x, 0.001f);
        assertEquals(y, body.y, 0.001f);
        assertEquals(angle, body.angle, 0.001f);
    }

    private static void assertImpact(TitleAnimation.Impact impact, float x, float y, boolean missile, int frame) {
        assertEquals(x, impact.x, 0);
        assertEquals(y, impact.y, 0);
        assertEquals(missile, impact.missile);
        assertEquals(frame, impact.frame);
    }

    private static TitleAnimation withIsolatedRock() {
        TitleAnimation result = new TitleAnimation();
        result.reset(150, 245);
        for (TitleAnimation.Body rock : result.asteroids) {
            rock.x = 290;
            rock.y = 30;
            rock.vx = 0;
            rock.vy = 0;
        }
        TitleAnimation.Body rock = result.asteroids[0];
        rock.x = 150;
        rock.y = 120;
        rock.width = 39;
        rock.health = 3;
        return result;
    }

    private static TitleAnimation withoutContacts() {
        return withoutContacts(new TitleAnimation());
    }

    private static TitleAnimation withoutContacts(TitleAnimation result) {
        result.reset(150.05f, 245);
        for (TitleAnimation.Body rock : result.asteroids) {
            rock.x = 330;
            rock.y = 380;
            rock.vx = 0;
            rock.vy = 0;
        }
        return result;
    }

    private static TitleAnimation.Body fireLaser(TitleAnimation title, int slot, float x, float y) {
        TitleAnimation.Body shot = title.lasers[slot];
        shot.holderFrame = 3;
        shot.x = x;
        shot.y = y;
        return shot;
    }

    private static void fireMissile(TitleAnimation title, float x, float y, float angle) {
        TitleAnimation.Body shot = title.missiles[0];
        shot.holderFrame = 4;
        shot.x = x;
        shot.y = y;
        shot.angle = angle;
    }

    private static void tickWithoutMoreShots(TitleAnimation animation) {
        for (TitleAnimation.Body shot : animation.lasers) shot.holderFrame = 1;
        for (TitleAnimation.Body shot : animation.missiles) shot.holderFrame = 1;
        animation.tick();
    }
}
