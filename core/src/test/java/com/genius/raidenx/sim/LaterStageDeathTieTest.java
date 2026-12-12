package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public final class LaterStageDeathTieTest {
    @Test
    public void armoredAndOneHitDetectorsMatchTheSourceInStagesTwoThroughFour() throws Exception {
        assertCapture("midstage-death-ties/ties.csv", 9, 23);
    }

    @Test
    public void detectorsMatchTheSourceFromNuclearFactoryThroughRaidenHq() throws Exception {
        assertCapture("finalstage-death-ties/detector-ties.csv", 7, 15);
    }

    @Test
    public void initialFrameDetectorsAndNestedDetectorsUseTheirOwnRegistrationOrder() throws Exception {
        assertCapture("finalstage-death-ties/all-detector-ties.csv", 10, 21);
    }

    @Test
    public void airAndGroundDetectorsShareTheSourceRegistrationOrder() throws Exception {
        assertCapture("finalstage-death-ties/air-ground-ties.csv", 1, 3);
    }

    @Test
    public void newlyAttachedBoxesRollBeforeTheOlderFlyersNewDetectorOnTheSharedTick() throws Exception {
        JsonValue capture = new JsonReader().parse(Files.readString(
                sourcePath("finalstage-death-ties/cross-wave-ties.json")));
        JsonValue tie = capture.require("cross_wave_ties").get(0);
        JsonValue waves = capture.require("waves");
        JsonValue firstWave = waves.get(0);
        JsonValue secondWave = waves.get(1);
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        enterWave.setAccessible(true);
        var held = field(GameSimulation.class, "timelineHeld");
        var random = new RecordedRolls("Nuclear Factory waves 6 and 45");
        GameSimulation game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, tie.getInt("stage"), 0, 3, 15);
        held.setBoolean(game, true);
        game.tick(GameSimulation.Input.NONE);
        enterWave.invoke(game, firstWave.getInt("wave"));
        int duration = field(GameSimulation.class, "DEATH_TICKS").getInt(null);
        int firstRollAge = field(GameSimulation.class, "SHIP_BLAST_START_AGE").getInt(null);
        field(GameSimulation.class, "deathTicks").setInt(game, duration - firstRollAge + 1);
        for (int elapsed = 0; elapsed < tie.getInt("tick"); elapsed++) game.tick(GameSimulation.Input.NONE);
        enterWave.invoke(game, secondWave.getInt("wave"));

        Map<Integer, GameSimulation.Enemy> byDepth = new LinkedHashMap<>();
        int attachmentIndex = 0;
        for (JsonValue wave : waves) {
            for (JsonValue actor : wave.require("actors")) {
                byDepth.put(actor.getInt("depth"), game.enemies().get(attachmentIndex++));
            }
        }
        List<Roll> expected = new ArrayList<>();
        for (JsonValue draw : tie.require("draws")) {
            Roll roll = new Roll(draw.getInt(4), -1, draw.getInt(7), draw.getInt(8));
            roll.enemy = byDepth.get(roll.depth);
            expected.add(roll);
        }
        random.game = game;
        random.targets = (List<?>) field(GameSimulation.class, "shipBlastTargets").get(game);
        random.expected = expected;
        game.tick(GameSimulation.Input.NONE);
        assertEquals(3, random.next);
        Field registeredAt = field(GameSimulation.Enemy.class, "damageCallbackTick");
        for (Roll roll : expected) assertEquals(game.stageTick(), registeredAt.getInt(roll.enemy));
    }

    private static void assertCapture(String file, int groupCount, int rollCount) throws Exception {
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var enterWave = GameSimulation.class.getDeclaredMethod("enterTimelineFrame", int.class);
        enterWave.setAccessible(true);
        var deathTicks = field(GameSimulation.class, "deathTicks");
        var duration = field(GameSimulation.class, "DEATH_TICKS").getInt(null);
        var firstRollAge = field(GameSimulation.class, "SHIP_BLAST_START_AGE").getInt(null);
        var held = field(GameSimulation.class, "timelineHeld");
        var targets = field(GameSimulation.class, "shipBlastTargets");
        var registeredAt = field(GameSimulation.Enemy.class, "damageCallbackTick");
        Map<List<Integer>, List<Roll>> groups = readCapture(file);
        assertEquals("Captured wave groups", groupCount, groups.size());
        int compared = 0;
        for (var entry : groups.entrySet()) {
            int stage = entry.getKey().get(0);
            int wave = entry.getKey().get(1);
            String label = "Stage " + stage + " wave " + wave;
            RecordedRolls random = new RecordedRolls(label);
            GameSimulation game = constructor.newInstance(random);
            game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, stage, 0, 3, 15);
            held.setBoolean(game, true);
            game.tick(GameSimulation.Input.NONE);
            enterWave.invoke(game, wave);
            held.setBoolean(game, true);
            for (Roll roll : entry.getValue()) {
                roll.enemy = game.enemies().get(roll.attachmentIndex);
            }
            deathTicks.setInt(game, duration - firstRollAge + 1);
            random.game = game;
            random.targets = (List<?>) targets.get(game);
            random.expected = entry.getValue();
            for (int tick = 0; tick < 75 && random.next < random.expected.size(); tick++) {
                game.tick(GameSimulation.Input.NONE);
            }
            assertEquals(label + " reproduced roll count", random.expected.size(), random.next);
            for (Roll roll : random.expected) {
                assertEquals(label + " same registration tick, source depth " + roll.depth,
                        random.firstDrawTick, registeredAt.getInt(roll.enemy));
            }
            compared += random.next;
        }
        assertEquals(rollCount, compared);
    }

    private static Map<List<Integer>, List<Roll>> readCapture(String file) throws Exception {
        List<String> lines = Files.readAllLines(sourcePath(file));
        assertEquals("stage,wave,registration_tick,draw_tick,actor_depth,attachment_index,registration_index,bound,roll",
                lines.get(0));
        Map<List<Integer>, List<Roll>> groups = new LinkedHashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            String[] values = line.split(",");
            assertEquals("Source detector rolls on the registration tick", values[2], values[3]);
            List<Integer> group = List.of(Integer.parseInt(values[0]), Integer.parseInt(values[1]),
                    Integer.parseInt(values[2]));
            groups.computeIfAbsent(group, ignored -> new ArrayList<>())
                    .add(new Roll(Integer.parseInt(values[4]), Integer.parseInt(values[5]),
                            Integer.parseInt(values[7]), Integer.parseInt(values[8])));
        }
        return groups;
    }

    private static Path sourcePath(String file) {
        Path path = Path.of("reverse_engineering", "reference", file);
        return Files.isRegularFile(path) ? path : Path.of("..").resolve(path);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static final class Roll {
        final int depth;
        final int attachmentIndex;
        final int bound;
        final int value;
        GameSimulation.Enemy enemy;

        Roll(int depth, int attachmentIndex, int bound, int value) {
            this.depth = depth;
            this.attachmentIndex = attachmentIndex;
            this.bound = bound;
            this.value = value;
        }
    }

    private static final class RecordedRolls extends Random {
        final String label;
        GameSimulation game;
        List<?> targets;
        List<Roll> expected;
        int next;
        int firstDrawTick = -1;
        int previousTick = -1;
        int drawIndex;

        RecordedRolls(String label) {
            super(5);
            this.label = label;
        }

        @Override public int nextInt(int bound) {
            if (targets == null || targets.isEmpty()) return super.nextInt(bound);
            int tick = game.stageTick();
            if (tick != previousTick) {
                previousTick = tick;
                drawIndex = 0;
            }
            Object actual = targets.get(drawIndex++);
            if (expected.stream().noneMatch(roll -> roll.enemy == actual)) return 2;
            Roll roll = expected.get(next++);
            String context = label + ", source depth " + roll.depth;
            assertSame(context + " detector order", roll.enemy, actual);
            assertEquals(context + " random bound", roll.bound, bound);
            if (firstDrawTick < 0) firstDrawTick = tick;
            assertEquals(context + " draws on the same tick", firstDrawTick, tick);
            return roll.value;
        }
    }
}
