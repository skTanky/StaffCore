package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class RotationTrackTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var player = new PlayerSnapshot.State(

                7,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

                179,
                10,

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

        var zero = new Vec(
                0,
                0,
                0
        );

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                ms(600),

                baseline,

                camera,

                List.of(

                        entry(
                                100,

                                new Turn(
                                        7,
                                        -179,
                                        30,
                                        true
                                )
                        ),

                        entry(
                                125,

                                new HeadTurn(
                                        7,
                                        -160
                                )
                        ),

                        entry(
                                200,

                                new MoveAndTurn(
                                        7,
                                        1,
                                        0,
                                        0,
                                        -139,
                                        10,
                                        true
                                )
                        ),

                        entry(
                                225,

                                new Turn(
                                        7,
                                        -119,
                                        0,
                                        true
                                )
                        ),

                        entry(
                                300,

                                new Teleport(
                                        7,
                                        zero,
                                        zero,
                                        20,
                                        5,
                                        24,
                                        true
                                )
                        ),

                        entry(
                                350,

                                new PositionSync(
                                        7,
                                        zero,
                                        zero,
                                        45,
                                        10,
                                        true
                                )
                        ),

                        entry(
                                400,

                                new Remove(7)
                        ),

                        entry(
                                450,

                                new Spawn(
                                        7,
                                        UUID.randomUUID(),
                                        "minecraft:player",
                                        zero,
                                        0,
                                        0,
                                        -179,
                                        0,
                                        zero
                                )
                        ),

                        entry(
                                500,

                                new HeadTurn(
                                        7,
                                        179
                                )
                        )
                )
        );

        var track = new RotationTrack(
                clip,
                7
        );

        // Test 1 - Initial head rotation fallback.
        check(
                track.at(ms(99)).headYaw() == 179,

                "Initial head follows yaw"
        );

        // Test 2 - Shortest rotation across 180 degrees.
        check(
                track.at(ms(125)).yaw() == 180,

                "Short turn across 180"
        );

        // Test 3 - Vertical interpolation.
        check(
                track.at(ms(125)).pitch() == 20,

                "Halfway pitch"
        );

        // Test 4 - Independent body rotation.
        check(
                track.at(ms(150)).yaw() == -179,

                "Head update leaves yaw on schedule"
        );

        // Test 5 - Independent head rotation.
        check(
                track.at(ms(150)).headYaw() == 190,

                "Independent head turn"
        );

        // Test 6 - Interrupted rotation.
        check(
                track.at(ms(225)).yaw() == -159,

                "Interrupted move-and-turn"
        );

        // Test 7 - Preserve visual rotation during interruption.
        check(
                track.at(ms(250)).yaw() == -139,

                "New turn starts at visual yaw"
        );

        // Test 8 - Preserve head rotation.
        check(
                track.at(ms(275)).headYaw() == -160,

                "Body turn preserves head"
        );

        // Test 9 - Relative teleport rotation.
        check(
                track.at(ms(300)).yaw() == -99
                        && track.at(ms(300)).pitch() == 5,

                "Relative teleport"
        );

        // Test 10 - Position synchronisation.
        check(
                track.at(ms(350)).yaw() == 45,

                "Instant position sync"
        );

        // Test 11 - Entity removal.
        check(
                track.at(ms(400)) == null,

                "Removed entity disappears"
        );

        // Test 12 - Entity ID reuse.
        check(
                track.at(ms(450)).headYaw() == -179,

                "Reused ID gets fresh head"
        );

        // Test 13 - Reverse rotation across 180 degrees.
        check(
                track.at(ms(525)).headYaw() == -180,

                "Reverse head wrap"
        );

        // Test 14 - Rewind.
        check(
                track.at(ms(125)).pitch() == 20,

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