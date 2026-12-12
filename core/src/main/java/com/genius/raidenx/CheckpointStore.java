package com.genius.raidenx;

import com.badlogic.gdx.Preferences;
import com.genius.raidenx.sim.GameSimulation;
import com.genius.raidenx.sim.GameSimulation.Difficulty;
import com.genius.raidenx.sim.WeaponInventory;

final class CheckpointStore {
    static final int SLOT_COUNT = 5;
    private static final String VERSION = "4";

    private final Preferences preferences;

    CheckpointStore(Preferences preferences) {
        this.preferences = preferences;
    }

    Checkpoint read(int index) {
        return decode(preferences.getString(key(index), ""));
    }

    void write(int index, Checkpoint checkpoint) {
        preferences.putString(key(index), encode(checkpoint));
        preferences.flush();
    }

    // The target differs from stageNumber() on Results and during the ending (checkpoint 9).
    static Checkpoint snapshot(GameSimulation simulation, int stage, String name) {
        return new Checkpoint(stage, simulation.difficulty(), simulation.score(), simulation.bombs(),
                simulation.credits(), simulation.missionNumber(), simulation.bombsUsed(),
                simulation.itemsCollected(), name, simulation.weaponSnapshot());
    }

    static Checkpoint decode(String value) {
        if (value == null) return null;
        String[] fields = value.split(",", -1);
        boolean firstVersion = fields.length == 6 && "1".equals(fields[0]);
        boolean secondVersion = fields.length == 7 && "2".equals(fields[0]);
        boolean thirdVersion = fields.length == 10 && "3".equals(fields[0]);
        boolean currentVersion = fields.length == 15 && VERSION.equals(fields[0]);
        if (!firstVersion && !secondVersion && !thirdVersion && !currentVersion) {
            return null;
        }
        try {
            boolean hasCounters = thirdVersion || currentVersion;
            // A blank saved name is valid. The first two formats had no name field.
            String name = hasCounters ? fields[9] : null;
            WeaponInventory.Snapshot weapons = currentVersion
                    ? new WeaponInventory.Snapshot(WeaponInventory.Primary.valueOf(fields[10]), Integer.parseInt(fields[11]),
                            WeaponInventory.Secondary.valueOf(fields[12]), Integer.parseInt(fields[13]), Integer.parseInt(fields[14]))
                    : WeaponInventory.Snapshot.NEW_GAME;
            return new Checkpoint(Integer.parseInt(fields[1]), Difficulty.valueOf(fields[2]),
                    Integer.parseInt(fields[3]), Integer.parseInt(fields[4]), Integer.parseInt(fields[5]),
                    firstVersion ? 1 : Integer.parseInt(fields[6]),
                    hasCounters ? Integer.parseInt(fields[7]) : 0, hasCounters ? Integer.parseInt(fields[8]) : 0,
                    name, weapons);
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    static String encode(Checkpoint checkpoint) {
        return VERSION + ',' + checkpoint.stage + ',' + checkpoint.difficulty.name() + ','
                + checkpoint.score + ',' + checkpoint.bombs + ',' + checkpoint.credits + ',' + checkpoint.mission
                + ',' + checkpoint.bombsUsed + ',' + checkpoint.itemsCollected + ',' + (checkpoint.name == null ? "" : checkpoint.name)
                + ',' + checkpoint.weapons.primary().name() + ',' + checkpoint.weapons.primaryLevel()
                + ',' + checkpoint.weapons.secondary().name() + ',' + checkpoint.weapons.secondaryLevel()
                + ',' + checkpoint.weapons.fairies();
    }

    private static String key(int index) {
        if (index < 0 || index >= SLOT_COUNT) {
            throw new IllegalArgumentException("Invalid checkpoint slot " + index);
        }
        return "slot-" + (index + 1);
    }

    static final class Checkpoint {
        final int stage;
        final Difficulty difficulty;
        final int score;
        final int bombs;
        final int credits;
        final int mission;
        final int bombsUsed;
        final int itemsCollected;
        final String name;
        final WeaponInventory.Snapshot weapons;

        Checkpoint(int stage, Difficulty difficulty, int score, int bombs, int credits) {
            this(stage, difficulty, score, bombs, credits, 1);
        }

        Checkpoint(int stage, Difficulty difficulty, int score, int bombs, int credits, int mission) {
            this(stage, difficulty, score, bombs, credits, mission, 0, 0, "");
        }

        Checkpoint(int stage, Difficulty difficulty, int score, int bombs, int credits, int mission,
                   int bombsUsed, int itemsCollected, String name) {
            this(stage, difficulty, score, bombs, credits, mission, bombsUsed, itemsCollected, name,
                    WeaponInventory.Snapshot.NEW_GAME);
        }

        Checkpoint(int stage, Difficulty difficulty, int score, int bombs, int credits, int mission,
                   int bombsUsed, int itemsCollected, String name, WeaponInventory.Snapshot weapons) {
            if (!GameSimulation.supportsCheckpoint(stage) || score < 0 || bombs < 0 || credits < 0 || mission < 1
                    || bombsUsed < 0 || itemsCollected < 0 || name != null && !name.matches("[A-Z0-9 .]{0,5}")) {
                throw new IllegalArgumentException("Invalid checkpoint");
            }
            this.stage = stage;
            this.difficulty = difficulty;
            this.score = score;
            this.bombs = bombs;
            this.credits = credits;
            this.mission = mission;
            this.bombsUsed = bombsUsed;
            this.itemsCollected = itemsCollected;
            this.name = name;
            this.weapons = weapons;
        }
    }
}
