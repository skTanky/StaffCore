package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Swing;

public class PlaybackFrameTest {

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

                List.of(

                        new PlayerSnapshot.Item(

                                "OFF_HAND",

                                "minecraft:shield",

                                1
                        )
                )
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

        var start = new CameraFrame(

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

        var end = new CameraFrame(

                world,

                2,
                65,
                0,

                0,
                0,

                "STANDING",

                false,

                null
        );

        var swing = entry(

                120,

                new Swing(
                        7,
                        "MAIN_HAND",
                        "SWING",
                        6
                )
        );

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                ms(300),

                baseline,

                start,

                List.of(

                        entry(
                                100,
                                start
                        ),

                        entry(
                                100,

                                new MoveAndTurn(
                                        7,
                                        2,
                                        0,
                                        0,
                                        90,
                                        20,
                                        true
                                )
                        ),

                        entry(
                                100,

                                new HeadTurn(
                                        7,
                                        60
                                )
                        ),

                        swing,

                        entry(
                                150,
                                end
                        ),

                        entry(
                                175,

                                new Passengers(
                                        42,
                                        List.of(7)
                                )
                        ),

                        entry(
                                200,

                                new Remove(7)
                        )
                )
        );

        var playback = new ClipPlayback(
                clip,
                7,
                99
        );

        // Generate a frame at 125 milliseconds.
        var mid = playback.advanceTo(
                ms(125)
        );

        var actor = mid.entities().get(7);

        // Test 1 - Unknown entities are excluded.
        check(
                mid.entities().size() == 1,

                "Missing entity omitted"
        );

        // Test 2 - Camera interpolation.
        check(
                mid.camera().x() == 1,

                "Camera halfway"
        );

        // Test 3 - Entity interpolation.
        check(
                actor.position().x() == 11,

                "Visual position halfway"
        );

        // Test 4 - Preserve recorded packet position.
        check(
                actor.recorded().position().x() == 12,

                "Packet endpoint preserved"
        );

        // Test 5 - Combined rotation interpolation.
        check(
                actor.rotation().yaw() == 45
                        && actor.rotation().pitch() == 10
                        && actor.rotation().headYaw() == 30,

                "Rotations aligned"
        );

        // Test 6 - Equipment reconstruction.
        check(
                actor.recorded()
                        .equipment()
                        .get("OFF_HAND")
                        .item()
                        .equals("minecraft:shield"),

                "Equipment available"
        );

        // Test 7 - One-time playback events.
        check(
                mid.effects().equals(
                        List.of(swing)
                ),

                "Swing delivered"
        );

        // Test 8 - Pausing doesn't repeat effects.
        check(
                playback.advanceTo(
                        ms(125)
                ).effects().isEmpty(),

                "Pause stays quiet"
        );

        // Test 9 - Vehicle relationships.
        check(
                playback.advanceTo(
                        ms(175)
                ).entities()
                        .get(7)
                        .recorded()
                        .vehicleId() == 42,

                "Mount recorded"
        );

        // Test 10 - Entity removal.
        check(
                playback.advanceTo(
                        ms(200)
                ).entities().isEmpty(),

                "Removal applied"
        );

        // Test 11 - Previous frames remain independent.
        check(
                mid.entities()
                        .get(7)
                        .recorded()
                        .vehicleId() == null,

                "Earlier frame independent"
        );

        // Test 12 - Rewind.
        var rewind = playback.seek(
                ms(125)
        );

        check(
                rewind.entities().equals(mid.entities())
                        && rewind.effects().isEmpty(),

                "Silent rewind restores entity"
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