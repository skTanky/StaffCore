package com.tank.staffcore.recording;

import java.util.List;

import com.tank.staffcore.recording.TpsTimeline.Sample;

public class TpsTimelineTest {

    private static final long MS = 1_000_000L;

    public static void main(String[] args) {

        // Create simulated server performance measurements.
        var samples = List.of(

                // Slow measurement before the clip.
                sample(9000, 10000, 15),

                // Healthy server performance.
                sample(10000, 11000, 20),

                // Exactly at the threshold.
                sample(11000, 12000, 19),

                // Two consecutive slow measurements.
                sample(27000, 28620, 29),

                sample(28620, 30240, 30),

                // Recovery.
                sample(30240, 31240, 20),

                // Another slowdown.
                sample(31240, 32240, 18),

                // Missing measurements before this slowdown.
                sample(32500, 33500, 16),

                // Slow measurement after the clip.
                sample(34000, 35000, 12)
        );

        // Extract a clip between 10 and 34 seconds.
        var notes = TpsTimeline.build(
                10000 * MS,
                34000 * MS,
                samples
        );

        // Test 1
        check(
                notes.size() == 3,
                "Three slow periods"
        );

        var first = notes.getFirst();

        // Test 2
        check(
                first.from() == 17000 * MS,
                "Clip-relative timestamp"
        );

        // Test 3
        check(
                first.to() - first.from() == 3240 * MS,
                "Adjacent samples merged"
        );

        // Test 4
        check(
                Math.abs(
                        first.lowestTps() - 29 / 1.62
                ) < 0.0001,

                "Lowest sample retained"
        );

        // Test 5
        check(
                first.text().equals(
                        "00:17.00 | Low TPS for 3.24s (lowest sample 17.9)"
                ),

                "Formatted note"
        );

        System.out.println(
                first.text()
        );

        // Test 6
        check(
                notes.get(1).from() == 21240 * MS,
                "Recovery separates periods"
        );

        // Test 7
        check(
                notes.get(2).from() == 22500 * MS,
                "Missing data separates periods"
        );

        // Create a clip that begins and ends
        // during an existing slowdown.
        var cut = TpsTimeline.build(
                28000 * MS,
                30000 * MS,
                samples
        ).getFirst();

        // Test 8
        check(
                cut.from() == 0,
                "Trimmed at clip start"
        );

        // Test 9
        check(
                cut.to() == 2000 * MS,
                "Trimmed at clip end"
        );

        // Test 10
        check(
                TpsTimeline.build(
                        10000 * MS,
                        12000 * MS,
                        samples
                ).isEmpty(),

                "Healthy and threshold samples ignored"
        );

        // Test 11
        check(
                TpsTimeline.build(
                        0,
                        MS,
                        List.of()
                ).isEmpty(),

                "No invented samples"
        );

        // Test 12 - Reject overlapping measurements.
        try {

            TpsTimeline.build(
                    0,
                    3000 * MS,

                    List.of(
                            sample(0, 1000, 18),
                            sample(900, 2000, 18)
                    )
            );

            throw new AssertionError(
                    "Accepted overlapping samples"
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Overlapping samples rejected"
            );
        }
    }

    // Convert milliseconds into nanoseconds.
    private static Sample sample(
            long start,
            long end,
            int ticks
    ) {

        return new Sample(
                start * MS,
                end * MS,
                ticks
        );
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}