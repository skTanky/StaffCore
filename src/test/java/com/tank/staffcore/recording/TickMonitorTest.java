package com.tank.staffcore.recording;

import java.time.Duration;

public class TickMonitorTest {

    public static void main(String[] args) {

        var monitor = new TickMonitor(
                Duration.ofSeconds(3)
        );

        long now = 0;

        // Establish the starting timestamp.
        monitor.tick(now);

        // Simulate 19 healthy tick intervals.
        for (int i = 0; i < 19; i++) {

            monitor.tick(
                    now += 50_000_000L
            );
        }

        // Test 1
        check(
                monitor.snapshot().isEmpty(),
                "No partial sample"
        );

        // Complete the twentieth interval.
        monitor.tick(
                now += 50_000_000L
        );

        var first = monitor.snapshot();

        // Test 2
        check(
                first.size() == 1
                        && first.getFirst().tps() == 20,

                "Healthy second"
        );

        // Simulate 40 slower ticks at 60ms each.
        for (int i = 0; i < 40; i++) {

            monitor.tick(
                    now += 60_000_000L
            );
        }

        var saved = monitor.snapshot();

        // Test 3
        check(
                saved.size() == 3,
                "Three samples"
        );

        // Test 4
        check(
                first.size() == 1,
                "Old snapshot unchanged"
        );

        // Test 5
        check(
                saved.get(1).start()
                        == first.getFirst().end(),

                "Continuous timing"
        );

        // Generate timeline notes from the recorded measurements.
        var notes = TpsTimeline.build(
                0,
                now,
                saved
        );

        // Test 6
        check(
                notes.size() == 1
                        && notes.getFirst().from()
                                == 1_000_000_000L
                        && notes.getFirst().to() == now,

                "Slow samples merged"
        );

        System.out.println(
                notes.getFirst().text()
        );

        System.out.println(
                monitor.report(2)
        );

        // Advance until the first measurement expires.
        for (int i = 0; i < 12; i++) {

            monitor.tick(
                    now += 50_000_000L
            );
        }

        // Test 7
        check(
                monitor.snapshot().size() == 2,
                "Expired sample removed"
        );

        // Simulate all staff members leaving staff mode.
        monitor.reset();

        // Test 8
        check(
                monitor.snapshot().isEmpty(),
                "History cleared"
        );

        // Test 9
        check(
                saved.size() == 3,
                "Saved history survives reset"
        );

        // Simulate recording restarting ten seconds later.
        long restart = now + 10_000_000_000L;

        for (int i = 0; i <= 20; i++) {

            monitor.tick(
                    restart + i * 50_000_000L
            );
        }

        var fresh = monitor.snapshot();

        // Test 10
        check(
                fresh.size() == 1
                        && fresh.getFirst().start() == restart
                        && fresh.getFirst().tps() == 20,

                "Idle gap excluded"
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