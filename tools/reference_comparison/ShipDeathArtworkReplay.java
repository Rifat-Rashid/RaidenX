package com.genius.raidenx;

import com.genius.raidenx.sim.WeaponInventory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Random;
import java.util.StringTokenizer;

/** Feeds recorded Flash random values to the live renderer's fixed-tick state. */
public final class ShipDeathArtworkReplay {
    private ShipDeathArtworkReplay() {
    }

    public static void main(String[] args) throws Exception {
        double x = Double.parseDouble(args[0]);
        double y = Double.parseDouble(args[1]);
        int color = Integer.parseInt(args[2]);
        int lastAge = Integer.parseInt(args[3]);
        int glareLevel = Integer.parseInt(args[4]);
        int glareAngle = Integer.parseInt(args[5]);
        BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
        double[] draws = new double[32 * 5];
        for (int start = 0; start < draws.length; start += 5) {
            StringTokenizer particle = new StringTokenizer(reader.readLine());
            for (int slot = 0; slot < 5; slot++) {
                draws[start + slot] = Double.parseDouble(particle.nextToken());
            }
            if (particle.hasMoreTokens()) throw new IllegalArgumentException("Unexpected particle values");
        }
        if (reader.readLine() != null) throw new IllegalArgumentException("Unexpected extra particle rows");

        RecordedDraws random = new RecordedDraws(draws);
        ShipDestruction effect = new ShipDestruction(x, y, WeaponInventory.Primary.values()[color - 1],
                glareLevel, glareAngle, 0, random);
        boolean completed = false;
        for (int age = 0; age <= lastAge; age++) {
            if (age > 0 && !completed) completed = effect.advance();
            int burstFrame = effect.age < ShipDestruction.BURST_TICKS ? effect.age + 4 : 0;
            System.out.println("F," + age + "," + burstFrame + "," + effect.debris.size() + "," + completed);
            for (ShipDestruction.Debris piece : effect.debris) {
                System.out.println("D," + age + "," + (effect.primary.ordinal() + 1)
                        + "," + piece.x + "," + piece.y + "," + piece.angle
                        + "," + piece.scaleX + "," + piece.scaleY + "," + piece.opacity);
            }
        }
        if (random.cursor != draws.length) throw new AssertionError("Unused recorded draws: "
                + (draws.length - random.cursor));
    }

    private static final class RecordedDraws extends Random {
        private final double[] draws;
        private int cursor;

        RecordedDraws(double[] draws) {
            this.draws = draws;
        }

        @Override
        public double nextDouble() {
            return take(false);
        }

        @Override
        public int nextInt(int bound) {
            if (bound != 26) throw new AssertionError("Unexpected alpha draw bound " + bound);
            return (int) take(true);
        }

        private double take(boolean integer) {
            if (cursor >= draws.length || integer != (cursor % 5 == 3)) {
                throw new AssertionError("Unexpected random draw at offset " + cursor);
            }
            return draws[cursor++];
        }
    }
}
