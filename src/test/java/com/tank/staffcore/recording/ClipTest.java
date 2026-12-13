package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.MovementCapture.Move;

public class ClipTest {

    private static final long SECOND = 1_000_000_000L;

    public static void main(String[] args)
            throws Exception {

        // Run all previous reconstruction tests.
        RecordingTestSuite.main(args);

        var time = new AtomicLong();

        var world = UUID.randomUUID();

        var length = Duration.ofSeconds(30);

        var s = session(time, world, 100);

        var camera = frame(world, 42);

        // Simulate 89 seconds passing.
        time.set(89 * SECOND);

        s.record(camera);

        s.record(new Move(
                7,
                1,
                0,
                0,
                true
        ));

        // Exactly 90 seconds into the recording.
        time.set(90 * SECOND);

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

        // Exactly 120 seconds into the recording.
        time.set(120 * SECOND);

        s.record(new Move(
                7,
                -1,
                0,
                0,
                true
        ));

        var window = s.window();

        var clip = RecordingClip.from(
                window,
                length
        );

        var events = clip.events();

        var state = clip.baseline();

        // Test 1 - Correct clip duration.
        check(
                clip.startNanos() == 90 * SECOND
                        && clip.duration().equals(length),

                "Last 30 seconds"
        );

        // Test 2 - Latest camera before the clip.
        check(
                clip.camera().equals(camera),

                "Latest earlier camera"
        );

        // Test 3 - Earlier movement reconstructed.
        check(
                state.get(7).position().x() == 11,

                "Starting position"
        );

        // Test 4 - Events exactly at the beginning.
        check(
                events.size() == 3
                        && events.get(0).timestampNanos() == 0
                        && events.get(1).timestampNanos() == 0,

                "Both boundary moves"
        );

        // Test 5 - Event exactly at the end.
        check(
                events.get(2).timestampNanos() == 30 * SECOND,

                "End included"
        );

        // Test 6 - Preserve equal-timestamp event ordering.
        state.apply(
                events.get(0).data()
        );

        check(
                state.get(7).position().x() == 13,

                "Equal-time order"
        );

        // Test 7 - Reconstruct the complete clip.
        state.apply(
                events.get(1).data()
        );

        state.apply(
                events.get(2).data()
        );

        check(
                state.get(7).position().x() == 15,

                "Final position"
        );

        // Test 8 - Playback cannot modify the original clip.
        check(
                clip.baseline()
                        .get(7)
                        .position()
                        .x() == 11,

                "Clip independent"
        );

        // Test 9 - Clip extraction cannot modify the window.
        check(
                window.baseline()
                        .get(7)
                        .position()
                        .x() == 10,

                "Window unchanged"
        );

        // Test 10 - Extract the entire recording.
        var full = RecordingClip.from(
                window,
                Duration.ofSeconds(120)
        );

        check(
                full.camera().equals(frame(world, 0))
                        && full.events().size() == 5,

                "Initial camera and no duplicate snapshots"
        );

        // Test 11 - Reject zero duration.
        reject(
                window,
                Duration.ZERO
        );

        // Test 12 - Reject unavailable history.
        reject(
                window,
                Duration.ofSeconds(121)
        );

        // Test 13 - Extraction after rolling expiry.
        time.set(210 * SECOND);

        var later = RecordingClip.from(
                s.window(),
                Duration.ofSeconds(120)
        );

        check(
                later.baseline()
                        .get(7)
                        .position()
                        .x() == 11
                        && later.events().size() == 3,

                "Expiry and exact cutoff"
        );

        // Test 14 - Clip survives staff mode being disabled.
        s.stop();

        check(
                clip.events().size() == 3
                        && clip.baseline().get(7) != null,

                "Clip survives stop"
        );

        // Create a new recording with an extremely small
        // capacity to simulate buffer overflow.
        time.set(0);

        var small = session(
                time,
                world,
                1
        );

        time.set(SECOND);

        small.record(new Move(
                7,
                1,
                0,
                0,
                true
        ));

        time.set(2 * SECOND);

        small.record(new Move(
                7,
                2,
                0,
                0,
                true
        ));

        // Test 15 - Reject history lost through capacity.
        reject(
                small.window(),
                Duration.ofSeconds(1)
        );

        // Test 16 - Shorter valid clip still works.
        var shortClip = RecordingClip.from(
                small.window(),
                Duration.ofMillis(500)
        );

        check(
                shortClip.baseline()
                        .get(7)
                        .position()
                        .x() == 11
                        && shortClip.events().size() == 1,

                "Capacity cutoff"
        );

        System.out.println(
                "ALL CLIP TESTS PASSED"
        );
    }

    private static RecordingSession session(
            AtomicLong time,
            UUID world,
            int limit
    ) {

        var s = new RecordingSession(
                UUID.randomUUID(),
                Duration.ofSeconds(120),
                false,
                limit,
                time::get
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

        s.record(frame(world, 0));

        s.record(new PlayerSnapshot(
                world,
                List.of(player)
        ));

        s.record(new EntitySnapshot(
                world,
                List.of()
        ));

        return s;
    }

    private static CameraFrame frame(
            UUID world,
            float yaw
    ) {

        return new CameraFrame(
                world,

                0,
                65,
                0,

                yaw,
                0,

                "STANDING",

                false,

                null
        );
    }

    private static void reject(
            RecordingSession.Window window,
            Duration length
    ) {

        try {

            RecordingClip.from(
                    window,
                    length
            );

            throw new AssertionError(
                    "Accepted " + length
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Rejected " + length
            );
        }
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