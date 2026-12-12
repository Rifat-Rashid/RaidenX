package com.genius.raidenx.sim;

import java.util.Arrays;

/**
 * Project a 32-pixel grid onto two axes. A bit is the original callback slot, so
 * intersecting a row and a column never changes the order of hits. Off-screen
 * objects share the outer cells, including on unusually tall portrait displays.
 */
final class ContactGrid {
    private final long[] columns = new long[16], rows = new long[32];
    private long matches;
    private int count, tail;

    void reset(int count) {
        this.count = count;
        Arrays.fill(columns, 0);
        Arrays.fill(rows, 0);
    }

    // Pad by one twip so that edges rounded to the same Flash coordinate always meet.
    private static int cell(double position, int offset, int last) {
        return Math.max(0, Math.min(last, (int) (position / 32 + offset)));
    }

    void add(int slot, ContactBounds box, ContactBounds previous) {
        if (slot >= Long.SIZE) return;
        long bit = 1L << slot;
        double left = box.x - box.halfWidth, top = box.y - box.halfHeight;
        double right = box.x + box.halfWidth, bottom = box.y + box.halfHeight;
        if (previous != null) {
            left = Math.min(left, previous.x - previous.halfWidth);
            right = Math.max(right, previous.x + previous.halfWidth);
            top = Math.min(top, previous.y - previous.halfHeight);
            bottom = Math.max(bottom, previous.y + previous.halfHeight);
        }
        int x0 = cell(left - .05, 3, 15), x1 = cell(right + .05, 3, 15);
        int y0 = cell(top - .05, 10, 31), y1 = cell(bottom + .05, 10, 31);
        for (int i = x0; i <= x1; i++) columns[i] |= bit;
        for (int i = y0; i <= y1; i++) rows[i] |= bit;
    }

    private long candidates(ContactBounds box) {
        int y0 = cell(box.y - box.halfHeight - .05, 10, 31);
        int y1 = cell(box.y + box.halfHeight + .05, 10, 31);
        long y = 0;
        for (int i = y0; i <= y1; i++) y |= rows[i];
        if (y == 0) return 0;
        int x0 = cell(box.x - box.halfWidth - .05, 3, 15);
        int x1 = cell(box.x + box.halfWidth + .05, 3, 15);
        long x = 0;
        for (int i = x0; i <= x1; i++) x |= columns[i];
        return x & y;
    }

    void select(ContactBounds current, ContactBounds previous) {
        matches = candidates(current);
        if (previous != null) matches |= candidates(previous);
        tail = Long.SIZE;
        GameplayProfile.pairs(count, Long.bitCount(matches) + Math.max(0, count - Long.SIZE));
    }

    int next() {
        if (matches == 0) return tail < count ? tail++ : -1; // Test overflow slots exhaustively.
        int slot = Long.numberOfTrailingZeros(matches);
        matches &= matches - 1;
        return slot;
    }
}
