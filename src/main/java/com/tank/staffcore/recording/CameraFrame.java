package com.tank.staffcore.recording;

import java.util.UUID;

import org.bukkit.GameMode;
import org.bukkit.entity.Player;

public record CameraFrame(
        UUID worldId,
        double x,
        double y,
        double z,
        float yaw,
        float pitch,
        String pose,
        boolean flying,
        UUID spectatorTarget
) implements RecordingEvent {

    public static CameraFrame capture(Player player) {

        var eye = player.getEyeLocation();

        var target = player.getGameMode() == GameMode.SPECTATOR
                ? player.getSpectatorTarget()
                : null;

        return new CameraFrame(
                player.getWorld().getUID(),
                eye.getX(),
                eye.getY(),
                eye.getZ(),
                eye.getYaw(),
                eye.getPitch(),
                player.getPose().name(),
                player.isFlying(),
                target == null
                        ? null
                        : target.getUniqueId()
        );
    }
}