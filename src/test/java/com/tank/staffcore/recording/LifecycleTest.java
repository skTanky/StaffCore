package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.*;
import com.tank.staffcore.recording.MovementCapture.*;

public class LifecycleTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var uuid = UUID.randomUUID();

        var zero = new Vec(
                0,
                0,
                0
        );

        var pos = new Vec(
                10,
                64,
                20
        );

        var player = new PlayerSnapshot.State(

                7,

                uuid,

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

        var rider = new EntitySnapshot.State(

                12,

                UUID.randomUUID(),

                "minecraft:pig",

                pos,

                zero,

                0,
                0,

                "STANDING",

                false,
                false,
                false,

                42,

                List.of(),

                null
        );

        var original = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of(player)
                ),

                new EntitySnapshot(
                        world,
                        List.of(rider)
                )
        );

        var b = original.copy();

        // Test 1 - Remove a vehicle.
        check(
                b.apply(new Remove(42))
                        && b.get(12).vehicleId() == null,

                "Removed vehicle detaches passenger"
        );

        // Test 2 - Original relationship is preserved.
        check(
                original.get(12).vehicleId() == 42,

                "Original passenger unchanged"
        );

        // Test 3 - Player leaves tracking range.
        check(
                b.apply(new Remove(7)),

                "Player left tracking range"
        );

        // Test 4 - Duplicate removal.
        check(
                !b.apply(new Remove(7)),

                "Duplicate removal ignored"
        );

        // Test 5 - Movement after removal.
        check(
                !b.apply(new Move(
                        7,
                        1,
                        0,
                        0,
                        true
                )),

                "Missing entity stays absent"
        );

        // Test 6 - Player returns with another ID.
        var join = new Spawn(

                9,

                uuid,

                "minecraft:player",

                pos,

                45,

                10,

                60,

                0,

                zero
        );

        check(
                b.apply(join)
                        && b.size() == 2,

                "Player returned with a new ID"
        );

        // Test 7 - Recover the player's name.
        check(
                "Pringles_2004".equals(
                        b.get(9).playerName()
                ),

                "Name found by UUID"
        );

        // Test 8 - Spawn rotations.
        check(
                b.get(9).headYaw() == 60
                        && b.get(9).yaw() == 45,

                "Spawn rotations"
        );

        // Test 9 - Update a newly spawned entity.
        b.apply(new EquipmentChange(

                9,

                List.of(
                        new SlotChange(
                                "OFF_HAND",
                                "minecraft:shield",
                                1
                        )
                )
        ));

        b.apply(new MetadataChange(
                9,
                new Flags(2),
                "CROUCHING",
                3
        ));

        b.apply(new Move(
                9,
                1,
                0,
                0,
                true
        ));

        check(
                b.get(9).activeItem() != null
                        && b.get(9).position().x() == 11,

                "Updates after spawn"
        );

        // Test 10 - Reuse the player's entity ID.
        var cowId = UUID.randomUUID();

        b.apply(new Spawn(

                9,

                cowId,

                "minecraft:cow",

                zero,

                0,
                0,
                0,

                17,

                null
        ));

        var cow = b.get(9);

        check(
                b.size() == 2
                        && cowId.equals(cow.uuid()),

                "Occupied ID replaced"
        );

        // Test 11 - Old player data must disappear.
        check(
                cow.playerName() == null
                        && cow.equipment().isEmpty()
                        && cow.pose() == null
                        && cow.byteAt8() == null
                        && cow.flags().sneaking() == null,

                "Old player state cleared"
        );

        // Test 12 - Spawn data survives movement.
        b.apply(new Move(
                9,
                1,
                0,
                0,
                true
        ));

        check(
                b.get(9).spawnData() == 17,

                "Spawn data survives movement"
        );

        // Test 13 - Missing optional spawn information.
        b.apply(new Spawn(

                10,

                null,

                "minecraft:block_display",

                pos,

                0,
                0,
                0,

                0,

                null
        ));

        check(
                b.get(10).uuid() == null
                        && b.get(10).velocity() == null,

                "Missing spawn fields preserved"
        );

        // Test 14 - Original baseline remains unchanged.
        check(
                original.get(7) != null
                        && original.get(9) == null,

                "Original unchanged"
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