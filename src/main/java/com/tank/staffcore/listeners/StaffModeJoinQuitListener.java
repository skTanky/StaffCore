package com.tank.staffcore.listeners;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import com.tank.staffcore.managers.RecordingManager;
import com.tank.staffcore.managers.StaffModeManager;
import com.tank.staffcore.util.Lang;

public class StaffModeJoinQuitListener implements Listener {

    private final Plugin plugin;
    private final StaffModeManager staffModeManager;
    private final RecordingManager recordingManager;
    private final boolean recordingDebug;

    public StaffModeJoinQuitListener(
            Plugin plugin,
            StaffModeManager staffModeManager,
            RecordingManager recordingManager
    ) {
        this.plugin = plugin;
        this.staffModeManager = staffModeManager;
        this.recordingManager = recordingManager;
        this.recordingDebug = plugin.getConfig()
                .getBoolean("recording.debug", false);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();

        if (recordingManager.isRecording(player.getUniqueId())) {
            recordingManager.stopRecording(player.getUniqueId());

            if (recordingDebug) {
                plugin.getLogger().info(
                        "[Recording] " + player.getName()
                                + " disconnected. Recording stopped."
                                + " | Active sessions: "
                                + recordingManager.getActiveRecordingCount()
                );
            }
        }

        if (staffModeManager.isInStaffMode(player)) {
            staffModeManager.restoreInventory(player);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();

        if (staffModeManager.hasSavedInventory(player)
                && staffModeManager.restoreInventory(player)) {

            Lang.send(player, "staffmode.inventory-restored");
        }
    }
}