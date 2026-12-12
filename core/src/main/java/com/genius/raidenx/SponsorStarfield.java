package com.genius.raidenx;

import java.util.Random;

/** The 24 SWF particles and the independent portrait margin particles behind the cards. */
final class SponsorStarfield {
    final StarMotion[] authored = StarMotion.create(24);
    final StarMotion[] above = StarMotion.create(8);
    final StarMotion[] below = StarMotion.create(12);
    private final Random authoredDraws;
    private final Random marginDraws = new Random();
    private int shownTick = -1;

    SponsorStarfield() { this(new Random()); }

    SponsorStarfield(Random authoredDraws) { this.authoredDraws = authoredDraws; }

    void reset() { shownTick = -1; }

    void showTick(int tick) {
        if (shownTick < 0) {
            for (StarMotion star : authored) star.place(authoredDraws, -100, 350);
            for (StarMotion star : above) star.place(marginDraws, -160, -3);
            for (StarMotion star : below) star.place(marginDraws, 353, 510);
            shownTick = 0;
        }
        while (shownTick < tick) {
            for (int i = authored.length - 1; i >= 0; i--) authored[i].move(authoredDraws, 365, 0);
            for (StarMotion star : above) star.move(marginDraws, -3, -160);
            for (StarMotion star : below) star.move(marginDraws, 513, 360);
            shownTick++;
        }
    }
}
