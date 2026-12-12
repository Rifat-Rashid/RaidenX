import com.genius.raidenx.sim.GameSimulation;
import java.lang.reflect.Field;
import java.util.stream.Collectors;

public final class StageClearReplay {
    private static final GameSimulation.Input IDLE =
            new GameSimulation.Input(false, false, false, false, false, false);

    private static Field field(String name) throws ReflectiveOperationException {
        Field field = GameSimulation.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        int stage = Integer.parseInt(args[0]);
        int score = Integer.parseInt(args[1]);
        int bombs = Integer.parseInt(args[2]);
        GameSimulation game = new GameSimulation();
        game.startFromCheckpoint(GameSimulation.Difficulty.NORMAL, stage, score, bombs, 15, 1, 0, 0);
        field("commonMedals").setInt(game, Integer.parseInt(args[3]));
        field("rareMedals").setInt(game, Integer.parseInt(args[4]));
        field("shipX").setDouble(game, Double.parseDouble(args[5]));
        field("shipY").setDouble(game, Double.parseDouble(args[6]));
        double origin = Double.parseDouble(args[7]);
        field("scrollY").setDouble(game, Double.parseDouble(args[8]) - origin);
        var clearStage = GameSimulation.class.getDeclaredMethod("clearStage");
        clearStage.setAccessible(true);
        clearStage.invoke(game);
        Field scrolling = field("scrolling");

        int samples = Integer.parseInt(args[9]);
        for (int i = 0; i < samples; ++i) {
            game.tick(IDLE);
            String events = game.events().stream().map(GameSimulation.Event::name)
                    .filter(event -> event.startsWith("RESULTS_")).collect(Collectors.joining("|"));
            System.out.printf(java.util.Locale.ROOT, "%d,%.8f,%.8f,%.8f,%d,%d,%d,%d,%d,%d,%d,%s%n",
                    game.stageResultsFrame(), game.shipX(), game.shipY(), game.scrollY() + origin,
                    scrolling.getBoolean(game) ? 1 : 0, game.score(), game.stageResultsBombs(),
                    game.stageResultsCommonMedals(), game.stageResultsRareMedals(), game.stageResultsPoints(),
                    game.stageResultsReady() ? 1 : 0, events);
        }
    }
}
