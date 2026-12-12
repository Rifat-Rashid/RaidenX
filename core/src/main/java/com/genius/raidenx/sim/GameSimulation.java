package com.genius.raidenx.sim;

import com.genius.raidenx.sim.WeaponPatterns.Bounds;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Random;

/** The game's stage coordinates have their origin at the upper left. Each tick is 1/60 s. */
public final class GameSimulation {
    public static final int WIDTH = 300;
    public static final int HEIGHT = 350;
    public static final int TICKS_PER_SECOND = 60;

    private static final int LAUNCH_END = 217;
    private static final int DEATH_TICKS = 91;
    private static final int SHIP_BLAST_START_AGE = 11;
    private static final Bounds FIGHTER_HULL = new Bounds(-11, -16.95, 11, 17);
    private static final int FLY3_LEAVE_FRAME = 61;
    private static final int FLY3_DIVE_FRAME = 62;
    private static final int RESPAWN_FLIGHT = 18;
    private static final int RESPAWN_INVULNERABILITY = 90;
    private static final int ENEMY_SHOT_LIMIT = 12;
    // Sprites 1462 and 1464 both set syncNoMultiple with outPoint 2928 at 44.1 kHz.
    private static final int PLASMA_SOUND_TICKS = (2928 * TICKS_PER_SECOND + 44100 - 1) / 44100;
    private static final int ASTEROID_DEFEAT_FRAME = 6;
    private static final int ASTEROID_BURST_FRAME = 7;
    private static final int ASTEROID_REMOVE_FRAME = 17;
    // Initial-frame callbacks run newest attachment first. Nested placements reached together initialize in reverse order.
    private static final Comparator<Enemy> DAMAGE_CALLBACK_ORDER = Comparator.comparingInt((Enemy enemy) -> enemy.damageCallbackTick)
            .reversed().thenComparingInt(enemy -> enemy.type == EnemyType.BOX3 || enemy.type == EnemyType.STUMP
                    || enemy.type == EnemyType.ASTEROID ? -enemy.id : enemy.id);
    private static final Comparator<ProjectileContact> WEAPON_SLOT_ORDER = Comparator
            .comparingInt((ProjectileContact hit) -> isPrimaryProjectile(hit.shot.type) ? 0 : 1)
            .thenComparingInt(hit -> hit.shot.vulcanLane).thenComparingInt(hit -> hit.shot.group);
    private static final int SATELLITE_DETECTOR_FRAME = 11;
    private static final int[] BOSS1A_CHARGE_FRAMES = {21, 41, 81, 101, 181, 201, 281, 301, 450, 470};
    private static final int[] BOSS1B_CHARGE_FRAMES = {21, 41, 81, 101, 243, 263, 343, 363, 443, 463, 545, 565};
    private static final int[] DESERT_BOSS_VOLLEY_ANGLES = {252, 72, 342, 162};
    private static final int FAIRY_DEPARTURE_LAST_FRAME = 72;
    private static final int FAIRY_RETURN_LAST_FRAME = 95;
    private static final int FAIRY_FIRST_DROP_FRAME = 51;
    private static final int FAIRY_DROP_INTERVAL = 6;
    private static final double[] FAIRY_DROP_Y = {111.3, 108.7, 104.25, 97.85, 89.5};
    private static final double SHIP_COLLISION_RADIUS = 2;
    private static final double FLYER_Y_SCALE = 65229.0 / 65536;
    private static final Bounds FLYER_COLLIDER =
            CombatHitboxes.body(EnemyType.FLY.symbolId()).transformed(1, 0, 0, FLYER_Y_SCALE);
    private static final double FACTORY_SCROLL_END = StageFiveTimeline.SCROLL_END + HEIGHT;
    private static final double FACTORY_INTERIOR_START = StageFiveTimeline.SCROLL_END - 200;
    private static final double FACTORY_ESCAPE_NEGATIVE_STEP = 34 / 20.0;
    private static final double FACTORY_ESCAPE_POSITIVE_STEP = 32 / 20.0;
    private static final double POSITIVE_BACKDROP_STEP = 16 / 20.0;
    private static final double ASTEROID_SCROLL_END = -StageSixTimeline.BACKDROP_START_Y + HEIGHT;
    private static final int RESULTS_READY_FRAME = 228;
    // DefineSprite 1674 follows the 546,469 samples at 11,025 Hz of sound 1072.
    private static final int TAKEOFF_SAMPLE_COUNT = 546469;
    private static final int TAKEOFF_SAMPLE_RATE = 11025;
    private static final int TAKEOFF_AUDIO_FRAMES = 1485;
    private static final int TAKEOFF_AUDIO_TICKS =
            (TAKEOFF_SAMPLE_COUNT * TICKS_PER_SECOND + TAKEOFF_SAMPLE_RATE - 1) / TAKEOFF_SAMPLE_RATE;
    // Frame 1486 counts its first visible tick toward the 61-tick exit gate.
    private static final int TAKEOFF_END_TICKS = 60;
    private static final int ASTEROID_CONTROLS_TICK = 31;

    // DefineSprite 1819 follows the 531,693 samples at 11,025 Hz of sound 1071.
    private static final int ENDING_SAMPLE_COUNT = 531693;
    private static final int ENDING_SAMPLE_RATE = 11025;
    private static final int ENDING_AUDIO_FRAMES = 1427;
    private static final int ENDING_POSTLUDE_FRAME = 1428;
    private static final int ENDING_BONUS_PLACEMENT = 410;
    private static final int ENDING_BONUS_SOUND_FRAME = 140;
    private static final int ENDING_BONUS_AWARD_FRAME = 175;
    private static final int ENDING_BONUS_LAST_FRAME = 243;

    public enum Phase { READY, LAUNCHING, PLAYING, TAKEOFF, GAME_OVER, STAGE_CLEAR, ENDING }

    public enum Difficulty {
        EASY(0.5, 4), NORMAL(1, 4.5), HARD(2, 5);

        private final double scale;
        private final double bulletSpeed;

        Difficulty(double scale, double bulletSpeed) {
            this.scale = scale;
            this.bulletSpeed = bulletSpeed;
        }

        public double scale() { return scale; }
        public double steering() { return 10 - (Math.floor(scale / 2) + 5); }
        public double bulletSpeed() { return bulletSpeed; }
    }

    public enum EnemyType {
        FLY(169, -17, 0, 150, 7, 136, StageOneMotion.FLY),
        FLY2(170, -17, 0, 150, 7, 136, StageOneMotion.FLY2),
        SATELLITE(190, -32, 160, 1280, 19, 481, StageOneMotion.SATELLITE),
        SATELLITE1(191, -32, 160, 1280, 19, 481, StageOneMotion.SATELLITE1),
        TANK(198, -16, 30, 240, 12, 181, StageOneMotion.TANK),
        TANK2(203, Double.NaN, 30, 240, 12, 181, StageOneMotion.TANK2),
        TANK3(206, -16, 30, 240, 12, 0, null),
        TANK4(209, -14, 30, 240, 12, 0, null),
        BOX(149, -14, 0, 300, 12, 0, null),
        CONTAINER(162, -12, 0, 300, 14, 0, null),
        GTANK(179, -18, 40, 320, 13, 0, null),
        TTANK(216, -22, 50, 400, 15, 0, null),
        BOMBER(111, -27, 75, 600, 20, 331, StageOneMotion.BOMBER),
        MAGIC_BUSH(183, -21, 625, 5000, 15, 0, null),
        BOSS1A(142, 100, 2500, 20000, 32, 0, StageOneMotion.BOSS1A),
        BOSS1B(319, 100, 2500, 20000, 32, 0, StageOneMotion.BOSS1B),
        BOX2(321, 288, 0, 300, 12, 0, null),
        VULTURE_LEFT(546, Double.NaN, 0, 180, 7, 0, StageTwoMotion.VULTURE_LEFT),
        VULTURE_RIGHT(586, Double.NaN, 0, 180, 7, 0, StageTwoMotion.VULTURE_RIGHT),
        AIRSHIP(556, -32, 480, 3840, 36, 481, StageTwoMotion.AIRSHIP),
        RTANK(566, Double.NaN, 30, 240, 14, 0, StageTwoMotion.RTANK),
        TURRET(574, -60, 1200, 8000, 18, 0, StageTwoMotion.TURRET),
        FPLANE(582, -20, 0, 180, 7, 46, StageTwoMotion.FPLANE),
        TURRET2(584, -60, 1200, 8000, 18, 0, StageTwoMotion.TURRET2),
        TANK2Z(585, Double.NaN, 30, 240, 12, 181, StageTwoMotion.TANK2Z),
        CAR(588, 170, 40, 10000, 9, 0, null),
        BOSS2(598, -56, 6000, 48000, 39, 0, StageTwoMotion.BOSS2),
        BOX3(750, 24, 0, 300, 12, 0, null),
        PLANE_APPEAR(603, Double.NaN, 0, 0, 0, 0, null),
        FPLANE2(583, Double.NaN, 0, 180, 7, 46, StageTwoMotion.FPLANE),
        TGROUP(608, -58, 120, 960, 21, 0, StageThreeMotion.TGROUP),
        MTANK(621, -10, 40, 320, 12, 0, StageThreeMotion.MTANK),
        TRACTOR(627, -32, 200, 1600, 19, 0, StageThreeMotion.TRACTOR),
        MOZ(633, -32, 300, 2400, 20, 481, StageThreeMotion.MOZ),
        FLY3(634, -17, 0, 180, 7, 0, StageThreeMotion.FLY3),
        STRUC(639, -12, 70, 560, 17, 0, StageThreeMotion.STRUC),
        FLY_GENERATOR(649, 0, 0, 0, 0, 0, null),
        BOSS3(658, -160, 2500, 20000, 44, 0, null),
        SUBMARINE(708, -36, 400, 3200, 29, 0, StageThreeMotion.SUBMARINE),
        WTANK(713, -16, 30, 240, 12, 181, StageThreeMotion.WTANK),
        WTANK2(718, Double.NaN, 30, 240, 12, 181, StageThreeMotion.WTANK2),
        WTANK2Z(723, Double.NaN, 30, 240, 12, 181, StageThreeMotion.WTANK2Z),
        WTANK3(726, -16, 30, 240, 12, 0, StageThreeMotion.WTANK3),
        WTANK4(731, -14, 30, 240, 12, 0, StageThreeMotion.WTANK4),
        WTANK5(736, 378, 30, 240, 12, 181, StageThreeMotion.WTANK5),
        BOAT(744, -38, 100, 800, 16, 0, StageThreeMotion.BOAT),
        BOX4(1027, -14, 0, 300, 12, 0, null),
        KAMI(685, -26, 15, 120, 7, 62, StageFourMotion.KAMI),
        SUPPLY(690, -28, 150, 1200, 16, 0, null),
        FV(698, -28, 180, 1440, 19, 481, StageFourMotion.FV),
        CANNON(703, -23, 150, 960, 14, 0, StageFourMotion.CANNON),
        PLATFORM(749, -48, 450, 3600, 25, 0, StageFourMotion.PLATFORM),
        BOSS4A(756, -35, 2500, 20000, 40, 0, StageFourMotion.BOSS4A),
        PILLAR(761, -10, 40, 320, 12, 0, StageFourMotion.PILLAR),
        BOSS4B(768, -28, 4500, 3600, 36, 0, StageFourMotion.BOSS4B),
        ENGINE(773, -23, 800, 6400, 18, 0, StageFourMotion.ENGINE),
        STUMP(778, -13, 80, 640, 11, 0, null),
        LIFT2(23, Double.NaN, 140, 1120, 15, 0, StageFiveMotion.LIFT2),
        LIFT(779, 368, 140, 1120, 15, 0, StageFiveMotion.LIFT),
        BOSS5A(790, -116, 2500, 20000, 45, 0, StageFiveMotion.BOSS5A),
        BOSS5B(797, Double.NaN, 3000, 24000, 39, 0, StageFiveMotion.BOSS5B),
        TRACTOR2(798, -27, 200, 1600, 19, 0, StageFiveMotion.TRACTOR2),
        FLY4(803, -17, 0, 210, 7, 0, StageFiveMotion.FLY4),
        BOSS5C(810, Double.NaN, 6000, 48000, 33, 0, StageFiveMotion.BOSS5C),
        LASERJET(816, -22, 240, 1920, 22, 0, StageFiveMotion.LASERJET),
        EMERALD(835, -27, 0, 0, 6, 0, null),
        SPIRAL_RIGHT(840, Double.NaN, 0, 240, 7, 47, StageSixMotion.SPIRAL_RIGHT),
        SPIRAL_RIGHT_TOP(841, 32, 0, 240, 7, 47, StageSixMotion.SPIRAL_RIGHT_TOP),
        SPIRAL_LEFT(842, Double.NaN, 0, 240, 7, 47, StageSixMotion.SPIRAL_LEFT),
        SPIRAL_LEFT_TOP(843, 32, 0, 240, 7, 47, StageSixMotion.SPIRAL_LEFT_TOP),
        ETANK(855, -21, 200, 1600, 17, 0, null),
        ASTEROID_BASE(862, -64, 280, 2240, 30, 0, null),
        RUBY6(868, -28, 800, 5000, 17, 0, null),
        BOSS6(887, 480, 7000, 56000, 39, 0, StageSixMotion.BOSS6),
        MOZ2(888, -32, 300, 2400, 20, 481, StageSixMotion.MOZ2),
        BTANK(898, -32, 640, 5120, 24, 0, null),
        UTANK(905, Double.NaN, 80, 640, 13, 0, StageSevenMotion.UTANK),
        ASTEROID(907, -27, 0, 0, 6, 0, null),
        COPTER(924, -35, 100, 800, 19, 0, StageSevenMotion.COPTER),
        ROCKET(930, -30, 200, 1600, 19, 481, StageSevenMotion.ROCKET),
        GLIDER(936, -14, 0, 240, 8, 0, StageSevenMotion.GLIDER),
        SPACESHIP(941, -168, 1500, 12000, 44, 0, StageSevenMotion.SPACESHIP),
        SPACESHIP2(947, -62, 1200, 9600, 41, 0, StageSevenMotion.SPACESHIP2),
        SUBMTANK(949, Double.NaN, 40, 320, 12, 0, StageSevenMotion.SUBMTANK),
        BOSS7(960, -172, 6000, 48000, 41, 0, StageSevenMotion.BOSS7),
        CENTRY2(979, -24, 500, 4000, 22, 723, StageSevenMotion.CENTRY2),
        BOMBER2(981, -27, 150, 1200, 23, 331, StageSevenMotion.BOMBER2),
        CENTRY(916, -24, 500, 4000, 22, 723, StageEightMotion.CENTRY),
        STANK(965, -30, 320, 2560, 36, 184, null),
        FLY5(966, -17, 0, 240, 7, 0, null),
        RUBY8(972, 175, 15000, 120000, 20, 110, StageEightMotion.RUBY8),
        CRYSTAL(973, -27, 0, 0, 6, 0, null),
        BOSS8(986, -55, 2000, 16000, 26, 0, null),
        BOSS8B(991, Double.NaN, 3000, 24000, 27, 0, null),
        BOSS8C(994, Double.NaN, 10000, 80000, 32, 0, null),
        DIAMOND(999, -30, 800, 6400, 18, 0, null),
        DIAMOND2(1004, Double.NaN, 200, 1600, 13, 0, null),
        RTANK2(1006, 0, 30, 240, 14, 0, StageEightMotion.RTANK2);

        private final int symbolId;
        private final double initialY;
        private final int hp;
        private final int points;
        private final int radius;
        private final int lastFrame;
        private final short[] movement;

        EnemyType(int symbolId, double initialY, int hp, int points, int radius,
                  int lastFrame, short[] movement) {
            this.symbolId = symbolId;
            this.initialY = initialY;
            this.hp = hp;
            this.points = points;
            this.radius = radius;
            this.lastFrame = lastFrame;
            this.movement = movement;
        }

        public int symbolId() { return symbolId; }

        private boolean randomX() {
            return this == FLY || this == FLY2 || this == FLY3 || this == MOZ || this == KAMI
                    || satellite() || this == FLY4
                    || this == ROCKET || this == GLIDER || this == FLY5;
        }

        private boolean satellite() {
            return this == SATELLITE || this == SATELLITE1;
        }

        private boolean ground() {
            switch (this) {
                case TANK: case TANK2: case TANK3: case TANK4: case BOX:
                case CONTAINER: case GTANK: case TTANK: case MAGIC_BUSH: case BOX2:
                case TANK2Z: case TURRET: case TURRET2: case RTANK: case CAR: case BOX3:
                case TGROUP: case MTANK: case TRACTOR: case STRUC: case SUBMARINE:
                case WTANK: case WTANK2: case WTANK2Z: case WTANK3: case WTANK4: case WTANK5:
                case BOAT: case BOX4:
                case SUPPLY: case CANNON: case PLATFORM: case PILLAR: case BOSS4A: case BOSS4B:
                case ENGINE: case STUMP: case LIFT: case LIFT2: case TRACTOR2: case BOSS5A:
                case ETANK: case ASTEROID_BASE: case RUBY6: case BTANK:
                case UTANK: case SPACESHIP: case SPACESHIP2: case SUBMTANK: case BOSS7:
                case STANK: case RUBY8: case DIAMOND: case DIAMOND2: case RTANK2:
                case BOSS8: case BOSS8B: case BOSS8C:
                    return true;
                default:
                    return false;
            }
        }

        private boolean meteor() { return this == EMERALD || this == ASTEROID || this == CRYSTAL; }

        private boolean hqBoss() { return this == BOSS8 || this == BOSS8B || this == BOSS8C; }

        private boolean spiral() {
            return this == SPIRAL_RIGHT || this == SPIRAL_RIGHT_TOP || this == SPIRAL_LEFT || this == SPIRAL_LEFT_TOP;
        }

        private boolean interactive() { return this != FLY_GENERATOR && this != PLANE_APPEAR; }
    }

    public enum ProjectileType { VULCAN, LASER, NUCLEAR, HOMING, ENEMY }

    public enum BombType {
        RED(1355), BLUE(1358), PURPLE(1361);

        private static final int RESET_FRAME = 92;
        private final int symbolId;

        BombType(int symbolId) { this.symbolId = symbolId; }

        private static BombType forGun(WeaponInventory.Primary gun) {
            switch (gun) {
                case LASER: return BLUE;
                case PLASMA: return PURPLE;
                default: return RED;
            }
        }

        private double damage(int frame) {
            switch (this) {
                // The detector reads the previous damage on the frames that change it.
                case BLUE: return frame >= 72 ? 5 : frame >= 32 ? 3 : 0.5;
                case PURPLE: return 4;
                // Enemy callbacks on red frame 33 still read the previous damage.
                default: return frame >= 34 ? 2 : 0.5;
            }
        }
    }

    public static final class Bomb {
        private final BombType type;
        private double x;
        private double y;
        private int frame = 1;
        private int shakeBaseX;

        private Bomb(BombType type, double x, double y) {
            this.type = type;
            this.x = type == BombType.PURPLE ? 120 : x;
            this.y = type == BombType.PURPLE ? 175 : y;
        }

        public BombType type() { return type; }
        public double x() { return x; }
        public double y() { return y; }
        public int frame() { return frame; }

        private int nominalShakeX() {
            // Sprite 1355 offsets the root by two units on frame 3 and resets it on frame 32.
            if (type != BombType.RED || frame < 3 || frame >= 32) return 0;
            return (frame & 1) == 1 ? 2 : -2;
        }

        private boolean hits(double targetX, double targetY, double radius) {
            return WeaponPatterns.bombHits(type.symbolId, frame, x, y, targetX, targetY, radius);
        }

        private boolean hits(double targetX, double targetY, Bounds bounds) {
            return WeaponPatterns.bombHits(type.symbolId, frame, x, y, targetX + bounds.centerX(),
                    targetY + bounds.centerY(), bounds.halfWidth(), bounds.halfHeight());
        }
    }

    public enum PickupType {
        MEDAL(274, "274", 500), RARE_MEDAL(274, "274-rare", 3000),
        BONUS_MEDAL(274, "274-bonus", 25000), RUBY(307, "307", 0),
        EXTRA_CREDIT(874, "874", 0), VULCAN(296, "296", 0), LASER(296, "296-laser", 0),
        PLASMA(296, "296-plasma", 0), NUCLEAR(299, "299", 0), HOMING(299, "299-alt", 0),
        BOMB_STOCK(278, "278", 0), FULL_POWER(305, "305", 0), FAIRY(1452, "1452", 0);

        private final int symbolId;
        private final String assetName;
        private final int points;

        PickupType(int symbolId, String assetName, int points) {
            this.symbolId = symbolId;
            this.assetName = assetName;
            this.points = points;
        }

        public int symbolId() { return symbolId; }
        public String assetName() { return assetName; }

        private boolean isPrimaryUpgrade() { return symbolId == 296; }
        private boolean isSecondaryUpgrade() { return symbolId == 299; }
        private boolean steers() { return isPrimaryUpgrade() || isSecondaryUpgrade() || this == FULL_POWER; }
    }

    public enum Event {
        LAUNCH, FIRE, VULCAN_HIT, VULCAN_BLAST, LASER_FIRE, LASER_HIT, NUCLEAR_HIT, HOMING_HIT,
        PLASMA_ACTIVE, PLASMA_LOCK, PLASMA_HIT_SOUND,
        BOMB, ENEMY_FIRE, ENEMY_VOLLEY, BOSS1_CHARGE, BOSS1_TURN, BOSS1_RETURN,
        BASALT_SWARM, BASALT_SWARM_TRANSITION, BASALT_BURST, BASALT_ENEMY_SHOT,
        FACTORY_WARNING, FACTORY_TAKEOFF, FACTORY_AIR_LAUNCH, FACTORY_FINAL_TRANSITION, FACTORY_SHOT, FACTORY_FUEL,
        ASTEROID_ENGAGE, ASTEROID_BLAST, ASTEROID_SHOT,
        BATTLESHIP_DEPLOY, BATTLESHIP_BLAST, BATTLESHIP_SHOT,
        HQ_BLAST, HQ_TRANSITION, HQ_LARGE_BLAST, HQ_SHOT, HQ_SUPPORT_SHOT,
        ROCKY_OPENING_VOLLEY, ROCKY_ENEMY_SHOT, ENEMY_DESTROYED, PICKUP, SHIP_DESTROYED, SHIP_DEATH_CONTROL_CLOSED, RESPAWN,
        GAME_OVER, STAGE_CLEAR, RESULTS_REVEAL, RESULTS_ROW, RESULTS_COUNT, RESULTS_TRANSFER, RESULTS_READY,
        ENDING_BONUS_SOUND, ENDING_BONUS
    }

    public static final class Input {
        public static final Input NONE = new Input(false, false, false, false, false, false);
        private final boolean up;
        private final boolean down;
        private final boolean left;
        private final boolean right;
        private final boolean fire;
        private final boolean bomb;

        public Input(boolean up, boolean down, boolean left, boolean right, boolean fire, boolean bomb) {
            this.up = up;
            this.down = down;
            this.left = left;
            this.right = right;
            this.fire = fire;
            this.bomb = bomb;
        }

        public boolean up() { return up; }
        public boolean down() { return down; }
        public boolean left() { return left; }
        public boolean right() { return right; }
        public boolean fire() { return fire; }
        public boolean bomb() { return bomb; }
    }

    public static final class Enemy {
        private final ContactBounds detector = new ContactBounds();
        private long detectorPass = -1;

        private ContactBounds detector(long pass) {
            if (detectorPass != pass) {
                Bounds b = weaponBounds();
                if (b == null) {
                    double radius = collisionRadius();
                    detector.set(x, y, radius, radius, false);
                } else {
                    detector.set(damageX() + b.centerX(), damageY() + b.centerY(),
                            b.halfWidth(), b.halfHeight(), true);
                }
                detectorPass = pass;
            }
            return detector;
        }

        private final int id;
        private final EnemyType type;
        private final BasaltCityBoss basalt;
        private final NuclearFactoryBoss factory;
        private final RockyHarbourBoss rocky;
        private final AsteroidBeltBoss asteroid;
        private final DreadBattleshipBoss battleship;
        private final RaidenHqBoss hqBoss;
        private final RaidenHqTank hqTank;
        private final RaidenHqDiamond hqDiamond;
        private FlyerBank flyerBank;
        private double originX;
        private double originY;
        private double x;
        private double y;
        private double hp;
        private double rotation;
        private double turn;
        private double desertRightGunAngle;
        private double horizontalSpeed;
        private double diveSpeed;
        private double diveX;
        private double diveY;
        private boolean shootsOnEntry;
        private boolean damagedAppearance;
        private int desertDamageAge = -1;
        private int meteorWidth;
        private int asteroidSpawnTick;
        private int asteroidHitTicks;
        private int asteroidDefeatFrame;
        private boolean asteroidGone;
        private double asteroidContactX;
        private double asteroidContactY;
        private int attackTicks;
        private int repeatTicks;
        private double dropInterval = 600;
        private int dropTicks;
        private int age;
        private int frame = 1;
        private int positionFrame = 1;
        private int satelliteDetectorTick;
        private int satelliteSmokeAge = -1;
        private int tankHitTicks;
        private int walkerHitTicks;
        private int walkerDamageAge = -1;
        private boolean tankMuzzleFlash;
        private boolean tankMuzzlePending;
        private int damageCallbackTick;
        private double boxDetectorY;
        private double tankCachedY;
        private boolean pendingTimelineDeath;
        private int flyerAwardTick = -1;
        private double fly3ContactX;
        private double fly3ContactY;
        private boolean lethalContact;
        private boolean removed;

        private Enemy(int id, EnemyType type, double x, double y, double difficulty) {
            this.id = id;
            this.type = type;
            this.basalt = type == EnemyType.BOSS2 ? new BasaltCityBoss() : null;
            this.factory = NuclearFactoryBoss.matches(type) ? new NuclearFactoryBoss(type) : null;
            this.rocky = type == EnemyType.BOSS3 ? new RockyHarbourBoss() : null;
            this.asteroid = type == EnemyType.BOSS6 ? new AsteroidBeltBoss() : null;
            this.battleship = type == EnemyType.BOSS7 ? new DreadBattleshipBoss() : null;
            this.hqBoss = type.hqBoss() ? new RaidenHqBoss(type) : null;
            this.hqTank = type == EnemyType.RTANK2 ? new RaidenHqTank() : null;
            this.hqDiamond = type == EnemyType.DIAMOND || type == EnemyType.DIAMOND2
                    ? new RaidenHqDiamond(type == EnemyType.DIAMOND2) : null;
            this.originX = x;
            this.originY = y;
            this.x = x;
            this.y = basalt == null ? y : y * CombatHitboxes.BOSS2_STAGE_Y_SCALE;
            this.boxDetectorY = y;
            if (type == EnemyType.TANK || type == EnemyType.TANK4) rotation = 180;
            tankCachedY = y;
            if (factory != null) {
                factory.cachedX = x;
                factory.cachedY = y;
                this.y = y * NuclearFactoryBoss.STAGE_Y_SCALE;
            }
            if (asteroid != null) {
                asteroid.cachedX = x;
                asteroid.cachedY = y;
                this.y = y * AsteroidBeltBoss.STAGE_Y_SCALE;
            }
            if (battleship != null) {
                battleship.cachedX = x;
                battleship.cachedY = y;
                this.y = y * DreadBattleshipBoss.STAGE_Y_SCALE;
            }
            if (hqBoss != null) {
                hqBoss.cachedX = x;
                hqBoss.cachedY = y;
                this.y = y * RaidenHqBoss.STAGE_Y_SCALE;
            }
            this.hp = type.hp * difficulty;
        }

        public int id() { return id; }
        public EnemyType type() { return type; }
        public double x() { return x; }
        public double y() { return y; }
        public int age() { return age; }
        public int frame() { return frame; }
        public int positionFrame() { return positionFrame; }
        public boolean walkerHitFlash() { return walkerHitTicks > 0 && walkerHitTicks <= 2; }
        public int walkerDamageAge() { return walkerDamageAge; }
        public int asteroidPose() { return age % 11; }
        public boolean asteroidContactFlash() { return asteroidHitTicks > 0; }
        public int asteroidDefeatFrame() { return asteroidDefeatFrame; }
        private boolean leftTargetRoster() { return removed || asteroidGone; }
        public float asteroidVisualScaleX() { return (float) BattleshipAsteroidBounds.scaleX(meteorWidth); }
        public float asteroidVisualScaleY() {
            return (float) (BattleshipAsteroidBounds.scaleY(meteorWidth) * BattleshipAsteroidBounds.STAGE_Y_SCALE);
        }
        public int satelliteSmokeAge() { return satelliteSmokeAge; }
        public boolean damagedAppearance() { return damagedAppearance; }
        public boolean tankHitFlash() { return tankHitTicks > 0 && tankHitTicks <= 2; }
        public boolean tankMuzzleFlash() { return tankMuzzleFlash; }
        public int desertDamageAge() { return desertDamageAge; }
        public int basaltDamageAge() { return basalt == null ? -1 : basalt.damageAge; }
        public boolean basaltHitFlash() { return basalt != null && basalt.hitTicks > 0; }
        public int factoryDamageAge() { return factory == null ? -1 : factory.damageAge; }
        public int factoryHatchAge() { return factory == null ? -1 : factory.hatchAge; }
        public boolean factoryHitFlash() { return factory != null && factory.hitTicks > 0; }
        public double factoryOriginX() { return originX; }
        public double factoryOriginY() { return originY * NuclearFactoryBoss.STAGE_Y_SCALE; }
        public int asteroidDamageAge() { return asteroid == null ? -1 : asteroid.damageAge; }
        public int asteroidDefeatAge() { return asteroid == null ? 0 : asteroid.defeatAge; }
        public boolean asteroidHullDamaged() { return asteroid != null && asteroid.hullDamaged; }
        public boolean asteroidHitFlash() { return asteroid != null && asteroid.hitTicks > 0; }
        public int battleshipDamageAge() { return battleship == null ? -1 : battleship.damageAge; }
        public int battleshipDefeatAge() { return battleship == null ? 0 : battleship.defeatAge; }
        public int battleshipDeploymentAge() { return battleship == null ? -1 : battleship.deploymentAge; }
        public boolean battleshipHitFlash() { return battleship != null && battleship.hitTicks > 0; }
        public int hqDamageAge() { return hqBoss == null ? -1 : hqBoss.damageAge; }
        public int hqDefeatAge() { return hqBoss == null ? 0 : hqBoss.defeatAge; }
        public boolean hqHitFlash() { return hqBoss != null && hqBoss.hitTicks > 0; }
        public int hqTankHealthFrame() { return hqTank == null ? 0 : hqTank.healthFrame; }
        public boolean hqTankHitFlash() { return hqTank != null && hqTank.hitTicks > 0; }
        public int hqTankTurretFrame() { return hqTank != null && hqTank.launch != null ? 2 : 1; }
        public int hqDiamondHealthFrame() { return hqDiamond == null ? 0 : hqDiamond.healthFrame; }
        public boolean hqDiamondHitFlash() { return hqDiamond != null && hqDiamond.hitTicks > 0; }
        public double hqDiamondRotation() { return hqDiamond == null ? 0 : flashRotation((hqDiamond.jewelAge % 60) * 6); }
        public int rockyDamageAge() { return rocky == null ? -1 : rocky.damageAge; }
        public boolean rockyHitFlash() { return rocky != null && rocky.hitTicks > 0; }
        public double rotation() {
            // FLY4's exported pose already faces down, unlike the steering angle's zero direction.
            if (type == EnemyType.FLY3) return flyerBank.rotation;
            return type == EnemyType.FLY4 || type == EnemyType.FLY5 ? rotation - 180 : rotation;
        }
        public double visualScale() { return meteorWidth == 0 ? 1 : meteorWidth / (type == EnemyType.ASTEROID ? 40.0 : 29.0); }
        public double visualHeightScale() {
            return meteorWidth == 0 ? 1 : meteorWidth * 0.8 / (type == EnemyType.ASTEROID ? 29 : 27);
        }

        private double collisionRadius() { return meteorWidth == 0 ? type.radius : meteorWidth / 2.0; }

        private boolean hasFlyerCollider() { return flyerBank != null || type == EnemyType.FLY3; }

        private Bounds weaponBounds() {
            if (hasFlyerCollider()) return FLYER_COLLIDER;
            if (type == EnemyType.ASTEROID) return BattleshipAsteroidBounds.at(meteorWidth, asteroidPose());
            if (hqTank != null) return hqTank.detectorActive(frame) ? RaidenHqTank.DETECTOR : null;
            if (hqDiamond != null) return hqDiamond.detectorBounds(frame);
            Bounds bounds = CombatHitboxes.enemy(type.symbolId, positionFrame);
            if (type != EnemyType.BOSS8C || hqBoss.detectorRotation == 0) return bounds;
            double radians = Math.toRadians(hqBoss.detectorRotation);
            double scaleY = RaidenHqBoss.STAGE_Y_SCALE;
            double cosine = Math.cos(radians);
            double sine = Math.sin(radians);
            return bounds.transformed(cosine, -sine / scaleY, sine * scaleY, cosine);
        }
        private double damageX() {
            if (type == EnemyType.ASTEROID) return asteroidContactX;
            if (factory != null) return factory.cachedX;
            if (asteroid != null) return asteroid.cachedX;
            if (battleship != null) return battleship.defeatAge == 0 ? battleship.cachedX : battleship.fallenDetectorX;
            if (hqBoss != null) return hqBoss.defeatAge == 0 ? hqBoss.cachedX : x;
            if (hqDiamond != null) return hqDiamond.cachedX;
            return basalt == null ? x : basalt.cachedX;
        }
        private double damageY() {
            if (hasFlyerCollider()) return y * FLYER_Y_SCALE;
            if (type == EnemyType.BOX) return boxDetectorY;
            if (type == EnemyType.ASTEROID) return asteroidContactY * DreadBattleshipBoss.STAGE_Y_SCALE;
            if (factory != null) return factory.cachedY * NuclearFactoryBoss.STAGE_Y_SCALE;
            if (asteroid != null) return asteroid.cachedY * AsteroidBeltBoss.STAGE_Y_SCALE;
            if (battleship != null) return battleship.defeatAge == 0
                    ? battleship.cachedY * DreadBattleshipBoss.STAGE_Y_SCALE : battleship.fallenDetectorY;
            if (hqBoss != null) return hqBoss.defeatAge == 0 ? hqBoss.cachedY * RaidenHqBoss.STAGE_Y_SCALE : y;
            if (hqDiamond != null) return hqDiamond.cachedY * RaidenHqBoss.STAGE_Y_SCALE;
            if (basalt != null) return basalt.cachedY * CombatHitboxes.BOSS2_STAGE_Y_SCALE;
            if (rocky != null) return rocky.cachedY * CombatHitboxes.BOSS3_STAGE_Y_SCALE;
            // FPLANE2's public Y already includes the stage transform.
            double localY = type == EnemyType.FPLANE2 ? y / CombatHitboxes.BOSS2_STAGE_Y_SCALE : y;
            return CombatHitboxes.detectorY(type.symbolId, positionFrame, localY);
        }
        public double turretRotation() {
            if (asteroid != null) return asteroid.rotation;
            if (battleship != null) return battleship.rotation;
            if (hqBoss != null && type == EnemyType.BOSS8) return hqBoss.heading;
            return rocky == null ? rotation() : rocky.turretRotation;
        }
        public boolean visible() {
            if (hqTank != null) return frame > 1 && frame < RaidenHqTank.BORDER_FRAME;
            if (hqDiamond != null) return !hqDiamond.retiring && frame < RaidenHqDiamond.REMOVE_FRAME
                    && (!hqDiamond.inner || hqDiamond.healthFrame < 10);
            return type != EnemyType.BOX2 && type != EnemyType.BOX3 && type != EnemyType.FLY_GENERATOR;
        }
    }

    private static final class FlyerBank {
        private double cachedX;
        private double cachedY;
        private double rotation = 180;
        private int turn;
        private int diveTicks = -1;

        private void steer(double targetX, double targetY) {
            steer(targetX, targetY, 5);
        }

        private void steer(double targetX, double targetY, int maxTurn) {
            double dx = targetX - cachedX;
            double dy = cachedY - targetY;
            double target = Math.toDegrees(Math.asin(dx / Math.hypot(dx, dy)));
            if (dy < 0) target = 180 - target;
            double error = Math.abs(target - rotation);
            if (error < 10 || error > 350) {
                rotation = normalize(target);
                turn = 0;
            }
            if (rotation < target && turn < maxTurn) turn++;
            else if (rotation > target && turn > -maxTurn) turn--;
            rotation = normalize(rotation + turn);
        }

        private static double normalize(double angle) {
            if (angle > 180) return angle - 360;
            if (angle <= -180) return angle + 360;
            return angle;
        }
    }

    public static final class FlyerDefeat {
        private final int symbolId;
        private final double x;
        private final double y;
        private final FlyerBank bank;
        private final boolean keepsBanking;
        private int frame = 2;

        private FlyerDefeat(Enemy flyer) {
            symbolId = flyer.type.symbolId;
            bank = flyer.flyerBank;
            keepsBanking = flyer.type != EnemyType.FLY3 || flyer.positionFrame < FLY3_LEAVE_FRAME;
            if (flyer.type == EnemyType.FLY3) {
                x = flyer.x;
                y = flyer.y;
            } else {
                short[] motion = flyer.type.movement;
                // Stage 1 awards before the outer pose advances to the displayed defeat anchor.
                int pair = Math.min(flyer.positionFrame, motion.length / 2 - 1) * 2;
                x = flyer.originX + motion[pair] / 20.0;
                y = flyer.originY + motion[pair + 1] / 20.0;
            }
        }

        public int symbolId() { return symbolId; }
        public double x() { return x; }
        public double y() { return y; }
        public double rotation() { return bank.rotation; }
        public int frame() { return frame; }
    }

    public static final class TankDefeat {
        private static final int FIRST_EMPTY_FADE = 5;
        private static final double WRECK_LIMIT = 372;

        private final double x;
        private final double y;
        private final double heading;
        private double wreckY;
        private int age;
        private int wreckAge = 1;
        private boolean wreckPaused;
        private boolean waveRemoved;

        private TankDefeat(Enemy tank) {
            x = tank.x;
            y = tank.y;
            heading = tank.rotation;
            wreckY = y;
        }

        public double x() { return x; }
        public double y() { return y; }
        public double heading() { return heading; }
        public double wreckY() { return wreckY; }
        public int age() { return age; }
        public int wreckAge() { return wreckAge; }
        // Frame 6 awards the score, and frame 7 is the first displayed residual pose.
        public int fadeIndex() { return age + 1; }
        public boolean fadeVisible() { return !waveRemoved && fadeIndex() < FIRST_EMPTY_FADE; }
        public boolean wreckVisible() { return x != 0 && wreckY < WRECK_LIMIT; }

        private void advance(boolean scrolling) {
            age++;
            // The Flash callback resumes playback after the first unpaused position update.
            if (wreckPaused) wreckPaused = false;
            else wreckAge++;
            scrollWreck(scrolling);
        }

        private void scrollWreck(boolean scrolling) {
            if (scrolling && wreckVisible()) wreckY = flashCoordinate(wreckY + 5.0 / 6.0);
        }
    }

    public static final class HqTankWreck {
        private final double x;
        private final int attachedTick;
        private double y;
        private int age;

        private HqTankWreck(double x, double y, int attachedTick) {
            this.x = x;
            this.y = y;
            this.attachedTick = attachedTick;
        }

        public double x() { return x; }
        public double y() { return y; }
        public int age() { return age; }
    }

    public static final class Projectile {
        private int id;
        private ProjectileType type;
        private int symbolId;
        private double weight;
        private double vx;
        private double vy;
        private double x;
        private double y;
        private double rotation;
        private int age;
        private boolean removed;
        private WeaponPatterns.Shot pattern;
        private int level;
        private int group;
        private int vulcanLane;
        private double launchX;
        private double launchY;
        private int movementRegistrationTick;
        private boolean flightImpactPending;
        private Enemy target;
        private int homingLaunchSlot = -1;
        private int homingLaunchStart;
        private double speed;
        private double nuclearLocalY;
        private boolean nuclearAwaitingAnchor;
        private int impactTick;
        private Bounds enemyShotBounds;
        private double headingCos, headingSin;
        private ProjectileContact contact;

        private ProjectileContact contact() {
            if (contact == null) contact = new ProjectileContact(this);
            return contact;
        }
        EnemyShotCast enemyShotCast;
        int castLane;

        private Projectile() {}

        private void launch(int id, ProjectileType type, int symbolId, double weight,
                            double x, double y, double vx, double vy, double rotation) {
            age = level = group = vulcanLane = movementRegistrationTick = 0;
            homingLaunchSlot = -1;
            homingLaunchStart = impactTick = castLane = 0;
            speed = nuclearLocalY = headingCos = headingSin = 0;
            removed = flightImpactPending = nuclearAwaitingAnchor = false;
            this.id = id;
            this.type = type;
            this.symbolId = symbolId;
            this.weight = weight;
            this.launchX = x;
            this.launchY = y;
            this.x = x;
            this.y = y;
            this.vx = vx;
            this.vy = vy;
            this.rotation = rotation;
        }

        public int id() { return id; }
        public ProjectileType type() { return type; }
        public int symbolId() { return symbolId; }
        public double x() { return x; }
        public double y() { return y; }
        public double rotation() { return rotation; }
        public int age() { return age; }
        public int level() { return level; }
        public int impactTick() { return impactTick; }
        public boolean nuclearAwaitingAnchor() { return nuclearAwaitingAnchor; }
        double velocityX() { return vx; }
        double velocityY() { return vy; }
    }

    private static final class ProjectileContact {
        final Projectile shot;
        final ContactBounds current = new ContactBounds();
        final ContactBounds previous = new ContactBounds();
        boolean hitBorder, blast;
        private double angle, cosine = 1, sine;

        ProjectileContact(Projectile shot) {
            this.shot = shot;
        }

        void flight(double previousX, double previousY, double previousRotation) {
            blast = false;
            double rotation = shot.type == ProjectileType.HOMING ? 0 : shot.rotation;
            if (angle != rotation) {
                angle = rotation;
                double radians = Math.toRadians(angle);
                cosine = Math.cos(radians);
                sine = Math.sin(radians);
            }
            Bounds shape = flightBounds(shot);
            current.place(shape, shot.x, shot.y, cosine, sine);
            if (shot.type == ProjectileType.HOMING && shot.level > 1 && previousRotation != shot.rotation) {
                shape = WeaponPatterns.homingFlight(shot.level).collisionBounds(previousRotation);
            }
            previous.place(shape, previousX, previousY, cosine, sine);
        }
    }

    private static final class PlasmaContact {
        final Bounds beam;
        final double damage;

        PlasmaContact(Bounds beam, double damage) {
            this.beam = beam;
            this.damage = damage;
        }
    }

    public static final class EventPosition {
        private final Event event;
        private final double x;
        private final double y;
        private final double attachmentX;
        private final double attachmentY;
        private final double rotation;
        private final PickupType pickup;
        private final boolean bonus;
        private final int level;
        private final int symbolId;
        private final int actorAge;
        private final int actorFrame;
        private final int actorDamageAge;

        private EventPosition(Event event, double x, double y) {
            this(event, x, y, null, false);
        }

        private EventPosition(Event event, double x, double y, PickupType pickup, boolean bonus) {
            this(event, x, y, pickup, bonus, 0, 0);
        }

        private EventPosition(Event event, double x, double y, PickupType pickup, boolean bonus, int level, int symbolId) {
            this(event, x, y, pickup, bonus, level, symbolId, y, 0);
        }

        private EventPosition(Event event, double x, double y, PickupType pickup, boolean bonus, int level, int symbolId,
                              double attachmentY, double turretRotation) {
            this(event, x, y, pickup, bonus, level, symbolId, x, attachmentY, turretRotation, 0, -1, 0);
        }

        private EventPosition(Event event, double x, double y, PickupType pickup, boolean bonus, int level, int symbolId,
                              double attachmentX, double attachmentY, double turretRotation, int actorAge, int actorDamageAge,
                              int actorFrame) {
            this.event = event;
            this.x = x;
            this.y = y;
            this.attachmentX = attachmentX;
            this.attachmentY = attachmentY;
            this.rotation = turretRotation;
            this.pickup = pickup;
            this.bonus = bonus;
            this.level = level;
            this.symbolId = symbolId;
            this.actorAge = actorAge;
            this.actorFrame = actorFrame;
            this.actorDamageAge = actorDamageAge;
        }

        public Event event() { return event; }
        public double attachmentX() { return attachmentX; }
        public double attachmentY() { return attachmentY; }
        public double turretRotation() { return rotation; }
        public double rotation() { return rotation; }
        public double x() { return x; }
        public double y() { return y; }
        public PickupType pickup() { return pickup; }
        public boolean bonus() { return bonus; }
        public int level() { return level; }
        public int symbolId() { return symbolId; }
        public int actorAge() { return actorAge; }
        public int actorFrame() { return actorFrame; }
        public int actorDamageAge() { return actorDamageAge; }
    }

    public static final class Pickup {
        private static final PickupType[] GUN_COLORS = {PickupType.VULCAN, PickupType.LASER, PickupType.PLASMA};
        private static final PickupType[] MISSILE_COLORS = {PickupType.NUCLEAR, PickupType.HOMING};

        private PickupType type;
        private double x;
        private double y;
        private double speed;
        private double vx;
        private double vy;
        private double heading;
        private double turning;
        private double turnSpeed;
        private double dragX;
        private double dragY;
        private int colorTick;
        private int age;
        private boolean expired;
        private boolean pendingGunInitialization;
        private int attachedStageTick = -1;
        private boolean pendingContact;
        private boolean pendingGunBonus;

        private Pickup(PickupType type, double x, double y) {
            this.type = type;
            this.x = x;
            this.y = y;
            this.speed = type == PickupType.RUBY ? 1 : 0;
        }

        public PickupType type() { return type; }
        public double x() { return x; }
        public double y() { return y; }
        public int age() { return age; }
        public boolean visible() { return !pendingGunInitialization && !pendingContact; }
        public double rotation() { return type == PickupType.BOMB_STOCK ? age * 10.0 : 0; }
        public int animationTick() { return type.isPrimaryUpgrade() || type.isSecondaryUpgrade() ? colorTick % 120 : age; }

        private void cycleColor() {
            if (type.isPrimaryUpgrade()) {
                colorTick = (colorTick + 1) % 360;
                type = GUN_COLORS[colorTick / 120];
            } else if (type.isSecondaryUpgrade()) {
                colorTick = (colorTick + 1) % 240;
                type = MISSILE_COLORS[colorTick / 120];
            }
        }
    }

    public static final class PickupAward {
        public enum Type { MAXED, FULL_POWER, FAIRY }

        private final Type type;
        private final double x;
        private final double y;
        private final int delayedPoints;
        private int frame;

        private PickupAward(Type type, double x, double y, int frame, int delayedPoints) {
            this.type = type;
            this.x = x;
            this.y = y;
            this.frame = frame;
            this.delayedPoints = delayedPoints;
        }

        public Type type() { return type; }
        public double x() { return x; }
        public double y() { return y; }
        public int frame() { return frame; }
    }

    public static final class PlasmaArc {
        private final double startX;
        private final double startY;
        private final double controlX;
        private final double controlY;
        private final double endX;
        private final double endY;

        private PlasmaArc(double startX, double startY, double controlX, double controlY, double endX, double endY) {
            this.startX = startX;
            this.startY = startY;
            this.controlX = controlX;
            this.controlY = controlY;
            this.endX = endX;
            this.endY = endY;
        }

        public double x(double t) { return curve(startX, controlX, endX, t); }
        public double y(double t) { return curve(startY, controlY, endY, t); }

        private static double curve(double from, double control, double to, double t) {
            double remaining = 1 - t;
            return remaining * remaining * from + 2 * remaining * t * control + t * t * to;
        }

        private static double extremum(double from, double control, double to) {
            double divisor = from - 2 * control + to;
            if (divisor == 0) return from;
            double t = (from - control) / divisor;
            return t > 0 && t < 1 ? curve(from, control, to, t) : from;
        }
    }

    private final Random random;
    private final WeaponInventory weapons = new WeaponInventory();
    private final List<Enemy> enemies = new ArrayList<>();
    private final List<Enemy> shipBlastTargets = new ArrayList<>();
    private final List<Enemy> weaponContactTargets = new ArrayList<>();
    private long contactPass;
    private final ContactGrid contactGrid = new ContactGrid();
    private long indexedEnemyPass = -1;
    private final List<ProjectileContact> weaponContacts = new ArrayList<>();
    private final List<StageOneTimeline.Spawn> queuedHqActors = new ArrayList<>();
    private final List<Projectile> projectiles = new ArrayList<>();
    private final ArrayDeque<Projectile> spareProjectiles = new ArrayDeque<>();
    final List<EnemyShotCast> enemyShotCasts = new ArrayList<>();
    private final List<Pickup> pickups = new ArrayList<>();
    private final List<PickupAward> pickupAwards = new ArrayList<>();
    private final List<Bomb> activeBombs = new ArrayList<>(3);
    private final List<Bomb> bombView = Collections.unmodifiableList(activeBombs);
    private final List<PlasmaArc> plasmaArcs = new ArrayList<>(4);
    private final List<PlasmaArc> plasmaView = Collections.unmodifiableList(plasmaArcs);
    private final Enemy[] plasmaTargets = new Enemy[WeaponPatterns.PLASMA_TARGET_SLOTS];
    private final List<Event> events = new ArrayList<>();
    private final List<EventPosition> eventPositions = new ArrayList<>();
    private final List<Enemy> enemyView = Collections.unmodifiableList(enemies);
    private final List<Projectile> projectileView = Collections.unmodifiableList(projectiles);
    private final List<Pickup> pickupView = Collections.unmodifiableList(pickups);
    private final List<PickupAward> pickupAwardView = Collections.unmodifiableList(pickupAwards);
    private final List<Event> eventView = Collections.unmodifiableList(events);
    private final List<EventPosition> eventPositionView = Collections.unmodifiableList(eventPositions);

    private Difficulty difficulty = Difficulty.NORMAL;
    private Phase phase = Phase.READY;
    private int stageNumber = 1;
    private int stageTick;
    private double wrappedShotCount;
    private int phaseTick;
    // Keep awards after the maximum mission bonus from wrapping into negative HUD digits.
    private long score;
    private int bombs;
    private int credits;
    private int commonMedals;
    private int rareMedals;
    private int bombsUsed;
    private int itemsCollected;
    private int stageBonus;
    private int resultsFrame;
    private int resultsWait;
    private int resultsBombs;
    private int resultsCommonMedals;
    private int resultsRareMedals;
    private int resultsBonusRemaining;
    private double resultsShipStepX;
    private double resultsShipStepY;
    private int nextEntityId;
    private int authoredFrame;
    private int deathTicks;
    private int shipDeathPlasmaLevel;
    private int shipDeathPlasmaAngle;
    private int plasmaGlareAngle;
    private int respawnTicks;
    private int invulnerableTicks;
    // Sprite 1485 polls before motion, then after motion, depending on its timeline frame.
    private enum VulcanPhase { EARLY, LATE, PENDING, SKIP }
    private enum NuclearPoll { EARLY, LATE, SKIP_BEFORE_EARLY, SKIP_BEFORE_LATE }

    private VulcanPhase vulcanPhase = VulcanPhase.EARLY;
    private int vulcanLevel;
    private int vulcanOccupiedBeforeMotion = -1;
    private int vulcanPendingGroup = -1;
    private int vulcanPendingLanes;
    private final int[] vulcanUpgradedLanes = new int[WeaponPatterns.VULCAN_GROUPS];
    private final int[] nuclearHolderLevels = new int[WeaponPatterns.NUCLEAR_SLOTS];
    private NuclearPoll nuclearPoll = NuclearPoll.EARLY;
    private int nuclearControllerLevel;
    private int nuclearOccupiedBeforeMotion = -1;
    private int nuclearPendingGroup = -1;
    private int nuclearPendingLevel;
    private WeaponPatterns.Shot[] laserVolley;
    private int laserCursor;
    private int laserVolleyTick;
    private int laserLevel;
    private int homingDelay;
    private int nextHomingGroup;
    private int plasmaTicks;
    private int nextPlasmaDischargeTick;
    private int nextPlasmaHitTick;
    private int plasmaAim;
    private int plasmaLevel;
    private double plasmaContactDamage;
    private boolean plasmaLocked;
    private int dropFrame;
    private int fairyDepartureFrame;
    private double fairyDepartureX;
    private double fairyDepartureY;
    private int fairyReturnFrame;
    private boolean deathMissileDrop;
    private double shipX;
    private double shipY;
    private double flightTop;
    private double flightBottom = HEIGHT;
    private double minShipY = 48;
    private double maxShipY = 340;
    private EnemyShotBounds shotBorders = new EnemyShotBounds(0, HEIGHT);
    private double scrollY;
    private double timelineClock;
    private double timelineDelay;
    private boolean timelineHeld;
    private boolean scrolling;
    private BombType requestedBomb;
    private boolean secondBossDefeated;
    private boolean thirdBossDefeated;
    private boolean fourthBossDefeated;
    private boolean stageTwoFast;
    private boolean stageTwoFastPending;
    private boolean fifthBossDefeated;
    private EnemyType pendingBoss;
    private double pendingBossX;
    private double pendingBossY;
    private int pendingBossTicks;
    private double factoryTakeoffClock;
    private boolean asteroidBossPending;
    private boolean battleshipBossPending;
    private double asteroidWreckX = Double.NaN;
    private double asteroidWreckY = Double.NaN;
    private int meteorSpawnWait;
    private int asteroidEmitterPlacementTick;
    private boolean battleshipAsteroidPending;
    private int takeoffFrame;
    private boolean hqWaveActionPending;
    private boolean hqOuterBossDefeated;
    private boolean hqCoreDefeated;
    private boolean hqCrystalEmitter;
    private boolean hqDiamondVolley;
    private boolean hqCrystalStartPending;
    private boolean hqCrystalSpawnPending;
    private int hqCrystalSpawnTick;
    private int hqScrollStopTick;
    private int hqOuterDefeatTick;
    private int hqCoreDefeatTick;
    private Enemy hqLeftTank;
    private Enemy hqRightTank;
    private final List<TankDefeat> tankDefeats = new ArrayList<>();
    private final List<TankDefeat> tankDefeatView = Collections.unmodifiableList(tankDefeats);
    private final List<FlyerDefeat> flyerDefeats = new ArrayList<>();
    private final List<FlyerDefeat> flyerDefeatView = Collections.unmodifiableList(flyerDefeats);
    private final List<HqTankWreck> hqTankWrecks = new ArrayList<>();
    private final List<HqTankWreck> hqTankWreckView = Collections.unmodifiableList(hqTankWrecks);
    private double hqMidWreckX = Double.NaN;
    private double hqMidWreckY = Double.NaN;
    private double hqCoreWreckX = Double.NaN;
    private double hqCoreWreckY = Double.NaN;
    private int missionNumber = 1;
    private int endingFrame;
    private int endingBonusFrame;
    private int endingGroundTick;

    public GameSimulation() { this(new Random()); }

    public GameSimulation(long seed) { this(new Random(seed)); }

    private GameSimulation(Random random) { this.random = random; }

    /** Portrait play extends the world vertically without scaling authored paths or changing stage timing. */
    public void setPortraitFlightBounds(double top, double bottom) {
        if (!(top <= 0 && bottom >= HEIGHT) || !Double.isFinite(top) || !Double.isFinite(bottom)) {
            throw new IllegalArgumentException("Flight bounds must include the original stage");
        }
        flightTop = top;
        flightBottom = bottom;
        // The tallest jet frame is 60 pixels high at two pixels per world unit.
        minShipY = top + 15;
        maxShipY = bottom - 15;
        shotBorders = new EnemyShotBounds(top, bottom);
        if (controlsEnabled() && respawnTicks == 0 && deathTicks == 0) clampShipY();
    }

    private void clampShipY() {
        shipY = Math.max(minShipY, Math.min(maxShipY, shipY));
    }

    public void start(Difficulty selectedDifficulty) {
        start(selectedDifficulty, false);
    }

    public void start(Difficulty selectedDifficulty, boolean menuBombBonus) {
        difficulty = Objects.requireNonNull(selectedDifficulty);
        score = 0;
        bombs = menuBombBonus ? 5 : 3;
        credits = 15;
        bombsUsed = 0;
        itemsCollected = 0;
        weapons.reset();
        dropFrame = 2;
        resetPickupActors();
        missionNumber = 1;
        nextEntityId = 1;
        deathMissileDrop = random.nextInt(3) == 0;
        beginStage(1);
    }

    public void startFromCheckpoint(Difficulty selectedDifficulty, int stage, int savedScore,
                                    int savedBombs, int savedCredits) {
        startFromCheckpoint(selectedDifficulty, stage, savedScore, savedBombs, savedCredits, 1);
    }

    public void startFromCheckpoint(Difficulty selectedDifficulty, int stage, int savedScore,
                                    int savedBombs, int savedCredits, int savedMissionNumber) {
        startFromCheckpoint(selectedDifficulty, stage, savedScore, savedBombs, savedCredits, savedMissionNumber, 0, 0);
    }

    public void startFromCheckpoint(Difficulty selectedDifficulty, int stage, int savedScore,
                                    int savedBombs, int savedCredits, int savedMissionNumber,
                                    int savedBombsUsed, int savedItemsCollected) {
        startFromCheckpoint(selectedDifficulty, stage, savedScore, savedBombs, savedCredits, savedMissionNumber,
                savedBombsUsed, savedItemsCollected, WeaponInventory.Snapshot.NEW_GAME);
    }

    public void startFromCheckpoint(Difficulty selectedDifficulty, int stage, int savedScore,
                                    int savedBombs, int savedCredits, int savedMissionNumber,
                                    int savedBombsUsed, int savedItemsCollected, WeaponInventory.Snapshot savedWeapons) {
        if (!supportsCheckpoint(stage) || savedScore < 0 || savedBombs < 0 || savedCredits < 0
                || savedMissionNumber < 1 || savedBombsUsed < 0 || savedItemsCollected < 0) {
            throw new IllegalArgumentException("Invalid stage checkpoint");
        }
        difficulty = Objects.requireNonNull(selectedDifficulty);
        score = savedScore;
        bombs = savedBombs;
        credits = savedCredits;
        bombsUsed = savedBombsUsed;
        itemsCollected = savedItemsCollected;
        weapons.restore(savedWeapons);
        Arrays.fill(vulcanUpgradedLanes, 0);
        dropFrame = 2;
        resetPickupActors();
        missionNumber = savedMissionNumber;
        nextEntityId = 1;
        deathMissileDrop = random.nextInt(3) == 0;
        if (stage == 9) {
            stageNumber = 8;
            beginEnding();
        } else {
            beginStage(stage);
        }
    }

    public boolean advanceStage() {
        if (!stageResultsReady()) return false;
        if (stageNumber == 8) {
            beginEnding();
        } else if (stageNumber == 5) {
            beginTakeoff();
        } else {
            beginStage(stageNumber + 1, true);
        }
        return true;
    }

    public boolean continueCampaign() {
        if (!endingContinueAvailable()) return false;
        missionNumber++;
        beginStage(1);
        return true;
    }

    public static boolean supportsStage(int stage) { return stage >= 1 && stage <= 8; }

    public static boolean supportsCheckpoint(int stage) { return supportsStage(stage) || stage == 9; }

    public boolean hasNextStage() { return supportsStage(stageNumber + 1); }

    private void resetPickupActors() {
        pickups.clear();
        pickupAwards.clear();
        fairyDepartureFrame = 0;
        fairyReturnFrame = 0;
    }

    private void beginStage(int stage) {
        beginStage(stage, false);
    }

    private void beginStage(int stage, boolean keepRootActors) {
        int previousStageTick = stageTick;
        boolean enteringFromTakeoff = stage == 6 && phase == Phase.TAKEOFF;
        stageNumber = stage;
        plasmaGlareAngle = 0;
        nextPlasmaDischargeTick = nextPlasmaHitTick = 0;
        if (stage == 1) Arrays.fill(vulcanUpgradedLanes, 0);
        phase = stage == 1 ? Phase.LAUNCHING : Phase.PLAYING;
        stageTick = 0;
        phaseTick = 0;
        commonMedals = 0;
        rareMedals = 0;
        stageBonus = 0;
        resultsFrame = 0;
        authoredFrame = enteringFromTakeoff ? 1 : StageOneTimeline.FIRST_FRAME;
        if (!keepRootActors) {
            deathTicks = 0;
            respawnTicks = 0;
            invulnerableTicks = 0;
            activeBombs.clear();
            shipX = 150;
            shipY = stage == 1 ? 315 : 250;
            Arrays.fill(nuclearHolderLevels, 1);
        }
        resetFireControllers();
        scrollY = 0;
        timelineClock = 0;
        timelineDelay = timelineDelay(authoredFrame);
        timelineHeld = false;
        scrolling = !enteringFromTakeoff;
        requestedBomb = null;
        secondBossDefeated = false;
        thirdBossDefeated = false;
        fourthBossDefeated = false;
        stageTwoFast = false;
        stageTwoFastPending = false;
        fifthBossDefeated = false;
        pendingBoss = null;
        pendingBossTicks = 0;
        factoryTakeoffClock = 0;
        asteroidBossPending = false;
        battleshipBossPending = false;
        asteroidWreckX = asteroidWreckY = Double.NaN;
        meteorSpawnWait = 0;
        asteroidEmitterPlacementTick = 0;
        battleshipAsteroidPending = false;
        takeoffFrame = 0;
        hqWaveActionPending = false;
        hqOuterBossDefeated = false;
        hqCoreDefeated = false;
        hqCrystalEmitter = false;
        hqDiamondVolley = false;
        hqCrystalStartPending = hqCrystalSpawnPending = false;
        hqCrystalSpawnTick = -1;
        hqScrollStopTick = hqOuterDefeatTick = hqCoreDefeatTick = -1;
        hqLeftTank = hqRightTank = null;
        hqTankWrecks.clear();
        hqMidWreckX = hqMidWreckY = hqCoreWreckX = hqCoreWreckY = Double.NaN;
        endingFrame = 0;
        endingBonusFrame = 0;
        endingGroundTick = 0;
        queuedHqActors.clear();
        for (Enemy enemy : enemies) enemy.removed = true;
        enemies.clear();
        flyerDefeats.clear();
        wrappedShotCount = 0;
        if (keepRootActors) {
            // Itemc and the root weapon holders outlive the replaced wave timeline.
            for (TankDefeat defeat : tankDefeats) defeat.waveRemoved = true;
            recycleProjectiles(false);
            for (Projectile shot : projectiles) {
                shot.movementRegistrationTick -= previousStageTick;
            }
            for (EnemyShotCast cast : enemyShotCasts) cast.inShotPool = false;
        } else {
            tankDefeats.clear();
            recycleProjectiles(true);
            enemyShotCasts.clear();
        }
        events.clear();
        eventPositions.clear();
        emit(Event.LAUNCH, shipX, shipY);
    }

    private void beginTakeoff() {
        phase = Phase.TAKEOFF;
        phaseTick = 0;
        takeoffFrame = 2;
        shipX = 150;
        shipY = 250;
        deathTicks = 0;
        respawnTicks = 0;
        invulnerableTicks = 0;
        requestedBomb = null;
        resetFireControllers();
    }

    private void updateTakeoff() {
        phaseTick++;
        if (phaseTick == 1) {
            // Factory wave 206 removes its ground, air and sky containers. Itemc remains.
            for (Enemy enemy : enemies) enemy.removed = true;
            enemies.clear();
        }
        long audioFrame = (long) phaseTick * TAKEOFF_SAMPLE_RATE * TAKEOFF_AUDIO_FRAMES
                / ((long) TAKEOFF_SAMPLE_COUNT * TICKS_PER_SECOND);
        takeoffFrame = (int) Math.max(2, Math.min(TAKEOFF_AUDIO_FRAMES + 1, audioFrame + 1));
        if (takeoffFrame < 97) shipY -= 0.5;
        else if (takeoffFrame < 193) shipY -= 1.0;
        else if (takeoffFrame < 385) shipY -= 1.5;

        if (!updateShipRecovery() && invulnerableTicks > 0) invulnerableTicks--;
        applyBomb(false);
        advanceEnemyShotCasts();
        updateProjectiles(false);
        resolveLethalContacts();
        updateFairyRescue();
        updatePickupAwards();
        updatePickups();
        removeExpiredActors();
        if (phase == Phase.TAKEOFF && phaseTick >= TAKEOFF_AUDIO_TICKS + TAKEOFF_END_TICKS) beginStage(6, true);
    }

    private void beginEnding() {
        phase = Phase.ENDING;
        phaseTick = 0;
        endingFrame = 1;
        endingBonusFrame = 0;
        endingGroundTick = 0;
        shipX = 150;
        shipY = 250;
        deathTicks = 0;
        respawnTicks = 0;
        invulnerableTicks = 0;
        activeBombs.clear();
        requestedBomb = null;
        resetFireControllers();
        queuedHqActors.clear();
        enemies.clear();
        // Root 392 removes debris, itemc and tth but keeps the rescue and fairy prize clips.
        tankDefeats.clear();
        flyerDefeats.clear();
        pickups.clear();
        pickupAwards.removeIf(award -> award.type != PickupAward.Type.FAIRY);
        recycleProjectiles(true);
        enemyShotCasts.clear();
        wrappedShotCount = 0;
        events.clear();
        eventPositions.clear();
    }

    private void updateEnding() {
        phaseTick++;
        updateFairyRescue();
        updatePickupAwards();
        int previousFrame = endingFrame;
        long audioFrame = (long) phaseTick * ENDING_SAMPLE_RATE * ENDING_AUDIO_FRAMES
                / ((long) ENDING_SAMPLE_COUNT * TICKS_PER_SECOND);
        endingFrame = audioFrame >= ENDING_AUDIO_FRAMES
                ? ENDING_POSTLUDE_FRAME : Math.max(1, (int) audioFrame);
        if (previousFrame < 861 && endingFrame >= 861) {
            shipY = 312;
        } else if (endingFrame >= 861 && endingFrame < 1344) {
            endingGroundTick++;
            if (endingFrame < 923) shipY -= 1;
        }
        if (endingFrame >= ENDING_BONUS_PLACEMENT && endingBonusFrame < ENDING_BONUS_LAST_FRAME) {
            endingBonusFrame++;
            if (endingBonusFrame == ENDING_BONUS_SOUND_FRAME) emit(Event.ENDING_BONUS_SOUND, shipX, shipY);
            if (endingBonusFrame == ENDING_BONUS_AWARD_FRAME) {
                score = (int) Math.min(Integer.MAX_VALUE, score + missionNumber * 1_000_000L);
                emit(Event.ENDING_BONUS, shipX, shipY);
            }
        }
    }

    public void tick(Input input) {
        events.clear();
        eventPositions.clear();
        if (phase == Phase.ENDING) {
            updateEnding();
            return;
        }
        advanceTankDefeats();
        flyerDefeats.removeIf(defeat -> ++defeat.frame > 5);
        if (phase == Phase.TAKEOFF) {
            updateTakeoff();
            return;
        }
        if (phase == Phase.PLAYING && stageNumber == 5 && authoredFrame == StageFiveTimeline.LAST_FRAME) {
            // The Results clip first runs after wave frame 204 is visible.
            clearStage();
        }
        if (phase == Phase.PLAYING && stageNumber == 6 && authoredFrame == StageSixTimeline.LAST_FRAME) clearStage();
        if (phase == Phase.PLAYING && stageNumber == 7 && authoredFrame == StageSevenTimeline.LAST_FRAME) clearStage();
        if (phase == Phase.PLAYING && stageNumber == 8 && authoredFrame == StageEightTimeline.LAST_FRAME) clearStage();
        if (phase == Phase.STAGE_CLEAR) {
            stageTick++;
            updateStageResults();
            updateResultsCombat();
            updateAsteroidWreck();
            updateHqWrecks();
            return;
        }
        if (phase == Phase.GAME_OVER) {
            updateFairyRescue();
            updatePickupAwards();
            updatePickups();
            return;
        }
        if (phase != Phase.LAUNCHING && phase != Phase.PLAYING) return;

        stageTick++;
        phaseTick++;
        // Golden Desert's wave can stop the backdrop before its scroll callback runs.
        if (stageNumber == 4) advanceStageTimeline();
        if (stageNumber == 2) updateStageTwoBeforeScroll();
        if (stageNumber == 5 && authoredFrame == 200) {
            authoredFrame = 201;
            spawnWave(StageFiveTimeline.SPAWNS[200]);
        }
        if (stageNumber == 6 && authoredFrame == 1) {
            // The first root pose carries the takeoff ship. The new title clip resets its y on the next tick.
            shipY = 250;
            scrolling = true;
            enterTimelineFrame(2);
        }
        if (stageNumber == 6) {
            if (authoredFrame == 196) scrolling = false;
            if (authoredFrame == 198 && timelineClock == 0) {
                timelineDelay = StageSixTimeline.DELAYS[198];
                spawnWave(StageSixTimeline.SPAWNS[198]);
            }
            if (asteroidBossPending) {
                asteroidBossPending = false;
                spawnWave(StageSixTimeline.SPAWNS[195]);
            }
        }
        if (stageNumber == 7) {
            if (authoredFrame == 3 && timelineClock == 0) timelineDelay = StageSevenTimeline.DELAYS[3];
            if (battleshipBossPending) {
                battleshipBossPending = false;
                spawnWave(StageSevenTimeline.SPAWNS[90]);
            }
            if (authoredFrame == 94 && timelineClock == 0) {
                timelineDelay = StageSevenTimeline.DELAYS[94];
                spawnWave(StageSevenTimeline.SPAWNS[94]);
            }
        }
        if (stageNumber == 8 && hqWaveActionPending) runHqWaveAction();
        if (scrolling) scrollY = Math.min(scrollY + scrollStep(), scrollLimit());
        if (stageNumber != 4) advanceStageTimeline();
        if (phase == Phase.STAGE_CLEAR) {
            updateResultsCombat();
            return;
        }
        advanceBossHandoff();
        updateMeteorEmitter();
        advanceEnemyShotCasts();
        updateEnemies();
        if (stageNumber == 8) updateHqDiamondVolley();
        if (stageNumber == 5 && authoredFrame == 201) factoryTakeoffClock += StageFiveTimeline.CLOCK_INCREMENT;
        PlasmaContact plasmaContact = preparePlasmaContacts();
        Input deferredPlasma = null;

        if (phase == Phase.LAUNCHING) {
            updateLaunch();
        } else if (phase == Phase.PLAYING) {
            // The ship placement polls movement before its first death action closes the control gate.
            if (deathTicks == DEATH_TICKS && controlsEnabled()) moveShip(input);
            if (!updateShipRecovery() && controlsEnabled()) {
                if (invulnerableTicks > 0) invulnerableTicks--;
                moveShip(input);
                updateFire(input, plasmaContact != null);
                if (plasmaContact != null) deferredPlasma = input;
                if (requestedBomb != null) startBomb(requestedBomb);
                BombType selectedBomb = BombType.forGun(weapons.primary());
                requestedBomb = input.bomb() && bombs > 0 && !bombActive(selectedBomb) ? selectedBomb : null;
            }
        }

        updateCombatContacts(plasmaContact, deferredPlasma);
        updateAsteroidWreck();
        updateHqWrecks();
    }

    private void advanceTankDefeats() {
        for (TankDefeat defeat : tankDefeats) defeat.advance(scrolling);
        tankDefeats.removeIf(defeat -> !defeat.fadeVisible() && !defeat.wreckVisible());
    }

    public void pauseTankWrecks() {
        for (TankDefeat defeat : tankDefeats) {
            if (!defeat.wreckPaused) {
                // The child timeline advances once before its pause callback stops it.
                defeat.wreckAge++;
                defeat.wreckPaused = true;
            }
        }
    }

    private void updateResultsCombat() {
        // The results controller closes the input gates. Existing actors still run.
        advanceEnemyShotCasts();
        updateEnemies();
        PlasmaContact plasmaContact = preparePlasmaContacts();
        Input deferredPlasma = null;
        if (!updateShipRecovery()) {
            if (invulnerableTicks > 0) invulnerableTicks--;
            updateFire(Input.NONE, plasmaContact != null);
            if (plasmaContact != null) deferredPlasma = Input.NONE;
        }
        updateCombatContacts(plasmaContact, deferredPlasma);
    }

    private boolean updateShipRecovery() {
        if (deathTicks > 0) {
            updateDeath();
            if (shipBlastActive() && !bombActive(BombType.RED)) applyShipExplosionDamage(false);
            return true;
        }
        if (respawnTicks == 0) return false;
        respawnTicks--;
        shipY = Math.max(256, shipY - 7);
        return true;
    }

    private void updateCombatContacts(PlasmaContact plasmaContact, Input deferredPlasma) {
        updateFlyerBanks();
        updateFairyRescue();
        updatePickupAwards();
        launchPendingNuclear();
        assignHomingLaunchTargets();
        boolean combined = plasmaContact != null || hasCombinedWeaponContacts(false);
        applyBomb(combined);
        contactPass++;
        if (combined) applyCombinedWeaponContacts(plasmaContact);
        // The SWF controller reads new detector assignments before it draws the next beam.
        if (deferredPlasma != null) updatePlasma(deferredPlasma, weapons.primaryLevel());
        updateProjectiles(combined);
        finishNuclearPoll();
        finishVulcanTick();
        long shipStart = GameplayProfile.begin();
        checkShipCollision();
        GameplayProfile.end(GameplayProfile.Phase.CONTACTS, shipStart);
        resolveLethalContacts();
        updatePickups();
        removeExpiredActors();
    }

    private void updateFlyerBanks() {
        if (stageNumber != 1 && stageNumber != 3) return;
        boolean shipOnDeathHold = deathTicks > 0 && DEATH_TICKS - deathTicks >= SHIP_BLAST_START_AGE - 1;
        for (Enemy enemy : enemies) {
            if (enemy.flyerBank == null || enemy.removed || enemy.positionFrame < 2) continue;
            FlyerBank bank = enemy.flyerBank;
            if (enemy.type != EnemyType.FLY3 || enemy.positionFrame <= FLY3_LEAVE_FRAME) {
                bank.steer(shipOnDeathHold ? bank.cachedX : shipX, shipOnDeathHold ? 400 : shipY);
                if (enemy.type == EnemyType.FLY3 && enemy.positionFrame == FLY3_LEAVE_FRAME) bank.turn = 0;
            }
            if (enemy.flyerAwardTick != stageTick) {
                bank.cachedX = enemy.x;
                bank.cachedY = enemy.y;
            }
        }
        // The nested body keeps banking until health frame 5 removes its wrapper.
        for (FlyerDefeat defeat : flyerDefeats) {
            if (defeat.keepsBanking && defeat.frame < 5) {
                FlyerBank bank = defeat.bank;
                bank.steer(shipOnDeathHold ? bank.cachedX : shipX, shipOnDeathHold ? 400 : shipY);
            }
        }
    }

    private void removeExpiredActors() {
        recycleProjectiles(false);
        enemies.removeIf(enemy -> enemy.removed);
    }

    private void updateLaunch() {
        if (phaseTick >= LAUNCH_END) {
            phase = Phase.PLAYING;
            phaseTick = 0;
            return;
        }
        // The placement callback begins on the tick after its launcher frame changes.
        if (phaseTick < 89) return;
        if (phaseTick <= 108) shipY -= 4;
        else if (phaseTick <= 118) shipY -= 3;
        else if (phaseTick <= 128) shipY -= 2;
        else if (phaseTick <= 132) shipY -= 1;
        else if (phaseTick >= 134 && phaseTick <= 155) shipY -= 0.5;
        else if (phaseTick >= 157 && phaseTick <= 178) shipY += 0.5;
        else if (phaseTick >= 180 && phaseTick <= 188) shipY += 1;
        else if (phaseTick >= 189 && phaseTick <= 195) shipY += 2;
        else if (phaseTick >= 196 && phaseTick <= 207) shipY += 3;
        else if (phaseTick >= 208 && phaseTick <= 214) shipY += 2;
        else if (phaseTick >= 215) shipY += 1;
    }

    private void advanceStageTimeline() {
        if (stageNumber == 3 && authoredFrame == StageThreeTimeline.LAST_FRAME) {
            clearStage();
            return;
        }
        if (timelineHeld) {
            if (stageNumber == 3) {
                scrolling = thirdBossDefeated || scrollY < StageThreeTimeline.COMBAT_SCROLL_END;
                if (thirdBossDefeated && scrollY > StageThreeTimeline.COMBAT_SCROLL_END) enterTimelineFrame(152);
            }
            if (stageNumber == 5 && fifthBossDefeated && scrollY > FACTORY_SCROLL_END) {
                enterTimelineFrame(202);
            }
            return;
        }
        timelineClock += clockIncrement();
        if (timelineClock >= timelineDelay) {
            timelineClock = 0;
            enterTimelineFrame(authoredFrame + 1);
        }
    }

    private void enterTimelineFrame(int frame) {
        authoredFrame = frame;
        if (stageNumber == 8) {
            enterStageEightFrame(frame);
            return;
        }
        if (stageNumber == 7) {
            enterStageSevenFrame(frame);
            return;
        }
        if (stageNumber == 6) {
            enterStageSixFrame(frame);
            return;
        }
        if (stageNumber == 5) {
            enterStageFiveFrame(frame);
            return;
        }
        if (stageNumber == 4) {
            enterStageFourFrame(frame);
            return;
        }
        if (stageNumber == 3) {
            enterStageThreeFrame(frame);
            return;
        }
        if (stageNumber == 2) {
            enterStageTwoFrame(frame);
            return;
        }
        double delay = StageOneTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        if (frame == 102 || frame == 109) {
            scrolling = false;
            timelineHeld = true;
        } else if (frame == 103 || frame == 110) {
            scrolling = true;
            timelineHeld = false;
        } else if (frame == StageOneTimeline.LAST_FRAME) {
            clearStage();
        }
        spawnWave(StageOneTimeline.SPAWNS[frame]);
    }

    private void enterStageTwoFrame(int frame) {
        if (frame == 133) {
            timelineHeld = false;
            scrolling = true;
            stageTwoFast = false;
        } else if (frame == StageTwoTimeline.LAST_FRAME) {
            clearStage();
        }
        boolean accelerate = secondBossDefeated && StageTwoTimeline.FAST_DELAYS[frame] > 0;
        stageTwoFastPending = accelerate && !stageTwoFast;
        double delay = accelerate ? StageTwoTimeline.FAST_DELAYS[frame] : StageTwoTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        spawnWave(StageTwoTimeline.SPAWNS[frame]);
    }

    private void updateStageTwoBeforeScroll() {
        if (stageTwoFastPending) {
            stageTwoFastPending = false;
            stageTwoFast = true;
        }
        if (authoredFrame == 133 && timelineHeld) {
            timelineClock = 0;
            enterStageTwoFrame(133);
        } else if (authoredFrame == 130 || authoredFrame == 131) {
            scrolling = false;
            timelineHeld = true;
            authoredFrame = secondBossDefeated ? 133 : 131;
            if (secondBossDefeated) stageTwoFast = false;
        }
    }

    private void enterStageThreeFrame(int frame) {
        if (frame == 149) {
            timelineHeld = true;
        } else if (frame == 152) {
            timelineHeld = false;
            timelineClock = 0;
        }
        double delay = StageThreeTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        spawnWave(StageThreeTimeline.SPAWNS[frame]);
    }

    private void enterStageFourFrame(int frame) {
        if (frame == 119) {
            timelineHeld = true;
            scrolling = false;
        } else if (frame == 120) {
            timelineHeld = false;
            timelineClock = 0;
            scrolling = true;
        } else if (frame == StageFourTimeline.LAST_FRAME) {
            clearStage();
        }
        double delay = StageFourTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        spawnWave(StageFourTimeline.SPAWNS[frame]);
    }

    private void enterStageFiveFrame(int frame) {
        if (frame == 200) {
            // Wave 200 first becomes visible, then its action attaches the boss and stops at 201.
            timelineHeld = true;
            return;
        }
        double delay = StageFiveTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        spawnWave(StageFiveTimeline.SPAWNS[frame]);
        if (frame == 202) {
            timelineHeld = false;
            // The backdrop resumes the wave before its clock callback on the same tick.
            timelineClock = StageFiveTimeline.CLOCK_INCREMENT;
            scrolling = false;
        }
    }

    private void enterStageSixFrame(int frame) {
        if (frame == 198) return;
        double delay = StageSixTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        if (frame == 3) {
            meteorSpawnWait = random.nextInt(12) + 1;
        } else if (frame == 5) {
            meteorSpawnWait = 0;
        } else if (frame == 195) {
            asteroidBossPending = true;
            return;
        } else if (frame == 196 || frame == StageSixTimeline.LAST_FRAME) {
            timelineHeld = true;
        } else if (frame == 197) {
            timelineHeld = false;
            timelineClock = StageSixTimeline.CLOCK_INCREMENT;
            if (!scrolling) {
                scrollY = Math.min(scrollY + scrollStep(), scrollLimit());
            }
            scrolling = true;
        }
        spawnWave(StageSixTimeline.SPAWNS[frame]);
    }

    private void enterStageSevenFrame(int frame) {
        if (frame == 94) return;
        double delay = StageSevenTimeline.DELAYS[frame];
        if (delay > 0 && frame != 3) timelineDelay = delay;
        // The source timeline places/removes asteroid emitter 1697 at depth 9.
        if (frame == 3 || frame == 14 || frame == 59 || frame == 80) {
            meteorSpawnWait = random.nextInt(5) + 1;
            asteroidEmitterPlacementTick = stageTick;
        } else if (frame == 5 || frame == 38 || frame == 67 || frame == 91) {
            meteorSpawnWait = 0;
        } else if (frame == 90) {
            battleshipBossPending = true;
            return;
        } else if (frame == 92 || frame == StageSevenTimeline.LAST_FRAME) {
            timelineHeld = true;
        } else if (frame == 93) {
            timelineHeld = false;
            timelineClock = StageSevenTimeline.CLOCK_INCREMENT;
        }
        spawnWave(StageSevenTimeline.SPAWNS[frame]);
    }

    private void enterStageEightFrame(int frame) {
        if (frame >= 182) {
            // These authored frame actions run after the placement becomes visible.
            if (frame == 188 || frame == 189 || frame == StageEightTimeline.LAST_FRAME) timelineHeld = true;
            hqWaveActionPending = frame != StageEightTimeline.LAST_FRAME;
            return;
        }
        double delay = StageEightTimeline.DELAYS[frame];
        if (delay > 0) timelineDelay = delay;
        switch (frame) {
            case 92:
                meteorSpawnWait = random.nextInt(7) + 1;
                break;
            case 138:
                meteorSpawnWait = 0;
                break;
            default:
                break;
        }
        spawnWave(StageEightTimeline.SPAWNS[frame]);
    }

    private void runHqWaveAction() {
        hqWaveActionPending = false;
        double delay = StageEightTimeline.DELAYS[authoredFrame];
        if (delay > 0) timelineDelay = delay;
        if (authoredFrame == 188) {
            scrolling = false;
            hqScrollStopTick = stageTick;
        } else if (authoredFrame == 189) {
            timelineHeld = false;
            timelineClock = 0;
            scrolling = true;
            meteorSpawnWait = 0;
            hqCrystalEmitter = false;
        }
        spawnWave(StageEightTimeline.SPAWNS[authoredFrame]);
    }

    private void updateHqDiamondVolley() {
        hqDiamondVolley = Math.round(random.nextDouble() * 0.5025) == 1;
    }

    private void updateHqBossTanks(RaidenHqBoss boss) {
        // Each boss attachment keeps its own latched delay for the same two source depths.
        if ((boss.leftTankWait > 0 || hqTankSlotAvailable(hqLeftTank)) && ++boss.leftTankWait > 90) {
            boss.leftTankWait = 0;
            if (hqLeftTank != null) hqLeftTank.removed = true;
            hqLeftTank = spawnEnemy(EnemyType.RTANK2, 59, 0);
        }
        if ((boss.rightTankWait > 0 || hqTankSlotAvailable(hqRightTank)) && ++boss.rightTankWait > 90) {
            boss.rightTankWait = 0;
            if (hqRightTank != null) hqRightTank.removed = true;
            hqRightTank = spawnEnemy(EnemyType.RTANK2, 240, 0);
        }
    }

    private static boolean hqTankSlotAvailable(Enemy tank) {
        return tank == null || tank.removed || tank.hqTank.gone || tank.frame == 1;
    }

    private void updateMeteorEmitter() {
        if (stageNumber == 7) {
            updateBattleshipAsteroidEmitter();
            return;
        }
        if (stageNumber == 8) {
            updateHqCrystalEmitter();
            return;
        }
        if (meteorSpawnWait == 0 || --meteorSpawnWait > 0) return;
        meteorSpawnWait = random.nextInt(12) + 1;
        spawnMeteor(EnemyType.EMERALD, random.nextDouble() * 200 + 50, -27);
    }

    private Enemy spawnMeteor(EnemyType type, double x, double y) {
        Enemy meteor = new Enemy(nextEntityId++, type, x, y, difficulty.scale);
        meteor.meteorWidth = (random.nextInt(3) + 1) * 12;
        meteor.hp = difficulty.scale * meteor.meteorWidth * 0.75;
        meteor.horizontalSpeed = (random.nextDouble() * 2 - 1) * 2;
        meteor.diveSpeed = random.nextDouble() * 4 + 1;
        enemies.add(meteor);
        return meteor;
    }

    private void updateHqCrystalEmitter() {
        if (hqCrystalSpawnPending) {
            hqCrystalSpawnPending = false;
            hqCrystalSpawnTick = stageTick;
            Enemy crystal = spawnMeteor(EnemyType.CRYSTAL, flashCoordinate(random.nextDouble() * 200 + 50), -26.1);
            crystal.y *= RaidenHqBoss.STAGE_Y_SCALE;
        }
        if (hqCrystalStartPending) {
            hqCrystalStartPending = false;
            meteorSpawnWait = random.nextInt(7) + 1;
        }
        if (meteorSpawnWait == 0 || --meteorSpawnWait > 0) return;
        meteorSpawnWait = random.nextInt(9) + 1;
        hqCrystalSpawnPending = true;
    }

    private void updateBattleshipAsteroidEmitter() {
        if (battleshipAsteroidPending) {
            // Sprite 907 initializes on the tick after emitter 1697 attaches it.
            battleshipAsteroidPending = false;
            double x = flashCoordinate(random.nextDouble() * 200 + 50);
            Enemy rock = new Enemy(nextEntityId++, EnemyType.ASTEROID, x, -28.85, difficulty.scale);
            rock.asteroidSpawnTick = stageTick;
            rock.meteorWidth = (random.nextInt(3) + 1) * 12;
            rock.hp = difficulty.scale * rock.meteorWidth * 0.75;
            rock.horizontalSpeed = random.nextDouble() * 6 - 3;
            rock.diveSpeed = random.nextDouble() * 4 + 2;
            enemies.add(rock);
        }
        if (meteorSpawnWait > 0 && stageTick != asteroidEmitterPlacementTick && --meteorSpawnWait == 0) {
            meteorSpawnWait = random.nextInt(5) + 1;
            battleshipAsteroidPending = true;
        }
    }

    private void advanceBossHandoff() {
        if (pendingBoss == null || --pendingBossTicks > 0) return;
        spawnEnemy(pendingBoss, pendingBossX, pendingBossY);
        pendingBoss = null;
    }

    private void clearStage() {
        phase = Phase.STAGE_CLEAR;
        phaseTick = 0;
        resultsFrame = 1;
        requestedBomb = null;
        emit(Event.STAGE_CLEAR, shipX, shipY);
    }

    private void updateStageResults() {
        phaseTick++;
        // Sprite 541 waits on its first frame until the ship's normal frame returns.
        if (resultsFrame == 1) {
            if (deathTicks > 0 || respawnTicks > 0) return;
            resultsFrame = 3;
            resultsShipStepX = (150 - shipX) / 26;
            resultsShipStepY = (250 - shipY) / 26;
            moveResultsShip();
        }

        double terrainEnd = resultsTerrainEnd();
        // Basalt City and Asteroid Belt keep both terrain callbacks during Results.
        double resultsScrollStep = stageNumber == 2 ? 1.55 : scrollStep();
        if (stageNumber >= 7) {
            // The Results controller checks the backdrop before its scroll callback.
            scrolling = scrollY < terrainEnd;
            scrollY = scrolling ? scrollY + resultsScrollStep : terrainEnd;
        } else {
            scrollY = stageNumber == 6 ? asteroidWarpScroll()
                    : Math.min(terrainEnd, scrollY + (scrollY < terrainEnd ? resultsScrollStep : 0));
            scrolling = stageNumber == 6 || scrollY < terrainEnd;
        }

        if (resultsFrame == 223) {
            if (++resultsWait >= (stageNumber == 5 ? 91 : 121) && scrollY >= terrainEnd) {
                resultsFrame = 225;
                emit(Event.RESULTS_TRANSFER, shipX, shipY);
            }
            return;
        }
        if (resultsFrame == 225) {
            if (resultsBonusRemaining == 0) {
                resultsFrame = RESULTS_READY_FRAME;
                emit(Event.RESULTS_READY, shipX, shipY);
            } else {
                resultsBonusRemaining -= 1000;
                score += 1000;
            }
            return;
        }
        if (resultsFrame == RESULTS_READY_FRAME) return;
        if (++resultsFrame == 222) {
            resultsFrame = 223;
            resultsWait = 0;
        }
        if (resultsFrame <= 27) moveResultsShip();
        switch (resultsFrame) {
            case 4:
                resultsBombs = bombs;
                resultsCommonMedals = commonMedals;
                resultsRareMedals = rareMedals;
                emit(Event.RESULTS_REVEAL, shipX, shipY);
                break;
            case 6:
                long medalCount = (long) resultsCommonMedals + resultsRareMedals;
                stageBonus = (int) Math.min(1000L, Math.max(1, resultsBombs) * Math.max(1L, medalCount)) * 1000;
                resultsBonusRemaining = stageBonus;
                break;
            case 28:
                shipX = 150;
                shipY = 250;
                break;
            case 145:
            case 155:
            case 165:
                emit(Event.RESULTS_ROW, shipX, shipY);
                break;
            case 195:
                emit(Event.RESULTS_COUNT, shipX, shipY);
                break;
            default:
                break;
        }
    }

    private void moveResultsShip() {
        shipX = flashCoordinate(shipX + resultsShipStepX);
        shipY = flashCoordinate(shipY + resultsShipStepY);
    }

    private double resultsTerrainEnd() {
        switch (stageNumber) {
            case 5: return StageFiveTimeline.SCROLL_END;
            case 6: return -StageSixTimeline.BACKDROP_START_Y;
            case 7: return -StageSevenTimeline.BACKDROP_START_Y;
            case 8: return -StageEightTimeline.BACKDROP_START_Y;
            default: return scrollLimit();
        }
    }

    private double asteroidWarpScroll() {
        double backdropY = roundedPosition(scrollY + StageSixTimeline.BACKDROP_START_Y);
        // The warp clip and the backdrop each write the Flash coordinate once per tick.
        backdropY = flashCoordinate(backdropY + 13.0 / 6.0);
        backdropY = flashCoordinate(backdropY + 5.0 / 6.0);
        return backdropY - StageSixTimeline.BACKDROP_START_Y;
    }

    private void updateAsteroidWreck() {
        if (stageNumber != 6 || !scrolling || Double.isNaN(asteroidWreckY)) return;
        asteroidWreckY = phase == Phase.STAGE_CLEAR ? roundedPosition(asteroidWreckY + 3)
                : flashCoordinate(asteroidWreckY + 5.0 / 6.0);
        if (asteroidWreckY >= 430) asteroidWreckX = asteroidWreckY = Double.NaN;
    }

    private void updateHqWrecks() {
        if (stageNumber != 8) return;
        for (HqTankWreck wreck : hqTankWrecks) {
            if (wreck.attachedTick == stageTick) continue;
            wreck.age++;
            if (scrolling) wreck.y += 2;
        }
        hqTankWrecks.removeIf(wreck -> wreck.y >= RaidenHqTank.WRECK_LIMIT);
        if (!scrolling) return;
        hqMidWreckY += 2;
        hqCoreWreckY += 2;
        if (hqMidWreckY >= 389) hqMidWreckX = hqMidWreckY = Double.NaN;
        if (hqCoreWreckY >= 462) hqCoreWreckX = hqCoreWreckY = Double.NaN;
    }

    private double scrollStep() {
        if (stageNumber == 5) {
            boolean negativeBackdropY = scrollY < StageFiveTimeline.SCROLL_END;
            if (fifthBossDefeated) {
                return negativeBackdropY ? FACTORY_ESCAPE_NEGATIVE_STEP : FACTORY_ESCAPE_POSITIVE_STEP;
            }
            return negativeBackdropY ? StageOneTimeline.SCROLL_INCREMENT : POSITIVE_BACKDROP_STEP;
        }
        if (stageNumber == 8) {
            boolean negativeBackdropY = scrollY < -StageEightTimeline.BACKDROP_START_Y;
            if (authoredFrame >= 189) {
                double y = roundedPosition(scrollY + StageEightTimeline.BACKDROP_START_Y);
                double boost = authoredFrame < 191 ? 7.0 / 6.0 : 5.0 / 6.0;
                return flashCoordinate(flashCoordinate(y + boost) + 5.0 / 6.0) - y;
            }
            return negativeBackdropY ? StageOneTimeline.SCROLL_INCREMENT : POSITIVE_BACKDROP_STEP;
        }
        if (stageNumber == 6 && scrollY >= -StageSixTimeline.BACKDROP_START_Y
                || stageNumber == 7 && scrollY >= -StageSevenTimeline.BACKDROP_START_Y) {
            return POSITIVE_BACKDROP_STEP;
        }
        return stageTwoFast ? 2.55 : StageOneTimeline.SCROLL_INCREMENT;
    }

    private double scrollLimit() {
        // The terminal terrain frame is removed only after crossing the bottom edge.
        if (stageNumber == 5) return FACTORY_SCROLL_END + 0.05;
        if (stageNumber == 6) return ASTEROID_SCROLL_END + 0.05;
        if (stageNumber >= 7) return Double.POSITIVE_INFINITY;
        if (stageNumber == 4) return StageFourTimeline.SCROLL_END;
        if (stageNumber == 3) return timelineHeld && !thirdBossDefeated
                ? StageThreeTimeline.COMBAT_SCROLL_END : StageThreeTimeline.SCROLL_END;
        return stageNumber == 1 ? StageOneTimeline.SCROLL_END : StageTwoTimeline.SCROLL_END;
    }

    private double timelineDelay(int frame) {
        if (stageNumber == 8) return StageEightTimeline.DELAYS[frame];
        if (stageNumber == 7) return StageSevenTimeline.DELAYS[frame];
        if (stageNumber == 6) return StageSixTimeline.DELAYS[frame];
        if (stageNumber == 5) return StageFiveTimeline.DELAYS[frame];
        if (stageNumber == 4) return StageFourTimeline.DELAYS[frame];
        if (stageNumber == 3) return StageThreeTimeline.DELAYS[frame];
        return stageNumber == 1 ? StageOneTimeline.DELAYS[frame] : StageTwoTimeline.DELAYS[frame];
    }

    private double clockIncrement() {
        if (stageNumber == 8) return StageEightTimeline.CLOCK_INCREMENT;
        if (stageNumber == 7) return StageSevenTimeline.CLOCK_INCREMENT;
        if (stageNumber == 6) return StageSixTimeline.CLOCK_INCREMENT;
        if (stageNumber == 5) return StageFiveTimeline.CLOCK_INCREMENT;
        if (stageNumber == 4) return StageFourTimeline.CLOCK_INCREMENT;
        if (stageNumber == 3) return StageThreeTimeline.CLOCK_INCREMENT;
        return stageNumber == 1 ? StageOneTimeline.CLOCK_INCREMENT : StageTwoTimeline.CLOCK_INCREMENT;
    }

    private void spawnWave(StageOneTimeline.Spawn[] spawns) {
        if (spawns == null) return;
        for (StageOneTimeline.Spawn spawn : spawns) {
            EnemyType type = spawn.type;
            if (type == EnemyType.VULTURE_LEFT && shipX > 150) {
                type = EnemyType.VULTURE_RIGHT;
            } else if (type == EnemyType.SPIRAL_RIGHT) {
                if (shipX < 150) {
                    type = shipY < 96 ? EnemyType.SPIRAL_LEFT_TOP : EnemyType.SPIRAL_LEFT;
                } else if (shipY < 96) {
                    type = EnemyType.SPIRAL_RIGHT_TOP;
                }
            }
            spawnEnemy(type, spawn.x, spawn.y);
        }
    }

    private Enemy spawnEnemy(EnemyType type, double x, double y) {
        double initialY = Double.isNaN(type.initialY) ? y : type.initialY;
        if (type.randomX()) x = random.nextInt(201) + 50;
        switch (type) {
            case TANK2: case WTANK2: x = -16; break;
            case TANK2Z: case WTANK2Z: x = 316; break;
            case BOX2: case FPLANE: x = random.nextInt(250) + 25; break;
            case AIRSHIP: case BOSS2: case BOAT: case BOSS3: case BOSS4A: case BOSS4B:
            case BOSS5A: case LASERJET: case BOSS6: case BOSS7:
            case BOSS8: case RUBY8: x = 150; break;
            case BOMBER2: x = 160; break;
            case SPACESHIP: case SPACESHIP2: x = 68; break;
            case COPTER: x = 260; break;
            case LIFT2: x = -16; break;
            case ASTEROID_BASE: x = 40; break;
            case RUBY6: x = 155; break;
            case SPIRAL_RIGHT: case SPIRAL_LEFT:
                initialY = 50 + random.nextDouble() * 100;
                x = type == EnemyType.SPIRAL_RIGHT ? -16 : 316;
                break;
            case SPIRAL_RIGHT_TOP: x = -16; break;
            case SPIRAL_LEFT_TOP: x = 316; break;
            case TURRET: x = 200; break;
            case TURRET2: x = 80; break;
            case CAR: x = 312; break;
            case VULTURE_LEFT: case VULTURE_RIGHT:
                x = type == EnemyType.VULTURE_LEFT ? 305 : -5;
                initialY = random.nextInt(200) + 50;
                break;
            default: break;
        }
        Enemy enemy = new Enemy(nextEntityId++, type, x, initialY, difficulty.scale);
        if (type == EnemyType.FLY3 || stageNumber == 1 && (type == EnemyType.FLY || type == EnemyType.FLY2)) {
            enemy.flyerBank = new FlyerBank();
        }
        if (enemy.hqDiamond != null) enemy.y *= RaidenHqBoss.STAGE_Y_SCALE;
        if (enemy.basalt != null) enemy.basalt.spawnTick = stageTick;
        if (enemy.factory != null) {
            enemy.factory.spawnTick = stageTick;
            if (type == EnemyType.BOSS5A) {
                enemy.frame = 3;
                enemy.positionFrame = 3;
                enemy.age = 1;
                emit(Event.FACTORY_WARNING, enemy.x, enemy.y);
            }
        }
        if (enemy.asteroid != null) {
            enemy.asteroid.spawnTick = stageTick;
            enemy.asteroid.start(random);
            enemy.frame = 2;
            enemy.age = 1;
            enemy.dropTicks = 1;
        }
        if (enemy.battleship != null) {
            enemy.battleship.spawnTick = stageTick;
            enemy.battleship.trackWithoutCachedPosition(shipX, shipY);
            enemy.battleship.approachLottery(shipX, shipY, random);
            enemy.frame = 2;
            enemy.age = 1;
            enemy.dropTicks = 1;
            registerShipBlastTarget(enemy);
        }
        if (enemy.hqBoss != null) {
            enemy.hqBoss.spawnTick = stageTick;
            updateLiveHqBoss(enemy);
        }
        if (type == EnemyType.FLY || type == EnemyType.FLY2 || type == EnemyType.FLY3 || isDesertBossPart(type)) {
            enemy.frame = 2;
        }
        if (type == EnemyType.FLY4 || type.spiral()) {
            enemy.shootsOnEntry = random.nextInt(3) == 1;
            if (type == EnemyType.FLY4) enemy.rotation = 180;
        }
        if (type == EnemyType.FPLANE || type == EnemyType.FPLANE2) {
            double offset = type == EnemyType.FPLANE2 ? 48 : random.nextDouble() * 96;
            enemy.horizontalSpeed = (shipX - x + (x < shipX ? offset : -offset)) / 45;
        }
        if (type == EnemyType.GLIDER) enemy.diveSpeed = random.nextDouble() * 2 + 1;
        if (type == EnemyType.FLY5) {
            enemy.rotation = 180;
            enemy.diveSpeed = 2;
            enemy.attackTicks = 25;
        }
        if (type == EnemyType.DIAMOND2) initializeHqDiamond2(enemy);
        if (type == EnemyType.SUBMTANK) enemy.shootsOnEntry = random.nextInt(2) == 1;
        enemies.add(enemy);
        if (type == EnemyType.SPACESHIP) {
            spawnEnemy(EnemyType.UTANK, x, initialY + 115);
            spawnEnemy(EnemyType.UTANK, x, initialY + 65);
        } else if (type == EnemyType.SPACESHIP2) {
            spawnEnemy(EnemyType.SUBMTANK, x - 40, initialY + 25);
            spawnEnemy(EnemyType.SUBMTANK, x + 40, initialY + 25);
        }
        return enemy;
    }

    private void moveShip(Input input) {
        double steer = difficulty.steering();
        if (input.left()) shipX -= steer;
        if (input.right()) shipX += steer;
        if (input.up()) shipY -= steer;
        if (input.down()) shipY += steer;
        shipX = Math.max(15, Math.min(285, shipX));
        clampShipY();
    }

    private void resetFireControllers() {
        vulcanPhase = VulcanPhase.EARLY;
        vulcanLevel = 0;
        vulcanOccupiedBeforeMotion = -1;
        vulcanPendingGroup = -1;
        vulcanPendingLanes = 0;
        nuclearPoll = NuclearPoll.EARLY;
        nuclearControllerLevel = 0;
        nuclearOccupiedBeforeMotion = -1;
        nuclearPendingGroup = -1;
        laserVolley = null;
        homingDelay = 0;
        nextHomingGroup = 0;
        plasmaTicks = 0;
        plasmaAim = 0;
        plasmaLevel = 0;
        plasmaLocked = false;
        plasmaArcs.clear();
        for (int i = 0; i < plasmaTargets.length; i++) plasmaTargets[i] = null;
    }

    private void updateFire(Input input, boolean deferPlasma) {
        int nuclearLevel = weapons.secondary() == WeaponInventory.Secondary.NUCLEAR ? weapons.secondaryLevel() : 0;
        if (nuclearLevel != nuclearControllerLevel) {
            nuclearControllerLevel = nuclearLevel;
            nuclearPoll = NuclearPoll.EARLY;
        }
        int level = weapons.primaryLevel();
        boolean firing = input.fire();
        updateVulcan(firing, weapons.primary() == WeaponInventory.Primary.VULCAN ? level : 0);
        if (weapons.primary() != WeaponInventory.Primary.PLASMA) {
            plasmaArcs.clear();
            plasmaLevel = 0;
        }
        if (weapons.primary() != WeaponInventory.Primary.LASER) laserVolley = null;
        if (weapons.secondary() != WeaponInventory.Secondary.HOMING || weapons.secondaryLevel() < 4) {
            homingDelay = 0;
            nextHomingGroup = 0;
        }
        if (level > 0) {
            switch (weapons.primary()) {
                case VULCAN:
                    break;
                case LASER:
                    updateLaserVolley(firing, level);
                    break;
                case PLASMA:
                    if (!deferPlasma) updatePlasma(input, level);
                    break;
            }
        }
        switch (weapons.secondary()) {
            case NUCLEAR:
                pollNuclear(firing);
                break;
            case HOMING:
                updateHomingVolley(firing, weapons.secondaryLevel());
                break;
            case NONE:
                break;
        }
    }

    private void updateVulcan(boolean firing, int level) {
        if (vulcanPendingGroup >= 0) {
            // The late callback already played the root shot clips. Releasing fire cannot undo it.
            launchVulcanGroup(vulcanLevel, vulcanPendingGroup, vulcanPendingLanes);
            vulcanPendingGroup = -1;
        }
        if (level != vulcanLevel) {
            // Changing power replaces the selector. Existing root shot clips continue their flight.
            vulcanLevel = level;
            vulcanPhase = VulcanPhase.EARLY;
        }
        if (level == 0) return;

        switch (vulcanPhase) {
            case EARLY:
                if (!firing) break;
                int group = firstFreeVulcanGroup(level, occupiedVulcanLanes());
                if (group < 0) break;
                launchVulcanGroup(level, group, scheduleVulcanLanes(level, group, 0));
                vulcanPhase = VulcanPhase.LATE;
                break;
            case LATE:
                if (firing) vulcanOccupiedBeforeMotion = occupiedVulcanLanes();
                else vulcanPhase = VulcanPhase.SKIP;
                break;
            case PENDING:
                vulcanPhase = VulcanPhase.LATE;
                break;
            case SKIP:
                vulcanPhase = VulcanPhase.EARLY;
                break;
        }
    }

    private void finishVulcanTick() {
        if (vulcanOccupiedBeforeMotion < 0) return;
        int group = firstFreeVulcanGroup(vulcanLevel, occupiedVulcanLanes());
        int beforeMotion = vulcanOccupiedBeforeMotion;
        vulcanOccupiedBeforeMotion = -1;
        if (group < 0) {
            vulcanPhase = VulcanPhase.SKIP;
            return;
        }
        vulcanPendingLanes = scheduleVulcanLanes(vulcanLevel, group, beforeMotion);
        vulcanPendingGroup = vulcanPendingLanes == 0 ? -1 : group;
        vulcanPhase = VulcanPhase.PENDING;
    }

    private int occupiedVulcanLanes() {
        int occupied = 0;
        for (Projectile projectile : projectiles) {
            if (projectile.type == ProjectileType.VULCAN && !projectile.removed) {
                occupied |= 1 << (projectile.group * WeaponPatterns.VULCAN_MAX_LANES + projectile.vulcanLane);
            }
        }
        return occupied;
    }

    private static int firstFreeVulcanGroup(int level, int occupied) {
        int needed = WeaponPatterns.vulcanLaneMask(level);
        for (int group = 0; group < WeaponPatterns.VULCAN_GROUPS; group++) {
            if ((occupied & (needed << (group * WeaponPatterns.VULCAN_MAX_LANES))) == 0) return group;
        }
        return -1;
    }

    private int scheduleVulcanLanes(int level, int group, int occupiedBeforeMotion) {
        int selected = WeaponPatterns.vulcanLaneMask(level);
        int upgraded = WeaponPatterns.vulcanUpgradeMask(level);
        int oldUpgrades = vulcanUpgradedLanes[group];
        vulcanUpgradedLanes[group] = (oldUpgrades & ~selected) | upgraded;
        // Replacing the wrapper creates an idle child. A lane that just reset can also absorb play.
        int changed = oldUpgrades ^ upgraded;
        int justReset = occupiedBeforeMotion >>> (group * WeaponPatterns.VULCAN_MAX_LANES);
        emit(Event.FIRE, shipX, shipY);
        return selected & ~(changed | justReset);
    }

    private void launchVulcanGroup(int level, int group, int activeLanes) {
        if (activeLanes == 0) return;
        WeaponPatterns.Shot[] shots = WeaponPatterns.vulcan(level);
        for (int lane = 0; lane < shots.length; lane++) {
            if ((activeLanes & (1 << lane)) != 0) {
                Projectile projectile = launchShot(ProjectileType.VULCAN, shots[lane], level, group);
                projectile.vulcanLane = lane;
            }
        }
    }

    private void updateLaserVolley(boolean firing, int level) {
        if (laserVolley == null || laserLevel != level) {
            laserVolley = null;
            if (!firing || !groupFree(ProjectileType.LASER, 0)) return;
            laserVolley = WeaponPatterns.laser(level);
            laserLevel = level;
            laserCursor = 0;
            laserVolleyTick = 0;
            // Sprites 1475–1482 jump to frame 3, starting 1474 and the first lane together.
            emit(Event.LASER_FIRE, shipX, shipY);
        }
        if (laserVolley[laserCursor].delayTicks() == laserVolleyTick) {
            launchShot(ProjectileType.LASER, laserVolley[laserCursor++], level, 0);
            if (laserCursor == laserVolley.length) laserVolley = null;
        }
        laserVolleyTick++;
    }

    private void pollNuclear(boolean firing) {
        switch (nuclearPoll) {
            case EARLY:
                if (!firing) return;
                int group = freeNuclearGroup(occupiedNuclearGroups());
                if (group < 0) return;
                if (nuclearHolderLevels[group] == nuclearControllerLevel) launchNuclear(nuclearControllerLevel, group);
                else nuclearHolderLevels[group] = nuclearControllerLevel;
                nuclearPoll = NuclearPoll.LATE;
                break;
            case LATE:
                nuclearOccupiedBeforeMotion = firing ? occupiedNuclearGroups() : -1;
                nuclearPoll = NuclearPoll.SKIP_BEFORE_EARLY;
                break;
            case SKIP_BEFORE_EARLY:
                nuclearPoll = NuclearPoll.EARLY;
                break;
            case SKIP_BEFORE_LATE:
                nuclearPoll = NuclearPoll.LATE;
                break;
        }
    }

    private void finishNuclearPoll() {
        if (nuclearOccupiedBeforeMotion < 0) return;
        int group = freeNuclearGroup(occupiedNuclearGroups());
        if (group >= 0) {
            // Frame two seeks back to frame one after the holders advance.
            // Replacing a clip or resetting it on this tick consumes the poll without publishing a launch.
            if (nuclearHolderLevels[group] != nuclearControllerLevel) {
                nuclearHolderLevels[group] = nuclearControllerLevel;
            } else if ((nuclearOccupiedBeforeMotion & (1 << group)) == 0) {
                nuclearPendingGroup = group;
                nuclearPendingLevel = nuclearControllerLevel;
            }
            nuclearPoll = NuclearPoll.SKIP_BEFORE_LATE;
        }
        nuclearOccupiedBeforeMotion = -1;
    }

    private int occupiedNuclearGroups() {
        int occupied = 0;
        for (Projectile missile : projectiles) {
            if (!missile.removed && missile.type == ProjectileType.NUCLEAR) occupied |= 1 << missile.group;
        }
        return occupied;
    }

    private static int freeNuclearGroup(int occupied) {
        for (int group = 0; group < WeaponPatterns.NUCLEAR_SLOTS; group++) {
            if ((occupied & (1 << group)) == 0) return group;
        }
        return -1;
    }

    private void launchPendingNuclear() {
        if (nuclearPendingGroup < 0) return;
        launchNuclear(nuclearPendingLevel, nuclearPendingGroup);
        nuclearPendingGroup = -1;
    }

    private void launchNuclear(int level, int group) {
        Projectile missile = launchShot(ProjectileType.NUCLEAR, WeaponPatterns.nuclear(level)[0], level, group);
        missile.nuclearAwaitingAnchor = level == 1;
    }

    private void updateHomingVolley(boolean firing, int level) {
        if (homingDelay > 0 && --homingDelay > 0) return;
        if (!firing || !groupFree(ProjectileType.HOMING, nextHomingGroup)) return;
        fireHomingGroup(level, nextHomingGroup);
        if (level == 4) {
            // The controller stays at the next group's gate until fire and all four slots are ready.
            nextHomingGroup = 1 - nextHomingGroup;
            homingDelay = WeaponPatterns.HOMING_SECOND_WAVE_DELAY;
        }
    }

    private void fireHomingGroup(int level, int group) {
        int delay = group == 0 ? 0 : WeaponPatterns.HOMING_SECOND_WAVE_DELAY;
        int choices = targetRosterSize() - homingGroupSize(level) + 1;
        int start = choices > 0 ? random.nextInt(choices) : 0;
        int slot = 0;
        for (WeaponPatterns.Shot shot : WeaponPatterns.homing(level)) {
            if (shot.delayTicks() == delay) {
                Projectile missile = launchShot(ProjectileType.HOMING, shot, level, group);
                missile.homingLaunchSlot = slot++;
                missile.homingLaunchStart = start;
            }
        }
    }

    private static int homingGroupSize(int level) {
        return level == 1 ? 2 : 4;
    }

    private void assignHomingLaunchTargets() {
        int count = -1;
        // Level one assigns on the tick after dispatch. Higher levels assign on the dispatch tick.
        // Child launch callbacks read the live roster in descending slot order.
        for (int index = projectiles.size() - 1; index >= 0; index--) {
            Projectile missile = projectiles.get(index);
            if (missile.homingLaunchSlot < 0 || missile.removed || missile.age != (missile.level == 1 ? 1 : 0)) continue;
            if (count < 0) count = targetRosterSize();
            int size = homingGroupSize(missile.level);
            int targetIndex;
            if (count >= size) {
                int start = count == size ? 0 : missile.homingLaunchStart;
                targetIndex = start + missile.homingLaunchSlot;
            } else if (missile.level == 1 || count == 0) {
                targetIndex = 0;
            } else {
                targetIndex = random.nextInt(count);
            }
            missile.target = weaponTargetAt(targetIndex);
            missile.homingLaunchSlot = -1;
        }
    }

    private boolean groupFree(ProjectileType type, int group) {
        for (Projectile projectile : projectiles) {
            if (!projectile.removed && projectile.type == type && projectile.group == group) return false;
        }
        return true;
    }

    private Projectile obtainProjectile() {
        Projectile spare = spareProjectiles.pollLast();
        return spare != null ? spare : new Projectile();
    }

    // Only reclaim after every callback for this tick. Preserve the order of surviving slots.
    private void recycleProjectiles(boolean all) {
        int kept = 0;
        for (int i = 0; i < projectiles.size(); i++) {
            Projectile shot = projectiles.get(i);
            if (!all && !shot.removed) {
                if (kept != i) projectiles.set(kept, shot);
                kept++;
            } else if (spareProjectiles.size() < 192) {
                shot.target = null;
                shot.pattern = null;
                shot.enemyShotCast = null;
                shot.enemyShotBounds = null;
                spareProjectiles.addLast(shot);
            }
        }
        while (projectiles.size() > kept) projectiles.remove(projectiles.size() - 1);
    }

    private Projectile launchShot(ProjectileType type, WeaponPatterns.Shot shot, int level, int group) {
        double direction = Math.toRadians(shot.rotation());
        Projectile projectile = obtainProjectile();
        projectile.launch(nextEntityId++, type, shot.symbolId(), 1,
                shipX + shot.offsetX(), shipY + shot.offsetY(), shot.speed() * Math.sin(direction),
                -shot.speed() * Math.cos(direction), shot.rotation());
        projectile.pattern = shot;
        projectile.movementRegistrationTick = stageTick;
        projectile.level = level;
        projectile.group = group;
        projectile.speed = shot.speed();
        projectiles.add(projectile);
        return projectile;
    }

    private Enemy randomWeaponTarget() {
        int count = targetRosterSize();
        if (count == 0) return null;
        return weaponTargetAt(random.nextInt(count));
    }

    private Enemy weaponTargetAt(int index) {
        for (Enemy candidate : enemies) {
            if (!candidate.asteroidGone && index-- == 0) {
                return candidate.removed || !canDamage(candidate) ? null : candidate;
            }
        }
        return null;
    }

    private int targetRosterSize() {
        int count = enemies.size();
        // Sprite 907 removes itself from planeArray at the award while its burst remains on screen.
        if (stageNumber == 7) {
            for (Enemy enemy : enemies) if (enemy.asteroidGone) count--;
        }
        return count;
    }

    private void updatePlasma(Input input, int level) {
        if (plasmaLevel != level) {
            plasmaLevel = level;
            plasmaTicks = 0;
            plasmaAim = 0;
            for (int i = 0; i < plasmaTargets.length; i++) plasmaTargets[i] = null;
        }
        plasmaTicks++;
        plasmaArcs.clear();
        if (!input.fire()) return;
        plasmaGlareAngle = (plasmaGlareAngle + 5) % 360;
        WeaponPatterns.PlasmaPattern pattern = WeaponPatterns.plasma(level);
        // Detectors read the damage written with the beam, including a tick where the roster just shrank.
        plasmaContactDamage = pattern.damage(targetRosterSize());
        int step = pattern.steeringStep();
        int limit = pattern.steeringLimit();
        if (input.right()) plasmaAim = Math.min(limit, plasmaAim + step);
        if (input.left()) plasmaAim = Math.max(-limit, plasmaAim - step);
        if (!input.left() && !input.right()) plasmaAim -= Integer.signum(plasmaAim) * Math.min(Math.abs(plasmaAim), step);
        int jitter = random.nextInt(WeaponPatterns.PLASMA_RANDOM_RANGE);
        for (int i = 0; i < plasmaTargets.length; i++) {
            if (plasmaTargets[i] != null && plasmaTargets[i].leftTargetRoster()) plasmaTargets[i] = null;
        }
        repairPlasmaTargets();
        Enemy target = plasmaTargets[0];
        plasmaLocked = target != null;
        if (target == null) {
            plasmaArcs.add(new PlasmaArc(shipX, shipY - 12, shipX + jitter / 4.0 - 4, shipY - 256,
                    shipX + plasmaAim, Math.min(shipY - 400, flightTop - 50)));
        } else {
            plasmaArcs.add(new PlasmaArc(shipX, shipY - 12, shipX + jitter + plasmaAim * 0.65 - pattern.firstControlShift(),
                    shipY - 256 + jitter, target.x, target.y));
            for (int i = 1; i < pattern.segments(); i++) {
                Enemy next = plasmaTargets[i];
                if (next != null) {
                    plasmaArcs.add(new PlasmaArc(target.x, target.y, target.x + jitter - 16,
                            next.y + jitter - 16, next.x, next.y));
                    target = next;
                }
            }
        }
        if ((plasmaTicks & 3) == 1) {
            // Changing beam level restarts its four-frame controller, but neither sound restarts early.
            if (stageTick >= nextPlasmaDischargeTick) {
                emit(Event.PLASMA_ACTIVE, shipX, shipY);
                nextPlasmaDischargeTick = stageTick + PLASMA_SOUND_TICKS;
            }
            if (plasmaLocked) {
                Enemy first = plasmaTargets[0];
                emit(Event.PLASMA_LOCK, first.x, first.y);
                if (stageTick >= nextPlasmaHitTick) {
                    emit(Event.PLASMA_HIT_SOUND, first.x, first.y);
                    nextPlasmaHitTick = stageTick + PLASMA_SOUND_TICKS;
                }
            }
        }
    }

    private void repairPlasmaTargets() {
        if (plasmaTargets[0] == null) plasmaTargets[0] = plasmaTargets[3];
        for (int i = 1; i < plasmaTargets.length; i++) {
            if (plasmaTargets[i] == null) plasmaTargets[i] = plasmaTargets[i - 1];
        }
        if (plasmaTargets[0] == null) plasmaTargets[0] = plasmaTargets[3];
        if (plasmaTargets[1] == null) plasmaTargets[1] = plasmaTargets[0];
    }

    private PlasmaContact preparePlasmaContacts() {
        if (plasmaArcs.isEmpty() || weapons.primary() != WeaponInventory.Primary.PLASMA) return null;
        WeaponPatterns.PlasmaPattern pattern = WeaponPatterns.plasma(plasmaLevel);
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        for (PlasmaArc arc : plasmaArcs) {
            double extremeX = PlasmaArc.extremum(arc.startX, arc.controlX, arc.endX);
            double extremeY = PlasmaArc.extremum(arc.startY, arc.controlY, arc.endY);
            minX = Math.min(minX, Math.min(extremeX, Math.min(arc.startX, arc.endX)));
            maxX = Math.max(maxX, Math.max(extremeX, Math.max(arc.startX, arc.endX)));
            minY = Math.min(minY, Math.min(extremeY, Math.min(arc.startY, arc.endY)));
            maxY = Math.max(maxY, Math.max(extremeY, Math.max(arc.startY, arc.endY)));
        }
        double padding = pattern.width(0) / 2;
        Bounds beam = new Bounds(minX - padding, minY - padding, maxX + padding, maxY + padding);
        PlasmaContact plasma = new PlasmaContact(beam, plasmaContactDamage);
        boolean launchingBomb = requestedBomb != null && bombs > 0 && controlsEnabled() && deathTicks == 0;
        if (launchingBomb || hasCombinedWeaponContacts(true)) return plasma;
        for (int i = 0, count = enemies.size(); i < count; i++) {
            Enemy enemy = enemies.get(i);
            if (enemy.removed || !canTakePlayerFire(enemy)) continue;
            applyPlasmaContact(enemy, plasma, false);
        }
        return null;
    }

    private void applyPlasmaContact(Enemy enemy, PlasmaContact plasma, boolean inDamageCallback) {
        Bounds bounds = enemy.weaponBounds();
        double x = enemy.damageX() + (bounds == null ? 0 : bounds.centerX());
        double y = enemy.damageY() + (bounds == null ? 0 : bounds.centerY());
        double w = bounds == null ? enemy.collisionRadius() : bounds.halfWidth();
        double h = bounds == null ? enemy.collisionRadius() : bounds.halfHeight();
        Bounds beam = plasma.beam;
        if (Math.abs(x - beam.centerX()) > w + beam.halfWidth() || Math.abs(y - beam.centerY()) > h + beam.halfHeight()) return;
        plasmaTargets[random.nextInt(plasmaTargets.length)] = enemy;
        if (awardsHitPoints(enemy)) score += Math.round(random.nextDouble() * random.nextDouble() + 0.1) * 10;
        applyContactDamage(enemy, plasma.damage, inDamageCallback);
    }

    private boolean bombActive(BombType type) {
        for (Bomb bomb : activeBombs) {
            if (bomb.type == type) return true;
        }
        return false;
    }

    private void startBomb(BombType type) {
        if (bombs <= 0 || bombActive(type)) return;
        bombs--;
        bombsUsed++;
        Bomb bomb = new Bomb(type, shipX, shipY);
        activeBombs.add(bomb);
        events.add(Event.BOMB);
        eventPositions.add(new EventPosition(Event.BOMB, bomb.x, bomb.y, null, false, type.ordinal(), 0));
    }

    private void applyBomb(boolean deferContacts) {
        if (activeBombs.isEmpty()) return;
        // Each SWF detector rolls for ship-explosion damage, then checks the surviving red bomb.
        boolean combinedContacts = shipBlastActive() && bombActive(BombType.RED);
        // The blue and purple root callbacks stop on the tick after the ship is hit.
        activeBombs.removeIf(bomb -> deathTicks > 0 && bomb.type != BombType.RED
                || ++bomb.frame >= BombType.RESET_FRAME);
        for (Bomb bomb : activeBombs) {
            if (bomb.type == BombType.BLUE) {
                bomb.x = shipX;
                bomb.y = shipY;
            }
        }
        if (deferContacts) return;
        if (combinedContacts) applyShipExplosionDamage(true);
        for (int i = 0, count = enemies.size(); i < count; i++) {
            Enemy enemy = enemies.get(i);
            if (!combinedContacts || enemy.damageCallbackTick == 0) applyBombContact(enemy, false);
        }
    }

    private boolean hasCombinedWeaponContacts(boolean plasma) {
        if (deathTicks != 0) return false;
        boolean bomb = !activeBombs.isEmpty();
        if (bomb && plasma) return true;
        boolean primary = plasma;
        boolean secondary = false;
        for (Projectile shot : projectiles) {
            if (shot.removed || !projectileCanHit(shot)) continue;
            if (shot.flightImpactPending && shot.type != ProjectileType.NUCLEAR) continue;
            if (isPrimaryProjectile(shot.type)) primary = true;
            else secondary = true;
            if (bomb || primary && secondary) return true;
        }
        return false;
    }

    private static boolean isPrimaryProjectile(ProjectileType type) {
        return type == ProjectileType.VULCAN || type == ProjectileType.LASER;
    }

    private void applyCombinedWeaponContacts(PlasmaContact plasmaContact) {
        for (Projectile shot : projectiles) {
            if (shot.type != ProjectileType.ENEMY && !shot.removed) updatePlayerProjectile(shot, true);
        }
        // Each detector checks the primary slots, secondary slots, and bomb in that order.
        long contactsStart = GameplayProfile.begin();
        weaponContacts.sort(WEAPON_SLOT_ORDER);
        indexedEnemyPass = -1;
        contactGrid.reset(weaponContacts.size());
        for (int i = 0; i < weaponContacts.size(); i++) {
            ProjectileContact contact = weaponContacts.get(i);
            contactGrid.add(i, contact.current, contact.blast ? null : contact.previous);
        }
        weaponContactTargets.addAll(enemies);
        weaponContactTargets.sort(DAMAGE_CALLBACK_ORDER);
        for (Enemy enemy : weaponContactTargets) {
            if (enemy.removed) continue;
            if (canTakePlayerFire(enemy)) {
                if (plasmaContact != null) applyPlasmaContact(enemy, plasmaContact, true);
                ContactBounds target = enemy.detector(contactPass);
                contactGrid.select(target, null);
                for (int i; (i = contactGrid.next()) >= 0;) {
                    ProjectileContact contact = weaponContacts.get(i);
                    Projectile shot = contact.shot;
                    if (contact.blast) {
                        if (contact.current.overlaps(target)) applyWeaponDamage(enemy, shot, true);
                    } else if (flightOverlaps(contact, enemy, target)) {
                        hitFlightProjectile(enemy, shot, true);
                    }
                }
            }
            applyBombContact(enemy, enemy.damageCallbackTick > 0);
        }
        weaponContactTargets.clear();
        weaponContacts.clear();
        GameplayProfile.end(GameplayProfile.Phase.CONTACTS, contactsStart);
    }

    private boolean shipBlastActive() {
        return deathTicks > 0 && DEATH_TICKS - deathTicks >= SHIP_BLAST_START_AGE;
    }

    private void applyBombContact(Enemy enemy, boolean inDamageCallback) {
        if (enemy.removed || !canTakeBomb(enemy)) return;
        Bounds bounds = enemy.weaponBounds();
        if (bounds == null && enemy.y < flightTop - 40) return;
        Bomb hit = bombHit(enemy.damageX(), enemy.damageY(), bounds, enemy.collisionRadius());
        if (hit != null) {
            if (awardsHitPoints(enemy)) score += 10;
            applyContactDamage(enemy, hit.type.damage(hit.frame), inDamageCallback);
        }
    }

    private Bomb bombHit(double x, double y, Bounds bounds, double radius) {
        Bomb first = null;
        for (Bomb bomb : activeBombs) {
            if ((first == null || bomb.type.ordinal() < first.type.ordinal())
                    && (bounds == null ? bomb.hits(x, y, radius) : bomb.hits(x, y, bounds))) first = bomb;
        }
        return first;
    }

    private void updateEnemies() {
        int size = enemies.size();
        if (stageNumber == 8) {
            // The health and border clips run left first, before the boss requests replacements.
            updateHqTank(hqLeftTank);
            updateHqTank(hqRightTank);
        }
        if (stageNumber == 2) {
            // Root fighter arrival clips transfer into the sky layer from newest to oldest.
            for (int index = size - 1; index >= 0; index--) {
                Enemy enemy = enemies.get(index);
                if (!enemy.removed && enemy.type == EnemyType.PLANE_APPEAR) advancePlaneSummon(enemy);
            }
        }
        for (int index = 0; index < size; index++) {
            // Raiden HQ's dynamically attached clips run newer callbacks before older ones.
            int actorIndex = stageNumber == 8 ? size - 1 - index : index;
            Enemy enemy = enemies.get(actorIndex);
            if (enemy.removed) continue;
            EnemyType type = enemy.type;
            if (enemy.hqTank != null) continue;
            if (enemy.hqDiamond != null) {
                updateHqDiamond(enemy);
                continue;
            }
            if (type == EnemyType.FLY5) {
                updateHqFighter(enemy);
                continue;
            }
            if (enemy.basalt != null) {
                updateBasaltCityBoss(enemy);
                continue;
            }
            if (enemy.factory != null) {
                updateNuclearFactoryBoss(enemy);
                continue;
            }
            if (enemy.asteroid != null) {
                updateAsteroidBeltBoss(enemy);
                continue;
            }
            if (enemy.battleship != null) {
                updateDreadBattleshipBoss(enemy);
                continue;
            }
            if (enemy.hqBoss != null) {
                updateRaidenHqBoss(enemy);
                continue;
            }
            if (type == EnemyType.PLANE_APPEAR) continue;
            if (enemy.flyerBank != null && type != EnemyType.FLY3 && enemy.flyerAwardTick == stageTick) {
                // The detector gets its final pass at the last published pose before the health frame awards the kill.
                continue;
            }
            if (type == EnemyType.CRYSTAL && stageTick == hqCrystalSpawnTick) continue;
            boolean desertBossPart = isDesertBossPart(type);
            // Deferred timeline deaths use the last published actor position.
            if (fourthBossDefeated && (type == EnemyType.BOSS4A || type == EnemyType.ENGINE)) {
                damageEnemy(enemy, Math.max(0, enemy.hp));
                continue;
            }
            if (type == EnemyType.ASTEROID) {
                if (advanceAsteroidDefeat(enemy)) continue;
            } else if (enemy.pendingTimelineDeath || type.satellite() && enemy.lethalContact) {
                // The Box's award callback runs in detector order during the red bomb and ship explosion.
                if (type == EnemyType.BOX && enemy.damageCallbackTick > 0 && deathTicks > 1
                        && DEATH_TICKS - deathTicks + 1 >= SHIP_BLAST_START_AGE && bombActive(BombType.RED)) continue;
                enemy.pendingTimelineDeath = false;
                if (type == EnemyType.TANK) finishEnemyDefeat(enemy);
                else damageEnemy(enemy, 0);
                if (enemy.removed) continue;
            }
            if (enemy.rocky != null) {
                updateRockyHarbourBoss(enemy);
                continue;
            }
            if (desertBossPart && enemy.hp <= type.hp * difficulty.scale / 2) {
                enemy.damagedAppearance = true;
                enemy.desertDamageAge++;
            }
            if (type.satellite() && enemy.hp <= difficulty.scale * 87.5) enemy.satelliteSmokeAge++;
            if (type == EnemyType.BOSS1A || type == EnemyType.BOSS1B) {
                if (enemy.walkerHitTicks > 0) enemy.walkerHitTicks--;
                if (enemy.hp <= difficulty.scale * 1250) enemy.walkerDamageAge++;
            }
            if (type.lastFrame > 0 && enemy.frame >= type.lastFrame) {
                enemy.removed = true;
                continue;
            } else if (type.ground() && (enemy.y > flightBottom + 70 || type == EnemyType.CAR && enemy.x < -12)) {
                enemy.removed = true;
                continue;
            }

            if (type == EnemyType.ASTEROID) {
                enemy.asteroidContactX = enemy.originX;
                enemy.asteroidContactY = enemy.originY;
                if (enemy.asteroidHitTicks > 0) enemy.asteroidHitTicks--;
                if (enemy.originX <= -18 || enemy.originX >= 318 || enemy.originY >= flightBottom + 13) enemy.removed = true;
                enemy.originX = flashCoordinate(enemy.originX + enemy.horizontalSpeed);
                enemy.originY = flashCoordinate(enemy.originY + enemy.diveSpeed);
            } else if (type == EnemyType.CRYSTAL) {
                if (enemy.originX <= -18 || enemy.originX >= 318 || enemy.originY >= flightBottom + 13) enemy.removed = true;
                enemy.originX = flashCoordinate(enemy.originX + enemy.horizontalSpeed);
                enemy.originY = flashCoordinate(enemy.originY + enemy.diveSpeed);
            } else if (type.meteor()) {
                enemy.originX = roundedPosition(enemy.originX + enemy.horizontalSpeed);
                enemy.originY = roundedPosition(enemy.originY + enemy.diveSpeed);
                if (enemy.originX <= -18 || enemy.originX >= 318 || enemy.originY >= flightBottom + 13) enemy.removed = true;
            } else if (type == EnemyType.COPTER) {
                enemy.originX -= 0.5;
                enemy.originY += 1;
                if (enemy.originY >= flightBottom + 35) enemy.removed = true;
            } else if (type == EnemyType.GLIDER) {
                enemy.originY = roundedPosition(enemy.originY + enemy.diveSpeed);
                if (enemy.originY >= flightBottom + 17) enemy.removed = true;
            } else if (type == EnemyType.CAR) {
                enemy.originX -= 6;
            } else if (type == EnemyType.FPLANE2) {
                enemy.diveSpeed += 0.1;
                enemy.originX = flashCoordinate(enemy.originX + enemy.horizontalSpeed);
                enemy.originY = flashCoordinate(enemy.originY + enemy.diveSpeed);
            } else if (type == EnemyType.FPLANE) {
                enemy.originX = roundedPosition(enemy.originX + enemy.horizontalSpeed);
            } else if (enemy.frame == 3 && desertBossPart) {
                updateDesertBossApproach(enemy);
            } else if (type == EnemyType.LIFT) {
                enemy.originY = roundedPosition(enemy.originY - 33 / 20.0);
                if (enemy.originY <= flightTop - 18) enemy.removed = true;
            } else if (type == EnemyType.LIFT2) {
                enemy.originY = roundedPosition(enemy.originY + StageOneTimeline.SCROLL_INCREMENT);
                if (enemy.originY >= flightBottom + 16) enemy.removed = true;
            } else if (type == EnemyType.TRACTOR2) {
                enemy.originY = roundedPosition(enemy.originY + 7 / 6.0
                        + (scrolling ? StageOneTimeline.SCROLL_INCREMENT : 0));
                if (enemy.originY >= flightBottom + 32) enemy.removed = true;
            } else if (type == EnemyType.ASTEROID_BASE) {
                enemy.originY = roundedPosition(enemy.originY + StageOneTimeline.SCROLL_INCREMENT);
                if (enemy.originY >= flightBottom + 32) enemy.removed = true;
            } else if (type == EnemyType.TRACTOR) {
                if (enemy.frame > 1 && scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6);
                if (enemy.originY >= flightBottom + 32) enemy.removed = true;
            } else if (type == EnemyType.TANK4) {
                // Sprite 209 installs the scroll callback on frame 1. The detector reads
                // the previous cache before the parent publishes its new aim origin.
                if (enemy.frame >= 12) updateTankAim(enemy);
                enemy.tankCachedY = enemy.y;
                if (enemy.frame > 1 && scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6);
                if (enemy.originY >= flightBottom + 14) enemy.removed = true;
            } else if (scrolling && movesWithTerrain(type) && scrollY < scrollLimit()) {
                enemy.originY += type == EnemyType.BOX3 ? scrollStep() : StageOneTimeline.SCROLL_INCREMENT;
            }
            if (enemy.removed) continue;
            if (desertBossPart && enemy.frame == 3) enemy.positionFrame = 2;
            else enemy.positionFrame = type.satellite() || type == EnemyType.TANK ? enemy.frame + 1 : enemy.frame;
            if (type.satellite() && enemy.positionFrame == SATELLITE_DETECTOR_FRAME) {
                enemy.satelliteDetectorTick = stageTick;
            }
            registerShipBlastTarget(enemy);
            double previousY = enemy.y;
            if (type == EnemyType.BOX) enemy.boxDetectorY = previousY;
            updateEnemyPosition(enemy);
            if (type == EnemyType.FLY3 && enemy.removed) continue;
            if (type == EnemyType.ASTEROID) enemy.y *= DreadBattleshipBoss.STAGE_Y_SCALE;
            if (type == EnemyType.CRYSTAL) enemy.y *= RaidenHqBoss.STAGE_Y_SCALE;
            if (type == EnemyType.FPLANE2) enemy.y *= CombatHitboxes.BOSS2_STAGE_Y_SCALE;
            updateEnemyFire(enemy, previousY);
            updateEnemyDrops(enemy);
            enemy.age++;
            advanceEnemyFrame(enemy);
        }
        if (!queuedHqActors.isEmpty()) {
            int first = enemies.size();
            for (StageOneTimeline.Spawn spawn : queuedHqActors) spawnEnemy(spawn.type, spawn.x, spawn.y);
            queuedHqActors.clear();
            // The inner diamonds attach in death order and run newest first on that same callback tick.
            for (int index = enemies.size() - 1; index >= first; index--) updateHqDiamond(enemies.get(index));
        }
        if (stageNumber == 8) {
            // The parent tank shots follow the grn and diamond callbacks in right-to-left order.
            launchHqTankShot(hqRightTank);
            launchHqTankShot(hqLeftTank);
        }
    }

    private static boolean isDesertBossPart(EnemyType type) {
        return type == EnemyType.BOSS4A || type == EnemyType.BOSS4B || type == EnemyType.ENGINE;
    }

    private boolean advanceAsteroidDefeat(Enemy rock) {
        if (rock.asteroidDefeatFrame == 0) return false;
        if (!rock.asteroidGone && rock.asteroidDefeatFrame == ASTEROID_BURST_FRAME) {
            // The lethal callback jumps to 7. On the next tick it seeks back to 6 and still contacts weapons and moves.
            rock.asteroidDefeatFrame = ASTEROID_DEFEAT_FRAME;
            return false;
        }
        if (!rock.asteroidGone) {
            // Frame 6's award runs before this tick's contact callbacks and leaves the burst at its final anchor.
            rock.asteroidGone = true;
            rock.pendingTimelineDeath = false;
            rock.lethalContact = false;
            rock.damageCallbackTick = 0;
            finishEnemyDefeat(rock);
        }
        rock.age++;
        if (++rock.asteroidDefeatFrame == ASTEROID_REMOVE_FRAME) rock.removed = true;
        return true;
    }

    private void updateDesertBossApproach(Enemy enemy) {
        double entryY = enemy.type == EnemyType.BOSS4A ? 180 : enemy.type == EnemyType.BOSS4B ? 34 : 200;
        if (enemy.originY >= entryY) {
            enemy.originY = entryY;
            enemy.frame = 4;
        } else if (scrolling) {
            enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6.0);
        }
    }

    private void updateEnemyDrops(Enemy enemy) {
        switch (enemy.type) {
            case BOSS1A: case BOSS1B: case BOSS2: case BOSS3: case BOSS4B: case BOSS5B: case BOSS5C:
            case BOSS6: case BOSS7: case BOSS8: case BOSS8B: case BOSS8C:
                if (++enemy.dropTicks > enemy.dropInterval) {
                    enemy.dropTicks = 0;
                    enemy.dropInterval *= 1.2;
                    PickupType drop = spawnCyclePickup(150, -15, enemy.hqBoss != null);
                    if (enemy.basalt != null) {
                        enemy.basalt.casts.add(new EnemyShotCast.Launch(drop.symbolId, 150, -15, 0));
                    } else if (enemy.factory != null) {
                        enemy.factory.casts.add(new EnemyShotCast.Launch(drop.symbolId, 150, -15, 0));
                    } else if (enemy.asteroid != null) {
                        enemy.asteroid.casts.add(new EnemyShotCast.Launch(drop.symbolId, 150, -15, 0));
                    } else if (enemy.battleship != null) {
                        enemy.battleship.casts.add(new EnemyShotCast.Launch(drop.symbolId, 150, -15, 0));
                    } else if (enemy.hqBoss != null) {
                        enemy.hqBoss.casts.add(new EnemyShotCast.Launch(drop.symbolId, 150, -15, 0));
                    }
                }
                break;
            default:
                break;
        }
    }

    private static boolean movesWithTerrain(EnemyType type) {
        return type.ground() && (type.movement == null && type != EnemyType.BOX2
                || type == EnemyType.TANK2 || type == EnemyType.TANK2Z || type == EnemyType.RTANK
                || type == EnemyType.TURRET || type == EnemyType.TURRET2
                || type == EnemyType.TGROUP || type == EnemyType.MTANK
                || type == EnemyType.STRUC || type == EnemyType.SUBMARINE || type == EnemyType.BOAT
                || type == EnemyType.WTANK2 || type == EnemyType.WTANK2Z
                || type == EnemyType.WTANK3 || type == EnemyType.WTANK4 || type == EnemyType.CANNON
                || type == EnemyType.PLATFORM || type == EnemyType.PILLAR || type == EnemyType.UTANK
                || type == EnemyType.SPACESHIP || type == EnemyType.SPACESHIP2 || type == EnemyType.SUBMTANK);
    }

    private static double roundedPosition(double position) { return Math.round(position * 20) / 20.0; }

    private void advanceEnemyFrame(Enemy enemy) {
        // Rocky Harbour's flyer returns to frame 62 whenever the outer timeline reaches frame 63.
        if (enemy.type == EnemyType.FLY3 && enemy.frame == FLY3_DIVE_FRAME) return;
        if (enemy.type == EnemyType.BOSS1A && enemy.frame == 501) {
            enemy.rotation = 0;
            enemy.frame = 61;
        } else if (enemy.type == EnemyType.BOSS1B && enemy.frame == 629) {
            if (enemy.repeatTicks++ < 60) {
                enemy.frame = 628;
            } else {
                enemy.repeatTicks = 0;
                enemy.frame = 587;
            }
        } else if (enemy.type == EnemyType.BOSS1B && enemy.hp <= difficulty.scale * 1250
                && (enemy.frame >= 263 && enemy.frame < 282 || enemy.frame >= 463 && enemy.frame < 525)) {
            enemy.frame = 525;
        } else if (enemy.type == EnemyType.BOSS1B && enemy.frame == 524) {
            // Sprite 319 returns to the first turn cue unless the low-health trigger sent it to 525.
            enemy.rotation = 0;
            enemy.frame = 61;
        } else if (enemy.type == EnemyType.AIRSHIP && enemy.frame == 390 && enemy.repeatTicks++ < 3) {
            enemy.frame = 91;
        } else if (enemy.type == EnemyType.TANK4 && enemy.frame >= 167) {
            // Frame 168 returns to 167 without repeating the frame-166 shot.
            enemy.frame = 167;
        } else if (enemy.type == EnemyType.RTANK && enemy.frame == 91) {
            enemy.frame = 90;
        } else if ((enemy.type == EnemyType.TURRET || enemy.type == EnemyType.TURRET2) && enemy.frame == 277) {
            enemy.frame = 193;
        } else if (enemy.type == EnemyType.MTANK && enemy.frame == 90) {
            enemy.frame = 35;
        } else if (enemy.type == EnemyType.SUBMARINE && enemy.frame == 104) {
            enemy.frame = 61;
        } else if (isDesertBossPart(enemy.type) && enemy.frame == 3
                || enemy.type == EnemyType.BOSS4A && enemy.frame == 62
                || enemy.type == EnemyType.ENGINE && enemy.frame == 47) {
            return;
        } else if (enemy.type == EnemyType.BOSS4B && enemy.frame == 47) {
            if (++enemy.repeatTicks == 120) {
                enemy.repeatTicks = 0;
                enemy.frame = 4;
            }
        } else if (enemy.type == EnemyType.PILLAR && enemy.frame == 90) {
            enemy.frame = 35;
        } else if (enemy.type == EnemyType.TRACTOR && enemy.frame == 27) {
            // Sprite 627 holds pose 27 for 105 ticks, then picks a new facing at 16.
            if (++enemy.repeatTicks == 105) {
                enemy.repeatTicks = 0;
                enemy.frame = 16;
            }
        } else if (enemy.type == EnemyType.TRACTOR2 && enemy.frame == 28) {
            if (enemy.age >= 105) enemy.frame = 16;
        } else if ((enemy.type == EnemyType.LIFT || enemy.type == EnemyType.LIFT2) && enemy.frame == 166) {
            enemy.frame = 165;
        } else if (enemy.type == EnemyType.FLY4 && enemy.frame == 79) {
            enemy.frame = 78;
        } else if (enemy.type == EnemyType.ETANK && enemy.frame == 11) {
            enemy.frame = 22;
        } else if (enemy.type == EnemyType.ETANK && enemy.frame == 23) {
            if (enemy.originY >= flightBottom + 21) {
                enemy.removed = true;
            } else if (enemy.shootsOnEntry) {
                enemy.shootsOnEntry = false;
                enemy.frame = 12;
            }
        } else if (enemy.type == EnemyType.ASTEROID_BASE && enemy.frame == 62) {
            if (enemy.age - enemy.repeatTicks >= 120) {
                enemy.repeatTicks = enemy.age;
                enemy.frame = 46;
            }
        } else if (enemy.type == EnemyType.COPTER && enemy.frame == 48) {
            enemy.frame = 47;
        } else if (enemy.type == EnemyType.GLIDER && enemy.frame == 18) {
            enemy.frame = 17;
        } else if (enemy.type == EnemyType.UTANK && enemy.frame == 63) {
            enemy.frame = 62;
        } else if (enemy.type == EnemyType.SPACESHIP && enemy.frame == 320) {
            enemy.frame = 211;
        } else if (enemy.type == EnemyType.SPACESHIP2 && enemy.frame == 136) {
            enemy.frame = 61;
        } else if (enemy.type == EnemyType.SUBMTANK && enemy.frame == 91) {
            if (enemy.originY >= flightBottom + 10) enemy.removed = true;
            else enemy.frame = 2;
        } else if ((enemy.type == EnemyType.CENTRY || enemy.type == EnemyType.CENTRY2)
                && enemy.frame == 692 && ++enemy.repeatTicks < 3) {
            enemy.frame = 271;
        } else if (scrolling || enemy.type != EnemyType.TTANK
                && enemy.type != EnemyType.SPACESHIP && enemy.type != EnemyType.SPACESHIP2) {
            enemy.frame++;
        }
    }

    private void updateEnemyPosition(Enemy enemy) {
        if (enemy.type == EnemyType.TANK) {
            if (enemy.tankHitTicks > 0) enemy.tankHitTicks--;
            if (enemy.damageCallbackTick > 0) updateTankAim(enemy);
        }
        short[] motion = enemy.type.movement;
        enemy.x = enemy.originX;
        enemy.y = enemy.originY;
        if (motion != null) {
            int pair = Math.min(enemy.positionFrame - 1, motion.length / 2 - 1) * 2;
            enemy.x += motion[pair] / 20.0;
            enemy.y += motion[enemy.type == EnemyType.RUBY8 ? pair : pair + 1] / 20.0;
        }
        if (enemy.type.spiral()) {
            enemy.rotation = -spiralRotations(enemy.type)[enemy.frame - 1];
        } else if (enemy.type.ground() && enemy.type != EnemyType.TANK && enemy.type != EnemyType.TANK4
                && enemy.type != EnemyType.BOX && enemy.type != EnemyType.CONTAINER
                && !isDesertBossPart(enemy.type)
                && enemy.type != EnemyType.BOSS5A && enemy.type != EnemyType.RUBY6
                && enemy.type != EnemyType.SPACESHIP && enemy.type != EnemyType.SPACESHIP2
                && enemy.type != EnemyType.BOSS7 && !enemy.type.hqBoss()
                && enemy.type != EnemyType.STANK && enemy.type != EnemyType.RUBY8
                && enemy.type != EnemyType.RTANK2) {
            enemy.rotation = aimedRotation(enemy.x, enemy.y);
        } else if (enemy.type == EnemyType.FLY3 && enemy.positionFrame >= FLY3_LEAVE_FRAME) {
            updateRockyFlyerDive(enemy);
        } else if ((enemy.type == EnemyType.VULTURE_LEFT || enemy.type == EnemyType.VULTURE_RIGHT) && enemy.frame >= 61) {
            updateVultureDive(enemy);
        } else if (enemy.type == EnemyType.FLY4 && enemy.frame >= 61) {
            updateFactoryFighterDive(enemy);
        }
    }

    private void updateTankAim(Enemy enemy) {
        // Sprite 12 runs before the tank publishes its position for the current frame.
        boolean respawning = deathTicks == 1 && credits > 0;
        boolean shipGone = !respawning && deathTicks > 0 && DEATH_TICKS - deathTicks >= SHIP_BLAST_START_AGE - 1;
        double dx = shipGone ? 0 : shipX - enemy.x;
        double aimY = enemy.type == EnemyType.TANK4 ? enemy.tankCachedY : enemy.y;
        double dy = aimY - (shipGone ? 400 : respawning ? 375 : shipY);
        double target = Math.toDegrees(Math.asin(dx / Math.hypot(dx, dy)));
        if (dy < 0) target = 180 - target;
        double error = Math.abs(target - enemy.rotation);
        if (error < 10 || error > 350) {
            enemy.rotation = target;
            enemy.turn = 0;
        }
        if (enemy.rotation < target && enemy.turn < 5) enemy.turn++;
        else if (enemy.rotation > target && enemy.turn > -5) enemy.turn--;
        enemy.rotation += enemy.turn;
    }

    private static short[] spiralRotations(EnemyType type) {
        switch (type) {
            case SPIRAL_RIGHT_TOP: return StageSixMotion.SPIRAL_RIGHT_TOP_ROTATION;
            case SPIRAL_LEFT: return StageSixMotion.SPIRAL_LEFT_ROTATION;
            case SPIRAL_LEFT_TOP: return StageSixMotion.SPIRAL_LEFT_TOP_ROTATION;
            default: return StageSixMotion.SPIRAL_RIGHT_ROTATION;
        }
    }

    private void updateFactoryFighterDive(Enemy enemy) {
        if (enemy.frame == 61) enemy.diveSpeed = 1;
        enemy.diveSpeed = Math.min(5, enemy.diveSpeed * 1.05);
        double direction = Math.toRadians(enemy.rotation);
        enemy.diveX += enemy.diveSpeed * Math.sin(direction);
        enemy.diveY -= enemy.diveSpeed * Math.cos(direction);
        enemy.x = roundedPosition(enemy.originX + StageFiveMotion.FLY4[120] / 20.0 + enemy.diveX);
        enemy.y = roundedPosition(enemy.originY + StageFiveMotion.FLY4[121] / 20.0 + enemy.diveY);

        if (enemy.age - 60 < 105) {
            double target = aimedRotation(enemy.x, enemy.y);
            double error = (target - enemy.rotation + 540) % 360 - 180;
            if (Math.abs(error) < 10) {
                enemy.rotation = target;
                enemy.turn = 0;
            } else if (error > 0 && enemy.turn < 1.5) {
                enemy.turn++;
            } else if (error < 0 && enemy.turn > -1.5) {
                enemy.turn--;
            }
            enemy.rotation += enemy.turn;
        }
        if (enemy.x < -10 || enemy.x > WIDTH + 10 || enemy.y < flightTop - 10 || enemy.y > flightBottom + 10) {
            enemy.removed = true;
        }
    }

    private void updateRockyFlyerDive(Enemy enemy) {
        FlyerBank bank = enemy.flyerBank;
        if (enemy.positionFrame == FLY3_LEAVE_FRAME) {
            enemy.diveSpeed = 1;
            enemy.diveX = StageThreeMotion.FLY3[2 * (FLY3_LEAVE_FRAME - 1)] / 20.0;
            enemy.diveY = StageThreeMotion.FLY3[2 * (FLY3_LEAVE_FRAME - 1) + 1] / 20.0;
            return;
        }
        // The mover is placed on frame 62 and runs on the following tick.
        if (++bank.diveTicks == 0) return;
        enemy.diveSpeed = Math.min(4, enemy.diveSpeed * 1.05);
        double radians = Math.toRadians(bank.rotation);
        enemy.diveX = flashCoordinate(enemy.diveX + enemy.diveSpeed * Math.sin(radians));
        enemy.diveY = flashCoordinate(enemy.diveY - enemy.diveSpeed * Math.cos(radians));
        enemy.x = enemy.originX + enemy.diveX;
        enemy.y = enemy.originY + enemy.diveY;

        Bounds hull = FIGHTER_HULL.rotated(radians);
        double centerX = enemy.x - 0.25 + hull.centerX();
        double centerY = (enemy.y + 0.15 + hull.centerY()) * FLYER_Y_SCALE;
        double halfHeight = hull.halfHeight() * FLYER_Y_SCALE;
        if (centerX - hull.halfWidth() <= -32 || centerX + hull.halfWidth() >= 332
                || centerY - halfHeight <= flightTop - 32 || centerY + halfHeight >= flightBottom + 32) {
            enemy.removed = true;
            return;
        }
        if (bank.diveTicks < 90) bank.steer(shipX, shipY, 1);
    }

    private void updateVultureDive(Enemy enemy) {
        if (enemy.frame == 61) {
            enemy.rotation = aimedRotation(enemy.x, enemy.y);
            enemy.diveSpeed = 1;
        }
        if (enemy.frame < 106) {
            double target = aimedRotation(enemy.x + enemy.diveX, enemy.y + enemy.diveY);
            double turn = (target - enemy.rotation + 540) % 360 - 180;
            enemy.rotation += Math.max(-7, Math.min(7, turn));
        }
        enemy.diveSpeed *= 1.05;
        double direction = Math.toRadians(enemy.rotation);
        enemy.diveX += enemy.diveSpeed * Math.sin(direction);
        enemy.diveY -= enemy.diveSpeed * Math.cos(direction);
        enemy.x += enemy.diveX;
        enemy.y += enemy.diveY;
        if (enemy.x < -64 || enemy.x > WIDTH + 64 || enemy.y < flightTop - 64 || enemy.y > flightBottom + 64) {
            enemy.removed = true;
        }
    }

    private void updateHqFighter(Enemy enemy) {
        // The nested mover runs before the parent caches the new pose and fires.
        double previousX = enemy.age == 0 ? 0 : enemy.originX + enemy.diveX;
        double previousY = enemy.age == 0 ? 0 : enemy.originY + enemy.diveY;
        enemy.diveSpeed = Math.min(8, enemy.diveSpeed * 1.05);
        double direction = Math.toRadians(enemy.rotation);
        enemy.diveX = flashCoordinate(enemy.diveX + enemy.diveSpeed * Math.sin(direction));
        enemy.diveY = flashCoordinate(enemy.diveY - enemy.diveSpeed * Math.cos(direction));
        double x = enemy.originX + enemy.diveX;
        double y = enemy.originY + enemy.diveY;
        Bounds hull = FIGHTER_HULL.rotated(direction);
        double centerX = x - 0.25 + hull.centerX();
        double centerY = (y + 0.15 + hull.centerY()) * RaidenHqBoss.STAGE_Y_SCALE;
        double height = hull.halfHeight() * RaidenHqBoss.STAGE_Y_SCALE;
        if (centerX - hull.halfWidth() <= -32 || centerX + hull.halfWidth() >= 332
                || centerY - height <= flightTop - 32 || centerY + height >= flightBottom + 32) {
            // The parent can fire once on frame 8 after the border callback has removed its fly child.
            fireHqFighter(enemy, enemy.originX, enemy.originY, 0);
            enemy.removed = true;
            return;
        }
        double dx = shipX - previousX;
        double dy = previousY - shipY;
        double length = Math.hypot(dx, dy);
        double theta = length == 0 ? Double.NaN : Math.toDegrees(Math.asin(dx / length));
        double target = dy < 0 ? 180 - theta : theta;
        double distance = Math.abs(target - enemy.rotation);
        if (distance < 10 || distance > 350) {
            enemy.rotation = target > 180 ? target - 360 : target;
            enemy.turn = 0;
        }
        if (enemy.rotation < target && enemy.turn < 3) {
            enemy.turn++;
        } else if (enemy.rotation > target && enemy.turn > -3) {
            enemy.turn--;
        }
        enemy.rotation += enemy.turn;
        if (enemy.rotation > 180) enemy.rotation -= 360;
        else if (enemy.rotation < -180) enemy.rotation += 360;
        enemy.age++;
        enemy.frame = Math.min(6, enemy.frame + 1);
        enemy.positionFrame = enemy.frame;
        enemy.x = x;
        enemy.y = y * RaidenHqBoss.STAGE_Y_SCALE;
        registerShipBlastTarget(enemy);
        fireHqFighter(enemy, x, y, enemy.rotation);
    }

    private void fireHqFighter(Enemy enemy, double x, double y, double heading) {
        if (++enemy.attackTicks >= 30 && (deathTicks == 0 || DEATH_TICKS - deathTicks < SHIP_BLAST_START_AGE - 1)) {
            enemy.attackTicks = 0;
            spawnEnemyShotCast(new EnemyShotCast.Launch(EnemyShotCast.STANDARD, x, y, heading));
        }
    }

    private void updateEnemyFire(Enemy enemy, double previousY) {
        int frame = enemy.frame;
        // One launch notification per actor. Only explicit bsound.start calls play eneshot (1058).
        int before = projectiles.size() + enemyShotCasts.size();
        switch (enemy.type) {
            case FLY2:
                if (frame == 6) shoot(enemy.x, enemy.y, aimedRotation(enemy.x, enemy.y));
                break;
            case SATELLITE:
            case SATELLITE1:
                if ((enemy.type == EnemyType.SATELLITE && frame == 97)
                        || frame == 187 || frame == 277 || frame == 367) {
                    double direction = aimedRotation(enemy.x, enemy.y);
                    shoot(enemy.x, enemy.y + 9, direction - 20);
                    shoot(enemy.x, enemy.y + 9, direction + 20);
                    shoot(enemy.x, enemy.y + 9, direction);
                }
                break;
            case TANK:
                // Sprite 198 launches from its new position using Sprite 12's current aim.
                enemy.tankMuzzleFlash = enemy.tankMuzzlePending;
                enemy.tankMuzzlePending = enemy.positionFrame == 41 && (deathTicks == 0
                        || deathTicks == 1 && credits > 0 || DEATH_TICKS - deathTicks < SHIP_BLAST_START_AGE - 2);
                if (enemy.tankMuzzlePending) shootTank(enemy, enemy.rotation);
                break;
            case TANK2: case TANK2Z: case WTANK: case WTANK2: case WTANK2Z: case WTANK5:
                if (frame == 41 && deathTicks == 0) shootTank(enemy, enemy.rotation);
                break;
            case TANK4:
                if ((frame == 91 || frame == 166 && enemy.y < 256) && deathTicks == 0) {
                    shootTank(enemy, enemy.rotation);
                }
                break;
            case TANK3: case GTANK: case TTANK: case WTANK3: case WTANK4:
                if ((frame == 91 || frame >= 166 && (frame - 166) % 2 == 0) && deathTicks == 0) {
                    shootTank(enemy, enemy.rotation);
                    if (frame >= 166) enemy.frame = 164;
                }
                break;
            case BOMBER:
                if (frame >= 46 && frame <= 54 && (frame - 46) % 2 == 0) {
                    double direction = aimedRotation(enemy.x, enemy.y);
                    shoot(enemy.x + 10, enemy.y + 20, direction);
                    shoot(enemy.x - 10, enemy.y + 20, direction);
                } else if (frame >= 241 && frame <= 250 && (frame - 241) % 3 == 0) {
                    int offset = 10 + 20 * (frame - 241) / 3;
                    shoot(enemy.x + 10, enemy.y + 20, 180 - offset);
                    shoot(enemy.x - 10, enemy.y + 20, 180 + offset);
                }
                break;
            case BOSS1A: case BOSS1B:
                updateBossFire(enemy);
                break;
            case AIRSHIP:
                if (enemy.age >= 70 && (enemy.age - 70) % 30 == 0) {
                    shoot(enemy.x - 42, enemy.y + 20, 180);
                    shoot(enemy.x + 42, enemy.y + 20, 180);
                }
                if (enemy.age >= 75 && (enemy.age - 75) % 30 == 0) {
                    shoot(enemy.x - 24, enemy.y + 16, 180);
                    shoot(enemy.x + 24, enemy.y + 16, 180);
                }
                break;
            case TURRET: case TURRET2:
                updateTurretFire(enemy);
                break;
            case RTANK:
                if (enemy.age > 0 && enemy.age % 121 == 0 && enemy.y < 256 && deathTicks == 0) {
                    shootRelative(enemy.x, enemy.y, 0, -10, enemy.rotation, 0, 565, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case MTANK:
            case PILLAR:
                if (frame == 36) {
                    shootRelative(enemy.x, enemy.y, 0, -10, enemy.rotation, 0, 565, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case TRACTOR:
                if (frame == 16) enemy.turn = aimedRotation(enemy.x, previousY);
                if (firesOn(frame, 17, 26, 3) && enemy.y < 256) {
                    shootTractor(enemy.x, previousY, enemy.turn);
                }
                break;
            case SUBMARINE:
                if (frame >= 61 && frame <= 76 && (frame - 61) % 3 == 0) {
                    shoot(enemy.x - 12, enemy.y + 20, enemy.rotation);
                    shoot(enemy.x + 12, enemy.y + 20, enemy.rotation);
                } else if (frame == 91 || frame == 97 || frame == 103) {
                    shootRelative(enemy.x, enemy.y, 0, -12, enemy.rotation, 0, 565, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case MOZ:
                if (frame == 151 || frame == 271 || frame == 391 || frame == 421) {
                    for (int angle = 90; angle <= 270; angle += 18) shoot(enemy.x, enemy.y, angle);
                }
                break;
            case BOAT:
                if (enemy.age > 0 && enemy.age % 75 == 0) shoot(enemy.x, enemy.y, enemy.rotation);
                break;
            case FLY_GENERATOR:
                if (thirdBossDefeated) enemy.removed = true;
                else if (enemy.age % 181 == 0) {
                    for (int i = 0; i < 3; i++) spawnEnemy(EnemyType.FLY3, 0, -17);
                }
                break;
            case KAMI:
                if (frame == 21 || frame == 55) {
                    shoot(enemy.x - 8, enemy.y + 6, aimedRotation(enemy.x - 8, enemy.y + 6));
                    shoot(enemy.x + 8, enemy.y + 6, aimedRotation(enemy.x + 8, enemy.y + 6));
                }
                break;
            case FV:
                if (frame == 31 || frame == 121 || frame == 211 || frame == 331 || frame == 451) {
                    fireFan(enemy, 3, 20, 220, 1);
                } else if (frame == 32 || frame == 122 || frame == 212 || frame == 332 || frame == 452) {
                    fireFan(enemy, 2, 20, 565, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case CANNON:
                if (frame == 91 || frame == 106 || frame == 166) {
                    fireFan(enemy, 5, 12, 220, 1);
                    if (frame == 166) enemy.frame = 89;
                }
                break;
            case PLATFORM:
                if (frame == 92 || frame == 97) fireFan(enemy, 2, 24, 220, 1);
                if (frame == 102 || frame == 105) {
                    fireFan(enemy, 1, 0, 565, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                if (frame == 228) enemy.frame = 89;
                break;
            case BOSS4A:
                if (frame >= 4 && ++enemy.attackTicks % 46 == 0) {
                    shootEnemy(enemy.x - 40, enemy.y, 315, 220, 0);
                    shootEnemy(enemy.x - 40, enemy.y, 225, 220, 0);
                    shootEnemy(enemy.x + 40, enemy.y, 45, 220, 0);
                    shootEnemy(enemy.x + 40, enemy.y, 135, 220, 0);
                    for (int dx = -20; dx <= 20; dx += 40) {
                        shootEnemy(enemy.x + dx, enemy.y, 0, 220, 0);
                        shootEnemy(enemy.x + dx, enemy.y, 180, 220, 0);
                    }
                }
                break;
            case BOSS4B:
                updateFourthBossFire(enemy, previousY);
                break;
            case ENGINE:
                if (frame >= 4 && ++enemy.attackTicks % 61 == 0) {
                    for (int angle = 0; angle < 360; angle += 90) {
                        shootEnemy(enemy.x, enemy.y, angle, 220, 0);
                    }
                }
                break;
            case FLY4:
                if (frame == 11 && enemy.shootsOnEntry) shoot(enemy.x, enemy.y, enemy.rotation);
                break;
            case LIFT: case LIFT2:
                if (frame == 150 || frame == 157 || frame == 164) shoot(enemy.x, enemy.y, enemy.rotation);
                break;
            case TRACTOR2:
                if ((frame == 17 || frame == 20 || frame == 23 || frame == 26) && enemy.originY < 256) {
                    shootTwinGuns(enemy, 220, 1);
                }
                break;
            case LASERJET:
                if (firesOn(frame, 35, 90, 5) || firesOn(frame, 140, 225, 5)
                        || firesOn(frame, 270, 300, 5)) {
                    shoot(enemy.x, enemy.y + 16, 180);
                }
                break;
            case SPIRAL_RIGHT: case SPIRAL_RIGHT_TOP: case SPIRAL_LEFT: case SPIRAL_LEFT_TOP:
                if ((frame == 8 || frame == 26) && enemy.shootsOnEntry) {
                    shoot(enemy.x, enemy.y, aimedRotation(enemy.x, enemy.y));
                }
                break;
            case ETANK:
                // Sprite 851 plays continuously under the turret and signals each frame-169 pass.
                if (enemy.age % 179 == 168) enemy.shootsOnEntry = true;
                if (firesOn(frame, 12, 21, 3) && shipCanBeHit()) {
                    shootTwinGuns(enemy, 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case ASTEROID_BASE:
                if (frame == 46 || frame == 53 || frame == 60) shoot(enemy.x, enemy.y, enemy.rotation);
                break;
            case MOZ2:
                if (frame == 151 || frame == 271 || frame == 391 || frame == 421) {
                    int spread = frame == 391 ? 60 : 75;
                    for (int angle = 180 - spread; angle <= 180 + spread; angle += 15) {
                        shoot(enemy.x, enemy.y + 12, angle);
                    }
                }
                break;
            case BTANK:
                if (scrolling && enemy.age % 241 < 149 && enemy.age % 2 == 1) {
                    enemy.turn += 57;
                    shoot(enemy.x, enemy.y, enemy.turn);
                }
                break;
            case UTANK:
                if (enemy.originY < 256 && (enemy.age % 121 == 120
                        || enemy.age % 121 == 1 && enemy.age >= 122
                        || enemy.age % 121 == 3 && enemy.age >= 124)) {
                    shootRelative(enemy.x, enemy.y, 0, -24, enemy.rotation, 0, 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case ROCKET:
                if (enemy.age % 30 == 29) {
                    shootEnemy(enemy.x, enemy.y, aimedRotation(enemy.x, enemy.y), 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case GLIDER:
                if (enemy.age % 45 == 4) shoot(enemy.x, enemy.y, aimedRotation(enemy.x, enemy.y));
                break;
            case CENTRY:
                if (firesOn(frame, 161, 209, 24)) {
                    shoot(enemy.x - 15, enemy.y + 16, 180);
                    shoot(enemy.x + 15, enemy.y + 16, 180);
                }
                if (frame >= 210 && frame < 692 && ++enemy.attackTicks % 36 == 0) {
                    shoot(enemy.x - 15, enemy.y + 16, 180);
                    shoot(enemy.x + 15, enemy.y + 16, 180);
                    if (enemy.attackTicks % 144 == 0) {
                        shoot(enemy.x - 27, enemy.y + 8, 222);
                        shoot(enemy.x + 27, enemy.y + 8, 138);
                    }
                }
                break;
            case CENTRY2:
                if (firesOn(frame, 161, 209, 12)) {
                    shoot(enemy.x - 15, enemy.y + 16, 180);
                    shoot(enemy.x + 15, enemy.y + 16, 180);
                }
                break;
            case BOMBER2:
                if (firesOn(frame, 46, 54, 2)) {
                    double direction = aimedRotation(enemy.x, enemy.y + 20);
                    shootEnemy(enemy.x + 10, enemy.y + 20, direction, 226, 0);
                    shootEnemy(enemy.x - 10, enemy.y + 20, direction, 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                } else if (firesOn(frame, 241, 250, 3)) {
                    double spread = 10 + 20 * ((frame - 241) / 3);
                    shootEnemy(enemy.x + 18, enemy.y + 20, 180 - spread, 226, 0);
                    shootEnemy(enemy.x - 18, enemy.y + 20, 180 + spread, 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case SUBMTANK:
                if (frame == 36 && enemy.originY < 256 && enemy.shootsOnEntry) {
                    shootEnemy(enemy.x, enemy.y, enemy.rotation, 226, 0);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case SPACESHIP:
                if (scrolling) updateSpaceshipFire(enemy);
                break;
            case SPACESHIP2:
                if (scrolling && firesOn(frame, 61, 73, 3)) {
                    shootEnemy(enemy.x, enemy.y, aimedRotation(enemy.x, enemy.y), 230, 0.5);
                    emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
                }
                break;
            case STANK:
                if (frame == 61 || frame == 121) {
                    for (int offset = -30; offset <= 30; offset += 30) {
                        shoot(enemy.x + offset, enemy.y, aimedRotation(enemy.x + offset, enemy.y));
                    }
                    shoot(enemy.x, enemy.y - 30, aimedRotation(enemy.x, enemy.y - 30));
                }
                break;
            default:
                break;
        }
        if (projectiles.size() + enemyShotCasts.size() > before) emit(Event.ENEMY_FIRE, enemy.x, enemy.y);
    }

    private static boolean firesOn(int frame, int first, int last, int interval) {
        return frame >= first && frame <= last && (frame - first) % interval == 0;
    }

    private void shootTractor(double x, double y, double rotation) {
        int direction = (int) Math.floor((rotation + 45) / 90) * 90;
        boolean horizontal = Math.abs(direction) == 90;
        int spread = horizontal ? (direction > 0 ? -10 : 10) : (direction == 0 ? -10 : 10);
        if (horizontal) x += direction > 0 ? 12 : -12;
        else y += direction == 0 ? -16 : 16;
        for (int side = -1; side <= 1; side += 2) {
            launchVehicleShot(
                    horizontal ? x : x + side * 5, horizontal ? y + side * 4 : y,
                    flashRotation(direction - side * spread));
        }
    }

    private void launchVehicleShot(double x, double y, double rotation) {
        EnemyShotCast cast = spawnEnemyShotCast(new EnemyShotCast.Launch(EnemyShotCast.STANDARD, x, y, rotation));
        cast.releaseAfterAdmission = true;
    }

    private void shootTwinGuns(Enemy enemy, int shot, double weight) {
        double originX = enemy.x, originY = enemy.y, rotation = enemy.rotation;
        int direction = (int) Math.floor((rotation + 45) / 90) * 90;
        if (direction == 90 || direction == -90) {
            double x = originX + (direction == 90 ? 12 : -12);
            shootEnemy(x, flashCoordinate(originY - 4), direction - 10, shot, weight);
            shootEnemy(x, flashCoordinate(originY + 4), direction + 10, shot, weight);
        } else {
            double y = flashCoordinate(originY + (direction == 0 ? -16 : 16));
            int spread = direction == 0 ? -10 : 10;
            shootEnemy(originX - 5, y, flashRotation(direction + spread), shot, weight);
            shootEnemy(originX + 5, y, flashRotation(direction - spread), shot, weight);
        }
    }

    private void updateSpaceshipFire(Enemy enemy) {
        int frame = enemy.frame;
        if (frame == 150 || frame == 300 || frame == 306 || frame == 312 || frame == 318) {
            enemy.turn = aimedRotation(enemy.x, enemy.y);
        } else if (firesOn(frame, 151, 197, 2)) {
            double spread = frame <= 165 ? 30 : frame >= 183 ? -30 : 0;
            shoot(enemy.x, enemy.y, enemy.turn + spread);
        } else if (firesOn(frame, 301, 319, 6)) {
            int size = (frame - 301) / 6 + 2;
            for (int i = 0; i < size; i++) {
                shootEnemy(enemy.x, enemy.y, enemy.turn + i * 10 - (size - 1) * 5, 226, 0);
            }
            emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
        }
    }

    private void fireFan(Enemy enemy, int count, double angleGap, int symbolId, double weight) {
        double aimed = aimedRotation(enemy.x, enemy.y);
        for (int i = 0; i < count; i++) {
            shootEnemy(enemy.x, enemy.y, aimed + (i - (count - 1) / 2.0) * angleGap, symbolId, weight);
        }
    }

    private void updateFourthBossFire(Enemy enemy, double previousY) {
        int frame = enemy.frame;
        if (frame == 45 || frame == 4 && enemy.attackTicks > 0) aimDesertBossGuns(enemy);
        if (frame < 4 || frame > 46 || (frame - 4) % 6 != 0) return;
        double shotY = frame == 4 && enemy.attackTicks == 0 ? previousY : enemy.y;
        enemy.attackTicks++;
        int left = DESERT_BOSS_VOLLEY_ANGLES[((frame - 4) / 6) % DESERT_BOSS_VOLLEY_ANGLES.length];
        for (int index = 0; index < 4; index++) shootEnemy(enemy.x, shotY, left + index * 12, 589, 0.5);
        if (frame == 4 || frame == 46) {
            shootDesertBossTriplet(enemy.x - 16, shotY, enemy.turn);
            shootDesertBossTriplet(enemy.x + 16, shotY, enemy.desertRightGunAngle);
        }
        emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
    }

    private void shootDesertBossTriplet(double x, double y, double heading) {
        shootEnemy(x, y, heading - 20, 220, 0);
        shootEnemy(x, y, heading + 20, 220, 0);
        shootEnemy(x, y, heading, 220, 0);
    }

    private void aimDesertBossGuns(Enemy enemy) {
        double quadrant = shipY < enemy.y ? 0 : 180;
        double denominator = shipY + enemy.y;
        enemy.turn = Math.toDegrees(Math.atan((enemy.x - 16 - shipX) / denominator)) + quadrant;
        enemy.desertRightGunAngle = Math.toDegrees(Math.atan((enemy.x + 16 - shipX) / denominator)) + quadrant;
    }

    private void updateTurretFire(Enemy enemy) {
        int frame = enemy.frame;
        boolean early = enemy.type == EnemyType.TURRET && frame >= 35 && frame <= 47 && (frame - 35) % 3 == 0;
        boolean first = frame >= 110 && frame <= 122 && (frame - 110) % 3 == 0;
        boolean second = frame >= 180 && frame <= 192 && (frame - 180) % 3 == 0;
        if (early || first || second) {
            shootRelative(enemy.x, enemy.y, -8, -8, enemy.rotation, 10, 565, 0);
            shootRelative(enemy.x, enemy.y, 8, -8, enemy.rotation, -10, 565, 0);
            emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
        } else if (frame >= 268 && frame <= 276) {
            shootRelative(enemy.x, enemy.y, 0, -8, enemy.rotation, (frame - 272) * 10, 565, 0);
        }
        // Sprite 584 has a second action on even frames 268–274.
        if (firesOn(frame, 268, 276, 2)) emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
        if (enemy.type == EnemyType.TURRET2 && (frame == 266 || frame >= 268 && frame <= 275)) {
            emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
        }
    }

    private void updateBasaltCityBoss(Enemy enemy) {
        BasaltCityBoss basalt = enemy.basalt;
        if (basalt.spawnTick == stageTick) return;
        double halfHealth = enemy.type.hp * difficulty.scale / 2;
        if (basalt.updateDamage(enemy.hp, halfHealth)) {
            damageEnemy(enemy, 0);
            return;
        }
        int previousFrame = enemy.frame;
        double previousX = basalt.cachedX;
        double previousY = basalt.cachedY;
        enemy.frame = basalt.nextFrame(previousFrame, enemy.hp, halfHealth);
        enemy.positionFrame = enemy.frame;
        enemy.age++;
        enemy.damagedAppearance = basalt.damageAge >= 0;
        basalt.updateSlide(previousFrame);
        updateEnemyPosition(enemy);
        enemy.x += basalt.slide;
        basalt.cachedX = enemy.x;
        basalt.cachedY = enemy.y;
        enemy.y *= CombatHitboxes.BOSS2_STAGE_Y_SCALE;
        basalt.updateCasts(previousFrame, enemy.frame, previousX, previousY, random);
        registerShipBlastTarget(enemy);
        for (EnemyShotCast.Launch cast : basalt.casts) {
            if (cast.symbol == BasaltCityBoss.FIGHTER_APPEAR) {
                spawnPlaneSummon(cast.x, cast.y, cast.direction);
            } else {
                spawnEnemyShotCast(cast);
                if (cast.symbol == EnemyShotCast.SPINNING) emit(Event.BASALT_ENEMY_SHOT, cast.x, cast.y);
            }
        }
        if (enemy.frame == 121 || enemy.frame == 201 || enemy.frame == 281) emit(Event.BASALT_SWARM, enemy.x, enemy.y);
        if (enemy.frame == 362) emit(Event.BASALT_SWARM_TRANSITION, enemy.x, enemy.y);
        if (enemy.frame == 483) emit(Event.BASALT_BURST, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
    }

    private void updateNuclearFactoryBoss(Enemy enemy) {
        NuclearFactoryBoss factory = enemy.factory;
        if (factory.spawnTick == stageTick) return;
        int previousFrame = enemy.frame;
        double halfHealth = enemy.type.hp * difficulty.scale / 2;
        if (factory.updateDamage(previousFrame, enemy.hp, halfHealth, enemy.originY, factoryTakeoffClock >= 30)) {
            enemy.frame = factory.nextFrame(previousFrame, enemy.originY, enemy.hp, difficulty.scale);
            if (enemy.type == EnemyType.BOSS5A) enemy.originY = factory.groundY(enemy.frame, enemy.originY, scrolling);
            enemy.positionFrame = enemy.frame;
            updateEnemyPosition(enemy);
            enemy.y *= NuclearFactoryBoss.STAGE_Y_SCALE;
            finishEnemyDefeat(enemy);
            return;
        }
        double previousX = factory.cachedX;
        double previousY = factory.cachedY;
        double previousOriginY = enemy.originY;
        enemy.frame = factory.nextFrame(previousFrame, enemy.originY, enemy.hp, difficulty.scale);
        if (enemy.type == EnemyType.BOSS5A) enemy.originY = factory.groundY(enemy.frame, enemy.originY, scrolling);
        enemy.positionFrame = enemy.frame;
        enemy.age++;
        updateEnemyPosition(enemy);
        if (enemy.type == EnemyType.BOSS5A) {
            factory.cachedX = enemy.originX;
            factory.cachedY = previousOriginY;
        } else if (previousFrame == 421 && enemy.frame == 62 || previousFrame == 782 && enemy.frame == 543) {
            // The parent samples the endpoint before its frame action jumps back to the firing loop.
            int endpoint = previousFrame * 2;
            factory.cachedX = enemy.originX + enemy.type.movement[endpoint] / 20.0;
            factory.cachedY = enemy.originY + enemy.type.movement[endpoint + 1] / 20.0;
        } else {
            factory.cachedX = enemy.x;
            factory.cachedY = enemy.y;
        }
        enemy.y *= NuclearFactoryBoss.STAGE_Y_SCALE;
        factory.updateCasts(previousFrame, enemy.frame, enemy.age, enemy.hp, previousX, previousY, shipX, shipY, random);
        enemy.damagedAppearance = factory.damageAge >= 0;
        registerShipBlastTarget(enemy);
        for (EnemyShotCast.Launch cast : factory.casts) {
            if (cast.symbol == NuclearFactoryBoss.FUEL) emit(Event.FACTORY_FUEL, cast.x, cast.y);
            else spawnEnemyShotCast(cast);
        }
        for (int cue = 0; cue < factory.shotCues; cue++) emit(Event.FACTORY_SHOT, enemy.x, enemy.y);
        if (enemy.type == EnemyType.BOSS5A && enemy.frame == 5) emit(Event.FACTORY_TAKEOFF, enemy.x, enemy.y);
        if (enemy.frame == 31) emit(Event.FACTORY_AIR_LAUNCH, enemy.x, enemy.y);
        if (enemy.frame == 423) emit(Event.FACTORY_FINAL_TRANSITION, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
    }

    private void updateAsteroidBeltBoss(Enemy enemy) {
        AsteroidBeltBoss boss = enemy.asteroid;
        if (boss.spawnTick == stageTick) return;
        if (boss.defeatAge > 0) {
            boss.casts.clear();
            enemy.frame = boss.advanceDefeat(enemy.frame);
            enemy.removed = boss.defeatAge >= AsteroidBeltBoss.REMOVAL_AGE;
            return;
        }
        double halfHealth = enemy.type.hp * difficulty.scale / 2;
        boolean defeated = boss.updateHealth(enemy.hp, halfHealth);
        if (!defeated) boss.turnTurret(shipX, shipY, deathTicks > 0);
        boss.cachedX = enemy.originX;
        boss.cachedY = enemy.originY;
        enemy.frame = boss.advance(enemy.frame, enemy.age, enemy.originY, enemy.hp, halfHealth,
                shipX, shipY, random, defeated);
        if (enemy.frame == 2) enemy.originY -= 2;
        enemy.positionFrame = enemy.frame;
        enemy.y = enemy.originY * AsteroidBeltBoss.STAGE_Y_SCALE;
        enemy.damagedAppearance = boss.damageAge >= 0;
        if (defeated) {
            boss.beginDefeat();
            enemy.damageCallbackTick = 0;
            asteroidWreckX = boss.cachedX;
            asteroidWreckY = boss.cachedY;
            finishEnemyDefeat(enemy);
            emit(Event.ASTEROID_BLAST, enemy.x, enemy.y);
            return;
        }
        enemy.age++;
        registerShipBlastTarget(enemy);
        for (EnemyShotCast.Launch cast : boss.casts) spawnEnemyShotCast(cast);
        if (boss.engageCue) emit(Event.ASTEROID_ENGAGE, enemy.x, enemy.y);
        if (boss.damageCue) emit(Event.ASTEROID_BLAST, enemy.x, enemy.y);
        if (boss.shotCue) emit(Event.ASTEROID_SHOT, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
    }

    private void updateDreadBattleshipBoss(Enemy enemy) {
        DreadBattleshipBoss boss = enemy.battleship;
        if (boss.spawnTick == stageTick) return;
        boss.casts.clear();
        boss.shotCues = 0;
        if (boss.defeatAge > 0) {
            if (++boss.defeatAge >= DreadBattleshipBoss.REMOVAL_AGE) {
                enemy.removed = true;
                return;
            }
            boss.healthFrame++;
            if (boss.deploymentAge >= 0) boss.deploymentAge++;
            if (boss.hitTicks > 0) boss.hitTicks--;
            if (boss.detectorActive()) {
                boss.fallenDetectorX = enemy.x;
                boss.fallenDetectorY = enemy.y;
                boss.trackWithoutCachedPosition(shipX, shipY);
            } else {
                enemy.damageCallbackTick = 0;
            }
            if (enemy.frame == 2) {
                boss.approachLottery(shipX, shipY, random);
                if (scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6.0);
                enemy.y = enemy.originY * DreadBattleshipBoss.STAGE_Y_SCALE;
                if (boss.defeatAge == DreadBattleshipBoss.REMOVAL_AGE - 1) boss.healthFrame = 1;
            } else if (boss.defeatAge == DreadBattleshipBoss.REMOVAL_AGE - 1) {
                enemy.frame = 363;
            }
            return;
        }

        int previousFrame = enemy.frame;
        double previousY = enemy.y;
        boolean defeated = boss.updateHealth(enemy.hp, enemy.type.hp * difficulty.scale / 2);
        if (previousFrame == 2 && enemy.age > 1) boss.approachLottery(shipX, shipY, random);
        if (!defeated) {
            boss.trackShip(shipX, shipY);
            int sourceFrame = previousFrame == 2 ? 3 : previousFrame + 1;
            int pair = (sourceFrame - 1) * 2;
            boss.cachedX = enemy.originX + enemy.type.movement[pair] / 20.0;
            boss.cachedY = enemy.originY + enemy.type.movement[pair + 1] / 20.0;
        }
        enemy.frame = boss.sourceFrame(previousFrame, enemy.originY);
        if (enemy.frame == 2 && scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6.0);
        if (previousFrame == 2 && enemy.frame == 4) enemy.originY = DreadBattleshipBoss.APPROACH_END;
        enemy.positionFrame = enemy.frame;
        updateEnemyPosition(enemy);
        enemy.y *= DreadBattleshipBoss.STAGE_Y_SCALE;
        enemy.damagedAppearance = boss.damageAge >= 0;
        if (defeated) {
            boss.beginDefeat();
            boss.fallenDetectorX = enemy.x;
            boss.fallenDetectorY = previousFrame == 2 ? previousY : enemy.y;
            finishEnemyDefeat(enemy);
            boss.cachedX = boss.cachedY = 0;
            boss.trackWithoutCachedPosition(shipX, shipY);
            emit(Event.BATTLESHIP_BLAST, enemy.x, enemy.y);
            return;
        }

        enemy.age++;
        boss.attack(previousFrame, enemy.frame, scrolling, shipX, shipY);
        registerShipBlastTarget(enemy);
        for (EnemyShotCast.Launch cast : boss.casts) spawnEnemyShotCast(cast);
        if (boss.deploymentAge == 0) emit(Event.BATTLESHIP_DEPLOY, enemy.x, enemy.y);
        for (int cue = 0; cue < boss.shotCues; cue++) emit(Event.BATTLESHIP_SHOT, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
    }

    private void initializeHqDiamond2(Enemy enemy) {
        enemy.hqDiamond.shotDelay = random.nextDouble() * 60 + 60;
    }

    private void updateHqDiamond(Enemy enemy) {
        RaidenHqDiamond diamond = enemy.hqDiamond;
        diamond.launches.clear();
        if (enemy.frame == RaidenHqDiamond.REMOVE_FRAME || diamond.retiring) {
            enemy.removed = true;
            return;
        }
        enemy.frame = Math.min(12, enemy.frame + 1);
        enemy.positionFrame = enemy.frame;
        if (diamond.hitTicks > 0) diamond.hitTicks--;
        if (diamond.inner && enemy.frame >= RaidenHqDiamond.DETECTOR_FRAME) {
            if (diamond.healthFrame == 0) diamond.healthFrame = 2;
            else if (!diamond.gone || diamond.healthFrame < 10) diamond.jewelAge++;
        }
        if (diamond.gone) {
            diamond.aim(shipX, shipY);
            int end = diamond.inner ? 99 : 15;
            if (++diamond.healthFrame >= end) {
                if (diamond.inner && !hqCoreDefeated) {
                    queuedHqActors.add(new StageOneTimeline.Spawn(EnemyType.DIAMOND2, enemy.originX, enemy.originY));
                }
                if (diamond.inner) {
                    diamond.healthFrame = 1;
                    diamond.jewelAge = 0;
                    diamond.retiring = true;
                } else enemy.frame = RaidenHqDiamond.REMOVE_FRAME;
            }
        } else {
            boolean shieldLost = diamond.inner ? hqCoreDefeated && stageTick > hqCoreDefeatTick
                    : hqOuterBossDefeated && stageTick > hqOuterDefeatTick;
            if (diamond.healthFrame > 0 && (enemy.hp <= 0 || shieldLost)) {
                diamond.gone = true;
                diamond.healthFrame = 5;
                diamond.hitTicks = 0;
                if (Double.isNaN(diamond.cachedX)) {
                    diamond.cachedX = enemy.originX;
                    diamond.cachedY = enemy.originY;
                }
                finishEnemyDefeat(enemy);
                diamond.cachedX = diamond.cachedY = Double.NaN;
                diamond.aim(shipX, shipY);
                enemy.pendingTimelineDeath = false;
            } else {
                diamond.cachedX = enemy.originX;
                diamond.cachedY = enemy.originY;
                diamond.aim(shipX, shipY);
                diamond.shotClock++;
                if (diamond.inner) fireHqDiamond2(enemy);
                else if (diamond.shotClock > diamond.shotDelay) {
                    diamond.shotClock = 0;
                    diamond.cast(EnemyShotCast.STANDARD, -2, diamond.heading);
                    diamond.cast(EnemyShotCast.STANDARD, 2, diamond.heading);
                }
                for (EnemyShotCast.Launch shot : diamond.launches) spawnEnemyShotCast(shot);
            }
        }
        if (scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6.0);
        enemy.y = enemy.originY * RaidenHqBoss.STAGE_Y_SCALE;
        enemy.age++;
        registerShipBlastTarget(enemy);
    }

    private void fireHqDiamond2(Enemy enemy) {
        RaidenHqDiamond diamond = enemy.hqDiamond;
        if (diamond.shotClock > diamond.shotDelay) {
            diamond.shotClock = 0;
            diamond.shotDelay = random.nextDouble() * 60 + 60;
            diamond.spreadHeading = random.nextDouble() * 360;
            diamond.cast(EnemyShotCast.LARGE, 0, diamond.spreadHeading - 15);
            diamond.cast(EnemyShotCast.LARGE, 0, diamond.spreadHeading + 15);
            emit(Event.HQ_SUPPORT_SHOT, enemy.x, enemy.y);
        }
        if (hqDiamondVolley) {
            diamond.cast(EnemyShotCast.STANDARD, 0, diamond.heading - 15);
            diamond.cast(EnemyShotCast.STANDARD, 0, diamond.heading + 15);
        }
    }

    private void updateHqTank(Enemy enemy) {
        if (enemy == null || enemy.removed) return;
        RaidenHqTank tank = enemy.hqTank;
        tank.launch = null;
        if (enemy.frame >= RaidenHqTank.BORDER_FRAME) {
            enemy.removed = true;
            return;
        }
        if (tank.gone) {
            if (++tank.healthFrame == 11) {
                tank.healthFrame = 0;
                enemy.frame = RaidenHqTank.REMOVE_FRAME;
            }
            return;
        }

        int previousFrame = enemy.frame;
        if (previousFrame == 1) {
            enemy.originY = 300;
            tank.healthFrame = 2;
        }
        enemy.frame = Math.min(RaidenHqTank.HOLD_FRAME, previousFrame + 1);
        enemy.positionFrame = enemy.frame;
        double flyOffset = RaidenHqTank.flyOffset(enemy.frame);

        if (enemy.frame == RaidenHqTank.TURRET_FRAME && previousFrame < enemy.frame) {
            // Frame 31 replaces the arrival clip with a fresh 1005 health clip.
            enemy.hp = enemy.type.hp * difficulty.scale;
            tank.healthFrame = 2;
        }
        if (tank.hitTicks > 0) tank.hitTicks--;
        if (hqCoreDefeated && stageTick > hqCoreDefeatTick || enemy.hp <= 0) {
            enemy.y = (enemy.originY + flyOffset) * RaidenHqBoss.STAGE_Y_SCALE;
            hqTankWrecks.add(new HqTankWreck(enemy.originX,
                    Double.isNaN(tank.cachedY) ? enemy.originY + flyOffset : tank.cachedY, stageTick));
            tank.gone = true;
            tank.healthFrame = 7;
            tank.cachedX = tank.cachedY = Double.NaN;
            enemy.damageCallbackTick = 0;
            enemy.pendingTimelineDeath = false;
            finishEnemyDefeat(enemy);
            return;
        }
        if (tank.healthFrame == 2 && enemy.hp <= difficulty.scale * 15) tank.healthFrame = 4;
        boolean shipGone = deathTicks > 0 && DEATH_TICKS - deathTicks >= SHIP_BLAST_START_AGE;
        if (previousFrame >= RaidenHqTank.TURRET_FRAME) tank.aim(shipX, shipY, shipGone);
        tank.cachedX = enemy.originX;
        tank.cachedY = enemy.originY + flyOffset;
        if (tank.crossesBorder(enemy.frame)) {
            enemy.frame = RaidenHqTank.BORDER_FRAME;
            tank.healthFrame = 0;
            tank.cachedY = enemy.originY;
            flyOffset = 0;
        }
        if (scrolling) enemy.originY += 2;
        enemy.x = enemy.originX;
        enemy.y = (enemy.originY + flyOffset) * RaidenHqBoss.STAGE_Y_SCALE;
        enemy.rotation = tank.heading;
        registerShipBlastTarget(enemy);
        boolean shipCanBeTargeted = deathTicks == 0 || DEATH_TICKS - deathTicks < SHIP_BLAST_START_AGE - 1;
        tank.tryFire(++enemy.age, enemy.frame, shipCanBeTargeted);
    }

    private void launchHqTankShot(Enemy enemy) {
        if (enemy != null && enemy.hqTank.launch != null) {
            spawnEnemyShotCast(enemy.hqTank.launch);
            emit(Event.HQ_SUPPORT_SHOT, enemy.x, enemy.y);
        }
    }

    private void updateRaidenHqBoss(Enemy enemy) {
        RaidenHqBoss boss = enemy.hqBoss;
        if (boss.spawnTick == stageTick) return;
        boss.casts.clear();
        boss.shotCues = 0;
        boss.detectorRotation = enemy.rotation;
        if (boss.defeatAge > 0) {
            boss.updateAim(0, 0, shipX, shipY);
            boss.defeatAge++;
            if (boss.defeatAge >= boss.removalAge()) {
                enemy.removed = true;
                return;
            }
            boss.healthFrame++;
            if (boss.hitTicks > 0) boss.hitTicks--;
            if (!boss.detectorActive()) enemy.damageCallbackTick = 0;
            if (enemy.type == EnemyType.BOSS8C && boss.defeatAge == 2) emit(Event.HQ_BLAST, enemy.x, enemy.y);
            if (boss.defeatAge == boss.removalAge() - 1) {
                enemy.frame = 2;
                if (enemy.type == EnemyType.BOSS8C) enterTimelineFrame(189);
            }
            moveHqBoss(enemy);
            updateHqBossTanks(boss);
            return;
        }
        if (boss.updateHealth(enemy.hp, difficulty.scale, scrolling || stageTick == hqScrollStopTick)) {
            boss.beginDefeat();
            boss.updateAim(0, 0, shipX, shipY);
            finishEnemyDefeat(enemy);
            Event cue = enemy.type == EnemyType.BOSS8 ? Event.HQ_BLAST
                    : enemy.type == EnemyType.BOSS8B ? Event.HQ_TRANSITION : Event.HQ_LARGE_BLAST;
            emit(cue, enemy.x, enemy.y);
            moveHqBoss(enemy);
            return;
        }
        updateLiveHqBoss(enemy);
    }

    private void updateLiveHqBoss(Enemy enemy) {
        RaidenHqBoss boss = enemy.hqBoss;
        boss.cachedX = enemy.originX;
        boss.cachedY = enemy.originY;
        enemy.age++;
        enemy.damagedAppearance = boss.damageAge >= 0;
        boss.updateAttacks(enemy.age, shipX, shipY);
        enemy.rotation = boss.rotation;
        moveHqBoss(enemy);
        registerShipBlastTarget(enemy);
        for (EnemyShotCast.Launch cast : boss.casts) spawnEnemyShotCast(cast);
        for (int i = 0; i < boss.shotCues; i++) emit(Event.HQ_SHOT, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
        updateHqBossTanks(boss);
        if (enemy.type == EnemyType.BOSS8C) {
            if (boss.spinClock == RaidenHqBoss.SPIRAL_START) {
                hqCrystalEmitter = true;
                hqCrystalStartPending = true;
            } else if (boss.spinClock == 0 && hqCrystalEmitter) {
                hqCrystalEmitter = false;
                meteorSpawnWait = 0;
            }
        }
    }

    private void moveHqBoss(Enemy enemy) {
        if (scrolling) enemy.originY = flashCoordinate(enemy.originY + 5.0 / 6.0);
        enemy.y = enemy.originY * RaidenHqBoss.STAGE_Y_SCALE;
    }

    private void spawnPlaneSummon(double x, double y, double rotation) {
        Enemy enemy = new Enemy(nextEntityId++, EnemyType.PLANE_APPEAR,
                flashCoordinate(x), flashCoordinate(y), difficulty.scale);
        enemy.rotation = rotation;
        enemy.diveSpeed = 16;
        enemies.add(enemy);
    }

    private void advancePlaneSummon(Enemy enemy) {
        enemy.diveSpeed *= 0.92;
        double angle = enemy.rotation * Math.PI / 180;
        enemy.x = enemy.originX = flashCoordinate(enemy.originX + enemy.diveSpeed * Math.sin(angle));
        enemy.y = enemy.originY = flashCoordinate(enemy.originY - enemy.diveSpeed * Math.cos(angle));
        enemy.age++;
        if (++enemy.frame >= 31) {
            enemy.removed = true;
            spawnEnemy(EnemyType.FPLANE2, enemy.x, enemy.y);
        }
    }

    private void updateRockyHarbourBoss(Enemy enemy) {
        RockyHarbourBoss rocky = enemy.rocky;
        enemy.originY = rocky.approach(enemy.originY, scrolling);
        enemy.positionFrame = enemy.frame + 1;
        enemy.frame = rocky.nextFrame(enemy.frame);
        enemy.y = enemy.originY * CombatHitboxes.BOSS3_STAGE_Y_SCALE;
        enemy.damagedAppearance = enemy.hp <= enemy.type.hp * difficulty.scale / 2;
        rocky.updateShell(enemy.damagedAppearance);
        registerShipBlastTarget(enemy);
        boolean shipGone = deathTicks > 0 && DEATH_TICKS - deathTicks >= SHIP_BLAST_START_AGE;
        rocky.updateFire(enemy.frame, ++enemy.age, enemy.x, shipX, shipY, shipGone);
        for (EnemyShotCast.Launch cast : rocky.casts) spawnEnemyShotCast(cast);
        if (enemy.frame == 30) emit(Event.ROCKY_OPENING_VOLLEY, enemy.x, enemy.y);
        if (rocky.volleyCue) emit(Event.ROCKY_ENEMY_SHOT, enemy.x, enemy.y);
        updateEnemyDrops(enemy);
    }

    EnemyShotCast spawnEnemyShotCast(EnemyShotCast.Launch source) {
        EnemyShotCast cast = new EnemyShotCast(source);
        enemyShotCasts.add(cast);
        switch (cast.symbol) {
            case EnemyShotCast.STANDARD: case EnemyShotCast.LARGE: case EnemyShotCast.SPINNING:
                shootCastLane(cast, 1, 0, 0, 0);
                break;
            case EnemyShotCast.FAN:
                shootCastLane(cast, 1, 0, 0, -20);
                shootCastLane(cast, 3, 0, 0, 20);
                shootCastLane(cast, 5, 0, 0, 0);
                break;
            case EnemyShotCast.TURRET:
                shootCastLane(cast, 1, 0.25, 0, 0);
                shootCastLane(cast, 3, -12.25, 0, 0);
                shootCastLane(cast, 5, 12.75, 0, 0);
                break;
            case EnemyShotCast.DOUBLE:
                shootCastLane(cast, 1, 0, 6, 0);
                shootCastLane(cast, 3, 0, -6, 0);
                break;
            default: throw new IllegalStateException("Unknown enemy shot wrapper " + cast.symbol);
        }
        return cast;
    }

    private void shootCastLane(EnemyShotCast cast, int lane, double offsetX, double offsetY, double spread) {
        double angle = Math.toRadians(cast.direction);
        double x = cast.x + offsetX * Math.cos(angle) - offsetY * Math.sin(angle);
        double y = cast.y + offsetX * Math.sin(angle) + offsetY * Math.cos(angle);
        Projectile shot = addEnemyProjectile(x, y, cast.direction + spread, cast.shotArt, 0);
        shot.enemyShotCast = cast;
        shot.castLane = lane;
    }

    private void updateBossFire(Enemy enemy) {
        int frame = enemy.frame;
        boolean firstBoss = enemy.type == EnemyType.BOSS1A;
        // StartSound tags on the two independent timelines (142 and 319).
        if (Arrays.binarySearch(firstBoss ? BOSS1A_CHARGE_FRAMES : BOSS1B_CHARGE_FRAMES, frame) >= 0) {
            emit(Event.BOSS1_CHARGE, enemy.x, enemy.y);
        }
        if (firstBoss ? frame == 261 : frame == 61 || frame == 525) emit(Event.BOSS1_TURN, enemy.x, enemy.y);
        if (frame == (firstBoss ? 442 : 223)) emit(Event.BOSS1_RETURN, enemy.x, enemy.y);
        if (firstBoss) {
            updateBossAim(enemy, 261, 321, 442, 500);
            if (frame >= 31 && frame <= 181 && (frame - 31) % 30 == 0) {
                fireBossFan(enemy, 0);
            } else if (frame == 441 || frame == 471) {
                fireBossFan(enemy, enemy.rotation);
            }
        } else {
            updateBossAim(enemy, 61, 121, 223, 281);
            updateBossAim(enemy, 525, 585, -1, -1);
            if (frame == 31 || frame >= 222 && frame <= 522 && (frame - 222) % 30 == 0) {
                fireBossFan(enemy, frame == 252 ? enemy.rotation : 0);
            }
            if (frame == 282) enemy.rotation = 0;
        }

        int firstVolley = firstBoss ? 323 : frame >= 587 ? 587 : 123;
        int offset = frame - firstVolley;
        if (offset >= 0 && offset <= 10 && offset % 2 == 0) {
            int angle = 72 - offset * 6;
            shoot(enemy.x, enemy.y, enemy.rotation - angle);
            shoot(enemy.x, enemy.y, enemy.rotation + angle);
        } else if (offset >= 16 && offset <= 40 && (offset - 16) % 6 == 0) {
            shootRelative(enemy.x, enemy.y, -7, 0, enemy.rotation, 0, 230, 0.5);
            shootRelative(enemy.x, enemy.y, 7, 0, enemy.rotation, 0, 230, 0.5);
            emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y);
        }
    }

    private void updateBossAim(Enemy enemy, int aimStart, int aimEnd, int returnStart, int returnEnd) {
        int frame = enemy.frame;
        if (frame == aimStart) {
            // The outer clip supplies xp, while yp follows the animated hull.
            double bearing = aimedRotation(enemy.originX, enemy.y);
            enemy.turn = (bearing < 0 ? bearing + 360 : bearing) / 60;
        }
        // Flash reads _rotation back in [-180, 180] when calculating the return turn.
        if (frame >= aimStart && frame < aimEnd) enemy.rotation = flashRotation(enemy.rotation + enemy.turn);
        if (frame == aimEnd) enemy.turn = enemy.rotation / 60;
        if (frame >= returnStart && frame <= returnEnd) enemy.rotation -= enemy.turn;
    }

    private void fireBossFan(Enemy enemy, double direction) {
        shootRelative(enemy.x, enemy.y + 20, 10, 0, direction, 135, 226, 0);
        shootRelative(enemy.x, enemy.y + 20, -10, 0, direction, 225, 226, 0);
        shootRelative(enemy.x, enemy.y + 20, -10, 0, direction, 270, 226, 0);
        shootRelative(enemy.x, enemy.y + 20, 10, 0, direction, 90, 226, 0);
        emit(Event.ENEMY_VOLLEY, enemy.x, enemy.y + 20);
    }

    private void shootTank(Enemy enemy, double rotation) {
        double direction = Math.toRadians(rotation + 180);
        double x = enemy.x - 4 - 16 * Math.sin(direction);
        double y = (enemy.type == EnemyType.TANK4 ? enemy.tankCachedY : enemy.y) - 1 + 16 * Math.cos(direction);
        if (enemy.type == EnemyType.TTANK) {
            shootRelative(x, y, 0, -0.5, enemy.rotation, 0, 220, 1);
            shootRelative(x, y, -5, 0.5, enemy.rotation, 0, 220, 1);
            shootRelative(x, y, 5, 0.5, enemy.rotation, 0, 220, 1);
        } else if (enemy.type == EnemyType.TANK4) {
            launchVehicleShot(x, y, rotation);
        } else if (enemy.type == EnemyType.TANK) {
            shoot(flashCoordinate(x), flashCoordinate(y), rotation);
        } else {
            shoot(x, y, rotation);
        }
    }

    private double aimedRotation(double x, double y) {
        return Math.toDegrees(Math.atan2(shipX - x, y - shipY));
    }

    private void shoot(double x, double y, double rotation) {
        shootEnemy(x, y, rotation, 220, 1);
    }

    private void shootRelative(double x, double y, double offsetX, double offsetY,
                               double rotation, double spread, int symbolId, double weight) {
        double direction = Math.toRadians(rotation);
        shootEnemy(x + offsetX * Math.cos(direction) - offsetY * Math.sin(direction),
                y + offsetX * Math.sin(direction) + offsetY * Math.cos(direction),
                rotation + spread, symbolId, weight);
    }

    void shootEnemy(double x, double y, double rotation, int symbolId, double weight) {
        int cap = weight == 0.5 ? 16 : ENEMY_SHOT_LIMIT;
        if (weight > 0 && projectileWeight(ProjectileType.ENEMY) >= cap) return;
        addEnemyProjectile(x, y, rotation, symbolId, weight);
    }

    private Projectile addEnemyProjectile(double x, double y, double rotation, int symbolId, double weight) {
        double direction = Math.toRadians(rotation);
        double speed = difficulty.bulletSpeed;
        double sine = Math.sin(direction), cosine = Math.cos(direction);
        Projectile shot = obtainProjectile();
        shot.launch(nextEntityId++, ProjectileType.ENEMY, symbolId, weight, x, y,
                sine * speed, -cosine * speed, rotation);
        shot.headingCos = cosine;
        shot.headingSin = sine;
        shot.enemyShotBounds = EnemyShotBounds.oriented(symbolId, cosine, sine, 0);
        projectiles.add(shot);
        return shot;
    }

    private void advanceEnemyShotCasts() {
        for (EnemyShotCast cast : enemyShotCasts) cast.age++;
    }

    private void updateWrappedShotPool(int lifetime) {
        if (enemyShotCasts.isEmpty()) return;
        // Tractor frame actions see the old count at tick 397. Boss callbacks
        // instead observe prior lane releases before admitting the next volley.
        for (EnemyShotCast cast : enemyShotCasts) {
            if (!cast.releaseAfterAdmission) releaseShotLanes(cast);
        }
        for (Projectile projectile : projectiles) {
            EnemyShotCast cast = projectile.enemyShotCast;
            if (cast == null || cast.slotWeight == 0 || cast.age != 1) continue;
            if (projectileWeight(ProjectileType.ENEMY) >= cast.slotLimit) {
                removeEnemyProjectile(projectile);
            } else {
                cast.added += cast.slotWeight;
                if (cast.inShotPool) wrappedShotCount += cast.slotWeight;
            }
        }
        // Rejected lanes run their second frame before old wrappers execute their expiry callback.
        for (EnemyShotCast cast : enemyShotCasts) releaseShotLanes(cast);
        enemyShotCasts.removeIf(cast -> {
            if (!cast.expired(lifetime)) return false;
            if (cast.inShotPool) wrappedShotCount -= cast.added;
            return true;
        });
    }

    private void releaseShotLanes(EnemyShotCast cast) {
        cast.added -= cast.pendingRelease;
        if (cast.inShotPool) wrappedShotCount -= cast.pendingRelease;
        cast.pendingRelease = 0;
    }

    private void updateProjectiles(boolean playerFlightsAdvanced) {
        // Keep the original time allowance plus travel across the extra portrait rows.
        int lifetime = EnemyShotBounds.LIFETIME
                + (int) Math.ceil((flightBottom - flightTop - HEIGHT) / difficulty.bulletSpeed);
        updateWrappedShotPool(lifetime);
        for (Projectile projectile : projectiles) {
            if (projectile.removed) continue;
            if (projectile.type != ProjectileType.ENEMY) {
                if (!playerFlightsAdvanced) updatePlayerProjectile(projectile, false);
                continue;
            }
            EnemyShotCast cast = projectile.enemyShotCast;
            int previousAge = projectile.age++;
            if (cast == null ? previousAge == 0 : cast.age == 0) continue;
            if (cast != null ? cast.expired(lifetime) : projectile.age > lifetime) {
                projectile.removed = true;
                continue;
            }
            projectile.x += projectile.vx;
            projectile.y += projectile.vy;
            if (EnemyShotBounds.spins(projectile.symbolId)) {
                projectile.rotation += 10;
                projectile.enemyShotBounds = EnemyShotBounds.oriented(projectile.symbolId,
                        projectile.headingCos, projectile.headingSin, cast == null ? projectile.age - 1 : cast.age);
            }
            Bounds bounds = projectile.enemyShotBounds;
            if (bombHit(projectile.x, projectile.y, bounds, 0) != null) {
                removeEnemyProjectile(projectile);
                score += 10;
            } else if (shipCanBeHit() && bounds.overlaps(projectile.x, projectile.y, shipX, shipY, EnemyShotBounds.SHIP)) {
                removeEnemyProjectile(projectile);
                destroyShip();
            } else if (shotBorders.hitsBorder(bounds, projectile.x, projectile.y)) {
                removeEnemyProjectile(projectile);
            }
        }
    }

    private void removeEnemyProjectile(Projectile projectile) {
        projectile.removed = true;
        EnemyShotCast cast = projectile.enemyShotCast;
        if (cast != null) cast.pendingRelease += cast.slotWeight;
    }

    private void updatePlayerProjectile(Projectile projectile, boolean deferContacts) {
        // The weapon slot is active on its launch tick. Its nested art moves on the next tick.
        if (projectile.age++ == 0) return;
        if (projectile.nuclearAwaitingAnchor) {
            projectile.x = shipX;
            projectile.y = shipY;
            projectile.nuclearAwaitingAnchor = false;
        }
        if (projectile.flightImpactPending) {
            projectile.flightImpactPending = false;
            // The level-one flight frame runs before the nested blast action. Higher levels run it after.
            if (projectile.type == ProjectileType.HOMING && projectile.level == 1) moveHomingProjectile(projectile);
            if (projectile.type == ProjectileType.VULCAN) {
                // Frame 2 attaches hity after one last movement, then resets the slot.
                int steps = projectile.age - 1;
                double x = projectile.vulcanLane == 0 ? projectile.x : projectile.launchX + projectile.vx * steps;
                double y = projectile.vulcanLane == 0 ? projectile.y + projectile.vy : projectile.launchY + projectile.vy * steps;
                x = flashCoordinate(x);
                y = flashCoordinate(y);
                events.add(Event.VULCAN_BLAST);
                eventPositions.add(new EventPosition(Event.VULCAN_BLAST, x, y, null, false,
                        projectile.level, projectile.symbolId, y, projectile.rotation));
            } else {
                emitWeaponImpact(projectile);
            }
            if (projectile.type == ProjectileType.HOMING && projectile.level > 1) moveHomingProjectile(projectile);
            if (projectile.type != ProjectileType.NUCLEAR) {
                projectile.removed = true;
            } else {
                updateNuclearBlast(projectile, deferContacts);
            }
            return;
        }
        if (projectile.impactTick > 0) {
            updateNuclearBlast(projectile, deferContacts);
            return;
        }
        double previousX = projectile.x;
        double previousY = projectile.y;
        double previousRotation = projectile.rotation;
        if (projectile.type == ProjectileType.HOMING) {
            moveHomingProjectile(projectile);
        } else if (projectile.type == ProjectileType.NUCLEAR) {
            projectile.speed *= WeaponPatterns.NUCLEAR_ACCELERATION;
            // The warhead moves inside a holder registered at the ship's launch position.
            double localY = flashCoordinate(projectile.nuclearLocalY - projectile.speed);
            projectile.y += localY - projectile.nuclearLocalY;
            projectile.nuclearLocalY = localY;
        } else if (projectile.type == ProjectileType.VULCAN && projectile.vulcanLane != 0) {
            // The child moves vertically. Flash transforms the full displacement once per frame.
            double travel = (projectile.age - 1) * projectile.speed;
            projectile.x = projectile.launchX + WeaponPatterns.vulcanTravelX(projectile.vulcanLane, travel);
            projectile.y = projectile.launchY + WeaponPatterns.vulcanTravelY(projectile.vulcanLane, travel);
        } else {
            projectile.x = flashCoordinate(projectile.x + projectile.vx);
            projectile.y = flashCoordinate(projectile.y + projectile.vy);
        }
        ProjectileContact contact = projectile.contact();
        contact.flight(previousX, previousY, previousRotation);
        contact.hitBorder = projectile.type == ProjectileType.HOMING ? projectile.removed
                : hitsWeaponBorder(projectile, contact.current);
        if (projectileCanHit(projectile)) {
            if (deferContacts) {
                weaponContacts.add(contact);
            } else {
                checkPlayerProjectileContacts(contact);
            }
        }
        if (contact.hitBorder) projectile.removed = true;
    }

    // With a single weapon the SWF runs shot callbacks first. Index the enemies
    // instead, leaving their original registration order intact within each shot.
    private void checkPlayerProjectileContacts(ProjectileContact contact) {
        long contactsStart = GameplayProfile.begin();
        if (indexedEnemyPass != contactPass) {
            indexedEnemyPass = contactPass;
            contactGrid.reset(enemies.size());
            for (int i = 0; i < enemies.size(); i++) {
                Enemy enemy = enemies.get(i);
                if (!enemy.removed && canTakePlayerFire(enemy)) contactGrid.add(i, enemy.detector(contactPass), null);
            }
        }
        contactGrid.select(contact.current, contact.blast ? null : contact.previous);
        for (int i; (i = contactGrid.next()) >= 0;) {
            Enemy enemy = enemies.get(i);
            if (enemy.removed || !canTakePlayerFire(enemy)) continue;
            ContactBounds target = enemy.detector(contactPass);
            if (contact.blast) {
                if (contact.current.overlaps(target)) applyWeaponDamage(enemy, contact.shot);
            } else if (flightOverlaps(contact, enemy, target)) {
                hitFlightProjectile(enemy, contact.shot, false);
            }
        }
        GameplayProfile.end(GameplayProfile.Phase.CONTACTS, contactsStart);
    }

    private static boolean flightOverlaps(ProjectileContact contact, Enemy enemy, ContactBounds target) {
        Projectile projectile = contact.shot;
        int shotRegistration = projectile.movementRegistrationTick;
        // Sprite 165 installs a tick before it first reads weapons, so a shot created
        // on that first read tick has the newer callback.
        boolean earlierThanFlyer = enemy.hasFlyerCollider() && shotRegistration < enemy.damageCallbackTick;
        boolean earlierThanSatellite = enemy.type.satellite() && shotRegistration <= enemy.satelliteDetectorTick;
        boolean earlierThanDetector = earlierThanFlyer || earlierThanSatellite;
        boolean earlierThanTankOrAirDetector = earlierThanDetector
                || enemy.type == EnemyType.TANK && shotRegistration <= enemy.damageCallbackTick;
        boolean beforeMovement = projectile.type == ProjectileType.LASER && earlierThanTankOrAirDetector;
        if (projectile.type == ProjectileType.VULCAN) {
            beforeMovement = earlierThanTankOrAirDetector
                    || enemy.type == EnemyType.GTANK && shotRegistration <= enemy.damageCallbackTick;
        }
        if (projectile.type == ProjectileType.NUCLEAR && earlierThanTankOrAirDetector) {
            // The child art advances with the timeline. The detector still sees the prior translation.
            beforeMovement = true;
            if (projectile.level == 1 && projectile.age == 2) return false;
        } else if (projectile.type == ProjectileType.HOMING && projectile.level > 1 && earlierThanTankOrAirDetector) {
            beforeMovement = true;
        }
        if (contact.hitBorder && !beforeMovement) return false;
        return (beforeMovement ? contact.previous : contact.current).overlaps(target);
    }

    private void hitFlightProjectile(Enemy enemy, Projectile projectile, boolean inDamageCallback) {
        if (!projectile.flightImpactPending) {
            // These clips request their impact pose but keep their flight bounds for the rest of this tick.
            projectile.flightImpactPending = true;
            if (projectile.type == ProjectileType.VULCAN) emitWeaponImpact(projectile);
        }
        applyWeaponDamage(enemy, projectile, inDamageCallback);
    }

    private static double flashCoordinate(double value) {
        return (long) (value * 20) / 20.0;
    }

    private boolean hitsWeaponBorder(Projectile projectile, ContactBounds bounds) {
        double x = projectile.x;
        double y = projectile.y;
        double centerY = (flightTop + flightBottom) / 2;
        double sideHeight = (flightBottom - flightTop) / 2 + 85;
        return y < flightTop - 80 || x < -80 || x > 380
                || bounds.overlaps(150, flightTop + WeaponPatterns.TOP_PROJECTILE_BORDER - 40, 260, 40)
                || bounds.overlaps(WeaponPatterns.LEFT_PROJECTILE_BORDER - 40, centerY, 40, sideHeight)
                || bounds.overlaps(WeaponPatterns.RIGHT_PROJECTILE_BORDER + 40, centerY, 40, sideHeight);
    }

    private static WeaponPatterns.Bounds flightBounds(Projectile projectile) {
        if (projectile.type == ProjectileType.HOMING) {
            return WeaponPatterns.homingFlight(projectile.level).collisionBounds(projectile.rotation);
        }
        return projectile.type == ProjectileType.NUCLEAR
                ? WeaponPatterns.nuclearFlightBounds(projectile.level, Math.max(0, projectile.age - 1))
                : projectile.pattern.bounds();
    }

    private void moveHomingProjectile(Projectile projectile) {
        WeaponPatterns.HomingFlight flight = WeaponPatterns.homingFlight(projectile.level);
        int sourceFrame = projectile.age + 2;
        if (projectile.age == 2) {
            // The first movement callback runs on frame three, before frame four can steer level four.
            advanceHomingFlight(projectile, flight);
            if (projectile.removed) return;
        }
        if (flight.canSteer(sourceFrame)) {
            if (projectile.target == null || projectile.target.leftTargetRoster()) {
                if (flight.canRetarget(sourceFrame)) {
                    Enemy candidate = randomWeaponTarget();
                    projectile.target = candidate != null && !flight.rejectsTarget(sourceFrame, projectile.rotation,
                            projectile.x, projectile.y, candidate.x, candidate.y) ? candidate : null;
                }
            } else if (weapons.secondary() == WeaponInventory.Secondary.HOMING) {
                projectile.rotation = flight.steer(projectile.rotation, projectile.x, projectile.y,
                        projectile.target.x, projectile.target.y);
            }
        }
        advanceHomingFlight(projectile, flight);
    }

    private void advanceHomingFlight(Projectile projectile, WeaponPatterns.HomingFlight flight) {
        double direction = Math.toRadians(projectile.rotation);
        projectile.vx = (projectile.vx + flight.thrust() * Math.sin(direction)) * flight.damping();
        projectile.vy = (projectile.vy - flight.thrust() * Math.cos(direction)) * flight.damping();
        projectile.x = flashCoordinate(projectile.x + projectile.vx);
        projectile.y = flashCoordinate(projectile.y + projectile.vy);
        // Frame 93 holds flight until the clip goes out of bounds.
        projectile.removed = flight.outside(projectile.x, projectile.y, flightTop, flightBottom);
    }

    private void emitWeaponImpact(Projectile projectile) {
        Event hit;
        switch (projectile.type) {
            case VULCAN: hit = Event.VULCAN_HIT; break;
            case LASER: hit = Event.LASER_HIT; break;
            case NUCLEAR: hit = Event.NUCLEAR_HIT; break;
            case HOMING: hit = Event.HOMING_HIT; break;
            default: return;
        }
        events.add(hit);
        // The blast action adds the nested clip's local X to the holder X.
        double offsetX = hit == Event.HOMING_HIT ? WeaponPatterns.homingFlight(projectile.level).visualOffsetX() : 0;
        // The Laser clip moves once more before frame 2 attaches hitb 24 units above it.
        double impactY = hit == Event.LASER_HIT ? projectile.y + projectile.vy - 24 : projectile.y;
        eventPositions.add(new EventPosition(hit, projectile.x + offsetX, impactY, null, false,
                projectile.level, projectile.symbolId));
    }

    private void updateNuclearBlast(Projectile projectile, boolean deferContacts) {
        if (++projectile.impactTick > projectile.pattern.impactTicks()) {
            projectile.removed = true;
            return;
        }
        if (!projectileCanHit(projectile)) return;
        WeaponPatterns.Bounds bounds = WeaponPatterns.nuclearImpactBounds(projectile.level, projectile.impactTick - 1);
        ProjectileContact contact = projectile.contact();
        contact.current.place(bounds, projectile.x, projectile.y, 1, 0);
        contact.blast = true;
        if (deferContacts) {
            weaponContacts.add(contact);
        } else {
            checkPlayerProjectileContacts(contact);
        }
    }

    private boolean projectileCanHit(Projectile projectile) {
        switch (projectile.type) {
            case VULCAN: return weapons.primaryLevel() > 0 && weapons.primary() == WeaponInventory.Primary.VULCAN;
            case LASER: return weapons.primaryLevel() > 0 && weapons.primary() == WeaponInventory.Primary.LASER;
            case NUCLEAR: return !projectile.nuclearAwaitingAnchor && weapons.secondary() == WeaponInventory.Secondary.NUCLEAR;
            case HOMING: return weapons.secondary() == WeaponInventory.Secondary.HOMING;
            default: return false;
        }
    }

    private static int firstWeaponContactFrame(EnemyType type) {
        switch (type) {
            case FLY: case FLY2: case FLY3: return 6;
            case TANK2: case TANK3: case TANK4: case TTANK:
            case BOMBER: case BOX: return 11;
            case TANK: case GTANK: return 12;
            case BOSS2: return BasaltCityBoss.DETECTOR_FRAME + 1;
            case BOSS5B: case BOSS5C: return NuclearFactoryBoss.AIR_DETECTOR_FRAME;
            case BOSS6: return 2;
            case BOSS3: return RockyHarbourBoss.DETECTOR_FRAME;
            case SATELLITE: case SATELLITE1: return SATELLITE_DETECTOR_FRAME + 1;
            case CONTAINER: return 31;
            default: return CombatHitboxes.firstFrame(type.symbolId);
        }
    }

    private static boolean canTakePlayerFire(Enemy enemy) {
        return canDamage(enemy) && enemy.positionFrame >= firstWeaponContactFrame(enemy.type);
    }

    private static boolean canTakeBomb(Enemy enemy) {
        return canDamage(enemy) && (enemy.hasFlyerCollider()
                || enemy.positionFrame >= firstWeaponContactFrame(enemy.type));
    }

    private static boolean canDamage(Enemy enemy) {
        if ((enemy.type == EnemyType.MTANK || enemy.type == EnemyType.PILLAR || enemy.type == EnemyType.SUBMTANK)
                && enemy.positionFrame > 60) return false;
        return enemy.type.interactive() && (!isDesertBossPart(enemy.type) || enemy.positionFrame >= 4)
                && !enemy.asteroidGone
                && (enemy.asteroid == null || enemy.asteroid.defeatAge == 0)
                && (enemy.battleship == null || enemy.battleship.detectorActive())
                && (enemy.hqBoss == null || enemy.hqBoss.detectorActive())
                && (enemy.hqTank == null || enemy.hqTank.detectorActive(enemy.frame))
                && (enemy.hqDiamond == null || enemy.hqDiamond.detectorBounds(enemy.frame) != null);
    }

    private static boolean awardsHitPoints(Enemy enemy) {
        return enemy.type.hp > 0 || enemy.type.meteor();
    }

    private void registerShipBlastTarget(Enemy enemy) {
        if (!hasShipBlastCallback(enemy)) {
            enemy.damageCallbackTick = 0;
        } else if (enemy.damageCallbackTick == 0) {
            enemy.damageCallbackTick = stageTick;
        }
    }

    private static boolean hasShipBlastCallback(Enemy enemy) {
        int frame = enemy.positionFrame;
        switch (enemy.type) {
            case BOSS6: return canTakePlayerFire(enemy);
            case SPIRAL_RIGHT: case SPIRAL_RIGHT_TOP: case SPIRAL_LEFT: case SPIRAL_LEFT_TOP: return frame >= 4;
            case FLY4: case FLY5: return frame >= 5;
            case VULTURE_LEFT: case VULTURE_RIGHT: return frame >= 6;
            case GTANK: case TANK2Z: case TGROUP: case TRACTOR: case SUBMARINE: case WTANK: case WTANK2: case WTANK2Z:
            case WTANK3: case WTANK4: case WTANK5: case BOAT: case CANNON: case LIFT: case LIFT2: case TRACTOR2:
            case BOSS2: case BOSS5A: case BOSS5B: case BOSS5C: return canTakePlayerFire(enemy);
            case ETANK: case ASTEROID_BASE: case SPACESHIP2: case STANK:
            case ROCKET: case CENTRY: case CENTRY2: case BOMBER2: case BTANK:
            case FPLANE: case FPLANE2: case AIRSHIP: case MOZ: case MOZ2: case COPTER:
                return frame >= 11;
            case DIAMOND: case DIAMOND2: return canTakePlayerFire(enemy);
            case FV: return frame >= 11 && frame < 480;
            case GLIDER: return frame >= 16;
            case KAMI: return frame >= 20;
            case LASERJET: case BOX4: return frame >= 21;
            case RTANK2: return canTakePlayerFire(enemy);
            case RTANK: case PLATFORM: return frame >= 31;
            case MTANK: case SUBMTANK: case PILLAR: return frame >= 31 && frame <= 60;
            case UTANK: case SPACESHIP: return frame >= 61;
            default: return canTakePlayerFire(enemy);
        }
    }

    private void applyShipExplosionDamage(boolean checkBomb) {
        for (Enemy enemy : enemies) {
            if (!enemy.removed && enemy.damageCallbackTick > 0) shipBlastTargets.add(enemy);
        }
        shipBlastTargets.sort(DAMAGE_CALLBACK_ORDER);
        for (Enemy enemy : shipBlastTargets) {
            if (checkBomb && enemy.type == EnemyType.BOX && enemy.pendingTimelineDeath) {
                enemy.pendingTimelineDeath = false;
                damageEnemy(enemy, 0);
                continue;
            }
            applyShipBlastRoll(enemy);
            if (checkBomb) applyBombContact(enemy, true);
        }
        shipBlastTargets.clear();
    }

    private void applyShipBlastRoll(Enemy enemy) {
        if (awardsHitPoints(enemy)) {
            if (random.nextInt(8) != 0) return;
            subtractEnemyHealth(enemy, 10);
            score += 10;
        } else {
            if (random.nextInt(16) != 1) return;
            enemy.hp = 0;
        }
        // The callback advances the actor timeline. Its award and drop run on the following tick.
        if (enemy.hp <= 0) deferEnemyDefeat(enemy);
    }

    private void applyWeaponDamage(Enemy enemy, Projectile projectile) {
        applyWeaponDamage(enemy, projectile, false);
    }

    private void applyWeaponDamage(Enemy enemy, Projectile projectile, boolean inDamageCallback) {
        double damage = projectile.pattern.damage();
        if (awardsHitPoints(enemy)) {
            boolean alternatePoints = enemy.type == EnemyType.CAR || enemy.type == EnemyType.ASTEROID
                    || enemy.type == EnemyType.CRYSTAL;
            switch (projectile.type) {
                case VULCAN:
                    boolean firstRightLane = !alternatePoints && projectile.group == 0 && projectile.vulcanLane == 2;
                    score += (int) (firstRightLane ? Math.ceil(damage / 10) : Math.floor(damage / 10)) * 10 + 10;
                    break;
                case LASER: score += (int) Math.ceil(damage / 10) * 10 + (alternatePoints ? 10 : 0); break;
                case NUCLEAR: score += (int) Math.ceil(damage / 10) * 10; break;
                case HOMING: score += 10; break;
                default: break;
            }
        }
        applyContactDamage(enemy, damage, inDamageCallback);
    }

    private void applyContactDamage(Enemy enemy, double amount) {
        applyContactDamage(enemy, amount, false);
    }

    private void applyContactDamage(Enemy enemy, double amount, boolean inDamageCallback) {
        if (inDamageCallback || enemy.weaponBounds() != null || enemy.pendingTimelineDeath || enemy.type == EnemyType.GTANK) {
            subtractEnemyHealth(enemy, amount);
            enemy.lethalContact = enemy.hp <= 0;
            if (enemy.lethalContact && (inDamageCallback || enemy.hasFlyerCollider()
                    || enemy.type == EnemyType.TANK || enemy.type == EnemyType.GTANK || enemy.type == EnemyType.ASTEROID
                    || enemy.type == EnemyType.BOX
                    || enemy.basalt != null || enemy.factory != null
                    || enemy.rocky != null || enemy.asteroid != null || enemy.battleship != null || enemy.hqBoss != null
                    || enemy.hqTank != null || enemy.hqDiamond != null
                    || isDesertBossPart(enemy.type))) {
                deferEnemyDefeat(enemy);
            }
        } else {
            damageEnemy(enemy, amount);
        }
    }

    private void deferEnemyDefeat(Enemy enemy) {
        if (!enemy.hasFlyerCollider()) {
            enemy.pendingTimelineDeath = true;
            if (enemy.type == EnemyType.ASTEROID && enemy.asteroidDefeatFrame == 0) {
                enemy.asteroidDefeatFrame = ASTEROID_BURST_FRAME;
            }
        } else if (enemy.flyerAwardTick < 0) {
            // Sprite 165 still checks contacts on the next tick before health frame 2 awards the kill.
            enemy.flyerAwardTick = stageTick + 1;
            enemy.fly3ContactX = enemy.x;
            enemy.fly3ContactY = enemy.y;
        }
    }

    private void resolveLethalContacts() {
        for (int i = 0, count = enemies.size(); i < count; i++) {
            Enemy enemy = enemies.get(i);
            if (enemy.removed) continue;
            if (enemy.hasFlyerCollider()) {
                if (enemy.flyerAwardTick == stageTick) finishEnemyDefeat(enemy);
            } else if (enemy.lethalContact && !enemy.type.satellite() && !enemy.pendingTimelineDeath) {
                damageEnemy(enemy, 0);
            }
        }
    }

    private void subtractEnemyHealth(Enemy enemy, double amount) {
        enemy.hp -= amount;
        if (enemy.type == EnemyType.TANK && amount > 0 && enemy.tankHitTicks == 0) enemy.tankHitTicks = 3;
        if ((enemy.type == EnemyType.BOSS1A || enemy.type == EnemyType.BOSS1B)
                && amount > 0 && enemy.walkerHitTicks == 0) enemy.walkerHitTicks = 3;
        if (enemy.basalt != null && amount > 0 && enemy.basalt.hitTicks == 0) enemy.basalt.hitTicks = 2;
        if (enemy.factory != null && amount > 0 && enemy.factory.hitTicks == 0) enemy.factory.hitTicks = 2;
        if (enemy.asteroid != null && amount > 0 && enemy.asteroid.hitTicks == 0) enemy.asteroid.hitTicks = 2;
        if (enemy.battleship != null && amount > 0 && enemy.battleship.hitTicks == 0) enemy.battleship.hitTicks = 2;
        if (enemy.type == EnemyType.ASTEROID && amount > 0 && enemy.asteroidHitTicks == 0) enemy.asteroidHitTicks = 2;
        if (enemy.hqBoss != null && amount > 0 && enemy.hqBoss.hitTicks == 0) enemy.hqBoss.hitTicks = 2;
        if (enemy.hqTank != null && amount > 0 && enemy.hqTank.hitTicks == 0) enemy.hqTank.hitTicks = 2;
        if (enemy.hqDiamond != null && amount > 0 && enemy.hqDiamond.hitTicks == 0) enemy.hqDiamond.hitTicks = 2;
        if (enemy.rocky != null && amount > 0 && enemy.rocky.hitTicks == 0) enemy.rocky.hitTicks = 2;
    }

    private void damageEnemy(Enemy enemy, double amount) {
        subtractEnemyHealth(enemy, amount);
        if (enemy.hp > 0
                || enemy.asteroid != null || enemy.battleship != null
                || enemy.hqBoss != null || enemy.hqTank != null || enemy.hqDiamond != null) {
            return;
        }
        if (enemy.type == EnemyType.TANK || enemy.type == EnemyType.ASTEROID) deferEnemyDefeat(enemy);
        else finishEnemyDefeat(enemy);
    }

    private void finishEnemyDefeat(Enemy enemy) {
        enemy.removed = enemy.type != EnemyType.ASTEROID && enemy.asteroid == null && enemy.battleship == null
                && enemy.hqBoss == null && enemy.hqTank == null
                && enemy.hqDiamond == null;
        if (enemy.type == EnemyType.TANK) {
            TankDefeat defeat = new TankDefeat(enemy);
            defeat.scrollWreck(scrolling);
            tankDefeats.add(defeat);
        }
        if (enemy.flyerBank != null) flyerDefeats.add(new FlyerDefeat(enemy));
        int points = enemy.type.points;
        if (enemy.type == EnemyType.BOSS4B) {
            // Sprite 767 multiplies its kill award by an uninitialized variable in SWF 6.
            points = 0;
        } else if (enemy.type == EnemyType.BOSS2 || enemy.type == EnemyType.BOSS3
                || enemy.type == EnemyType.BOSS4A
                || enemy.type == EnemyType.BOSS5C || enemy.type == EnemyType.BOSS6
                || enemy.type == EnemyType.BOSS7 || enemy.type == EnemyType.BOSS8
                || enemy.type == EnemyType.BOSS8C) {
            double maxTime = difficulty.scale * bossTimeBonus(enemy.type);
            int combo = Math.max(1, 10 - (int) Math.floor(enemy.age / 30.0 / maxTime * 10));
            points = (int) Math.round(difficulty.scale * points * (combo / 10.0 + 1) / 10) * 10;
        } else if (enemy.type.meteor()) {
            points = (int) Math.round(difficulty.scale * enemy.meteorWidth * 0.75 * 8 / 10) * 10;
        } else if (enemy.type.hp > 0 && enemy.type != EnemyType.CAR) {
            points = (int) Math.round(difficulty.scale * points / 10) * 10;
        }
        score += points;
        events.add(Event.ENEMY_DESTROYED);
        double attachmentX = enemy.type == EnemyType.FLY3 ? enemy.fly3ContactX
                : enemy.hqBoss != null ? enemy.hqBoss.cachedX
                : enemy.battleship != null ? enemy.battleship.cachedX : enemy.damageX();
        double attachmentY = enemy.type == EnemyType.BOX ? enemy.boxDetectorY
                : enemy.type == EnemyType.FLY3 ? enemy.fly3ContactY
                : enemy.hqBoss != null ? enemy.hqBoss.cachedY
                : enemy.hqDiamond != null ? enemy.hqDiamond.cachedY
                : enemy.battleship != null ? enemy.battleship.cachedY
                : enemy.asteroid != null ? enemy.asteroid.cachedY
                : enemy.factory != null ? enemy.factory.cachedY : enemy.basalt != null ? enemy.basalt.cachedY
                : enemy.rocky == null ? enemy.y : enemy.rocky.cachedY;
        double turretRotation = enemy.type == EnemyType.FLY3 || enemy.type == EnemyType.BOSS1A
                || enemy.type == EnemyType.BOSS1B ? enemy.rotation()
                : enemy.rocky == null ? 0 : enemy.rocky.turretRotation;
        eventPositions.add(new EventPosition(Event.ENEMY_DESTROYED, enemy.x, enemy.y, null, false, 0,
                enemy.type.symbolId, attachmentX, attachmentY, turretRotation, enemy.age,
                enemy.factory == null ? enemy.basaltDamageAge() : enemy.factoryDamageAge(), enemy.positionFrame));
        switch (enemy.type) {
            case CONTAINER:
                spawnWeaponPickup(PickupType.NUCLEAR, enemy.x, enemy.y, Math.floorMod(enemy.age - 1, 240));
                break;
            case SATELLITE: case SATELLITE1: case BOAT:
                spawnCyclePickup(enemy.x, enemy.y);
                break;
            case MOZ: case MOZ2:
                advanceDropFrame();
                break;
            case MAGIC_BUSH:
                pickups.removeIf(pickup -> pickup.type == PickupType.FAIRY);
                spawnWeaponPickup(PickupType.FAIRY, enemy.x, enemy.y, -1);
                break;
            default:
                break;
        }
        if ((enemy.type == EnemyType.BOX || enemy.type == EnemyType.BOX2
                || enemy.type == EnemyType.BOX3 || enemy.type == EnemyType.BOX4)
                && enemy.x != 0) {
            // Sprite 273 uses its own two AVM1 random draws for the medal tier.
            int draw = random.nextInt(3) + random.nextInt(7);
            PickupType type = draw == 0 ? PickupType.BONUS_MEDAL : draw == 4 ? PickupType.RARE_MEDAL : PickupType.MEDAL;
            Pickup medal = new Pickup(type, enemy.x, enemy.type == EnemyType.BOX ? attachmentY : enemy.y);
            if (enemy.type == EnemyType.BOX) medal.attachedStageTick = stageTick;
            pickups.add(medal);
        } else if (enemy.type == EnemyType.BOSS2 || enemy.type == EnemyType.BOSS3
                || enemy.type == EnemyType.BOSS4A || enemy.type == EnemyType.BOSS4B
                || enemy.type == EnemyType.BOSS5C || enemy.type == EnemyType.BOSS6
                || enemy.type == EnemyType.RUBY6 || enemy.type == EnemyType.BOSS7
                || enemy.type == EnemyType.RUBY8) {
            pickups.add(new Pickup(PickupType.RUBY, attachmentX, attachmentY));
        }
        if (enemy.type == EnemyType.BOSS1A && authoredFrame == 102
                || enemy.type == EnemyType.BOSS1B && authoredFrame == 109) {
            timelineClock = 0;
            enterTimelineFrame(authoredFrame + 1);
        } else if (enemy.type == EnemyType.BOSS2) {
            secondBossDefeated = true;
        } else if (enemy.type == EnemyType.BOSS3) {
            thirdBossDefeated = true;
        } else if (enemy.type == EnemyType.BOSS4B) {
            fourthBossDefeated = true;
            // The boss's defeat jumps the wave to frame 120 even if it precedes the hold.
            if (!scrolling) scrollY = Math.min(scrollY + scrollStep(), scrollLimit());
            enterTimelineFrame(120);
            timelineClock = clockIncrement();
        } else if (enemy.type == EnemyType.BOSS5A) {
            Enemy launched = spawnEnemy(EnemyType.BOSS5B, attachmentX, attachmentY);
            launched.frame = 2;
            launched.positionFrame = 2;
            launched.age = 1;
            launched.dropTicks = 1;
        } else if (enemy.type == EnemyType.BOSS5B) {
            pendingBoss = EnemyType.BOSS5C;
            pendingBossX = attachmentX;
            pendingBossY = flashCoordinate(attachmentY + 9);
            pendingBossTicks = NuclearFactoryBoss.AIR_HANDOFF_DELAY;
        } else if (enemy.type == EnemyType.BOSS5C) {
            fifthBossDefeated = true;
        } else if (enemy.type == EnemyType.BOSS6) {
            enterTimelineFrame(197);
        } else if (enemy.type == EnemyType.BOSS7) {
            enterTimelineFrame(93);
        } else if (enemy.type == EnemyType.BOSS8 || enemy.type == EnemyType.BOSS8B) {
            boolean outer = enemy.type == EnemyType.BOSS8;
            if (outer) {
                hqOuterBossDefeated = true;
                hqOuterDefeatTick = stageTick;
            }
            spawnEnemy(outer ? EnemyType.BOSS8B : EnemyType.BOSS8C, attachmentX, attachmentY + (outer ? 10 : 0));
            if (!outer) {
                hqMidWreckX = attachmentX;
                hqMidWreckY = attachmentY;
            }
        } else if (enemy.type == EnemyType.BOSS8C) {
            hqCoreDefeated = true;
            hqCoreDefeatTick = stageTick;
            hqCoreWreckX = attachmentX;
            hqCoreWreckY = attachmentY;
            Pickup credit = new Pickup(PickupType.EXTRA_CREDIT, attachmentX, attachmentY);
            credit.speed = credit.dragX = credit.dragY = credit.turnSpeed = 3;
            pickups.add(credit);
        } else if (enemy.type == EnemyType.DIAMOND) {
            queuedHqActors.add(new StageOneTimeline.Spawn(EnemyType.DIAMOND2, attachmentX, attachmentY));
        }
    }

    private static int bossTimeBonus(EnemyType type) {
        switch (type) {
            case BOSS2: return 60;
            case BOSS3: return 25;
            case BOSS4A: return 40;
            case BOSS5C: return 55;
            case BOSS6: case BOSS7: return 70;
            case BOSS8: return 30;
            case BOSS8C: return 120;
            default: return 50;
        }
    }

    private void advanceDropFrame() {
        dropFrame = dropFrame == 18 ? 1 : dropFrame + 1;
    }

    private PickupType spawnCyclePickup(double x, double y) {
        return spawnCyclePickup(x, y, false);
    }

    private PickupType spawnCyclePickup(double x, double y, boolean waitForGunLoad) {
        advanceDropFrame();
        PickupType type = dropFrame == 1 ? PickupType.FULL_POWER : dropFrame == 7 || dropFrame == 13
                ? PickupType.BOMB_STOCK : PickupType.VULCAN;
        spawnWeaponPickup(type, x, y, -1, waitForGunLoad);
        return type;
    }

    void spawnWeaponPickup(PickupType type, double x, double y, int colorTick) {
        spawnWeaponPickup(type, x, y, colorTick, false);
    }

    private void spawnWeaponPickup(PickupType type, double x, double y, int colorTick, boolean waitForGunLoad) {
        Pickup pickup = new Pickup(type, x, y);
        if (type.isPrimaryUpgrade() && waitForGunLoad) {
            pickup.pendingGunInitialization = true;
            pickup.attachedStageTick = stageTick;
        } else if (type.isPrimaryUpgrade() || type.isSecondaryUpgrade()) {
            initializeWeaponPickup(pickup, colorTick);
        } else if (type == PickupType.FULL_POWER) {
            pickup.speed = pickup.dragX = pickup.dragY = pickup.turnSpeed = 3;
        } else if (type == PickupType.FAIRY) {
            pickupAwards.removeIf(award -> award.type == PickupAward.Type.FAIRY);
            pickup.vy = 16;
        } else if (type == PickupType.BOMB_STOCK) {
            pickup.vy = -3;
        }
        pickups.add(pickup);
    }

    private void initializeWeaponPickup(Pickup pickup, int colorTick) {
        pickup.speed = 3 + random.nextInt(2);
        pickup.dragX = (6 + random.nextInt(2)) / 2.0;
        pickup.dragY = (6 + random.nextInt(2)) / 2.0;
        pickup.turnSpeed = (5 + random.nextInt(3)) / 2.0;
        if (pickup.type.isPrimaryUpgrade()) {
            pickup.colorTick = random.nextInt(360);
            pickup.type = Pickup.GUN_COLORS[pickup.colorTick / 120];
        } else {
            pickup.heading = 180;
            pickup.vy = 6;
            pickup.colorTick = weapons.startsMissilePickupAsHoming() ? 120
                    : colorTick >= 0 ? colorTick : random.nextInt(240);
            pickup.type = Pickup.MISSILE_COLORS[pickup.colorTick / 120];
        }
    }

    private void updatePickups() {
        // The SWF's dynamically placed clips run in increasing depth order.
        for (int index = 0; index < pickups.size();) {
            Pickup pickup = pickups.get(index);
            if (pickup.attachedStageTick == stageTick) {
                pickup.attachedStageTick = -1;
                index++;
                continue;
            }
            if (pickup.pendingGunInitialization) {
                pickup.pendingGunInitialization = false;
                initializeWeaponPickup(pickup, -1);
            }
            if (pickup.pendingContact) {
                if (pickup.type == PickupType.EXTRA_CREDIT) score += Math.min(++credits, 100) * 10_000;
                else if (pickup.pendingGunBonus) {
                    score += 5_000;
                    startPickupAward(new PickupAward(PickupAward.Type.MAXED, pickup.x + 0.05, pickup.y - 0.05, 1, 0));
                } else score += 40 + weapons.primaryLevel() * 120;
                pickups.remove(index);
                continue;
            }
            boolean contactBeforeMotion = pickup.type.isPrimaryUpgrade() || pickup.type == PickupType.EXTRA_CREDIT;
            if (pickup.type.isPrimaryUpgrade() && !stageResultsReady()) pickup.cycleColor();
            if (contactBeforeMotion && touchesShip(pickup)) markPickupContact(pickup);
            boolean fairy = pickup.type == PickupType.FAIRY;
            if (fairy && pickup.age >= 15 && touchesFairy(pickup)) {
                collectPickup(pickup);
                pickups.remove(index);
                continue;
            }
            movePickup(pickup);
            if (pickup.expired && !pickup.pendingContact
                    || !contactBeforeMotion && !fairy && touchesShip(pickup) && collectPickup(pickup)) {
                pickups.remove(index);
            } else {
                index++;
            }
        }
    }

    private boolean touchesShip(Pickup pickup) {
        if (pickup.type.isPrimaryUpgrade() || pickup.type == PickupType.EXTRA_CREDIT) {
            double extent = pickup.type.isPrimaryUpgrade() ? 7.5 : 8;
            return shipCanCollect() && Math.abs(pickup.x - shipX) <= extent + 6 * 0.9980011
                    && Math.abs(pickup.y - shipY) <= extent + 6;
        }
        double radius = pickup.type == PickupType.FULL_POWER ? 7.5
                : pickup.type.isSecondaryUpgrade() ? 8
                : pickup.type == PickupType.BOMB_STOCK ? 9.6 : 6;
        return pickup.type != PickupType.RUBY && shipCanCollect()
                && overlaps(pickup.x, pickup.y, radius, shipX, shipY, 6);
    }

    private boolean touchesFairy(Pickup pickup) {
        // Object hitTest uses the AABB of the rotating four-unit half-size detector.
        double bearing = Math.toRadians(pickup.heading);
        double extent = 4 * (Math.abs(Math.cos(bearing)) + Math.abs(Math.sin(bearing)));
        return shipCanCollect() && Math.abs(pickup.x - shipX) <= 6 * 0.9980011 + extent
                && Math.abs(pickup.y - shipY) <= 6 + extent;
    }

    private boolean collectPickup(Pickup pickup) {
        PickupType type = pickup.type;
        WeaponInventory.PickupResult result = null;
        int points = type.points;
        if (type.isSecondaryUpgrade()) {
            result = weapons.collectSecondary(WeaponInventory.Secondary.valueOf(type.name()));
        } else {
            switch (type) {
                case BOMB_STOCK: points = WeaponInventory.bombPickupPoints(++bombs); break;
                case FULL_POWER: result = weapons.collectFullPower(); break;
                case FAIRY:
                    itemsCollected++;
                    startPickupAward(new PickupAward(PickupAward.Type.FAIRY, pickup.x, pickup.y, 1, weapons.collectFairy()));
                    return true;
                case MEDAL: commonMedals++; break;
                case RARE_MEDAL: rareMedals++; break;
                default: break;
            }
        }
        score += result == null ? points : result.points();
        itemsCollected++;
        events.add(Event.PICKUP);
        boolean bonus = result != null && result.bonus();
        if (bonus && type == PickupType.FULL_POWER) {
            startPickupAward(new PickupAward(PickupAward.Type.FULL_POWER, pickup.x, pickup.y, 2, 0));
        } else if (bonus) {
            startPickupAward(new PickupAward(PickupAward.Type.MAXED, pickup.x + 0.05, pickup.y - 0.05, 1, 0));
        }
        // A first Full Power contact can upgrade a missile and leave the pickup silent and active.
        if (result == null || result.consumed()) {
            eventPositions.add(new EventPosition(Event.PICKUP, pickup.x, pickup.y, type, bonus));
        }
        return result == null || result.consumed();
    }

    private void markPickupContact(Pickup pickup) {
        pickup.pendingContact = true;
        if (pickup.type.isPrimaryUpgrade()) {
            WeaponInventory.PickupResult result = weapons.collectPrimary(WeaponInventory.Primary.valueOf(pickup.type.name()));
            pickup.pendingGunBonus = result.bonus();
        }
        itemsCollected++;
        events.add(Event.PICKUP);
        eventPositions.add(new EventPosition(Event.PICKUP, pickup.x, pickup.y, pickup.type, pickup.pendingGunBonus));
    }

    private void startPickupAward(PickupAward award) {
        if (award.type != PickupAward.Type.MAXED) {
            pickupAwards.removeIf(previous -> previous.type == award.type);
        }
        pickupAwards.add(award);
    }

    private void updatePickupAwards() {
        for (PickupAward award : pickupAwards) {
            if (++award.frame == 2 && award.delayedPoints != 0) {
                score += award.delayedPoints;
                events.add(Event.PICKUP);
                eventPositions.add(new EventPosition(Event.PICKUP, award.x, award.y, PickupType.FAIRY, false));
            }
        }
        pickupAwards.removeIf(award -> award.frame > (award.type == PickupAward.Type.MAXED ? 47 : 48));
    }

    private void movePickup(Pickup pickup) {
        // Sprite 541's ct flag stops these item timelines. Their hit checks remain active.
        if (stageResultsReady() && (pickup.type.steers() || pickup.type == PickupType.BOMB_STOCK
                || pickup.type == PickupType.EXTRA_CREDIT)) return;
        pickup.age++;
        if (pickup.type.steers() || pickup.type == PickupType.EXTRA_CREDIT) {
            boolean credit = pickup.type == PickupType.EXTRA_CREDIT;
            int coastTick = pickup.type == PickupType.FULL_POWER || credit ? 1440 : 960;
            if (pickup.age < coastTick) steerPickupToCenter(pickup);
            double bearing = Math.toRadians(pickup.heading);
            pickup.vx = (pickup.vx + pickup.speed * Math.sin(bearing)) / pickup.dragX;
            pickup.vy = (pickup.vy + pickup.speed * Math.cos(bearing)) / pickup.dragY;
            pickup.x = flashCoordinate(pickup.x + pickup.vx);
            pickup.y = flashCoordinate(pickup.y - pickup.vy);
            pickup.expired = pickup.age >= coastTick && outsidePickupArea(pickup, credit ? 9 : 8);
            if (pickup.type.isSecondaryUpgrade()) pickup.cycleColor();
            return;
        }
        if (pickup.type == PickupType.BOMB_STOCK) {
            moveBombPickup(pickup);
            return;
        }
        if (pickup.type == PickupType.FAIRY) {
            moveFairy(pickup);
            return;
        }
        if (pickup.type == PickupType.RUBY) {
            pickup.speed *= 1.3;
            pickup.y = roundedPosition(pickup.y - pickup.speed);
        } else if (scrolling) {
            pickup.y += scrollStep();
        }
        pickup.expired = pickup.y < flightTop - 9 || pickup.y > flightBottom + 40;
    }

    private static void steerPickupToCenter(Pickup pickup) {
        double horizontal = 150 - pickup.x;
        double vertical = pickup.y - 150;
        double target = Math.toDegrees(Math.asin(horizontal / Math.hypot(horizontal, vertical)));
        if (vertical < 0) target = 180 - target;
        double difference = Math.abs(target - pickup.heading);
        if (difference < 10 || difference > 350) {
            pickup.heading = flashRotation(target);
            pickup.turning = 0;
        }
        if (pickup.heading < target && pickup.turning < pickup.turnSpeed) {
            pickup.turning++;
        } else if (pickup.heading > target && pickup.turning > -pickup.turnSpeed) {
            pickup.turning--;
        }
        pickup.heading = flashRotation(pickup.heading + pickup.turning);
    }

    private static double flashRotation(double degrees) {
        double angle = degrees % 360;
        if (angle > 180) return angle - 360;
        if (angle < -180) return angle + 360;
        return angle;
    }

    private void moveBombPickup(Pickup pickup) {
        if (pickup.age > 1200) {
            pickup.x += pickup.vx;
            pickup.y += pickup.vy;
            pickup.expired = outsidePickupArea(pickup, 10);
            return;
        }
        if (pickup.x < 0 || pickup.x > WIDTH) {
            boolean left = pickup.x < 0;
            pickup.x = left ? 0 : WIDTH;
            chooseBombPickupDirection(pickup);
            pickup.vx = Math.copySign(pickup.vx, left ? 1 : -1);
        } else {
            pickup.x += pickup.vx;
            pickup.y += pickup.vy;
        }
        if (pickup.y < flightTop || pickup.y > flightBottom) {
            boolean top = pickup.y < flightTop;
            pickup.y = top ? flightTop : flightBottom;
            chooseBombPickupDirection(pickup);
            pickup.vy = Math.copySign(pickup.vy, top ? 1 : -1);
        } else {
            pickup.x += pickup.vx;
            pickup.y += pickup.vy;
        }
    }

    private void chooseBombPickupDirection(Pickup pickup) {
        int xSign = random.nextInt(2) == 0 ? 1 : -1;
        int ySign = random.nextInt(2) == 0 ? 1 : -1;
        int step = 1 + random.nextInt(2);
        pickup.vx = xSign * step;
        pickup.vy = ySign * (3 - step);
    }

    private void moveFairy(Pickup pickup) {
        boolean fleeing = pickup.age >= 1440 || deathTicks > 0;
        if (pickup.age <= 15) {
            pickup.vy *= 0.85;
        } else {
            if (!fleeing) {
                pickup.heading = shipY == pickup.y ? 180
                        : Math.toDegrees(Math.atan2(shipX - pickup.x, pickup.y - shipY));
            }
            double bearing = Math.toRadians(pickup.heading);
            pickup.vx = pickup.vx / 40 + 2 * Math.sin(bearing);
            pickup.vy = pickup.vy / 40 + 2 * Math.cos(bearing);
            pickup.x = flashCoordinate(pickup.x + pickup.vx);
        }
        pickup.y = flashCoordinate(pickup.y - pickup.vy);
        pickup.expired = pickup.age > 15 && fleeing && outsidePickupArea(pickup, 0);
    }

    private void updateFairyRescue() {
        if (fairyReturnFrame > 0) {
            // These frame actions are observed on the following tick, after the new item can move.
            int offset = fairyReturnFrame - FAIRY_FIRST_DROP_FRAME;
            if (offset >= 0 && offset % FAIRY_DROP_INTERVAL == 0) {
                int index = offset / FAIRY_DROP_INTERVAL;
                if (index < FAIRY_DROP_Y.length) {
                    boolean cycle = (index & 1) == 0;
                    if (phase == Phase.ENDING) {
                        if (cycle) advanceDropFrame();
                    } else if (cycle) {
                        spawnCyclePickup(150, FAIRY_DROP_Y[index]);
                    } else {
                        spawnWeaponPickup(PickupType.NUCLEAR, 150, FAIRY_DROP_Y[index], -1);
                    }
                }
            }
            fairyReturnFrame = fairyReturnFrame == FAIRY_RETURN_LAST_FRAME ? 0 : fairyReturnFrame + 1;
        }
        if (fairyDepartureFrame > 0) {
            if (fairyDepartureFrame == 2) weapons.useFairy();
            if (fairyDepartureFrame == FAIRY_DEPARTURE_LAST_FRAME) {
                fairyDepartureFrame = 0;
            } else if (++fairyDepartureFrame == FAIRY_DEPARTURE_LAST_FRAME && fairyReturnFrame == 0) {
                fairyReturnFrame = 1;
            }
        }
    }

    private boolean outsidePickupArea(Pickup pickup, int margin) {
        return pickup.x < -margin || pickup.x > WIDTH + margin
                || pickup.y < flightTop - margin || pickup.y > flightBottom + margin;
    }

    private boolean shipCanCollect() {
        // Ship sprite 1519 removes its item hitbox when the explosion starts on frame 4.
        return phase == Phase.TAKEOFF || (phase == Phase.PLAYING || phase == Phase.STAGE_CLEAR) && deathTicks == 0;
    }

    private void checkShipCollision() {
        if (!shipCanBeHit()) return;
        for (Enemy enemy : enemies) {
            if (enemy.removed || !enemy.type.interactive()) continue;
            if (enemy.type == EnemyType.ASTEROID) {
                if (enemy.asteroidGone) continue;
                Bounds body = enemy.weaponBounds();
                if (!body.overlaps(enemy.damageX(), enemy.damageY(), shipX, shipY, EnemyShotBounds.SHIP)) continue;
                enemy.asteroidHitTicks = 2;
            } else if (enemy.weaponBounds() != null) {
                if (!canTakeBomb(enemy)) continue;
                Bounds body = enemy.hasFlyerCollider() ? FLYER_COLLIDER
                        : CombatHitboxes.body(enemy.type.symbolId, enemy.positionFrame);
                if (body == null || !body.overlaps(enemy.damageX(), enemy.damageY(), shipX, shipY, EnemyShotBounds.SHIP)) continue;
                // The 106 controller (satellite and bomber) subtracts 1,000 HP on a ram.
                applyContactDamage(enemy, enemy.type.hp > 0 ? 1000 : 1);
            } else {
                if (enemy.type.ground() || !overlaps(enemy.x, enemy.y, enemy.collisionRadius(),
                        shipX, shipY, SHIP_COLLISION_RADIUS)) continue;
                if (enemy.type.hp == 0 && !enemy.type.meteor()) damageEnemy(enemy, 1);
            }
            destroyShip();
            return;
        }
    }

    private boolean shipCanBeHit() {
        return (controlsEnabled() || phase == Phase.STAGE_CLEAR || phase == Phase.TAKEOFF)
                && deathTicks == 0 && respawnTicks == 0 && invulnerableTicks == 0;
    }

    private void destroyShip() {
        // The new pose is visible on the hit tick. Its frame action runs next.
        deathTicks = DEATH_TICKS;
        shipDeathPlasmaLevel = plasmaArcs.isEmpty() ? 0 : plasmaLevel;
        shipDeathPlasmaAngle = plasmaGlareAngle;
        if (weapons.fairies() > 0) {
            fairyDepartureX = shipX;
            fairyDepartureY = shipY;
            if (fairyDepartureFrame == 0) fairyDepartureFrame = 1;
        }
        emit(Event.SHIP_DESTROYED, shipX, shipY);
    }

    private void takeShipWeapons() {
        weapons.loseWeapons();
        resetFireControllers();
        bombs = 0;
        requestedBomb = null;
    }

    private void updateDeath() {
        deathTicks--;
        switch (DEATH_TICKS - deathTicks) {
            case 1:
                if (phase == Phase.PLAYING) emit(Event.SHIP_DEATH_CONTROL_CLOSED, shipX, shipY);
                takeShipWeapons();
                spawnCyclePickup(shipX - 10, shipY - 10);
                break;
            case 2:
                if (deathMissileDrop) spawnWeaponPickup(PickupType.NUCLEAR, shipX - 10, shipY + 10, -1);
                else spawnCyclePickup(shipX + 10, shipY - 10);
                break;
            case 3:
                spawnCyclePickup(shipX + 10, shipY + 10);
                break;
            case SHIP_BLAST_START_AGE:
                shipX = 150;
                shipY = 256;
                break;
        }
        if (deathTicks > 0) return;
        if (credits == 0) {
            phase = Phase.GAME_OVER;
            phaseTick = 0;
            emit(Event.GAME_OVER, shipX, shipY);
            return;
        }
        credits--;
        weapons.respawn();
        deathMissileDrop = random.nextInt(3) == 0;
        bombs = 3;
        shipX = 150;
        shipY = 375;
        respawnTicks = RESPAWN_FLIGHT;
        invulnerableTicks = RESPAWN_INVULNERABILITY - RESPAWN_FLIGHT;
        emit(Event.RESPAWN, shipX, shipY);
    }

    private static boolean overlaps(double x1, double y1, double firstRadius,
                                    double x2, double y2, double secondRadius) {
        double distance = firstRadius + secondRadius;
        return Math.abs(x1 - x2) < distance && Math.abs(y1 - y2) < distance;
    }

    private double projectileWeight(ProjectileType type) {
        double weight = type == ProjectileType.ENEMY ? wrappedShotCount : 0;
        for (Projectile projectile : projectiles) {
            if (!projectile.removed && projectile.type == type) weight += projectile.weight;
        }
        return weight;
    }

    private void emit(Event event, double x, double y) {
        events.add(event);
        eventPositions.add(new EventPosition(event, x, y));
    }

    public Phase phase() { return phase; }
    public Difficulty difficulty() { return difficulty; }
    public double shipX() { return shipX; }
    public double shipY() { return shipY; }
    public boolean shipVisible() { return phase != Phase.READY && phase != Phase.GAME_OVER && deathTicks == 0; }
    public int shipDeathPlasmaLevel() { return shipDeathPlasmaLevel; }
    public int shipDeathPlasmaAngle() { return shipDeathPlasmaAngle; }
    public boolean shipInvulnerable() { return invulnerableTicks > 0; }
    public float shipHullOpacity() {
        // On respawn age 88, the protection clip is removed before its final full-alpha write.
        return invulnerableTicks == 2 ? 0.25f : 1f;
    }
    public int stageNumber() { return stageNumber; }
    public int stageTick() { return stageTick; }
    public int phaseTick() { return phaseTick; }
    public int stageFrame() { return authoredFrame; }
    public boolean stageFiveInteriorVisible() {
        return stageNumber == 5 && authoredFrame >= 201 && scrollY >= FACTORY_INTERIOR_START
                && (phase != Phase.TAKEOFF || takeoffFrame < 385);
    }
    public int takeoffFrame() { return takeoffFrame; }
    public int missionNumber() { return missionNumber; }
    public int endingFrame() { return endingFrame; }
    public int endingBonusFrame() { return endingBonusFrame; }
    public int endingGroundTick() { return endingGroundTick; }
    public boolean endingBonusAwarded() { return endingBonusFrame >= ENDING_BONUS_AWARD_FRAME; }
    public boolean endingContinueAvailable() { return phase == Phase.ENDING && endingFrame == ENDING_POSTLUDE_FRAME; }
    public boolean controlsEnabled() {
        return phase == Phase.PLAYING && (stageNumber != 6 || stageTick >= ASTEROID_CONTROLS_TICK);
    }
    public boolean stageFiveBackdropVisible() {
        boolean escaped = fifthBossDefeated && (phase == Phase.STAGE_CLEAR || phase == Phase.TAKEOFF);
        return stageNumber == 5 && !escaped && scrollY <= FACTORY_SCROLL_END;
    }
    public double asteroidWreckX() { return asteroidWreckX; }
    public double asteroidWreckY() { return asteroidWreckY; }
    public double hqMidWreckX() { return hqMidWreckX; }
    public List<TankDefeat> tankDefeats() { return tankDefeatView; }
    public List<FlyerDefeat> flyerDefeats() { return flyerDefeatView; }
    public List<HqTankWreck> hqTankWrecks() { return hqTankWreckView; }
    public double hqMidWreckY() { return hqMidWreckY; }
    public double hqCoreWreckX() { return hqCoreWreckX; }
    public double hqCoreWreckY() { return hqCoreWreckY; }
    public int score() { return (int) Math.min(Integer.MAX_VALUE, score); }
    public int bombs() { return bombs; }
    public int credits() { return credits; }
    public int bombsUsed() { return bombsUsed; }
    public int itemsCollected() { return itemsCollected; }
    public WeaponInventory.Snapshot weaponSnapshot() { return weapons.snapshot(); }
    public WeaponInventory.Primary weaponPrimary() { return weapons.primary(); }
    public List<PlasmaArc> plasmaArcs() { return plasmaView; }
    public int plasmaLevel() { return plasmaLevel; }
    public int plasmaGlareAngle() { return plasmaGlareAngle; }
    public boolean plasmaLocked() { return plasmaLocked; }
    public boolean plasmaBright() {
        return (plasmaTicks - 1) / WeaponPatterns.PLASMA_PALETTE_TICKS % 2 != 0;
    }
    public int medals() { return commonMedals + rareMedals; }
    public int commonMedals() { return commonMedals; }
    public int rareMedals() { return rareMedals; }
    public int stageBonus() { return stageBonus; }
    public int stageResultsFrame() { return resultsFrame; }
    public boolean stageResultsReady() { return phase == Phase.STAGE_CLEAR && resultsFrame == RESULTS_READY_FRAME; }
    public int stageResultsBombs() { return Math.min(99, resultsBombs); }
    public int stageResultsCommonMedals() { return resultsCommonMedals; }
    public int stageResultsRareMedals() { return resultsRareMedals; }
    public int stageResultsPoints() {
        return resultsFrame < 223 ? Math.max(0, resultsFrame - 194) * (stageBonus / 30) : resultsBonusRemaining;
    }
    public double scrollY() { return scrollY; }
    public boolean scrolling() { return scrolling; }
    public List<Bomb> activeBombs() { return bombView; }
    public int redBombShakeX() {
        for (Bomb bomb : activeBombs) {
            int nominal = bomb.nominalShakeX();
            if (nominal != 0) return nominal + bomb.shakeBaseX;
        }
        return 0;
    }

    public void centerRedBombShake() {
        for (Bomb bomb : activeBombs) {
            if (bomb.type == BombType.RED) {
                // Pause centers the root. Remaining timeline actions keep their relative offsets.
                bomb.shakeBaseX = -bomb.nominalShakeX();
            }
        }
    }
    public int bombTicks() {
        int ticks = 0;
        for (Bomb bomb : activeBombs) ticks = Math.max(ticks, BombType.RESET_FRAME - bomb.frame);
        return ticks;
    }
    public List<Enemy> enemies() { return enemyView; }
    /** Live view. Track shots across ticks by id, since expired objects can be reused. */
    public List<Projectile> projectiles() { return projectileView; }
    public List<Pickup> pickups() { return pickupView; }
    public List<PickupAward> pickupAwards() { return pickupAwardView; }
    public int fairyDepartureFrame() { return fairyDepartureFrame; }
    public double fairyDepartureX() { return fairyDepartureX; }
    public double fairyDepartureY() { return fairyDepartureY; }
    public int fairyReturnFrame() { return fairyReturnFrame; }
    public List<Event> events() { return eventView; }
    public List<EventPosition> eventPositions() { return eventPositionView; }
}
