package com.genius.raidenx;

import com.badlogic.gdx.Preferences;
import com.genius.raidenx.sim.GameSimulation.Difficulty;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/** Ten local results per difficulty. Equal scores keep their original order. */
final class HighScores {
    static final String FILE = "raidenx-high-scores-v1";
    static final int LIMIT = 10;
    static final int NAME_LIMIT = 5;
    enum Page { CLOSED, NAME, TABLE }

    static final class Entry {
        final int points;
        final int stage;
        final int mission;
        final String scoreText;
        final String stageText;
        String name;

        Entry(int points, int stage, int mission, String name) {
            this.points = points;
            this.stage = stage;
            this.mission = mission;
            this.name = name;
            scoreText = Integer.toString(points);
            stageText = mission + "-" + stage;
        }
    }

    private final Preferences preferences;
    private final EnumMap<Difficulty, List<Entry>> boards = new EnumMap<>(Difficulty.class);
    private Entry latest;
    private Difficulty lastDifficulty;
    private Difficulty difficulty;
    private Page page = Page.CLOSED;
    private String draft = "";

    HighScores(Preferences preferences) {
        this.preferences = preferences;
        for (Difficulty level : Difficulty.values()) {
            boards.put(level, new ArrayList<>(LIMIT));
            String saved = preferences.getString(level.name(), "");
            for (String row : saved.split(";")) {
                String[] fields = row.split(",");
                if (fields.length != 4 || !fields[3].matches("[A-Z0-9]{1,5}")) continue;
                try {
                    insert(level, new Entry(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]),
                            Integer.parseInt(fields[2]), fields[3]));
                } catch (NumberFormatException ignored) {
                    // A damaged row should not prevent the other results from loading.
                }
            }
        }
    }

    private boolean insert(Difficulty level, Entry result) {
        if (result.points <= 0 || result.stage < 1 || result.stage > 8 || result.mission < 1) return false;
        List<Entry> entries = boards.get(level);
        int rank = 0;
        while (rank < entries.size() && entries.get(rank).points >= result.points) rank++;
        if (rank == LIMIT) return false;
        entries.add(rank, result);
        if (entries.size() > LIMIT) entries.remove(LIMIT);
        return true;
    }

    void record(Difficulty level, int points, int stage, int mission) {
        lastDifficulty = level;
        Entry result = new Entry(points, stage, mission, "PILOT");
        latest = insert(level, result) ? result : null;
        if (latest != null) persist();
    }

    private void persist() {
        StringBuilder rows = new StringBuilder();
        for (Entry entry : boards.get(lastDifficulty)) {
            rows.append(entry.points).append(',').append(entry.stage).append(',').append(entry.mission)
                    .append(',').append(entry.name).append(';');
        }
        preferences.putString(lastDifficulty.name(), rows.toString());
        preferences.flush();
    }

    Page page() { return page; }
    Difficulty difficulty() { return difficulty; }
    String draft() { return draft; }
    Entry latest() { return latest; }
    boolean newRecord() { return latest != null && boards.get(lastDifficulty).get(0) == latest; }

    Entry row(int index) {
        List<Entry> list = boards.get(difficulty);
        return index < list.size() ? list.get(index) : null;
    }

    void browse(Difficulty level) {
        difficulty = level;
        page = Page.TABLE;
    }

    void cycle(int delta) {
        Difficulty[] levels = Difficulty.values();
        difficulty = levels[(difficulty.ordinal() + levels.length + delta) % levels.length];
    }

    void openResult() {
        browse(lastDifficulty);
        if (latest != null) {
            draft = "";
            page = Page.NAME;
        }
    }

    boolean type(char letter) {
        if (letter == '\b') {
            if (draft.isEmpty()) return false;
            draft = draft.substring(0, draft.length() - 1);
            return true;
        }
        if (letter >= 'a' && letter <= 'z') letter = Character.toUpperCase(letter);
        if (draft.length() == NAME_LIMIT || !(letter >= 'A' && letter <= 'Z' || letter >= '0' && letter <= '9')) {
            return false;
        }
        draft += letter;
        return true;
    }

    void finishName(boolean accept) {
        if (accept && !draft.isEmpty()) {
            latest.name = draft;
            persist();
        }
        page = Page.TABLE;
    }

    void close() { page = Page.CLOSED; }
}
