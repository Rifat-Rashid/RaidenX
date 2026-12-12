package com.genius.raidenx;

/** The menu launch timings measured on SWF root frames 358 and 361–363. */
final class MenuLaunchSequence {
    static final int CONFIRM_TICKS = 36;
    static final int MOSAIC_TICKS = 83;
    private final int sceneryFrame;
    private double elapsed;

    MenuLaunchSequence(int sceneryFrame) {
        this.sceneryFrame = sceneryFrame;
    }

    static MenuLaunchSequence newGame(int displayedFrame, int soundtrackFrame) {
        return new MenuLaunchSequence(displayedFrame > 0 ? displayedFrame : soundtrackFrame);
    }

    int sceneryFrame() { return sceneryFrame; }

    boolean grantsBombBonus() {
        return MenuArtwork.grantsBombBonus(sceneryFrame);
    }

    int confirmFrame() {
        return tick() < confirmTicks() ? tick() + 2 : 0;
    }

    int mosaicFrame() {
        int elapsedMosaic = tick() - confirmTicks();
        return elapsedMosaic >= 0 ? Math.min(25, elapsedMosaic + 2) : 0;
    }

    boolean advance(float seconds) {
        elapsed += seconds;
        return tick() >= confirmTicks() + MOSAIC_TICKS;
    }

    private int confirmTicks() {
        return sceneryFrame > 0 ? CONFIRM_TICKS : 0;
    }

    private int tick() {
        return (int) (elapsed * 60);
    }
}
