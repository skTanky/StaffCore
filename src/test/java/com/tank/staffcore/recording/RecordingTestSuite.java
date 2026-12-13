package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Remove;

public class RecordingTestSuite {

    public static void main(String[] args)
            throws Exception {

        BaselineTest.main(args);

        MotionTest.main(args);

        AppearanceTest.main(args);

        LifecycleTest.main(args);

        testRolling();

        System.out.println(
                "ALL RECONSTRUCTION TESTS PASSED"
        );
    }

    private static void testRolling() {

        var time = new AtomicLong();

        var world = UUID.randomUUID();

        var retention = Duration.ofSeconds(120);

        var s = new RecordingSession(
                UUID.randomUUID(),
                retention,
                false,
                3,
                time::get
        );

        var camera = new CameraFrame(
                world,

                0,
                65,
                0,

                0,
                0,

                "STANDING",

                false,

                null
        );

        var player = new PlayerSnapshot.State(

                7,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

                0,
                0,

                "STANDING",

                false,
                false,
                false,
                false,
                false,
                false,

                List.of()
        );

        // Initialise the recording session.
        s.record(camera);

        s.record(new PlayerSnapshot(
                world,
                List.of(player)
        ));

        s.record(new EntitySnapshot(
                world,
                List.of()
        ));

        // Simulate one second passing.
        time.set(1_000_000_000L);

        s.record(new Move(
                7,
                1,
                0,
                0,
                true
        ));

        // Simulate another second passing.
        time.set(2_000_000_000L);

        s.record(new Move(
                7,
                2,
                0,
                0,
                true
        ));

        s.record(new Move(
                7,
                3,
                0,
                0,
                true
        ));

        var window = s.window();

        // Test 1 - Initial camera survives eviction.
        check(
                window.previousCamera().equals(camera),

                "Camera survived eviction"
        );

        // Test 2 - Retained events are not applied early.
        check(
                window.baseline()
                        .get(7)
                        .position()
                        .x() == 10,

                "Retained moves not applied early"
        );

        // Test 3 - Initial entries were evicted.
        check(
                s.getCapacityDrops() == 3,

                "Three initial entries evicted"
        );

        // Force the first movement event to expire.
        s.record(new Move(
                7,
                -1,
                0,
                0,
                true
        ));

        var next = s.window();

        // Test 4 - Expired movement updates the baseline.
        check(
                next.baseline()
                        .get(7)
                        .position()
                        .x() == 11,

                "Capacity advances baseline"
        );

        // Test 5 - Previous recording copy remains independent.
        check(
                window.events().size() == 3
                        && window.baseline()
                                .get(7)
                                .position()
                                .x() == 10,

                "Earlier window independent"
        );

        // Reconstruct all remaining movements.
        for (var entry : next.events()) {

            next.baseline().apply(
                    entry.data()
            );
        }

        // Test 6 - Final reconstructed position.
        check(
                next.baseline()
                        .get(7)
                        .position()
                        .x() == 15,

                "Replayed position"
        );

        // Test 7 - Live recording was not modified.
        check(
                s.window()
                        .baseline()
                        .get(7)
                        .position()
                        .x() == 11,

                "Live baseline unchanged"
        );

        // Jump forward to exactly 122 seconds.
        time.set(
                Duration.ofSeconds(122).toNanos()
        );

        // Test 8 - Events exactly on the boundary remain.
        check(
                s.getEntryCount() == 3,

                "Exact retention boundary included"
        );

        // Advance one additional nanosecond.
        time.incrementAndGet();

        var expired = s.window();

        // Test 9 - Time-based expiry updates the baseline.
        check(
                expired.events().isEmpty()
                        && expired.baseline()
                                .get(7)
                                .position()
                                .x() == 15,

                "Idle expiry advances baseline"
        );

        // Test 10 - Normal expiry isn't a capacity drop.
        check(
                s.getCapacityDrops() == 4,

                "Normal expiry adds no capacity drops"
        );

        // Record an entity removal.
        s.record(new Remove(7));

        // Advance beyond the retention period.
        time.addAndGet(
                retention.toNanos() + 1
        );

        // Adding another event triggers expiration.
        s.record(camera);

        // Test 11 - Removal updates the baseline.
        check(
                s.window()
                        .baseline()
                        .get(7) == null,

                "Expired removal applied on write"
        );

        // Stop the recording.
        s.stop();

        // Test 12 - Session cleanup.
        check(
                !s.isActive()
                        && s.getEntryCount() == 0,

                "Session cleared"
        );
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println(
                "PASS " + label
        );
    }
}