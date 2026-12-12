package com.genius.raidenx;

import java.util.function.IntPredicate;

/** The results and save menus on SWF sprite 540. */
public final class SaveMenuNavigation {
    public enum Page { RESULTS, SLOTS, OVERWRITE, INITIALS }
    public enum Choice { NONE, CONTINUE, EDIT_INITIALS, SAVE }

    private static final int SLOT_COUNT = 5;
    private static final int NAME_LIMIT = 5;

    private final StringBuilder initials = new StringBuilder(NAME_LIMIT);
    private Page page;
    private int selection;
    private int slot;
    private boolean canSave;

    public SaveMenuNavigation() {
        reset(true);
    }

    public void reset(boolean canSave) {
        this.canSave = canSave;
        page = Page.RESULTS;
        selection = canSave ? 0 : 1;
        slot = -1;
        initials.setLength(0);
    }

    public Page page() { return page; }
    public int selection() { return selection; }
    public int slot() { return slot; }
    public String initials() { return initials.toString(); }

    boolean continuesOnConfirm() {
        return page == Page.RESULTS && selection == 1;
    }

    boolean backsOutOnConfirm(int row) {
        return page == Page.SLOTS && row == SLOT_COUNT || page == Page.OVERWRITE && row == 0;
    }

    public int sourceFrame() {
        switch (page) {
            case RESULTS: return 1 + selection;
            case SLOTS: return 5 + selection;
            case OVERWRITE: return 13 + selection;
            case INITIALS: return 17;
            default: throw new AssertionError(page);
        }
    }

    /** A handled arrow plays the original move cue even at the end of a list. */
    public boolean move(int direction) {
        if (page != Page.SLOTS || direction == 0) return false;
        selection = Math.max(0, Math.min(SLOT_COUNT, selection + Integer.signum(direction)));
        return true;
    }

    public boolean adjust(int direction) {
        int step = Integer.signum(direction);
        if (step == 0) return false;
        switch (page) {
            case RESULTS:
                if (canSave) selection = Math.max(0, Math.min(1, selection + step));
                return true;
            case SLOTS:
                int column = selection / 3 + step;
                if (column < 0 || column > 1) return false;
                selection = selection % 3 + 3 * column;
                return true;
            case OVERWRITE:
                // The source frame order is No then Yes, opposite the visual order.
                selection = Math.max(0, Math.min(1, selection - step));
                return true;
            default:
                return false;
        }
    }

    public Choice confirm(IntPredicate occupied) {
        switch (page) {
            case RESULTS:
                if (selection == 1) return Choice.CONTINUE;
                page = Page.SLOTS;
                selection = 0;
                break;
            case SLOTS:
                if (selection == SLOT_COUNT) {
                    page = Page.RESULTS;
                    selection = 0;
                } else {
                    slot = selection;
                    if (!occupied.test(slot)) return beginInitials();
                    page = Page.OVERWRITE;
                    selection = 0;
                }
                break;
            case OVERWRITE:
                if (selection == 1) return beginInitials();
                back();
                break;
            case INITIALS:
                page = Page.RESULTS;
                selection = 1;
                return Choice.SAVE;
        }
        return Choice.NONE;
    }

    public Choice back() {
        switch (page) {
            case RESULTS:
                break;
            case SLOTS:
                page = Page.RESULTS;
                selection = 0;
                break;
            case OVERWRITE:
            case INITIALS:
                page = Page.SLOTS;
                selection = slot;
                break;
        }
        return Choice.NONE;
    }

    public boolean type(char character) {
        if (page != Page.INITIALS || initials.length() == NAME_LIMIT) return false;
        char upper = character >= 'a' && character <= 'z' ? Character.toUpperCase(character) : character;
        if (upper < 'A' || upper > 'Z') {
            if ((upper < '0' || upper > '9') && upper != ' ' && upper != '.') return false;
        }
        initials.append(upper);
        return true;
    }

    public boolean backspace() {
        if (page != Page.INITIALS) return false;
        // The original backs out of name entry from either of the first two cursor positions.
        if (initials.length() <= 1) {
            back();
        } else {
            initials.setLength(initials.length() - 1);
        }
        return true;
    }

    public int rowAt(double x, double y) {
        switch (page) {
            case RESULTS:
                if (!within(y, 245, 279)) return -1;
                if (canSave && within(x, 5.85, 135.8)) return 0;
                return within(x, 165.85, 293.05) ? 1 : -1;
            case SLOTS:
                if (!within(y, 230, 295)) return -1;
                int row = y < 252 ? 0 : y < 272 ? 1 : 2;
                if (within(x, 26, 123)) return row;
                return within(x, 206, 300) ? row + 3 : -1;
            case OVERWRITE:
                if (!within(y, 267, 298)) return -1;
                if (within(x, 171, 234)) return 1;
                return within(x, 238, 294) ? 0 : -1;
            case INITIALS:
                return within(x, 94, 214) && within(y, 279, 311) ? 0 : -1;
            default:
                return -1;
        }
    }

    public Choice tap(double x, double y, IntPredicate occupied) {
        int row = rowAt(x, y);
        if (row < 0) return Choice.NONE;
        if (page == Page.INITIALS) return Choice.EDIT_INITIALS;
        selection = row;
        return confirm(occupied);
    }

    private Choice beginInitials() {
        page = Page.INITIALS;
        selection = 0;
        initials.setLength(0);
        return Choice.EDIT_INITIALS;
    }

    private static boolean within(double point, double start, double end) {
        return point >= start && point <= end;
    }
}
