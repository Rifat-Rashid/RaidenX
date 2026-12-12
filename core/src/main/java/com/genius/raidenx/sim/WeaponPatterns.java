package com.genius.raidenx.sim;

/** Player-weapon geometry and timing recovered from the AVM1 controllers. */
public final class WeaponPatterns {
    public static final int VULCAN_GROUPS = 3;
    static final int VULCAN_MAX_LANES = 5;
    public static final int NUCLEAR_SLOTS = 2;
    public static final double NUCLEAR_ACCELERATION = 1.125;
    public static final int HOMING_SECOND_WAVE_DELAY = 6;
    public static final int HOMING_LAST_FLIGHT_FRAME = 93;
    public static final int PLASMA_PALETTE_TICKS = 7;
    public static final int PLASMA_RANDOM_RANGE = 32;
    public static final int PLASMA_TARGET_SLOTS = 4;
    public static final int TOP_PROJECTILE_BORDER = -32;
    public static final int LEFT_PROJECTILE_BORDER = -32;
    public static final int RIGHT_PROJECTILE_BORDER = 332;

    // Root PlaceObject2 matrices for v1, v1b through v1e. Groups 2 and 3 repeat them.
    private static final int[] VULCAN_SCALE = {65536, 63304, 63304, 53683, 53682};
    private static final int[] VULCAN_SKEW = {0, -16961, 16962, -37589, 37591};
    private static final int[] VULCAN_LANES = {1, 1, 3, 3, 3, 5, 5, 5};
    private static final int[] VULCAN_UPGRADES = {0, 1, 0, 1, 3, 1, 3, 5};
    private static final int[] LASER_VARIANTS = {0, 0, 1, 1, 2, 2, 3, 4};
    private static final int[] LASER_SHOTS = {4, 6, 4, 6, 4, 6, 6, 6};
    private static final int[] LASER_SYMBOLS = {1373, 1375, 1377, 1379, 1382};
    private static final int[] LASER_DAMAGE = {30, 40, 45, 50, 60};
    private static final int[] NUCLEAR_DAMAGE = {8, 10, 16, 24};
    private static final int[] NUCLEAR_SYMBOLS = {1397, 1404, 1411, 1422};
    private static final int[] PLASMA_SEGMENTS = {1, 1, 1, 2, 2, 3, 3, 4};
    private static final int[] PLASMA_DAMAGE = {4, 4, 5, 5, 6, 6, 6, 6};
    private static final double[] PLASMA_DAMAGE_FLOOR = {0.75, 1, 1, 1, 1.5, 1.5, 1.5, 1.5};
    private static final int[] PLASMA_STEERING_STEPS = {20, 20, 20, 30, 30, 30, 40, 45};
    private static final int[] PLASMA_STEERING_LIMITS = {240, 240, 240, 300, 300, 300, 320, 360};
    private static final int[][] PLASMA_PALETTES = {{0xF98AF1, 0x7F3E78, 0xFFDFFF}, {0xFDDFFB, 0xC182BB, 0xFFFFFF}};

    private static final Bounds VULCAN_SINGLE = new Bounds(-7, -19.05, 7, -5);
    private static final Bounds VULCAN_CENTER_TWIN = new Bounds(-14.5, -14, 14.5, 0);
    private static final Bounds VULCAN_ANGLED_TWIN = new Bounds(-10.5, -14, 10.5, 0);
    private static final Bounds[] LASER_BOUNDS = {
        new Bounds(-1.5, -43.5, 1.5, 2), new Bounds(-7.5, -38.5, 7.5, 7),
        new Bounds(-10, -43.5, 10, 7), new Bounds(-14, -43.75, 14, 4),
        new Bounds(-13.5, -47.95, 13.5, 0.05)
    };
    // Flight extrema are in twips and include each weapon clip's nested registration.
    private static final int[][] NUCLEAR_FLIGHT_HALF_WIDTHS = {
        {120,134,148,163,177,191,205,219,234,248,262,276,290,305,319,333,
         347,361,375,390,404,418,432,446,461,475,489,503,517,532,546,560},
        {260,259,258,255,251,245,239,231,223,213,202,189,176,162,146,129,
         111,92,89,110,133,157,182,208,236,264,294,325,357,390,424,460},
        {340,327,314,300,304,315,325,335,345,354,364,373,381,390,398,406,
         414,421,429,436,442,449,455,461,467,472,478,483,487,492,496,500}
    };
    private static final int[][] NUCLEAR_FLIGHT_TOPS = {
        {-251,-251,-252,-253,-254,-256,-258,-261,-264,-268,-272,-276,-281,-286,-292,-298,
         -304,-311,-318,-326,-334,-343,-352,-361,-371,-381,-392,-403,-414,-426,-438,-451},
        {-251,-253,-256,-258,-261,-264,-266,-269,-272,-275,-278,-281,-284,-287,-290,-293,
         -296,-300,-303,-306,-310,-313,-317,-320,-324,-328,-331,-335,-339,-343,-347,-351}
    };
    private static final int[] NUCLEAR_MAX_FLIGHT_LEFT = {
        -540,-528,-516,-503,-489,-487,-498,-508,-518,-528,-538,-547,-556,-565,-574,-582,
        -590,-598,-606,-613,-620,-627,-633,-639,-645,-651,-657,-662,-667,-671,-676,-680
    };
    private static final int[] NUCLEAR_MAX_FLIGHT_RIGHT = {
        490,479,468,456,443,449,461,474,486,498,510,521,532,542,553,563,
        572,582,591,599,608,616,624,631,638,645,652,658,664,670,675,680
    };
    // Each populated impact frame uses a symmetric horizontal bound and separate vertical bounds.
    private static final int[][][] NUCLEAR_IMPACT_TWIPS = {
        {{360,-400,-80},{379,-416,-64},{404,-436,-44},{435,-460,-20},
         {471,-489,9},{513,-522,42},{560,-560,80}},
        {{320,-484,-80},{333,-497,-67},{349,-513,-51},{369,-533,-31},
         {392,-556,-8},{418,-582,18},{447,-611,47},{480,-644,80}},
        {{440,-484,-84},{463,-497,-71},{491,-513,-55},{526,-533,-35},
         {566,-556,-12},{611,-582,14},{663,-611,43},{720,-644,76}},
        {{590,-640,-80},{614,-660,-60},{643,-684,-36},{679,-714,-7},
         {720,-748,27},{768,-788,66},{821,-832,110},{880,-881,159}}
    };
    // Bomb frames use the source Game stage's top-left coordinate system.
    private static final int VULCAN_BOMB_SYMBOL = 1355;
    private static final int LASER_BOMB_SYMBOL = 1358;
    private static final int PLASMA_BOMB_SYMBOL = 1361;
    private static final Bounds RED_BOMB_FIRST = new Bounds(-154, -375, 154, 12.1);
    private static final Bounds RED_BOMB_PILLAR = new Bounds(-151.85, -372.2, 151.85, 372.2);
    private static final Bounds RED_BOMB_RING = new Bounds(-157.5, -157.5, 157.5, 157.5);
    private static final Bounds[] RED_BOMB_STAGE_FLASHES = {
        new Bounds(-28.5, -28.5, 28.5, 28.5),
        new Bounds(-49.85, -49.85, 49.85, 49.85), new Bounds(-71.2, -71.2, 101.15, 104.15),
        new Bounds(-92.55, -134.2, 115.15, 106.05)
    };
    private static final Bounds[] RED_BOMB_TRANSITION = {
        new Bounds(-157.5, -355.45, 157.5, 355.45), // 62
        new Bounds(-157.5, -360.4, 157.5, 360.4), // 63
        new Bounds(-157.5, -365.3, 157.5, 365.3), // 64
        new Bounds(-157.5, -370.2, 157.5, 370.2) // 65
    };
    private static final Bounds[] RED_BOMB_FADE = {
        new Bounds(-139.35, -139.35, 139.35, 139.35), // 83
        new Bounds(-134.45, -134.45, 134.45, 134.45), // 84
        new Bounds(-126.3, -126.3, 126.3, 126.3), // 85
        new Bounds(-114.95, -114.95, 114.95, 114.95), // 86
        new Bounds(-100.3, -100.3, 100.3, 100.3), // 87
        new Bounds(-82.4, -82.4, 82.4, 82.4), // 88
        new Bounds(-61.3, -63.85, 61.3, 61.3), // 89
        new Bounds(-58.75, -58.75, 58.75, 58.75), // 90
        new Bounds(-58.75, -58.75, 58.75, 58.75) // 91
    };

    // Laser bounds are relative to the aircraft and follow its live position.
    private static final Bounds[] BLUE_BOMB_FRAMES = {
        new Bounds(-0.5, -512.25, 175.65, 481.5), // 2
        new Bounds(-420.45, -387.6, 224.05, 287.9), // 3
        new Bounds(-504.55, -335.2, 504.55, 419.9), // 4
        new Bounds(-440.55, -286.7, 445.6, 212.95), // 5
        new Bounds(-381, -510.35, 392.75, 362.55), // 6
        new Bounds(-325.8, -445.6, 342.95, 316.6), // 7
        new Bounds(-275, -481.5, 362.55, 512.25), // 8
        new Bounds(-228.7, -420.45, 316.6, 447.25), // 9
        new Bounds(-419.9, -363.6, 512.25, 386.75), // 10
        new Bounds(-366.6, -310.95, 447.25, 330.75), // 11
        new Bounds(-504.55, -262.5, 443.85, 419.9), // 12
        new Bounds(-440.55, -218.35, 387.55, 366.6), // 13
        new Bounds(-381, -464.45, 335.2, 510.3), // 14
        new Bounds(-325.8, -405.55, 286.65, 445.6), // 15
        new Bounds(-464.45, -464.45, 242, 385.3), // 16
        new Bounds(-405.55, -405.55, 201.3, 329.5), // 17
        new Bounds(-350.75, -350.75, 164.4, 278.1), // 18
        new Bounds(-299.95, -299.95, 140.2, 234.2), // 19
        new Bounds(-253.2, -253.2, 118.4, 197.75), // 20
        new Bounds(-481.5, -443.85, 256.55, 329.65), // 21
        new Bounds(-420.45, -387.6, 224.05, 287.9), // 22
        new Bounds(-504.55, -335.2, 510.35, 249), // 23
        new Bounds(-440.55, -286.7, 445.6, 212.95), // 24
        new Bounds(-381, -510.35, 392.75, 362.55), // 25
        new Bounds(-325.8, -445.6, 342.95, 316.6), // 26
        new Bounds(-275, -481.5, 362.55, 512.25), // 27
        new Bounds(-228.7, -420.45, 316.6, 447.25), // 28
        new Bounds(-419.9, -363.6, 512.25, 386.75), // 29
        new Bounds(-366.6, -310.95, 447.25, 330.75), // 30
        new Bounds(-750.35, -36.7, 754.05, -13.45), // 31
        new Bounds(-725.65, -55.5, 729.25, -13.4), // 32
        new Bounds(-701.3, -74.05, 704.9, -13.45), // 33
        new Bounds(-677.45, -92.25, 680.85, -13.45), // 34
        new Bounds(-654, -110.1, 657.3, -13.45), // 35
        new Bounds(-630.95, -127.65, 634.15, -13.45), // 36
        new Bounds(-608.3, -144.85, 611.4, -13.45), // 37
        new Bounds(-586.1, -161.8, 589.1, -13.45), // 38
        new Bounds(-564.25, -178.5, 567.25, -13.5), // 39
        new Bounds(-542.9, -194.7, 545.8, -13.45), // 40
        new Bounds(-521.95, -210.7, 524.75, -13.45), // 41
        new Bounds(-501.4, -226.4, 504.1, -13.5), // 42
        new Bounds(-481.25, -241.65, 483.85, -13.45), // 43
        new Bounds(-461.55, -256.7, 464.05, -13.45), // 44
        new Bounds(-442.2, -271.4, 444.7, -13.45), // 45
        new Bounds(-423.3, -285.8, 425.7, -13.45), // 46
        new Bounds(-404.85, -299.9, 407.15, -13.45), // 47
        new Bounds(-386.75, -313.65, 388.95, -13.45), // 48
        new Bounds(-369.1, -327.1, 371.3, -13.45), // 49
        new Bounds(-351.9, -340.25, 354, -13.5), // 50
        new Bounds(-335.05, -353.05, 337.15, -13.5), // 51
        new Bounds(-318.65, -365.5, 320.65, -13.45), // 52
        new Bounds(-302.7, -377.65, 304.6, -13.45), // 53
        new Bounds(-287.15, -389.55, 288.95, -13.45), // 54
        new Bounds(-271.95, -401.15, 273.75, -13.5), // 55
        new Bounds(-257.2, -412.4, 258.9, -13.5), // 56
        new Bounds(-242.85, -423.25, 244.55, -13.45), // 57
        new Bounds(-228.95, -433.85, 230.55, -13.45), // 58
        new Bounds(-215.45, -444.1, 217.05, -13.45), // 59
        new Bounds(-202.4, -454.05, 203.9, -13.45), // 60
        new Bounds(-189.7, -463.7, 191.2, -13.45), // 61
        new Bounds(-177.5, -473.1, 178.9, -13.5), // 62
        new Bounds(-165.6, -482.1, 167, -13.45), // 63
        new Bounds(-154.2, -490.75, 155.5, -13.45), // 64
        new Bounds(-143.2, -499.2, 144.5, -13.45), // 65
        new Bounds(-132.65, -507.25, 133.85, -13.5), // 66
        new Bounds(-122.45, -514.95, 123.65, -13.45), // 67
        new Bounds(-112.7, -522.4, 113.8, -13.45), // 68
        new Bounds(-103.35, -529.55, 104.45, -13.5), // 69
        new Bounds(-94.4, -536.4, 95.5, -13.55), // 70
        new Bounds(-85.95, -542.8, 86.95, -13.45), // 71
        new Bounds(-77.8, -549, 78.8, -13.5), // 72
        new Bounds(-70.1, -554.8, 71.1, -13.45), // 73
        new Bounds(-62.85, -560.45, 63.75, -13.5), // 74
        new Bounds(-56, -565.6, 56.9, -13.5), // 75
        new Bounds(-49.55, -570.5, 50.45, -13.45), // 76
        new Bounds(-43.55, -575.15, 44.45, -13.55), // 77
        new Bounds(-37.95, -579.4, 38.75, -13.5), // 78
        new Bounds(-32.75, -583.3, 33.55, -13.45), // 79
        new Bounds(-27.95, -587, 28.75, -13.55), // 80
        new Bounds(-23.6, -590.3, 24.4, -13.5), // 81
        new Bounds(-19.65, -593.25, 20.45, -13.45), // 82
        new Bounds(-16.1, -595.95, 16.9, -13.45), // 83
        new Bounds(-13.05, -598.35, 13.75, -13.5), // 84
        new Bounds(-10.35, -600.35, 11.05, -13.45), // 85
        new Bounds(-8.05, -602.1, 8.75, -13.45), // 86
        new Bounds(-6.2, -603.55, 6.9, -13.45), // 87
        new Bounds(-4.7, -604.65, 5.4, -13.45), // 88
        new Bounds(-3.7, -605.45, 4.4, -13.45), // 89
        new Bounds(-3.05, -605.95, 3.75, -13.5), // 90
        new Bounds(-2.85, -606.05, 3.55, -13.45) // 91
    };

    // The main Plasma wave is repeated 52 ticks later. These bounds are stage-fixed.
    private static final Bounds[] PURPLE_BOMB_WAVE = {
        new Bounds(0, 0, 400, 350), // 3
        new Bounds(145.65, 116.1, 213.05, 666.05), // 4
        null, // 5
        new Bounds(145.65, 49.2, 213.05, 599.15), // 6
        new Bounds(-80, 0, 320, 732.95), // 7
        new Bounds(0, -17.75, 400, 532.2), // 8
        new Bounds(19.55, 116.1, 86.95, 666.05), // 9
        new Bounds(145.65, -84.65, 213.05, 465.3), // 10
        new Bounds(19.55, 49.2, 86.95, 599.15), // 11
        new Bounds(145.65, -151.55, 213.05, 398.4), // 12
        new Bounds(19.55, -17.75, 86.95, 532.2), // 13
        new Bounds(-80, -151.55, 320, 732.95), // 14
        new Bounds(0, -84.65, 400, 465.3), // 15
        new Bounds(95.6, -151.55, 194.35, 666.05), // 16
        new Bounds(-80, -151.55, 320, 732.95), // 17
        new Bounds(0, 0, 400, 599.15), // 18
        new Bounds(28.9, -151.55, 267.65, 666.05), // 19
        new Bounds(95.6, -17.75, 163, 532.2), // 20
        new Bounds(38.25, -151.55, 267.65, 599.15), // 21
        new Bounds(-80, -84.65, 320, 732.95), // 22
        new Bounds(0, -17.75, 400, 532.2), // 23
        new Bounds(42.3, -151.55, 163, 666.05), // 24
        new Bounds(200.25, -84.65, 267.65, 465.3), // 25
        new Bounds(42.3, -151.55, 153.65, 599.15), // 26
        new Bounds(200.25, -151.55, 267.65, 398.4), // 27
        new Bounds(42.3, -151.55, 144.3, 532.2), // 28
        new Bounds(209.6, -151.55, 258.3, 398.4), // 29
        new Bounds(42.3, -84.65, 109.7, 465.3), // 30
        new Bounds(218.95, -151.55, 248.95, 398.4), // 31
        new Bounds(42.3, -151.55, 109.7, 398.4), // 32
        null, // 33
        new Bounds(51.65, -151.55, 100.35, 398.4), // 34
        null // 35
    };
    private static final Bounds PURPLE_BOMB_FIRST = new Bounds(-80, 0, 320, 732.95);
    private static final Bounds PURPLE_BOMB_FIRST_END = new Bounds(-80, -151.55, 320, 398.4);
    private static final Bounds PURPLE_BOMB_FLASH = new Bounds(-80, 0, 320, 350);
    private static final Bounds PURPLE_BOMB_SECOND_END = new Bounds(61, -151.55, 91, 398.4);

    private static final Shot[][] VULCAN = buildVulcan();
    private static final Shot[][] LASER = buildLaser();
    private static final Bounds[][] NUCLEAR_FLIGHT_BOUNDS = buildNuclearFlightBounds();
    private static final Bounds[][] NUCLEAR_IMPACT_BOUNDS = buildNuclearImpactBounds();
    private static final Shot[][] NUCLEAR = buildNuclear();
    private static final PlasmaPattern[] PLASMA = buildPlasma();
    private static final HomingFlight[] HOMING_FLIGHT = {
        new HomingFlight(3, 0.8, 20, 8, 33, 64, 180, false, -10, 310, -40, 0.5021515, 0.7000122, 0),
        new HomingFlight(3.6, 0.8, 24, 7, 33, 16, 90, true, -20, 320, -30, 0.6593628, 0.8019867, 0),
        new HomingFlight(20, 0.5, 27, 6, 63, 11, 105, false, -30, 330, -30, 0.87742615, 0.99998474, -1),
        new HomingFlight(20, 0.5, 27, 4, 63, 11, 105, false, -40, 340, -40, 0.8732147, 1, -1.05)
    };
    private static final Shot[][] HOMING = buildHoming();

    private WeaponPatterns() { }

    public static Shot[] vulcan(int level) { return VULCAN[level - 1].clone(); }
    static int vulcanLaneMask(int level) { return (1 << VULCAN_LANES[level - 1]) - 1; }
    static int vulcanUpgradeMask(int level) { return (1 << VULCAN_UPGRADES[level - 1]) - 1; }
    public static Shot[] laser(int level) { return LASER[level - 1].clone(); }
    public static Shot[] nuclear(int level) { return NUCLEAR[level - 1].clone(); }
    public static Shot[] homing(int level) { return HOMING[level - 1].clone(); }
    public static PlasmaPattern plasma(int level) { return PLASMA[level - 1]; }
    public static HomingFlight homingFlight(int level) { return HOMING_FLIGHT[level - 1]; }

    /** Flight age zero is the first populated missile frame. */
    public static Bounds nuclearFlightBounds(int level, int flightAge) {
        return NUCLEAR_FLIGHT_BOUNDS[level - 1][nuclearFlightFrame(level, flightAge)];
    }

    public static int nuclearFlightFrame(int level, int flightAge) {
        // The level-four exhaust keeps alternating after the warhead spread reaches frame 32.
        if (level == 4 && flightAge >= 32) return 32 - flightAge % 2;
        return Math.min(flightAge, 31);
    }

    /** Impact age zero is the first visible impact, child frame 2. */
    public static Bounds nuclearImpactBounds(int level, int impactAge) {
        Bounds[] frames = NUCLEAR_IMPACT_BOUNDS[level - 1];
        return frames[Math.min(impactAge, frames.length - 1)];
    }

    /** Tests the source movie clip's AABB. Laser uses live aircraft coordinates. */
    public static boolean bombHits(int symbolId, int sourceFrame, double bombX, double bombY,
                                   double targetX, double targetY, double targetRadius) {
        return bombHits(symbolId, sourceFrame, bombX, bombY, targetX, targetY, targetRadius, targetRadius);
    }

    static boolean bombHits(int symbolId, int sourceFrame, double bombX, double bombY,
                            double targetX, double targetY, double halfWidth, double halfHeight) {
        if (sourceFrame < 2 || sourceFrame > 91) return false;
        switch (symbolId) {
            case VULCAN_BOMB_SYMBOL:
                return redBombHits(sourceFrame, bombX, bombY, targetX, targetY, halfWidth, halfHeight);
            case LASER_BOMB_SYMBOL:
                return BLUE_BOMB_FRAMES[sourceFrame - 2].overlaps(bombX, bombY, 0,
                        targetX, targetY, halfWidth, halfHeight);
            case PLASMA_BOMB_SYMBOL:
                Bounds bounds = plasmaBombBounds(sourceFrame);
                return bounds != null && bounds.overlaps(0, 0, 0, targetX, targetY, halfWidth, halfHeight);
            default:
                return false;
        }
    }

    private static boolean redBombHits(int frame, double x, double y, double targetX, double targetY,
                                       double halfWidth, double halfHeight) {
        if (frame >= 3 && frame <= 35) {
            double left;
            double top;
            double right;
            double bottom;
            if (frame <= 31) {
                // Symbol 1348 shrinks from scale 1 to 0.25 while rising by 32 pixels.
                double progress = (frame - 2) / 29.0;
                double scale = Math.round((1 - 0.75 * progress) * 65536) / 65536.0;
                double shiftY = -Math.round(640 * progress) / 20.0;
                left = x - 6.05 * scale;
                top = y + shiftY - 12.05 * scale;
                right = x + 6 * scale;
                bottom = y + shiftY + 12.1 * scale;
            } else {
                Bounds flash = RED_BOMB_STAGE_FLASHES[frame - 32];
                left = x + flash.centerX - flash.halfWidth;
                top = y + flash.centerY - flash.halfHeight;
                right = x + flash.centerX + flash.halfWidth;
                bottom = y + flash.centerY + flash.halfHeight;
            }
            return targetX + halfWidth >= Math.min(0, left) && targetX - halfWidth <= Math.max(308, right)
                    && targetY + halfHeight >= Math.min(0, top) && targetY - halfHeight <= Math.max(350, bottom);
        }

        Bounds bounds;
        if (frame == 2) {
            bounds = RED_BOMB_FIRST;
        } else if (frame <= 61) {
            bounds = RED_BOMB_PILLAR;
        } else if (frame <= 65) {
            bounds = RED_BOMB_TRANSITION[frame - 62];
        } else if (frame <= 82) {
            bounds = RED_BOMB_RING;
        } else {
            bounds = RED_BOMB_FADE[frame - 83];
        }
        return bounds.overlaps(x, y, 0, targetX, targetY, halfWidth, halfHeight);
    }

    private static Bounds plasmaBombBounds(int frame) {
        if (frame == 2 || frame == 54) return PURPLE_BOMB_FIRST;
        if (frame <= 35) return PURPLE_BOMB_WAVE[frame - 3];
        if (frame >= 55 && frame <= 87) return PURPLE_BOMB_WAVE[frame - 55];
        if (frame == 36) return PURPLE_BOMB_FIRST_END;
        if (frame == 39 || frame == 42) return PURPLE_BOMB_FLASH;
        return frame == 88 ? PURPLE_BOMB_SECOND_END : null;
    }

    static double vulcanTravelX(int lane, double travel) {
        return Math.round(travel * VULCAN_SKEW[lane] * 20 / 65536) / 20.0;
    }

    static double vulcanTravelY(int lane, double travel) {
        return Math.round(-travel * VULCAN_SCALE[lane] * 20 / 65536) / 20.0;
    }

    private static Shot[][] buildVulcan() {
        Shot[][] patterns = new Shot[VULCAN_LANES.length][];
        for (int level = 0; level < patterns.length; level++) {
            patterns[level] = new Shot[VULCAN_LANES[level]];
            for (int lane = 0; lane < patterns[level].length; lane++) {
                boolean twin = lane < VULCAN_UPGRADES[level];
                int symbol = twin ? (lane == 0 ? 1388 : 1392) : 1385;
                double damage = twin ? (lane == 0 ? 10 : 8.5) : 8;
                Bounds bounds = twin ? (lane == 0 ? VULCAN_CENTER_TWIN : VULCAN_ANGLED_TWIN) : VULCAN_SINGLE;
                double angle = Math.toDegrees(Math.atan2(VULCAN_SKEW[lane], VULCAN_SCALE[lane]));
                patterns[level][lane] = new Shot(symbol, 0, twin ? -4 : 4, angle,
                        20, damage, 0, 0, bounds);
            }
        }
        return patterns;
    }

    private static Shot[][] buildLaser() {
        Shot[][] patterns = new Shot[LASER_SHOTS.length][];
        for (int level = 0; level < patterns.length; level++) {
            int variant = LASER_VARIANTS[level];
            patterns[level] = new Shot[LASER_SHOTS[level]];
            for (int lane = 0; lane < patterns[level].length; lane++) {
                patterns[level][lane] = new Shot(LASER_SYMBOLS[variant], 0, 4, 0, 18,
                        LASER_DAMAGE[variant], lane * 2, 0, LASER_BOUNDS[variant]);
            }
        }
        return patterns;
    }

    private static Shot[][] buildNuclear() {
        Shot[][] patterns = new Shot[NUCLEAR_DAMAGE.length][];
        for (int level = 0; level < patterns.length; level++) {
            patterns[level] = new Shot[] { new Shot(NUCLEAR_SYMBOLS[level], 0, 0, 0, 1,
                    NUCLEAR_DAMAGE[level], 0, NUCLEAR_IMPACT_TWIPS[level].length, nuclearFlightBounds(level + 1, 0)) };
        }
        return patterns;
    }

    private static Bounds[][] buildNuclearFlightBounds() {
        Bounds[][] result = new Bounds[NUCLEAR_DAMAGE.length][];
        for (int level = 0; level < result.length; level++) result[level] = new Bounds[level == 3 ? 33 : 32];
        for (int frame = 0; frame < 32; frame++) {
            int firstWidth = NUCLEAR_FLIGHT_HALF_WIDTHS[0][frame];
            result[0][frame] = twipBounds(-firstWidth, -244, firstWidth, 177);
            for (int level = 1; level < 3; level++) {
                int width = NUCLEAR_FLIGHT_HALF_WIDTHS[level][frame];
                result[level][frame] = twipBounds(-width, NUCLEAR_FLIGHT_TOPS[level - 1][frame] - 73, width, 177);
            }
            result[3][frame] = twipBounds(NUCLEAR_MAX_FLIGHT_LEFT[frame], -400,
                    NUCLEAR_MAX_FLIGHT_RIGHT[frame], frame % 2 == 0 ? 317 : 265);
        }
        result[3][32] = twipBounds(NUCLEAR_MAX_FLIGHT_LEFT[31], -400, NUCLEAR_MAX_FLIGHT_RIGHT[31], 317);
        return result;
    }

    private static Bounds[][] buildNuclearImpactBounds() {
        Bounds[][] result = new Bounds[NUCLEAR_IMPACT_TWIPS.length][];
        for (int level = 0; level < result.length; level++) {
            int[][] values = NUCLEAR_IMPACT_TWIPS[level];
            result[level] = new Bounds[values.length];
            for (int frame = 0; frame < values.length; frame++) {
                int[] bounds = values[frame];
                result[level][frame] = twipBounds(-bounds[0], bounds[1], bounds[0], bounds[2]);
            }
        }
        return result;
    }

    private static Bounds twipBounds(int left, int top, int right, int bottom) {
        return new Bounds(left / 20.0, top / 20.0, right / 20.0, bottom / 20.0);
    }

    private static Shot[][] buildHoming() {
        Shot[][] patterns = new Shot[4][];
        for (int level = 0; level < patterns.length; level++) {
            int count = level == 0 ? 2 : (level == 3 ? 8 : 4);
            double[] headings = {-25, 25, level == 3 ? -90 : -45, level == 3 ? 90 : 45};
            patterns[level] = new Shot[count];
            Bounds bounds = HOMING_FLIGHT[level].collisionBounds(0);
            for (int slot = 0; slot < count; slot++) {
                patterns[level][slot] = new Shot(45, 0, 0, headings[slot % 4], 0, 6,
                        slot >= 4 ? HOMING_SECOND_WAVE_DELAY : 0, 0, bounds);
            }
        }
        return patterns;
    }

    private static PlasmaPattern[] buildPlasma() {
        PlasmaPattern[] patterns = new PlasmaPattern[PLASMA_SEGMENTS.length];
        for (int level = 0; level < patterns.length; level++) {
            patterns[level] = new PlasmaPattern(level + 1, PLASMA_SEGMENTS[level],
                    PLASMA_DAMAGE[level], PLASMA_DAMAGE_FLOOR[level]);
        }
        return patterns;
    }

    public static final class Shot {
        private final int symbolId;
        private final double offsetX;
        private final double offsetY;
        private final double rotation;
        private final double speed;
        private final double damage;
        private final int delayTicks;
        private final int impactTicks;
        private final Bounds bounds;

        private Shot(int symbolId, double offsetX, double offsetY, double rotation, double speed,
                     double damage, int delayTicks, int impactTicks, Bounds bounds) {
            this.symbolId = symbolId;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.rotation = rotation;
            this.speed = speed;
            this.damage = damage;
            this.delayTicks = delayTicks;
            this.impactTicks = impactTicks;
            this.bounds = bounds;
        }

        public int symbolId() { return symbolId; }
        public double offsetX() { return offsetX; }
        public double offsetY() { return offsetY; }
        public double rotation() { return rotation; }
        public double speed() { return speed; }
        public double damage() { return damage; }
        public int delayTicks() { return delayTicks; }
        public int impactTicks() { return impactTicks; }
        public Bounds bounds() { return bounds; }
    }

    public static final class Bounds {
        private final double centerX;
        private final double centerY;
        private final double halfWidth;
        private final double halfHeight;

        Bounds(double minX, double minY, double maxX, double maxY) {
            centerX = (minX + maxX) / 2;
            centerY = (minY + maxY) / 2;
            halfWidth = (maxX - minX) / 2;
            halfHeight = (maxY - minY) / 2;
        }

        double centerX() { return centerX; }
        double centerY() { return centerY; }
        double halfWidth() { return halfWidth; }
        double halfHeight() { return halfHeight; }

        Bounds rotated(double radians) {
            double s = Math.sin(radians);
            double c = Math.cos(radians);
            return transformed(c, -s, s, c);
        }

        Bounds transformed(double xx, double xy, double yx, double yy) {
            double cx = xx * centerX + xy * centerY;
            double cy = yx * centerX + yy * centerY;
            double hw = Math.abs(xx) * halfWidth + Math.abs(xy) * halfHeight;
            double hh = Math.abs(yx) * halfWidth + Math.abs(yy) * halfHeight;
            return new Bounds(cx - hw, cy - hh, cx + hw, cy + hh);
        }

        boolean overlaps(double x, double y, double targetX, double targetY, Bounds target) {
            return Math.abs(x + centerX - targetX - target.centerX) <= halfWidth + target.halfWidth
                    && Math.abs(y + centerY - targetY - target.centerY) <= halfHeight + target.halfHeight;
        }

        public boolean overlaps(double x, double y, double rotation, double targetX, double targetY,
                                double targetHalfWidth, double targetHalfHeight) {
            return overlaps(x, y, rotation, targetX, targetY, targetHalfWidth, targetHalfHeight, false);
        }

        public boolean overlapsInTwips(double x, double y, double rotation, double targetX, double targetY,
                                double targetHalfWidth, double targetHalfHeight) {
            return overlaps(x, y, rotation, targetX, targetY, targetHalfWidth, targetHalfHeight, true);
        }

        private boolean overlaps(double x, double y, double rotation, double targetX, double targetY,
                                 double targetHalfWidth, double targetHalfHeight, boolean useTwips) {
            double radians = Math.toRadians(rotation);
            double sine = Math.sin(radians);
            double cosine = Math.cos(radians);
            double rotatedCenterX = x + centerX * cosine - centerY * sine;
            double rotatedCenterY = y + centerX * sine + centerY * cosine;
            double rotatedWidth = halfWidth * Math.abs(cosine) + halfHeight * Math.abs(sine);
            double rotatedHeight = halfWidth * Math.abs(sine) + halfHeight * Math.abs(cosine);
            if (useTwips) {
                // The AVM1 object hit test includes touching edges of the occupied bounds.
                return axisOverlapsInTwips(rotatedCenterX, rotatedWidth, targetX, targetHalfWidth)
                        && axisOverlapsInTwips(rotatedCenterY, rotatedHeight, targetY, targetHalfHeight);
            }
            return Math.abs(targetX - rotatedCenterX) <= targetHalfWidth + rotatedWidth
                    && Math.abs(targetY - rotatedCenterY) <= targetHalfHeight + rotatedHeight;
        }

        private static boolean axisOverlapsInTwips(double center, double radius, double target, double targetRadius) {
            return Math.round((center - radius) * 20) <= Math.round((target + targetRadius) * 20)
                    && Math.round((target - targetRadius) * 20) <= Math.round((center + radius) * 20);
        }
    }

    public static final class HomingFlight {
        private final double thrust;
        private final double damping;
        private final double turnDegrees;
        private final int firstSteeringFrame;
        private final int lastRetargetFrame;
        private final int firstRetargetFilterFrame;
        private final int retargetCone;
        private final boolean checksRetargetRange;
        private final int minX;
        private final int maxX;
        private final int minY;
        private final double visualScaleX;
        private final double visualScaleY;
        private final double visualOffsetX;

        private HomingFlight(double thrust, double damping, double turnDegrees, int firstSteeringFrame,
                             int lastRetargetFrame, int firstRetargetFilterFrame, int retargetCone,
                             boolean checksRetargetRange, int minX, int maxX, int minY,
                             double visualScaleX, double visualScaleY, double visualOffsetX) {
            this.thrust = thrust;
            this.damping = damping;
            this.turnDegrees = turnDegrees;
            this.firstSteeringFrame = firstSteeringFrame;
            this.lastRetargetFrame = lastRetargetFrame;
            this.firstRetargetFilterFrame = firstRetargetFilterFrame;
            this.retargetCone = retargetCone;
            this.checksRetargetRange = checksRetargetRange;
            this.minX = minX;
            this.maxX = maxX;
            this.minY = minY;
            this.visualScaleX = visualScaleX;
            this.visualScaleY = visualScaleY;
            this.visualOffsetX = visualOffsetX;
        }

        public double thrust() { return thrust; }
        public double damping() { return damping; }
        public double turnDegrees() { return turnDegrees; }
        public boolean canSteer(int frame) { return frame >= firstSteeringFrame && frame <= 63; }
        public boolean canRetarget(int frame) { return canSteer(frame) && frame <= lastRetargetFrame; }
        boolean outside(double x, double y, double top, double bottom) {
            return x < minX || x > maxX || y < top + minY || y > bottom;
        }
        public double visualScaleX() { return visualScaleX; }
        public double visualScaleY() { return visualScaleY; }
        public double visualOffsetX() { return visualOffsetX; }

        public Bounds collisionBounds(double rotation) {
            // Shape 45's edges are -160..159 and -200..200 twips. Sprites 1432–1435
            // rotate each level's child matrix, rounding its translation before its shape points.
            double angle = Math.toRadians(rotation);
            float cosine = (float) Math.cos(angle);
            float sine = (float) Math.sin(angle);
            float scaleX = (float) visualScaleX;
            float scaleY = (float) visualScaleY;
            int offset = (int) Math.round(visualOffsetX * 20);
            double x = Math.rint(cosine * offset);
            double y = Math.rint(sine * offset);
            float xx = cosine * scaleX;
            float yx = sine * scaleX;
            float xRadius = Math.abs(sine * scaleY * 200);
            float yRadius = Math.abs(cosine * scaleY * 200);
            return new Bounds(
                    (x + Math.rint(Math.min(-160 * xx, 159 * xx) - xRadius)) / 20,
                    (y + Math.rint(Math.min(-160 * yx, 159 * yx) - yRadius)) / 20,
                    (x + Math.rint(Math.max(-160 * xx, 159 * xx) + xRadius)) / 20,
                    (y + Math.rint(Math.max(-160 * yx, 159 * yx) + yRadius)) / 20);
        }

        public double steer(double rotation, double x, double y, double targetX, double targetY) {
            double bearing = normalize(targetBearing(x, y, targetX, targetY));
            double facing = normalize(rotation);
            double snapDegrees = turnDegrees / 2;
            if (facing > bearing - snapDegrees && facing < bearing + snapDegrees) return bearing;
            // AVM1 takes the positive turn when a coincident target leaves the bearing undefined.
            return normalize(facing + (normalize(bearing - facing) > 180 ? -turnDegrees : turnDegrees));
        }

        boolean rejectsTarget(int frame, double rotation, double x, double y, double targetX, double targetY) {
            if (frame < firstRetargetFilterFrame) return false;
            // Sprite 1433 compares the candidate's X and Y with the missile's Y for these range checks.
            if (checksRetargetRange && (y - targetX > 100 || y - targetY > 100)) return true;
            double angle = normalize(targetBearing(x, y, targetX, targetY) - rotation);
            return angle > retargetCone && angle < 360 - retargetCone;
        }

        private static double targetBearing(double x, double y, double targetX, double targetY) {
            double degrees = Math.toDegrees(Math.atan((x - targetX) / (targetY - y)));
            return targetY < y ? degrees : degrees + 180;
        }

        private static double normalize(double degrees) {
            degrees %= 360;
            return degrees < 0 ? degrees + 360 : degrees;
        }
    }

    public static final class PlasmaPattern {
        private final int level;
        private final int segments;
        private final int numerator;
        private final double minimumDamage;

        private PlasmaPattern(int level, int segments, int numerator, double minimumDamage) {
            this.level = level;
            this.segments = segments;
            this.numerator = numerator;
            this.minimumDamage = minimumDamage;
        }

        public int segments() { return segments; }
        public int layers() { return level < 4 ? 2 : 3; }
        public int steeringStep() { return PLASMA_STEERING_STEPS[level - 1]; }
        public int steeringLimit() { return PLASMA_STEERING_LIMITS[level - 1]; }
        public double damage(int targetCount) { return Math.max(minimumDamage, numerator / (targetCount + 2.0)); }
        public double width(int layer) { return level * (layer == layers() - 1 ? 1 : (3 - layer)); }
        public int color(int layer, boolean bright) {
            int index = layer == layers() - 1 ? 2 : layer;
            return PLASMA_PALETTES[bright ? 1 : 0][index];
        }
        public double opacity(int layer, boolean locked) {
            if (layers() == 3 && layer == 1) return locked ? 0.5 : 1;
            return 0.75;
        }
        public int firstControlShift() { return level < 4 ? 8 : 16; }
    }
}
