import com.genius.raidenx.sim.GameSimulation;
import java.io.BufferedReader;
import java.io.InputStreamReader;

public final class StageOneReplay {
    private static GameSimulation.Input decodeInput(int mask) {
        return new GameSimulation.Input(
                (mask & 4) != 0, (mask & 8) != 0, (mask & 1) != 0, (mask & 2) != 0,
                (mask & 16) != 0, (mask & 32) != 0);
    }

    private static void printState(GameSimulation game, int initialTick, double initialScroll) {
        System.out.println((game.stageTick() - initialTick) + "," + game.stageFrame() + "," + game.shipX()
                + "," + game.shipY() + "," + (game.scrollY() - initialScroll) + "," + game.bombs()
                + "," + game.score() + "," + game.credits());
    }

    public static void main(String[] args) throws Exception {
        var game = new GameSimulation(123L);
        int stage = Integer.parseInt(args[0]);
        var difficulty = GameSimulation.Difficulty.valueOf(args[1]);
        if (stage == 1) {
            game.start(difficulty);
        } else {
            game.startFromCheckpoint(difficulty, stage, Integer.parseInt(args[2]),
                    Integer.parseInt(args[3]), Integer.parseInt(args[4]));
            // The first reference sample after Continue has already advanced one playback tick.
            game.tick(decodeInput(0));
            // Continue carries the ship's position, while a fresh checkpoint starts at (150, 250).
            var shipX = GameSimulation.class.getDeclaredField("shipX");
            var shipY = GameSimulation.class.getDeclaredField("shipY");
            shipX.setAccessible(true);
            shipY.setAccessible(true);
            shipX.setDouble(game, Double.parseDouble(args[5]));
            shipY.setDouble(game, Double.parseDouble(args[6]));
        }
        int initialTick = game.stageTick();
        double initialScroll = game.scrollY();
        printState(game, initialTick, initialScroll);
        var masks = new BufferedReader(new InputStreamReader(System.in));
        for (String line; (line = masks.readLine()) != null;) {
            game.tick(decodeInput(Integer.parseInt(line)));
            printState(game, initialTick, initialScroll);
        }
    }
}
