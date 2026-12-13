package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

public record PlayerSnapshot(
        UUID worldId,
        List<State> players
) implements RecordingEvent {

    public PlayerSnapshot {
        players = List.copyOf(players);
    }

    public record Item(String slot, String type, int amount) {}

    public record State(
            int entityId,
            UUID uuid,
            String name,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            String pose,
            boolean sneaking,
            boolean sprinting,
            boolean invisible,
            boolean glowing,
            boolean swimming,
            boolean gliding,
            List<Item> equipment,
            Integer vehicleId
    ) {
        public State(
                int entityId, UUID uuid, String name,
                double x, double y, double z,
                float yaw, float pitch, String pose,
                boolean sneaking, boolean sprinting,
                boolean invisible, boolean glowing,
                boolean swimming, boolean gliding,
                List<Item> equipment
        ) {
            this(
                    entityId, uuid, name, x, y, z, yaw, pitch, pose,
                    sneaking, sprinting, invisible, glowing, swimming, gliding,
                    equipment, null
            );
        }

        public State {
            equipment = List.copyOf(equipment);
        }
    }

    // Call on the server thread.
    public static PlayerSnapshot capture(Player observer) {
        var world = observer.getWorld();
        var players = new ArrayList<State>();

        for (Player target : world.getPlayers()) {
            if (target.equals(observer)
                    || !observer.canSee(target)
                    || !target.getTrackedBy().contains(observer)) {
                continue;
            }

            var loc = target.getLocation();
            var inv = target.getInventory();

            var equipment = List.of(
                    item("MAIN_HAND", inv.getItemInMainHand()),
                    item("OFF_HAND", inv.getItemInOffHand()),
                    item("HELMET", inv.getHelmet()),
                    item("CHEST_PLATE", inv.getChestplate()),
                    item("LEGGINGS", inv.getLeggings()),
                    item("BOOTS", inv.getBoots())
            );

            var vehicle = target.getVehicle();

            players.add(new State(
                    target.getEntityId(),
                    target.getUniqueId(),
                    target.getName(),
                    loc.getX(),
                    loc.getY(),
                    loc.getZ(),
                    loc.getYaw(),
                    loc.getPitch(),
                    target.getPose().name(),
                    target.isSneaking(),
                    target.isSprinting(),
                    target.isInvisible(),
                    target.isGlowing(),
                    target.isSwimming(),
                    target.isGliding(),
                    equipment,
                    vehicle == null ? null : vehicle.getEntityId()
            ));
        }

        return new PlayerSnapshot(world.getUID(), players);
    }

    private static Item item(String slot, ItemStack stack) {
        if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0) {
            return new Item(slot, "minecraft:air", 0);
        }

        return new Item(
                slot,
                stack.getType().getKey().toString(),
                stack.getAmount()
        );
    }
}