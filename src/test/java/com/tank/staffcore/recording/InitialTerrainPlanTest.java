package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.Key;

public class InitialTerrainPlanTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var other = UUID.randomUUID();

        // Simulate chunks already sent to a player.
        var sent = new ArrayList<>(List.of(

                pack(2, -3),

                pack(-10, -33),

                pack(-11, -32),

                pack(-11, -33),

                pack(-12, -33),

                pack(-11, -33)
        ));

        var plan = new InitialTerrainPlan(
                world,
                -165,
                -514,
                sent
        );

        var second = new InitialTerrainPlan(
                world,
                -165,
                -514,
                sent
        );

        // Modifying the original collection must not
        // affect either observer's capture plan.
        sent.clear();

        check(
                plan.total() == 5
                        && plan.remaining() == 5,
                "Unique independent keys"
        );

        var center = new Key(
                -11,
                -33
        );

        check(
                center.equals(plan.peek()),
                "Observer chunk first"
        );

        check(
                center.equals(plan.peek())
                        && plan.remaining() == 5,
                "Busy worker can wait"
        );

        check(
                !plan.claim(other, center),
                "Wrong world rejected"
        );

        check(
                plan.claim(world, center),
                "Current chunk claimed"
        );

        check(
                !plan.claim(world, center),
                "Duplicate claim rejected"
        );

        check(
                center.equals(second.peek()),
                "Second observer independent"
        );

        var candidate = plan.peek();

        check(
                new Key(-12, -33).equals(candidate),
                "Stable distance tie"
        );

        // A newer full chunk packet arrives.
        check(
                plan.supersede(
                        world,
                        -12,
                        -33
                ),
                "Live load supersedes initial copy"
        );

        check(
                !plan.claim(world, candidate),
                "Stale candidate rejected"
        );

        // An unload from another world is ignored.
        check(
                !plan.supersede(
                        other,
                        -11,
                        -32
                ),
                "Foreign unload ignored"
        );

        // An actual chunk unload cancels the snapshot.
        check(
                plan.supersede(
                        world,
                        -11,
                        -32
                ),
                "Unload cancels pending copy"
        );

        check(
                new Key(-10, -33).equals(plan.peek()),
                "Near before distant"
        );

        plan.claim(
                world,
                plan.peek()
        );

        check(
                new Key(2, -3).equals(plan.peek()),
                "Mixed coordinate signs"
        );

        plan.clear();

        check(
                plan.peek() == null
                        && plan.remaining() == 0,
                "Stop clears queue"
        );

        // Simulate 441 chunks around an observer.
        var grid = new ArrayList<Long>();

        for (int x = -10; x <= 10; x++) {

            for (int z = -10; z <= 10; z++) {

                grid.add(
                        pack(x, z)
                );
            }
        }

        var large = new InitialTerrainPlan(
                world,
                0,
                0,
                grid
        );

        int previous = -1;

        int claimed = 0;

        // Verify that every chunk is processed
        // in increasing order of distance.
        while (large.peek() != null) {

            var key = large.peek();

            int distance =
                    key.x() * key.x()
                            + key.z() * key.z();

            if (distance < previous
                    || !large.claim(world, key)) {

                throw new AssertionError(
                        "Invalid order or duplicate"
                );
            }

            previous = distance;

            claimed++;
        }

        check(
                claimed == 441,
                "441 chunks processed nearest first"
        );
    }

    // Reproduce Paper's packed chunk coordinate format.
    private static long pack(int x, int z) {

        return Integer.toUnsignedLong(x)
                | ((long) z << 32);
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