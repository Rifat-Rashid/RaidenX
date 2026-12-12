package com.genius.raidenx;

import com.genius.raidenx.OriginalMenuNavigation.Quality;
import java.util.Objects;

/** Pause menu sprite 1613. Its hit targets use the original stage coordinates. */
public final class PauseMenuNavigation {
    public enum Page {
        MENU(1, 234, 0, 1, 2, 3, 4),
        SETTINGS(8, 234, 0, 1, 2, 3, 4),
        CONTROLS(15, 266, 0, 1, 2, 3, 4),
        QUALITY(22, 201, 0, 1, 2, 4),
        VOLUME(28, 213, 0, 3, 4),
        INFORMATION(33, 300, 0, 1, 2, 3, 4),
        RESTART(40, 255, 2, 3, 4),
        QUIT(45, 255, 2, 3, 4);

        private final int firstFrame;
        private final double right;
        private final int[] rows;

        Page(int firstFrame, double right, int... rows) {
            this.firstFrame = firstFrame;
            this.right = right;
            this.rows = rows;
        }
    }

    public enum Choice { NONE, RESUME, RESTART, MAIN_MENU, SPONSOR }

    // The selector is centered at y=87.5, 117.5, 147.5, 179.5 and 208.5.
    private static final int[] ROW_EDGES = {72, 103, 133, 164, 194, 227};
    private static final double LEFT = 71.35;
    private static final double SLIDER_ORIGIN_X = 104.8;
    private static final double SLIDER_THUMB_RADIUS = 8;

    private Page page;
    private int selection;
    private Quality quality;
    private int volume;
    private int volumeBeforeEditing;

    public PauseMenuNavigation() {
        this(Quality.LOW, 100);
    }

    public PauseMenuNavigation(Quality quality, int volume) {
        reset(quality, volume);
    }

    public void reset(Quality quality, int volume) {
        this.quality = Objects.requireNonNull(quality);
        this.volume = clampVolume(volume);
        volumeBeforeEditing = this.volume;
        open(Page.MENU, 0);
    }

    public Page page() { return page; }
    public int selection() { return selection; }
    public int sourceFrame() { return page.firstFrame + selection; }
    public Quality quality() { return quality; }
    public int volume() { return volume; }
    boolean adjustsVolume() { return page == Page.VOLUME && selection == 0; }

    boolean backsOutOnConfirm(int row) {
        return page == Page.CONTROLS || page == Page.INFORMATION || page == Page.SETTINGS && row == 4
                || page == Page.QUALITY && row == 3 || page == Page.VOLUME && row == 2
                || (page == Page.RESTART || page == Page.QUIT) && row > 0;
    }

    public void move(int direction) {
        selection = Math.max(0, Math.min(page.rows.length - 1, selection + Integer.signum(direction)));
    }

    public void adjust(int direction) {
        if (adjustsVolume()) {
            volume = clampVolume(volume + 2 * Integer.signum(direction));
        }
    }

    public Choice confirm() {
        switch (page) {
            case MENU:
                switch (selection) {
                    case 0: return Choice.RESUME;
                    case 1: open(Page.SETTINGS, 0); break;
                    case 2: open(Page.RESTART, 1); break;
                    case 3: open(Page.INFORMATION, 0); break;
                    default: open(Page.QUIT, 1); break;
                }
                break;
            case SETTINGS:
                switch (selection) {
                    case 0: open(Page.CONTROLS, 0); break;
                    case 1: open(Page.QUALITY, quality.ordinal()); break;
                    case 2:
                        volumeBeforeEditing = volume;
                        open(Page.VOLUME, 0);
                        break;
                    case 3: return Choice.SPONSOR;
                    default: open(Page.MENU, 1); break;
                }
                break;
            case CONTROLS:
                open(Page.SETTINGS, 0);
                break;
            case QUALITY:
                if (selection < 3) quality = Quality.values()[selection];
                open(Page.SETTINGS, 1);
                break;
            case VOLUME:
                if (selection == 2) volume = volumeBeforeEditing;
                open(Page.SETTINGS, 2);
                break;
            case INFORMATION:
                open(Page.MENU, 3);
                break;
            case RESTART:
                if (selection == 0) return Choice.RESTART;
                open(Page.MENU, 2);
                break;
            case QUIT:
                if (selection == 0) return Choice.MAIN_MENU;
                open(Page.MENU, 4);
                break;
        }
        return Choice.NONE;
    }

    public Choice back() {
        switch (page) {
            case MENU: return Choice.RESUME;
            case SETTINGS: open(Page.MENU, 1); break;
            case CONTROLS: open(Page.SETTINGS, 0); break;
            case QUALITY: open(Page.SETTINGS, 1); break;
            case VOLUME:
                volume = volumeBeforeEditing;
                open(Page.SETTINGS, 2);
                break;
            case INFORMATION: open(Page.MENU, 3); break;
            case RESTART: open(Page.MENU, 2); break;
            case QUIT: open(Page.MENU, 4); break;
        }
        return Choice.NONE;
    }

    public int rowAt(double worldX, double worldY) {
        if (!(worldX >= LEFT && worldX <= page.right)) return -1;
        for (int row = 0; row < page.rows.length; row++) {
            int band = page.rows[row];
            if (worldY >= ROW_EDGES[band] && worldY < ROW_EDGES[band + 1]) return row;
        }
        return -1;
    }

    public Choice confirmAt(int row) {
        if (row < 0 || row >= page.rows.length) return Choice.NONE;
        selection = row;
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
        volume = clampVolume((int) Math.round(worldX - SLIDER_ORIGIN_X));
    }

    private void open(Page page, int selection) {
        this.page = page;
        this.selection = selection;
    }

    private static int clampVolume(int value) {
        return Math.max(0, Math.min(100, value));
    }
}
