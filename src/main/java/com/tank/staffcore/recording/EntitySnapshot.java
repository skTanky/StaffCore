package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.Vec;

public record EntitySnapshot(
        UUID worldId,
        List<State> entities
) implements RecordingEvent {

    public EntitySnapshot {

        entities = List.copyOf(entities);
    }

    public record State(
            int entityId,
            UUID uuid,
            String type,

            Vec position,
            Vec velocity,

            float yaw,
            float pitch,

            String pose,

            boolean onGround,
            boolean glowing,
            boolean invisible,

            Integer vehicleId,

            List<SlotChange> equipment,

            SlotChange droppedItem
    ) {

        public State {

            equipment = List.copyOf(equipment);
        }
    }

    // Run once on the server thread when a session starts.
    public static EntitySnapshot capture(Player observer) {

        var world = observer.getWorld();

        var states = new ArrayList<State>();

        for (Entity entity : world.getEntities()) {

            if (entity instanceof Player
                    || !entity.isValid()
                    || !observer.canSee(entity)
                    || !entity.getTrackedBy().contains(observer)) {

                continue;
            }

            var loc = entity.getLocation();

            var v = entity.getVelocity();

            var vehicle = entity.getVehicle();

            states.add(new State(

                    entity.getEntityId(),

                    entity.getUniqueId(),

                    entity.getType()
                            .getKey()
                            .toString(),

                    new Vec(
                            loc.getX(),
                            loc.getY(),
                            loc.getZ()
                    ),

                    new Vec(
                            v.getX(),
                            v.getY(),
                            v.getZ()
                    ),

                    loc.getYaw(),

                    loc.getPitch(),

                    entity.getPose().name(),

                    entity.isOnGround(),

                    entity.isGlowing(),

                    entity.isInvisible(),

                    vehicle == null
                            ? null
                            : vehicle.getEntityId(),

                    equipment(entity),

                    entity instanceof Item drop
                            ? slot(
                                    "DROPPED",
                                    drop.getItemStack()
                            )
                            : null
            ));
        }

        return new EntitySnapshot(
                world.getUID(),
                states
        );
    }

    private static List<SlotChange> equipment(Entity entity) {

        if (!(entity instanceof LivingEntity living)) {

            return List.of();
        }

        var gear = living.getEquipment();

        if (gear == null) {

            return List.of();
        }

        var slots = new ArrayList<SlotChange>();

        add(
                slots,
                "MAIN_HAND",
                gear.getItemInMainHand()
        );

        add(
                slots,
                "OFF_HAND",
                gear.getItemInOffHand()
        );

        add(
                slots,
                "HELMET",
                gear.getHelmet()
        );

        add(
                slots,
                "CHEST_PLATE",
                gear.getChestplate()
        );

        add(
                slots,
                "LEGGINGS",
                gear.getLeggings()
        );

        add(
                slots,
                "BOOTS",
                gear.getBoots()
        );

        return slots;
    }

    private static void add(
            List<SlotChange> slots,
            String name,
            ItemStack stack
    ) {

        if (stack != null
                && !stack.getType().isAir()
                && stack.getAmount() > 0) {

            slots.add(
                    slot(name, stack)
            );
        }
    }

    private static SlotChange slot(
            String name,
            ItemStack stack
    ) {

        return new SlotChange(

                name,

                stack.getType()
                        .getKey()
                        .toString(),

                stack.getAmount()
        );
    }
}