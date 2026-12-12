package com.genius.raidenx.sim;

import com.badlogic.gdx.utils.JsonReader;
import com.badlogic.gdx.utils.JsonValue;
import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public final class ActorEdgesTest {
    @Test public void bothBossesMatchTheOriginalObjectHitTestsAtEveryDistinctPlacement() throws Exception {
        replay("stage1-boss-edges", 220);
    }

    @Test public void basaltActorsMatchOriginalEdgesThroughTurnsAndScaleChanges() throws Exception {
        replay("stage2-actor-edges", 108);
    }

    @Test public void laterStagesMatchTheOriginalTankShipAndAircraftDetectors() throws Exception {
        replay("later-actor-edges", 277);
    }

    private static void replay(String folder, int count) throws Exception {
        Path file = Path.of("reverse_engineering/reference", folder, "poses.json");
        if (!Files.isRegularFile(file)) file = Path.of("..").resolve(file);
        JsonValue data = new JsonReader().parse(Files.readString(file));
        assertEquals("333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc",
                data.getString("source_sha256"));
        JsonValue rows = data.require("rows");
        assertEquals(count, rows.size);
        var movement = GameSimulation.EnemyType.class.getDeclaredField("movement");
        movement.setAccessible(true);
        Bounds square = new Bounds(-1, -1, 1, 1);
        for (JsonValue row : rows) {
            int symbol = row.getInt(0);
            int frame = row.getInt(2);
            String label = "symbol " + symbol + ", pose " + frame;
            var actor = java.util.Arrays.stream(GameSimulation.EnemyType.values())
                    .filter(t -> t.symbolId() == symbol).findFirst().orElseThrow();
            short[] motion = (short[]) movement.get(actor);
            double dx = motion == null ? 0 : motion[2 * frame - 2] / 20.0;
            double dy = motion == null ? 0 : motion[2 * frame - 1] / 20.0;
            assertEquals(label, row.getDouble(5), dx, 1e-8);
            assertEquals(label, row.getDouble(6), dy, 1e-8);
            double x = row.getDouble(3) + dx;
            double y = CombatHitboxes.detectorY(symbol, frame, row.getDouble(4) + dy);
            Bounds target = CombatHitboxes.enemy(symbol, frame);
            double cx = x + target.centerX(), cy = y + target.centerY();
            double[] actual = {cx - target.halfWidth(), cy - target.halfHeight(),
                    cx + target.halfWidth(), cy + target.halfHeight()};
            for (int edge = 0; edge < 4; edge++) {
                double limit = row.getDouble(7 + edge);
                assertEquals(label + ", edge " + edge, limit, actual[edge], 1e-8);
                for (int gap = 0; gap <= 1; gap++) {
                    double p = limit + (edge < 2 ? -1 : 1) * (1 + gap / 20.0);
                    boolean hit = square.overlapsInTwips(edge % 2 == 0 ? p : cx, edge % 2 == 1 ? p : cy,
                            0, cx, cy, target.halfWidth(), target.halfHeight());
                    assertEquals(label + ", edge " + edge + ", gap " + gap,
                            row.getInt(11 + edge * 2 + gap) == 1, hit);
                }
            }
        }
    }
}
