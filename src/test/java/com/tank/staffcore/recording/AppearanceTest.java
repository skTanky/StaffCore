package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.*;
import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.Flags;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class AppearanceTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var player = new PlayerSnapshot.State(

                7,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

                90,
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

        var zero = new Vec(
                0,
                0,
                0
        );

        var display = new EntitySnapshot.State(

                42,

                UUID.randomUUID(),

                "minecraft:block_display",

                zero,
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
        );

        var original = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of(player)
                ),

                new EntitySnapshot(
                        world,
                        List.of(display)
                )
        );

        var b = original.copy();

        var shield = new SlotChange(
                "OFF_HAND",
                "minecraft:shield",
                1
        );

        var helmet = new SlotChange(
                "HELMET",
                "minecraft:diamond_helmet",
                1
        );

        var apple = new SlotChange(
                "MAIN_HAND",
                "minecraft:golden_apple",
                1
        );

        // Test 1 - Equip multiple items.
        b.apply(new EquipmentChange(
                7,
                List.of(shield, helmet)
        ));

        check(
                b.get(7).equipment().size() == 2,

                "Two slots updated"
        );

        // Test 2 - Initial item use is unknown.
        check(
                b.get(7).byteAt8() == null,

                "Initial item use unknown"
        );

        // Test 3 - Raise the shield.
        b.apply(new MetadataChange(
                7,
                null,
                null,
                3
        ));

        check(
                shield.equals(
                        b.get(7).activeItem()
                ),

                "Offhand shield active"
        );

        // Test 4 - Sneak while holding the shield.
        b.apply(new MetadataChange(
                7,
                new Flags(2),
                null,
                null
        ));

        b.apply(new MetadataChange(
                7,
                null,
                "CROUCHING",
                null
        ));

        check(
                b.get(7).flags().sneaking()
                        && b.get(7).pose().equals("CROUCHING")
                        && shield.equals(
                                b.get(7).activeItem()
                        ),

                "Partial updates merged"
        );

        // Test 5 - Lower the shield.
        b.apply(new MetadataChange(
                7,
                null,
                null,
                2
        ));

        check(
                b.get(7).activeHand() == null,

                "Shield lowered"
        );

        // Test 6 - Begin using a golden apple.
        b.apply(new EquipmentChange(
                7,
                List.of(apple)
        ));

        b.apply(new MetadataChange(
                7,
                null,
                null,
                1
        ));

        check(
                apple.equals(
                        b.get(7).activeItem()
                ),

                "Main-hand apple active"
        );

        // Test 7 - Offhand equipment is preserved.
        check(
                shield.equals(
                        b.get(7)
                                .equipment()
                                .get("OFF_HAND")
                ),

                "Shield retained"
        );

        // Test 8 - Move while using an item.
        b.apply(new Move(
                7,
                1,
                0,
                0,
                true
        ));

        check(
                apple.equals(
                        b.get(7).activeItem()
                ),

                "Movement preserves item use"
        );

        // Test 9 - Stop sneaking and using the item.
        b.apply(new MetadataChange(
                7,
                new Flags(0),
                "STANDING",
                0
        ));

        check(
                !b.get(7).flags().sneaking()
                        && b.get(7).byteAt8() == 0
                        && b.get(7).activeItem() == null,

                "Explicit zero clears state"
        );

        // Test 10 - Remove the helmet.
        b.apply(new EquipmentChange(

                7,

                List.of(
                        new SlotChange(
                                "HELMET",
                                "minecraft:air",
                                0
                        )
                )
        ));

        check(
                b.get(7)
                        .equipment()
                        .get("HELMET")
                        .amount() == 0,

                "Helmet removed"
        );

        // Test 11 - Multiple metadata flags.
        b.apply(new MetadataChange(
                7,
                new Flags(0xC8),
                null,
                null
        ));

        var f = b.get(7).flags();

        check(
                f.sprinting()
                        && f.glowing()
                        && f.gliding(),

                "Combined flags"
        );

        // Test 12 - Display metadata safety.
        b.apply(new MetadataChange(
                42,
                null,
                null,
                3
        ));

        check(
                b.get(42).activeHand() == null,

                "Display has no active hand"
        );

        // Test 13 - Unknown entity.
        check(
                !b.apply(
                        new EquipmentChange(
                                999,
                                List.of(apple)
                        )
                ),

                "Unknown ID ignored"
        );

        // Test 14 - Original baseline remains unchanged.
        check(
                original.get(7).equipment().isEmpty()
                        && original.get(7).byteAt8() == null,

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