package com.genius.raidenx.sim;

/** A root itemc wrapper shared by the independently moving lanes inside it. */
final class EnemyShotCast {
    static final int STANDARD = 223;
    static final int FAN = 224;
    static final int LARGE = 567;
    static final int SPINNING = 589;
    static final int TURRET = 650;
    static final int DOUBLE = 659;

    final int symbol;
    final double direction;
    final double x;
    final double y;
    final double slotWeight;
    final int slotLimit;
    final int shotArt;
    int age;
    double added;
    double pendingRelease;
    boolean releaseAfterAdmission;
    boolean inShotPool = true;

    EnemyShotCast(Launch cast) {
        symbol = cast.symbol;
        direction = cast.direction;
        x = (long) (cast.x * 20) / 20.0;
        y = (long) (cast.y * 20) / 20.0;
        boolean standard = symbol == STANDARD || symbol == FAN || symbol == DOUBLE;
        slotWeight = standard ? 1 : symbol == SPINNING ? 0.5 : 0;
        slotLimit = symbol == SPINNING ? 16 : 12;
        shotArt = standard ? 220 : symbol == SPINNING ? SPINNING : 226;
    }

    boolean expired() { return age >= EnemyShotBounds.LIFETIME; }

    static final class Launch {
        final int symbol;
        final double x;
        final double y;
        final double direction;

        Launch(int symbol, double x, double y, double direction) {
            this.symbol = symbol;
            this.x = x;
            this.y = y;
            this.direction = Double.isNaN(direction) ? 0 : direction;
        }
    }
}
