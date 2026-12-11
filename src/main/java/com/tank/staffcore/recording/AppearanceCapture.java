package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityEquipment;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;

final class AppearanceCapture {

    private AppearanceCapture() {}

    record SlotChange(
            String slot,
            String item,
            int amount
    ) {}

    record EquipmentChange(
            int entityId,
            List<SlotChange> slots
    ) implements RecordingEvent {

        EquipmentChange {
            slots = List.copyOf(slots);
        }
    }

    record Flags(int bits) {

        boolean sneaking() {
            return (bits & 0x02) != 0;
        }

        boolean sprinting() {
            return (bits & 0x08) != 0;
        }

        boolean swimming() {
            return (bits & 0x10) != 0;
        }

        boolean invisible() {
            return (bits & 0x20) != 0;
        }

        boolean glowing() {
            return (bits & 0x40) != 0;
        }

        boolean gliding() {
            return (bits & 0x80) != 0;
        }
    }

    // Null means that field was absent from this update.
    record MetadataChange(
            int entityId,
            Flags flags,
            String pose,
            Integer byteAt8
    ) implements RecordingEvent {}

    static EquipmentChange equipment(PacketSendEvent event) {

        var packet = new WrapperPlayServerEntityEquipment(event);

        var slots = new ArrayList<SlotChange>();

        for (var entry : packet.getEquipment()) {

            var item = entry.getItem();

            String slot = entry.getSlot().name();

            if (item == null || item.isEmpty()) {

                slots.add(new SlotChange(
                        slot,
                        "minecraft:air",
                        0
                ));

            } else {

                slots.add(new SlotChange(
                        slot,
                        item.getType().getName().toString(),
                        item.getAmount()
                ));
            }
        }

        return new EquipmentChange(
                packet.getEntityId(),
                slots
        );
    }

    static MetadataChange metadata(PacketSendEvent event) {

        var packet = new WrapperPlayServerEntityMetadata(event);

        Flags flags = null;
        String pose = null;
        Integer byteAt8 = null;

        for (var field : packet.getEntityMetadata()) {

            Object value = field.getValue();

            switch (field.getIndex()) {

                case 0 -> {

                    if (value instanceof Byte bits) {
                        flags = new Flags(
                                Byte.toUnsignedInt(bits)
                        );
                    }
                }

                case 6 -> {

                    if (value instanceof EntityPose state) {
                        pose = state.name();
                    }
                }

                case 8 -> {

                    // Only living entities use this byte
                    // for item-use flags.

                    if (value instanceof Byte bits) {
                        byteAt8 = Byte.toUnsignedInt(bits);
                    }
                }
            }
        }

        if (flags == null && pose == null && byteAt8 == null) {
            return null;
        }

        return new MetadataChange(
                packet.getEntityId(),
                flags,
                pose,
                byteAt8
        );
    }
}