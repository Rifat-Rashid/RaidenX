package com.genius.raidenx;

import com.genius.raidenx.sim.GameSimulation.Difficulty;
import java.util.Objects;

/** The menu on SWF sprite 1289, using coordinates on the original 300 x 350 stage. */
public final class OriginalMenuNavigation {
    public enum Page {
        MENU(1, 4, false),
        SETTINGS(6, 6, true),
        CONTROLS(14, 3, false),
        DIFFICULTY(19, 3, false),
        QUALITY(24, 3, false),
        VOLUME(29, 3, false),
        LOAD(34, 6, true);

        private final int firstFrame;
        private final int rowCount;
        private final boolean twoColumns;

        Page(int firstFrame, int rowCount, boolean twoColumns) {
            this.firstFrame = firstFrame;
            this.rowCount = rowCount;
            this.twoColumns = twoColumns;
        }
    }

    public enum Quality { LOW, MEDIUM, BEST }

    /** The surrounding app handles effects that leave the menu or need platform services. */
    public enum Choice { NONE, NEW_GAME, HIGH_SCORES, LOAD_SLOT, SPONSOR, TITLE }

    // Root placement is (155.4, 309.2). These bands enclose the highlight and its shadow.
    private static final int FIRST_ROW_TOP = 231;
    private static final int SECOND_ROW_TOP = 263;
    private static final int THIRD_ROW_TOP = 294;
    private static final int LAST_ROW_BOTTOM = 327;
    private static final double SLIDER_ORIGIN_X = 104.6;
    private static final double SLIDER_THUMB_RADIUS = 8;

    private Page page = Page.MENU;
    private int selection;
    private Difficulty difficulty;
    private Quality quality;
    private int volume;
    private int volumeBeforeEditing;

    public OriginalMenuNavigation() {
        this(Difficulty.NORMAL, Quality.LOW, 100);
    }

    public OriginalMenuNavigation(Difficulty difficulty, Quality quality, int volume) {
        setPreferences(difficulty, quality, volume);
    }

    public Page page() { return page; }
    public int selection() { return selection; }
    public int sourceFrame() { return page == Page.MENU && selection >= 2 ? 3 : page.firstFrame + selection; }
    public Difficulty difficulty() { return difficulty; }
    public Quality quality() { return quality; }
    public int volume() { return volume; }
    boolean adjustsVolume() { return page == Page.VOLUME && selection == 0; }

    boolean backsOutOnConfirm(int row) {
        return page == Page.CONTROLS || page == Page.SETTINGS && row == 5
                || page == Page.VOLUME && row == 2 || page == Page.LOAD && row == 5;
    }

    public void setPreferences(Difficulty difficulty, Quality quality, int volume) {
        this.difficulty = Objects.requireNonNull(difficulty);
        this.quality = Objects.requireNonNull(quality);
        this.volume = Math.max(0, Math.min(100, volume));
        volumeBeforeEditing = this.volume;
    }

    public void resetToMenu(int selection) {
        reset(Page.MENU, selection);
    }

    /** Root frame 351 resets graphics quality whenever the intro opens the main menu. */
    void enterMainMenu() {
        quality = Quality.LOW;
        resetToMenu(0);
    }

    public void reset(Page page, int selection) {
        this.page = Objects.requireNonNull(page);
        select(selection);
        if (page == Page.VOLUME) volumeBeforeEditing = volume;
    }

    public void select(int row) {
        selection = Math.max(0, Math.min(page.rowCount - 1, row));
    }

    /** The authored end frames keep the cursor at the first or last selection. */
    public void move(int direction) {
        select(selection + Integer.signum(direction));
    }

    public void adjust(int direction) {
        int step = Integer.signum(direction);
        if (page.twoColumns) {
            int column = selection / 3 + step;
            if (column >= 0 && column <= 1) selection = selection % 3 + column * 3;
        } else if (adjustsVolume()) {
            volume = Math.max(0, Math.min(100, volume + step * 2));
        }
    }

    public Choice confirm() {
        switch (page) {
            case MENU:
                if (selection == 0) return Choice.NEW_GAME;
                if (selection == 2) return Choice.HIGH_SCORES;
                if (selection == 1) reset(Page.LOAD, 0);
                else reset(Page.SETTINGS, 0);
                break;
            case SETTINGS:
                switch (selection) {
                    case 0: reset(Page.CONTROLS, 0); break;
                    case 1: reset(Page.DIFFICULTY, difficulty.ordinal()); break;
                    case 2: return Choice.SPONSOR;
                    case 3: reset(Page.QUALITY, quality.ordinal()); break;
                    case 4: reset(Page.VOLUME, 0); break;
                    default: resetToMenu(3); break;
                }
                break;
            case DIFFICULTY:
                difficulty = Difficulty.values()[selection];
                reset(Page.SETTINGS, 1);
                break;
            case QUALITY:
                quality = Quality.values()[selection];
                reset(Page.SETTINGS, 3);
                break;
            case VOLUME:
                if (selection == 2) volume = volumeBeforeEditing;
                reset(Page.SETTINGS, 4);
                break;
            case CONTROLS:
                reset(Page.SETTINGS, 0);
                break;
            case LOAD:
                if (selection < 5) return Choice.LOAD_SLOT;
                resetToMenu(1);
                break;
        }
        return Choice.NONE;
    }

    /** Android Back mirrors leaving the relevant authored menu. */
    public Choice back() {
        switch (page) {
            case MENU: return Choice.TITLE;
            case SETTINGS: resetToMenu(3); break;
            case LOAD: resetToMenu(1); break;
            case CONTROLS: reset(Page.SETTINGS, 0); break;
            case DIFFICULTY: reset(Page.SETTINGS, 1); break;
            case QUALITY: reset(Page.SETTINGS, 3); break;
            case VOLUME:
                volume = volumeBeforeEditing;
                reset(Page.SETTINGS, 4);
                break;
        }
        return Choice.NONE;
    }

    /**
     * Hit the original cursor and label width for each column. The six load rows
     * use the bounds on the slot numbers, live labels and Back in sprite 1289.
     */
    public int rowAt(double worldX, double worldY) {
        if (page == Page.MENU) {
            if (!within(worldX, 68, 246) || !(worldY >= 225 && worldY < 334)) return -1;
            return worldY < 253 ? 0 : worldY < 281 ? 1 : worldY < 307 ? 2 : 3;
        }
        if (!(worldY >= FIRST_ROW_TOP && worldY < LAST_ROW_BOTTOM)) return -1;
        int row = worldY < SECOND_ROW_TOP ? 0 : worldY < THIRD_ROW_TOP ? 1 : 2;
        switch (page) {
            case SETTINGS:
                if (within(worldX, 7.15, 156.85)) return row;
                return within(worldX, 167.15, 284.75) ? row + 3 : -1;
            case CONTROLS: return within(worldX, 7.15, 285.6) ? row : -1;
            case DIFFICULTY: return within(worldX, 71.15, 192.35) ? row : -1;
            case QUALITY: return within(worldX, 71.15, 192.25) ? row : -1;
            case VOLUME:
                double right = row == 0 ? SLIDER_ORIGIN_X + 100 + SLIDER_THUMB_RADIUS : 182.0;
                return within(worldX, 71.15, right) ? row : -1;
            case LOAD:
                if (within(worldX, 7.15, 153.65)) return row;
                return within(worldX, 157.15, row == 2 ? 268.0 : 300) ? row + 3 : -1;
            default: return -1;
        }
    }

    public Choice confirmAt(int row) {
        if (row < 0 || row >= page.rowCount) return Choice.NONE;
        select(row);
        return confirm();
    }

    public Choice tap(double worldX, double worldY) {
        int row = rowAt(worldX, worldY);
        if (sliderAt(row, worldX)) {
            setVolumeAt(worldX);
            return Choice.NONE;
        }
        return confirmAt(row);
    }

    boolean sliderAt(int row, double worldX) {
        return page == Page.VOLUME && row == 0 && worldX >= SLIDER_ORIGIN_X - SLIDER_THUMB_RADIUS;
    }

    void setVolumeAt(double worldX) {
        selection = 0;
        volume = Math.max(0, Math.min(100, (int) Math.round(worldX - SLIDER_ORIGIN_X)));
    }

    private static boolean within(double point, double left, double right) {
        return point >= left && point <= right;
    }
}
