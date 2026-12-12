package com.genius.raidenx.sim;

import java.util.Objects;

/** Player weapon levels and fairy stock carried between the SWF's stage controllers. */
public final class WeaponInventory {
    public enum Primary { VULCAN, LASER, PLASMA }
    public enum Secondary { NONE, NUCLEAR, HOMING }

    private static final int MAX_PRIMARY_LEVEL = 8;
    private static final int MAX_SECONDARY_LEVEL = 4;
    private static final PickupResult MAX_LEVEL_BONUS = new PickupResult(5_000, true, true);

    private Primary primary = Primary.VULCAN;
    private int primaryLevel = 1;
    private Secondary secondary = Secondary.NONE;
    private int secondaryLevel;
    private int fairies;

    public Primary primary() { return primary; }
    public int primaryLevel() { return primaryLevel; }
    public Secondary secondary() { return secondary; }
    public int secondaryLevel() { return secondaryLevel; }
    public int fairies() { return fairies; }

    public Snapshot snapshot() {
        return new Snapshot(primary, primaryLevel, secondary, secondaryLevel, fairies);
    }

    public void restore(Snapshot snapshot) {
        primary = snapshot.primary();
        primaryLevel = snapshot.primaryLevel();
        secondary = snapshot.secondary();
        secondaryLevel = snapshot.secondaryLevel();
        fairies = snapshot.fairies();
    }

    public void reset() {
        restore(Snapshot.NEW_GAME);
    }

    public void loseWeapons() {
        primaryLevel = 0;
        secondary = Secondary.NONE;
        secondaryLevel = 0;
    }

    public void respawn() {
        primary = Primary.VULCAN;
        primaryLevel = 1;
        secondary = Secondary.NONE;
        secondaryLevel = 0;
    }

    public PickupResult collectPrimary(Primary color) {
        Objects.requireNonNull(color);
        if (primary == color && primaryLevel > 0) {
            if (primaryLevel == MAX_PRIMARY_LEVEL) {
                return MAX_LEVEL_BONUS;
            }
            primaryLevel++;
        } else {
            primary = color;
        }
        return new PickupResult(40 + primaryLevel * 120, true, false);
    }

    public PickupResult collectSecondary(Secondary color) {
        Objects.requireNonNull(color);
        if (color == Secondary.NONE) {
            throw new IllegalArgumentException("A missile pickup must have a weapon color");
        }
        if (secondary == color) {
            if (secondaryLevel == MAX_SECONDARY_LEVEL) {
                return MAX_LEVEL_BONUS;
            }
            secondaryLevel++;
        } else {
            secondary = color;
            secondaryLevel = Math.max(secondaryLevel, 1);
        }
        return new PickupResult(80 + primaryLevel * 230, true, false);
    }

    public PickupResult collectFullPower() {
        boolean primaryMaxed = primaryLevel == MAX_PRIMARY_LEVEL;
        boolean hasSecondary = secondary != Secondary.NONE;
        if (primaryMaxed && (!hasSecondary || secondaryLevel == MAX_SECONDARY_LEVEL)) {
            return new PickupResult(9_500 + (hasSecondary ? 500 : 0), true, true);
        }

        if (primaryLevel == 0) {
            // With all three gun counters at zero, sprite 304 chooses Plasma.
            primary = Primary.PLASMA;
        }
        primaryLevel = MAX_PRIMARY_LEVEL;
        if (hasSecondary) {
            secondaryLevel = MAX_SECONDARY_LEVEL;
        }
        int points = (primaryMaxed ? 0 : 500) + (hasSecondary ? 500 : 0);
        // An already maxed gun with an underpowered missile can collect the same Full Power again.
        return new PickupResult(points, !primaryMaxed, false);
    }

    public int collectFairy() {
        fairies++;
        return 10_000;
    }

    public boolean useFairy() {
        if (fairies == 0) {
            return false;
        }
        fairies--;
        return true;
    }

    public static int bombPickupPoints(int newBombCount) {
        return Math.min(newBombCount, 100) * 1_000;
    }

    public boolean startsMissilePickupAsHoming() {
        return primary == Primary.VULCAN && primaryLevel == 1
                || primary == Primary.LASER && (primaryLevel == 1 || primaryLevel == 2);
    }

    public static final class Snapshot {
        public static final Snapshot NEW_GAME = new Snapshot(Primary.VULCAN, 1, Secondary.NONE, 0);

        private final Primary primary;
        private final int primaryLevel;
        private final Secondary secondary;
        private final int secondaryLevel;
        private final int fairies;

        public Snapshot(Primary primary, int primaryLevel, Secondary secondary, int secondaryLevel) {
            this(primary, primaryLevel, secondary, secondaryLevel, 0);
        }

        public Snapshot(Primary primary, int primaryLevel, Secondary secondary, int secondaryLevel, int fairies) {
            this.primary = Objects.requireNonNull(primary);
            this.secondary = Objects.requireNonNull(secondary);
            if (primaryLevel < 0 || primaryLevel > MAX_PRIMARY_LEVEL) {
                throw new IllegalArgumentException("Invalid primary weapon level");
            }
            if (secondaryLevel < 0 || secondaryLevel > MAX_SECONDARY_LEVEL
                    || (secondary == Secondary.NONE) != (secondaryLevel == 0)) {
                throw new IllegalArgumentException("Invalid secondary weapon level");
            }
            if (fairies < 0) {
                throw new IllegalArgumentException("Invalid fairy stock");
            }
            this.primaryLevel = primaryLevel;
            this.secondaryLevel = secondaryLevel;
            this.fairies = fairies;
        }

        public Primary primary() { return primary; }
        public int primaryLevel() { return primaryLevel; }
        public Secondary secondary() { return secondary; }
        public int secondaryLevel() { return secondaryLevel; }
        public int fairies() { return fairies; }
    }

    public static final class PickupResult {
        private final int points;
        private final boolean consumed;
        private final boolean bonus;

        private PickupResult(int points, boolean consumed, boolean bonus) {
            this.points = points;
            this.consumed = consumed;
            this.bonus = bonus;
        }

        public int points() { return points; }
        public boolean consumed() { return consumed; }
        public boolean bonus() { return bonus; }
    }
}
