package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.Vec;

public class BaselineTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var player = new PlayerSnapshot.State(

                1995,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

                90,
                0,

                "SNEAKING",

                true,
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

        var display = new EntitySnapshot.State(

                42,

                UUID.randomUUID(),

                "minecraft:block_display",

                new Vec(
                        12,
                        64,
                        20
                ),

                new Vec(
                        0,
                        0,
                        0
                ),

                0,
                0,

                "STANDING",

                false,
                false,
                false,

                null,

                List.of(),

                null
        );

        var players = new PlayerSnapshot(
                world,
                List.of(player)
        );

        var entities = new EntitySnapshot(
                world,
                List.of(display)
        );

        var baseline = new EntityBaseline(
                players,
                entities
        );

        check(
                baseline.size() == 2,
                "Both entities loaded"
        );

        check(
                baseline.worldId().equals(world),
                "World retained"
        );

        var p = baseline.get(1995);

        check(
                p.position().y() == 64,
                "Feet position retained"
        );

        check(
                Boolean.TRUE.equals(
                        p.flags().sneaking()
                ),
                "Sneaking retained"
        );

        check(
                p.equipment()
                        .get("OFF_HAND")
                        .item()
                        .equals("minecraft:shield"),

                "Offhand shield retained"
        );

        check(
                baseline.get(42)
                        .type()
                        .equals("minecraft:block_display"),

                "Display retained"
        );

        // Create an independent copy.
        var clip = baseline.copy();

        clip.remove(42);

        check(
                clip.get(42) == null
                        && baseline.get(42) != null,

                "Removing from a copy leaves the baseline intact"
        );

        check(
                entities.entities().size() == 1,

                "Original snapshot intact"
        );

        // Verify that different worlds cannot be combined.
        try {

            new EntityBaseline(
                    players,

                    new EntitySnapshot(
                            UUID.randomUUID(),
                            List.of()
                    )
            );

            throw new AssertionError(
                    "Mixed worlds accepted"
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Mixed worlds rejected"
            );
        }
    }

    private static void check(
            boolean passed,
            String label
    ) {

        if (!passed) {

            throw new AssertionError(label);
        }

        System.out.println(
                "PASS " + label
        );
    }
}