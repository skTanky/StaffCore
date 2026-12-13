package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Path;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Step;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class EntityTrackTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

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

        var baseline = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of(player)
                ),

                new EntitySnapshot(
                        world,
                        List.of()
                )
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

        var path = new Path(

                List.of(

                        new Step(
                                1,
                                (short) 0,
                                (short) 2048,
                                (short) 0
                        ),

                        new Step(
                                2,
                                (short) 0,
                                (short) -2048,
                                (short) 0
                        )
                ),

                false
        );

        var zero = new Vec(0, 0, 0);

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                Duration.ofMillis(600),

                baseline,

                camera,

                List.of(

                        entry(
                                100,
                                new Move(
                                        7,
                                        2,
                                        0,
                                        0,
                                        true
                                )
                        ),

                        entry(
                                200,
                                new MoveAndTurn(
                                        7,
                                        0,
                                        0,
                                        0,
                                        90,
                                        0,
                                        false,
                                        path
                                )
                        ),

                        entry(
                                400,
                                new Move(
                                        7,
                                        2,
                                        0,
                                        0,
                                        true
                                )
                        ),

                        entry(
                                425,
                                new Move(
                                        7,
                                        1,
                                        0,
                                        0,
                                        true
                                )
                        ),

                        entry(
                                500,
                                new Teleport(
                                        7,
                                        new Vec(100, 64, 20),
                                        zero,
                                        0,
                                        0,
                                        0,
                                        true
                                )
                        ),

                        entry(
                                550,
                                new Remove(7)
                        )
                )
        );

        var track = new EntityTrack(
                clip,
                7
        );

        // Test 1 - No early movement.
        check(
                track.at(ms(99)).x() == 10,

                "No movement before packet"
        );

        // Test 2 - Linear interpolation.
        check(
                track.at(ms(125)).x() == 11,

                "Halfway through linear move"
        );

        // Test 3 - Complete linear movement.
        check(
                track.at(ms(150)).x() == 12,

                "Linear endpoint"
        );

        // Test 4 - First movement step.
        check(
                track.at(ms(250)).y() == 64.5,

                "Top of stepped path"
        );

        // Test 5 - Second movement step.
        check(
                track.at(ms(300)).y() == 64.25,

                "Halfway through two-tick descent"
        );

        // Test 6 - Complete stepped movement.
        check(
                track.at(ms(350)).y() == 64,

                "Back at starting height"
        );

        // Test 7 - Interrupted movement.
        check(
                track.at(ms(425)).x() == 13,

                "Interrupted move stays continuous"
        );

        // Test 8 - Preserve packet endpoints.
        check(
                track.at(ms(475)).x() == 15,

                "Relative deltas keep correct endpoint"
        );

        // Test 9 - Teleport hasn't happened yet.
        check(
                track.at(ms(499)).x() == 15,

                "No early teleport"
        );

        // Test 10 - Instant teleport.
        check(
                track.at(ms(500)).x() == 100,

                "Instant teleport"
        );

        // Test 11 - Entity removal.
        check(
                track.at(ms(550)) == null,

                "Removed entity disappears"
        );

        // Test 12 - Rewind.
        check(
                track.at(ms(125)).x() == 11,

                "Rewind"
        );
    }

    private static Duration ms(long time) {

        return Duration.ofMillis(time);
    }

    private static RecordedEntry<RecordingEvent> entry(
            long time,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                ms(time).toNanos(),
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