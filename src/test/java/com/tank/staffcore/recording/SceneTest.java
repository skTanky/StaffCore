package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class SceneTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var zero = new Vec(
                0,
                0,
                0
        );

        var displays =
                new ArrayList<EntitySnapshot.State>();

        // Simulate 1,165 stationary Christmas block displays.
        for (int id = 1000; id < 2165; id++) {

            displays.add(

                    new EntitySnapshot.State(

                            id,

                            UUID.randomUUID(),

                            "minecraft:block_display",

                            new Vec(
                                    id,
                                    64,
                                    0
                            ),

                            zero,

                            0,
                            0,

                            "STANDING",

                            false,
                            false,
                            false,

                            null,

                            List.of(),

                            null
                    )
            );
        }

        var baseline = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of()
                ),

                new EntitySnapshot(
                        world,
                        displays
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

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                ms(400),

                baseline,

                camera,

                List.of(

                        entry(
                                50,

                                new Spawn(

                                        7,

                                        UUID.randomUUID(),

                                        "minecraft:player",

                                        new Vec(
                                                10,
                                                64,
                                                0
                                        ),

                                        0,
                                        0,
                                        0,

                                        0,

                                        zero
                                )
                        ),

                        entry(
                                100,

                                new MoveAndTurn(

                                        7,

                                        2,
                                        0,
                                        0,

                                        90,
                                        0,

                                        true
                                )
                        ),

                        entry(
                                150,

                                new Remove(1000)
                        ),

                        entry(
                                200,

                                new Remove(7)
                        ),

                        entry(
                                250,

                                new Spawn(

                                        7,

                                        UUID.randomUUID(),

                                        "minecraft:cow",

                                        new Vec(
                                                30,
                                                64,
                                                0
                                        ),

                                        0,
                                        0,
                                        0,

                                        0,

                                        zero
                                )
                        )
                )
        );

        // Automatically discover all entities.
        var scene = new ClipPlayback(clip);

        // Test 1 - Avoid unnecessary interpolation tracks.
        check(
                scene.trackCount() == 1,

                "Only one animated ID"
        );

        // Test 2 - All initial displays discovered.
        check(
                scene.seek(ms(0))
                        .entities()
                        .size() == 1165,

                "All initial displays"
        );

        // Test 3 - Player automatically discovered.
        var mid = scene.advanceTo(
                ms(125)
        );

        check(
                mid.entities().size() == 1166,

                "Player enters scene"
        );

        // Test 4 - Movement interpolation.
        check(
                mid.entities()
                        .get(7)
                        .position()
                        .x() == 11,

                "Movement interpolated"
        );

        // Test 5 - Rotation interpolation.
        check(
                mid.entities()
                        .get(7)
                        .rotation()
                        .yaw() == 45,

                "Rotation interpolated"
        );

        // Test 6 - Static entity removal.
        check(
                scene.advanceTo(ms(150))
                        .entities()
                        .get(1000) == null,

                "Display removed"
        );

        // Test 7 - Player leaves tracking range.
        check(
                scene.advanceTo(ms(200))
                        .entities()
                        .size() == 1164,

                "Player leaves"
        );

        // Test 8 - Entity ID reused by a cow.
        var cow = scene.advanceTo(ms(250))
                .entities()
                .get(7);

        check(
                cow.recorded()
                        .type()
                        .equals("minecraft:cow")

                        && cow.position().x() == 30,

                "Reused ID starts fresh"
        );

        // Test 9 - Rewind the entire scene.
        check(
                scene.seek(ms(125))
                        .entities()
                        .equals(mid.entities()),

                "Full scene rewinds"
        );

        // Test 10 - Manual selection still works.
        var selected = new ClipPlayback(
                clip,
                7
        );

        check(
                selected.seek(ms(125))
                        .entities()
                        .size() == 1,

                "Selected mode still works"
        );
    }

    private static Duration ms(long value) {

        return Duration.ofMillis(value);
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