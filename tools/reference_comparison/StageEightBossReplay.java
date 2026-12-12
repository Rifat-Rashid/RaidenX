package com.genius.raidenx.sim;

import com.genius.raidenx.sim.GameSimulation.Enemy;
import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/** Runs the production Raiden HQ simulation with the original probe's recorded setup. */
public final class StageEightBossReplay {
    private static final Set<Integer> BOSSES = Set.of(986, 991, 994);

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var result = type.getDeclaredField(name);
        result.setAccessible(true);
        return result;
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters)
            throws ReflectiveOperationException {
        var result = type.getDeclaredMethod(name, parameters);
        result.setAccessible(true);
        return result;
    }

    private static void write(String record, int tick, Object... values) {
        var line = new StringBuilder(record).append(',').append(tick);
        for (Object value : values) {
            line.append(',');
            if (value != null) line.append(value);
        }
        System.out.println(line);
    }

    private static Double optionalCoordinate(double value) {
        return Double.isNaN(value) ? null : value;
    }

    private static boolean matchesLaunch(EnemyShotCast cast, EnemyShotCast.Launch launch) {
        return launch != null && cast.symbol == launch.symbol && cast.direction == launch.direction
                && cast.x == (long) (launch.x * 20) / 20.0 && cast.y == (long) (launch.y * 20) / 20.0;
    }

    private static void endingState(int tick, GameSimulation game) {
        var weapons = game.weaponSnapshot();
        write("ending", tick, game.phase() == GameSimulation.Phase.ENDING, game.endingFrame(), game.endingBonusFrame(),
                game.endingBonusAwarded(), game.endingContinueAvailable(), game.shipX(), game.shipY(), game.score(),
                game.bombs(), game.credits(), game.missionNumber(), game.stageNumber(), game.stageFrame(),
                game.controlsEnabled(), game.difficulty().scale(), weapons.primary().ordinal(), weapons.primaryLevel(),
                weapons.secondary().ordinal(), weapons.secondaryLevel(), game.bombsUsed(), game.itemsCollected());
    }

    private static void replayEnding(String[] args) {
        var game = new GameSimulation(42);
        var weapons = new WeaponInventory.Snapshot(WeaponInventory.Primary.valueOf(args[7]), Integer.parseInt(args[8]),
                WeaponInventory.Secondary.valueOf(args[9]), Integer.parseInt(args[10]));
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 9, Integer.parseInt(args[1]),
                Integer.parseInt(args[2]), Integer.parseInt(args[3]), Integer.parseInt(args[4]),
                Integer.parseInt(args[5]), Integer.parseInt(args[6]), weapons);
        int release = Integer.parseInt(args[11]);
        endingState(0, game);
        for (int tick = 1; tick <= release; tick++) {
            if (tick == release) write("campaign_continue", tick, game.continueCampaign());
            game.tick(GameSimulation.Input.NONE);
            endingState(tick, game);
            if (game.events().contains(GameSimulation.Event.ENDING_BONUS)) write("ending_bonus", tick);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("ending")) {
            replayEnding(args);
            return;
        }
        var input = new BufferedReader(new InputStreamReader(System.in));
        var random = new CaptureRandom(input.readLine(), input.readLine(), input.readLine(), input.readLine(),
                Boolean.parseBoolean(input.readLine()), input.readLine(), input.readLine(), input.readLine());
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        var game = constructor.newInstance(random);
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 8, Integer.parseInt(args[7]),
                Integer.parseInt(args[8]), Integer.parseInt(args[9]), Integer.parseInt(args[10]));
        field(GameSimulation.class, "shipX").setDouble(game, Double.parseDouble(args[5]));
        field(GameSimulation.class, "shipY").setDouble(game, Double.parseDouble(args[6]));
        field(GameSimulation.class, "invulnerableTicks").setInt(game, Integer.MAX_VALUE);
        field(GameSimulation.class, "scrollY").setDouble(game,
                Double.parseDouble(args[2]) - StageEightTimeline.BACKDROP_START_Y);
        method(GameSimulation.class, "enterTimelineFrame", int.class).invoke(game, Integer.parseInt(args[1]));
        var waveClock = field(GameSimulation.class, "timelineClock");
        waveClock.setDouble(game, Double.parseDouble(args[3]));
        var waveDelay = field(GameSimulation.class, "timelineDelay");
        waveDelay.setDouble(game, Double.parseDouble(args[4]));
        var pool = field(GameSimulation.class, "wrappedShotCount");
        var outerDefeated = field(GameSimulation.class, "hqOuterBossDefeated");
        var coreDefeated = field(GameSimulation.class, "hqCoreDefeated");
        var crystalEmitter = field(GameSimulation.class, "hqCrystalEmitter");
        var midWreckX = field(GameSimulation.class, "hqMidWreckX");
        var midWreckY = field(GameSimulation.class, "hqMidWreckY");
        var coreWreckX = field(GameSimulation.class, "hqCoreWreckX");
        var coreWreckY = field(GameSimulation.class, "hqCoreWreckY");

        var originX = field(Enemy.class, "originX");
        var originY = field(Enemy.class, "originY");
        var diveX = field(Enemy.class, "diveX");
        var diveY = field(Enemy.class, "diveY");
        var turn = field(Enemy.class, "turn");
        var hp = field(Enemy.class, "hp");
        var dropTicks = field(Enemy.class, "dropTicks");
        var dropInterval = field(Enemy.class, "dropInterval");
        var positionFrame = field(Enemy.class, "positionFrame");
        var width = field(Enemy.class, "meteorWidth");
        var vx = field(Enemy.class, "horizontalSpeed");
        var vy = field(Enemy.class, "diveSpeed");
        var hq = field(Enemy.class, "hqBoss");
        var hqTank = field(Enemy.class, "hqTank");
        var hqLeftTank = field(GameSimulation.class, "hqLeftTank");
        var hqRightTank = field(GameSimulation.class, "hqRightTank");
        var world = random.diagnostic ? new WorldDiagnostics() : null;
        Class<?> controllerType = hq.getType();
        var cachedX = field(controllerType, "cachedX");
        var cachedY = field(controllerType, "cachedY");
        var healthFrame = field(controllerType, "healthFrame");
        var defeatAge = field(controllerType, "defeatAge");
        var heading = field(controllerType, "heading");
        var spinClock = field(controllerType, "spinClock");
        var spinAngle = field(controllerType, "spinAngle");
        var leftTankWait = field(controllerType, "leftTankWait");
        var rightTankWait = field(controllerType, "rightTankWait");
        var casts = field(controllerType, "casts");
        var detectorParentFrame = method(controllerType, "detectorParentFrame");
        var weaponGate = method(GameSimulation.class, "canTakePlayerFire", Enemy.class);
        var bombGate = method(GameSimulation.class, "canTakeBomb", Enemy.class);
        var blastGate = method(GameSimulation.class, "hasShipBlastCallback", Enemy.class);
        var damageX = method(Enemy.class, "damageX");
        var damageY = method(Enemy.class, "damageY");
        var weaponBounds = method(Enemy.class, "weaponBounds");
        Set<GameSimulation.Pickup> seenCredits = new HashSet<>();
        Set<Enemy> seenSupport = new HashSet<>();

        String line;
        int tick = 0;
        while ((line = input.readLine()) != null) {
            tick++;
            String[] probe = line.split(",", -1);
            random.beginTick(probe[3]);
            if (Boolean.parseBoolean(probe[1])) write("results_continue", tick, game.advanceStage());
            boolean campaignContinue = Boolean.parseBoolean(probe[2]);
            if (campaignContinue) write("campaign_continue", tick, game.continueCampaign());
            game.tick(GameSimulation.Input.NONE);
            if (!probe[0].isEmpty()) {
                for (String write : probe[0].split(";")) {
                    String[] parts = write.split("=");
                    int symbol = Integer.parseInt(parts[0]);
                    int sampleTick = tick;
                    Enemy target = game.enemies().stream().filter(enemy -> enemy.type().symbolId() == symbol)
                            .findFirst().orElseThrow(() -> new IllegalStateException(
                                    "Missing boss " + symbol + " for the source HP write at tick " + sampleTick));
                    hp.setDouble(target, Double.parseDouble(parts[1]));
                }
            }
            write("state", tick, game.stageFrame(), game.scrolling(), game.scrollY() + StageEightTimeline.BACKDROP_START_Y,
                    waveClock.getDouble(game), waveDelay.getDouble(game), pool.getDouble(game), game.stageResultsFrame(),
                    game.score(), game.shipX(), game.shipY(), game.controlsEnabled(), game.bombs(), game.credits(),
                    outerDefeated.getBoolean(game), coreDefeated.getBoolean(game), crystalEmitter.getBoolean(game),
                    game.phase() == GameSimulation.Phase.ENDING);
            if (game.phase() == GameSimulation.Phase.ENDING || campaignContinue) endingState(tick, game);
            if (world != null) world.observe(tick, game);
            if (game.events().contains(GameSimulation.Event.ENDING_BONUS)) write("ending_bonus", tick);
            for (int delay : random.started) write("crystal_start", tick, delay);
            for (int delay : random.intervals) write("crystal_interval", tick, delay);
            for (double draw : random.diamondStarts) write("diamond_start_draw", tick, draw);
            for (double draw : random.diamondAttacks) write("diamond_attack_draw", tick, draw);
            for (int draw : random.pickupDraws) write("pickup_draw", tick, draw);
            if (!Double.isNaN(random.usedDiamondGateDraw)) write("diamond_gate_draw", tick, random.usedDiamondGateDraw);
            if (!Double.isNaN(midWreckY.getDouble(game))) write("wreck", tick, 991, midWreckX.getDouble(game), midWreckY.getDouble(game));
            if (!Double.isNaN(coreWreckY.getDouble(game))) write("wreck", tick, 994, coreWreckX.getDouble(game), coreWreckY.getDouble(game));

            var tanks = new RaidenHqTank[2];
            Object leftTank = hqLeftTank.get(game);
            Object rightTank = hqRightTank.get(game);
            for (Enemy enemy : game.enemies()) {
                int symbol = enemy.type().symbolId();
                if (!BOSSES.contains(symbol)) {
                    if (symbol == 966) {
                        write("fighter", tick, enemy.id(), originX.getDouble(enemy), diveX.getDouble(enemy),
                                diveY.getDouble(enemy), enemy.rotation() + 180, turn.getDouble(enemy), vy.getDouble(enemy));
                    }
                    if (symbol == 1006) {
                        var tank = (RaidenHqTank) hqTank.get(enemy);
                        int slot = enemy == leftTank ? 1 : enemy == rightTank ? 2 : 0;
                        if (slot != 0) tanks[slot - 1] = tank;
                        boolean initialized = enemy.frame() != 1;
                        write("tank", tick, slot, enemy.frame(), originX.getDouble(enemy), originY.getDouble(enemy),
                                optionalCoordinate(tank.cachedX), optionalCoordinate(tank.cachedY),
                                tank.healthFrame == 0 ? null : tank.healthFrame, initialized ? tank.gone : null,
                                initialized ? tank.heading : null, initialized ? tank.shotClock : null);
                    }
                    if ((symbol == 1006 && enemy.frame() != 1 || symbol == 973) && seenSupport.add(enemy)) {
                        write("support", tick, symbol, originX.getDouble(enemy), originY.getDouble(enemy), enemy.x(),
                                enemy.y(), width.getDouble(enemy), vx.getDouble(enemy), vy.getDouble(enemy), hp.getDouble(enemy));
                    }
                    continue;
                }
                Object boss = hq.get(enemy);
                boolean weapon = (boolean) weaponGate.invoke(null, enemy);
                boolean bomb = (boolean) bombGate.invoke(null, enemy);
                Bounds bounds = (Bounds) weaponBounds.invoke(enemy);
                boolean ram = bomb && bounds != null && CombatHitboxes.body(symbol, positionFrame.getInt(enemy)) != null;
                write("actor", tick, symbol, enemy.frame(), enemy.age(), originX.getDouble(enemy), originY.getDouble(enemy),
                        enemy.x(), enemy.y(), cachedX.getDouble(boss), cachedY.getDouble(boss), hp.getDouble(enemy),
                        healthFrame.getInt(boss), detectorParentFrame.invoke(boss), defeatAge.getInt(boss), enemy.rotation(),
                        heading.getDouble(boss), spinClock.getInt(boss), spinAngle.getInt(boss), dropTicks.getInt(enemy),
                        dropInterval.getDouble(enemy), weapon, bomb, blastGate.invoke(null, enemy), ram,
                        leftTankWait.getInt(boss), rightTankWait.getInt(boss));
                if (bounds != null && weapon) {
                    double x = (double) damageX.invoke(enemy) + bounds.centerX();
                    double y = (double) damageY.invoke(enemy) + bounds.centerY();
                    write("bounds", tick, symbol, x - bounds.halfWidth(), y - bounds.halfHeight(),
                            x + bounds.halfWidth(), y + bounds.halfHeight());
                }
                for (Object entry : (Iterable<?>) casts.get(boss)) {
                    var cast = (EnemyShotCast.Launch) entry;
                    write("cast", tick, symbol, cast.symbol, cast.x, cast.y, cast.direction);
                }
            }
            for (var wrapper : game.enemyShotCasts) {
                if (wrapper.age != 0) continue;
                write("wrapper", tick, wrapper.symbol, wrapper.x, wrapper.y, wrapper.direction);
                for (int index = 0; index < tanks.length; index++) {
                    var tank = tanks[index];
                    if (tank != null && matchesLaunch(wrapper, tank.launch)) {
                        write("tank_attack", tick, index + 1, tank.shotFrame, wrapper.symbol, wrapper.x, wrapper.y,
                                wrapper.direction);
                    }
                }
            }
            for (var event : game.eventPositions()) {
                if (event.event() == GameSimulation.Event.ENEMY_DESTROYED) {
                    String record = BOSSES.contains(event.symbolId()) ? "death" : "world_death";
                    write(record, tick, event.symbolId(), event.attachmentX(), event.attachmentY(), event.actorAge());
                } else if (event.event() == GameSimulation.Event.PICKUP) {
                    write("pickup", tick, event.pickup().symbolId(), event.pickup().ordinal(), event.x(), event.y());
                    int color;
                    switch (event.pickup()) {
                        case VULCAN: color = 1; break;
                        case LASER: color = 2; break;
                        case PLASMA: color = 3; break;
                        case EXTRA_CREDIT: color = 4; break;
                        default: color = 0;
                    }
                    if (color != 0) write("pickup_contact", tick, event.pickup().symbolId(), color, event.x(), event.y());
                } else if (event.event().name().equals("HQ_SHOT")) {
                    write("shot_cue", tick);
                }
            }
            for (var pickup : game.pickups()) {
                if (pickup.type() == GameSimulation.PickupType.EXTRA_CREDIT && seenCredits.add(pickup)) write("credit", tick);
            }
        }
    }

    private static final class WorldDiagnostics {
        private final Field enemyDiamond = field(Enemy.class, "hqDiamond");
        private final Field originX = field(Enemy.class, "originX");
        private final Field originY = field(Enemy.class, "originY");
        private final Field hitPoints = field(Enemy.class, "hp");
        private final Field colorTick = field(GameSimulation.Pickup.class, "colorTick");
        private final Field heading = field(GameSimulation.Pickup.class, "heading");
        private final Field turning = field(GameSimulation.Pickup.class, "turning");
        private final Field speedX = field(GameSimulation.Pickup.class, "vx");
        private final Field speedY = field(GameSimulation.Pickup.class, "vy");
        private final Field pendingInitialization = field(GameSimulation.Pickup.class, "pendingGunInitialization");
        private final Field pendingContact = field(GameSimulation.Pickup.class, "pendingContact");
        private final Map<GameSimulation.Pickup, Integer> pickupIds = new IdentityHashMap<>();

        WorldDiagnostics() throws ReflectiveOperationException {}

        void observe(int tick, GameSimulation game) throws ReflectiveOperationException {
            var diamonds = new ArrayList<Enemy>();
            for (Enemy enemy : game.enemies()) {
                if (enemy.type() != GameSimulation.EnemyType.DIAMOND2) continue;
                var diamond = (RaidenHqDiamond) enemyDiamond.get(enemy);
                diamonds.add(enemy);
                boolean jewelPresent = diamond.retiring || diamond.healthFrame >= 2 && diamond.healthFrame <= 8;
                write("diamond", tick, enemy.id(), enemy.frame(), originX.getDouble(enemy), originY.getDouble(enemy),
                        optionalCoordinate(diamond.cachedX), optionalCoordinate(diamond.cachedY),
                        diamond.healthFrame == 0 ? null : diamond.healthFrame,
                        diamond.healthFrame <= 1 ? null : hitPoints.getDouble(enemy), diamond.gone, diamond.shotClock,
                        diamond.shotDelay, diamond.spreadHeading, diamond.heading,
                        jewelPresent ? enemy.hqDiamondRotation() : null);
            }
            for (EnemyShotCast wrapper : game.enemyShotCasts) {
                if (wrapper.age != 0) continue;
                for (Enemy enemy : diamonds) {
                    var diamond = (RaidenHqDiamond) enemyDiamond.get(enemy);
                    for (EnemyShotCast.Launch launch : diamond.launches) {
                        if (matchesLaunch(wrapper, launch)) {
                            write("diamond_wrapper", tick, enemy.id(), wrapper.symbol, wrapper.x, wrapper.y,
                                    wrapper.direction);
                        }
                    }
                }
            }
            for (GameSimulation.Pickup pickup : game.pickups()) {
                var type = pickup.type();
                boolean primary = type.symbolId() == 296;
                if (!primary && type != GameSimulation.PickupType.EXTRA_CREDIT) continue;
                if (pendingInitialization.getBoolean(pickup) || pendingContact.getBoolean(pickup)) continue;
                int id = pickupIds.computeIfAbsent(pickup, unused -> pickupIds.size() + 1);
                Integer label = primary ? colorTick.getInt(pickup) + 2 : null;
                write("pickup_pose", tick, id, type.symbolId(), label, pickup.x(), pickup.y(),
                        heading.getDouble(pickup), turning.getDouble(pickup), speedX.getDouble(pickup),
                        speedY.getDouble(pickup), pickup.age());
            }
            var weapons = game.weaponSnapshot();
            write("equipment", tick, weapons.primary().ordinal(), weapons.primaryLevel(),
                    weapons.secondary().ordinal(), weapons.secondaryLevel(), game.itemsCollected());
        }
    }

    private static final class CaptureRandom extends Random {
        private static final StackWalker CALLERS = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
        private final ArrayDeque<Integer> fighterXs = new ArrayDeque<>();
        private final ArrayDeque<Integer> startDelays = new ArrayDeque<>();
        private final ArrayDeque<Integer> nextDelays = new ArrayDeque<>();
        private final ArrayDeque<Integer> widths = new ArrayDeque<>();
        private final ArrayDeque<Double> coordinates = new ArrayDeque<>();
        private final ArrayDeque<Integer> started = new ArrayDeque<>();
        private final ArrayDeque<Integer> intervals = new ArrayDeque<>();
        private final boolean diagnostic;
        private final ArrayDeque<Double> diamondBirthDraws = new ArrayDeque<>();
        private final ArrayDeque<Double> diamondAttackDraws = new ArrayDeque<>();
        private final ArrayDeque<Integer> gunDraws = new ArrayDeque<>();
        private final ArrayDeque<Double> diamondStarts = new ArrayDeque<>();
        private final ArrayDeque<Double> diamondAttacks = new ArrayDeque<>();
        private final ArrayDeque<Integer> pickupDraws = new ArrayDeque<>();
        private double diamondGateDraw = Double.NaN;
        private double usedDiamondGateDraw = Double.NaN;

        CaptureRandom(String first, String next, String positions, String fighters, boolean diagnostic,
                      String diamondBirths, String diamondAttacks, String gunPickups) {
            super(42);
            this.diagnostic = diagnostic;
            if (!diamondBirths.isEmpty()) {
                for (String draw : diamondBirths.split(";")) diamondBirthDraws.add(Double.parseDouble(draw));
            }
            if (!diamondAttacks.isEmpty()) {
                for (String draw : diamondAttacks.split(";")) diamondAttackDraws.add(Double.parseDouble(draw));
            }
            if (!gunPickups.isEmpty()) {
                for (String draw : gunPickups.split(";")) gunDraws.add(Integer.parseInt(draw));
            }
            if (!fighters.isEmpty()) for (String x : fighters.split(";")) fighterXs.add(Integer.parseInt(x) - 50);
            if (!first.isEmpty()) for (String delay : first.split(";")) startDelays.add(Integer.parseInt(delay) - 1);
            if (!next.isEmpty()) for (String delay : next.split(";")) nextDelays.add(Integer.parseInt(delay) - 1);
            if (positions.isEmpty()) return;
            for (String seed : positions.split(";")) {
                String[] values = seed.split(",");
                coordinates.add((Double.parseDouble(values[0]) - 50) / 200);
                widths.add(Integer.parseInt(values[1]) / 12 - 1);
                coordinates.add((Double.parseDouble(values[2]) + 2) / 4);
                coordinates.add((Double.parseDouble(values[3]) - 1) / 4);
            }
        }

        void beginTick(String gateDraw) {
            started.clear();
            intervals.clear();
            diamondStarts.clear();
            diamondAttacks.clear();
            pickupDraws.clear();
            diamondGateDraw = gateDraw.isEmpty() ? Double.NaN : Double.parseDouble(gateDraw);
            usedDiamondGateDraw = Double.NaN;
        }

        private static String gameCallback() {
            return CALLERS.walk(frames -> frames.filter(frame -> frame.getDeclaringClass() == GameSimulation.class)
                    .findFirst().map(StackWalker.StackFrame::getMethodName).orElse(""));
        }

        private static boolean inCrystalEmitter() {
            return CALLERS.walk(frames -> frames.anyMatch(frame -> frame.getDeclaringClass() == GameSimulation.class
                    && frame.getMethodName().equals("updateHqCrystalEmitter")));
        }

        @Override
        public int nextInt(int bound) {
            // The three initial 201-way spawn draws on the wave-182 route all attach fighters 966.
            if (bound == 201 && !fighterXs.isEmpty() && CALLERS.walk(frames -> frames.anyMatch(
                    frame -> frame.getDeclaringClass() == GameSimulation.class && frame.getMethodName().equals("spawnEnemy")))) {
                int draw = fighterXs.removeFirst();
                super.nextInt(bound);
                return draw;
            }
            if (diagnostic && gameCallback().equals("initializeWeaponPickup")) {
                int draw = super.nextInt(bound);
                if (!gunDraws.isEmpty()) {
                    draw = gunDraws.removeFirst();
                    if (draw < 0 || draw >= bound) throw new IllegalStateException("Gun pickup draw " + draw + " for " + bound);
                }
                pickupDraws.add(draw);
                return draw;
            }
            // The pending crystal initializes on a later tick, after unrelated callbacks can draw.
            if ((bound != 7 && bound != 9 && bound != 3) || !inCrystalEmitter()) return super.nextInt(bound);
            if (bound == 7 && !startDelays.isEmpty()) {
                int draw = startDelays.removeFirst();
                started.add(draw + 1);
                return draw;
            }
            if (bound == 9 && !nextDelays.isEmpty()) {
                int draw = nextDelays.removeFirst();
                intervals.add(draw + 1);
                return draw;
            }
            if (bound == 3 && !widths.isEmpty()) return widths.removeFirst();
            return super.nextInt(bound);
        }

        @Override
        public double nextDouble() {
            String caller = diagnostic || !Double.isNaN(diamondGateDraw) ? gameCallback() : "";
            if (!Double.isNaN(diamondGateDraw) && caller.equals("updateHqDiamondVolley")) {
                double draw = diamondGateDraw;
                diamondGateDraw = Double.NaN;
                super.nextDouble();
                if (diagnostic) usedDiamondGateDraw = draw;
                return draw;
            }
            if (diagnostic && caller.equals("initializeHqDiamond2")) {
                double draw = super.nextDouble();
                if (!diamondBirthDraws.isEmpty()) draw = diamondBirthDraws.removeFirst();
                diamondStarts.add(draw);
                return draw;
            }
            if (diagnostic && caller.equals("fireHqDiamond2")) {
                double draw = super.nextDouble();
                if (!diamondAttackDraws.isEmpty()) draw = diamondAttackDraws.removeFirst();
                diamondAttacks.add(draw);
                return draw;
            }
            if (coordinates.isEmpty() || !inCrystalEmitter()) return super.nextDouble();
            return coordinates.removeFirst();
        }
    }
}
