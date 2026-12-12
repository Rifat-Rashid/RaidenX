import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.WeaponInventory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

public final class StageOneCombatReplay {
    private static GameSimulation.Input decodeInput(int mask) {
        return new GameSimulation.Input(
                (mask & 4) != 0, (mask & 8) != 0, (mask & 1) != 0, (mask & 2) != 0,
                (mask & 16) != 0, (mask & 32) != 0);
    }

    private static final class ReplayRandom extends Random {
        private final int[] positions;
        private final List<int[]> deathRolls;
        private final boolean preserveBlastTargets;
        private GameSimulation game;
        private List<?> blastTargets;
        private Field callbackTick;
        private Field hp;
        private int nextPosition;
        private int nextDeathRoll;
        private int nextBlastTarget;
        private int tick;

        ReplayRandom(String[] positions, Path rolls, boolean preserveBlastTargets) throws Exception {
            super(123L);
            this.positions = Arrays.stream(positions).mapToInt(Integer::parseInt).toArray();
            this.preserveBlastTargets = preserveBlastTargets;
            deathRolls = rolls == null ? null : Files.readAllLines(rolls).stream()
                    .map(row -> Arrays.stream(row.split(",")).mapToInt(Integer::parseInt).toArray())
                    .collect(java.util.stream.Collectors.toList());
        }

        void bindBlastTargets(GameSimulation game, Field hp) throws ReflectiveOperationException {
            Field targets = GameSimulation.class.getDeclaredField("shipBlastTargets");
            targets.setAccessible(true);
            callbackTick = GameSimulation.Enemy.class.getDeclaredField("damageCallbackTick");
            callbackTick.setAccessible(true);
            this.game = game;
            this.hp = hp;
            blastTargets = (List<?>) targets.get(game);
        }

        void beginTick(int tick) {
            this.tick = tick;
            nextBlastTarget = 0;
        }

        @Override
        public int nextInt(int bound) {
            int unmodified = super.nextInt(bound);
            if (bound == 201 && nextPosition < positions.length) return positions[nextPosition++] - 50;
            if (bound != 8 && bound != 16) return unmodified;
            if (preserveBlastTargets && !blastTargets.isEmpty()) return 2;
            if (deathRolls == null) return unmodified;
            if (nextDeathRoll == deathRolls.size()) {
                throw new AssertionError("Unexpected death roll at tick " + tick + " with bound " + bound);
            }
            int[] expected = deathRolls.get(nextDeathRoll++);
            if (expected[0] != tick || expected[1] != bound) {
                throw new AssertionError("Death roll at tick " + tick + " with bound " + bound
                        + " differs from the source tick and bound " + Arrays.toString(expected));
            }
            printDeathRoll(bound);
            return expected[2];
        }

        private void printDeathRoll(int bound) {
            // The live sorted list supplies one random call per detector in callback order.
            if (nextBlastTarget >= blastTargets.size()) {
                throw new AssertionError("Death roll at tick " + tick + " has no active detector");
            }
            var enemy = (GameSimulation.Enemy) blastTargets.get(nextBlastTarget++);
            try {
                System.out.println("death-roll," + tick + "," + bound + "," + enemy.x() + ","
                        + callbackTick.getInt(enemy) + "," + game.score() + "," + hp.getDouble(enemy) + "," + enemy.id());
            } catch (IllegalAccessException e) {
                throw new AssertionError(e);
            }
        }

        void requireRollsConsumed() {
            if (deathRolls != null && nextDeathRoll != deathRolls.size()) {
                throw new AssertionError("Missing death rolls starting at tick " + deathRolls.get(nextDeathRoll)[0]);
            }
        }
    }

    private static GameSimulation createGame(Random source) throws Exception {
        var constructor = GameSimulation.class.getDeclaredConstructor(Random.class);
        constructor.setAccessible(true);
        return constructor.newInstance(source);
    }

    private static void printState(GameSimulation game, Field hp, Field shotGroup, Field vulcanLane,
                                   Field tankTurn) throws Exception {
        int tick = game.stageTick();
        System.out.println("state," + tick + "," + game.stageFrame() + "," + game.shipX() + "," + game.shipY()
                + "," + game.score() + "," + game.bombs() + "," + game.credits() + "," + game.controlsEnabled()
                + "," + game.shipVisible() + "," + game.bombsUsed() + "," + game.itemsCollected());
        for (var enemy : game.enemies()) {
            System.out.println("enemy," + tick + "," + enemy.id() + "," + enemy.type() + "," + enemy.x()
                    + "," + enemy.y() + "," + enemy.frame() + "," + enemy.rotation() + "," + hp.getDouble(enemy));
            if (tankTurn != null && enemy.type() == GameSimulation.EnemyType.TANK) {
                System.out.println("tank-aim," + tick + "," + enemy.x() + "," + enemy.y()
                        + "," + enemy.frame() + "," + enemy.rotation() + "," + tankTurn.getDouble(enemy)
                        + "," + (enemy.tankMuzzleFlash() ? 2 : 1));
            }
        }
        for (var projectile : game.projectiles()) {
            System.out.println("shot," + tick + "," + projectile.id() + "," + projectile.type() + "," + projectile.symbolId()
                    + "," + projectile.x() + "," + projectile.y() + "," + projectile.age()
                    + "," + (shotGroup.getInt(projectile) + 1) + "," + vulcanLane.getInt(projectile)
                    + "," + projectile.rotation());
        }
        for (var event : game.eventPositions()) {
            System.out.println("event," + tick + "," + event.event() + "," + event.x() + "," + event.y()
                    + "," + event.symbolId());
        }
    }

    public static void main(String[] args) throws Exception {
        String powerOption = "--vulcan-power=";
        String rollsOption = "--death-rolls=";
        boolean configured = args.length > 0 && args[0].startsWith(powerOption);
        boolean injectRolls = args.length > 0 && args[0].startsWith(rollsOption);
        boolean observeTankAim = args.length > 0 && args[0].equals("--tank-aim");
        boolean observeTankDefeat = args.length > 0 && args[0].equals("--tank-defeat");
        String[] positions = configured || injectRolls || observeTankAim || observeTankDefeat
                ? Arrays.copyOfRange(args, 1, args.length) : args;
        Path rolls = injectRolls ? Path.of(args[0].substring(rollsOption.length())) : null;
        ReplayRandom random = new ReplayRandom(positions, rolls, observeTankAim);
        var game = createGame(random);
        var input = new BufferedReader(new InputStreamReader(System.in));
        Field hp = GameSimulation.Enemy.class.getDeclaredField("hp");
        hp.setAccessible(true);
        if (injectRolls || observeTankAim) random.bindBlastTargets(game, hp);
        Field tankTurn = null;
        if (observeTankAim) {
            tankTurn = GameSimulation.Enemy.class.getDeclaredField("turn");
            tankTurn.setAccessible(true);
        }
        Field shotGroup = GameSimulation.Projectile.class.getDeclaredField("group");
        shotGroup.setAccessible(true);
        Field vulcanLane = GameSimulation.Projectile.class.getDeclaredField("vulcanLane");
        vulcanLane.setAccessible(true);
        Field scrolling = null;
        if (observeTankDefeat) {
            scrolling = GameSimulation.class.getDeclaredField("scrolling");
            scrolling.setAccessible(true);
        }
        if (configured) {
            int power = Integer.parseInt(args[0].substring(powerOption.length()));
            var loadout = new WeaponInventory.Snapshot(WeaponInventory.Primary.VULCAN, power,
                    WeaponInventory.Secondary.NONE, 0);
            game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, 1, 0, 3, 15, 1, 0, 0, loadout);
        } else {
            game.start(GameSimulation.Difficulty.NORMAL);
        }
        printState(game, hp, shotGroup, vulcanLane, tankTurn);
        int rawTick = 0;
        for (String line; (line = input.readLine()) != null;) {
            int mask = Integer.parseInt(line);
            rawTick++;
            if (observeTankDefeat && mask < 0) game.pauseTankWrecks();
            if (!observeTankDefeat || mask >= 0) {
                if (observeTankDefeat && (mask & 64) != 0) scrolling.setBoolean(game, (mask & 128) != 0);
                random.beginTick(game.stageTick() + 1);
                game.tick(decodeInput(mask));
            }
            printState(game, hp, shotGroup, vulcanLane, tankTurn);
            if (observeTankDefeat) {
                System.out.println("tank-defeat-clock," + rawTick + "," + game.stageTick() + "," + game.score());
                for (var defeat : game.tankDefeats()) {
                    System.out.println("tank-defeat," + rawTick + "," + defeat.x() + "," + defeat.y()
                            + "," + defeat.wreckY() + "," + defeat.age() + "," + defeat.fadeIndex()
                            + "," + defeat.fadeVisible() + "," + defeat.wreckVisible() + "," + defeat.wreckAge());
                }
            }
        }
        random.requireRollsConsumed();
    }
}
