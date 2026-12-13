package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

public class CameraTrackTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var baseline = new EntityBaseline(
                new PlayerSnapshot(
                        world,
                        List.of()
                ),

                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        var start = frame(
                world,
                0,
                170,
                0
        );

        var left = frame(
                world,
                2,
                179,
                10
        );

        var right = frame(
                world,
                4,
                -179,
                30
        );

        var landed = frame(
                world,
                104,
                90,
                0
        );

        var zero = new MovementCapture.Vec(
                0,
                0,
                0
        );

        var correction = new CameraInputCapture.Correction(

                7,

                new MovementCapture.Vec(
                        104,
                        64,
                        0
                ),

                zero,

                new CameraInputCapture.Look(
                        90,
                        0
                ),

                0
        );

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                Duration.ofMillis(250),

                baseline,

                start,

                List.of(
                        entry(50, left),
                        entry(100, right),
                        entry(120, correction),
                        entry(150, landed)
                )
        );

        var track = new CameraTrack(clip);

        var mid = track.at(
                Duration.ofMillis(75)
        );

        // Test 1 - Position and pitch interpolation.
        check(
                mid.x() == 3
                        && mid.pitch() == 20,

                "Halfway position and pitch"
        );

        // Test 2 - Correct rotation across 180 degrees.
        check(
                Math.abs(mid.yaw()) == 180,

                "Short turn across 180 degrees"
        );

        // Test 3 - Preserve exact recorded frames.
        check(
                track.at(
                        Duration.ofMillis(100)
                ).equals(right),

                "Exact recorded frame"
        );

        // Test 4 - Avoid movement before a teleport.
        check(
                track.at(
                        Duration.ofMillis(110)
                ).equals(right),

                "No early teleport motion"
        );

        // Test 5 - Hold camera until the destination frame.
        check(
                track.at(
                        Duration.ofMillis(149)
                ).equals(right),

                "Hold until corrected frame"
        );

        // Test 6 - Teleport to the destination.
        check(
                track.at(
                        Duration.ofMillis(150)
                ).equals(landed),

                "Snap to destination"
        );

        // Test 7 - Preserve final camera position.
        check(
                track.at(
                        clip.duration()
                ).equals(landed),

                "Hold final frame"
        );

        // Test 8 - Rewind to the beginning.
        check(
                track.at(
                        Duration.ofMillis(25)
                ).equals(start),

                "Rewind to initial hold"
        );
    }

    private static CameraFrame frame(
            UUID world,
            double x,
            float yaw,
            float pitch
    ) {

        return new CameraFrame(
                world,

                x,
                65,
                0,

                yaw,
                pitch,

                "STANDING",

                false,

                null
        );
    }

    private static RecordedEntry<RecordingEvent> entry(
            long ms,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                Duration.ofMillis(ms).toNanos(),
                event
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