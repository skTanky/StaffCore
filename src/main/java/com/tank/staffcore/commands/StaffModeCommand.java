package com.tank.staffcore.commands;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import com.tank.staffcore.discord.DiscordLogger;
import com.tank.staffcore.discord.DiscordLogger.Field;
import com.tank.staffcore.discord.LogType;
import com.tank.staffcore.managers.RecordingManager;
import com.tank.staffcore.managers.StaffModeManager;
import com.tank.staffcore.managers.VanishManager;
import com.tank.staffcore.recording.ChunkProbe;
import com.tank.staffcore.recording.MovementProbe;
import com.tank.staffcore.recording.TerrainProbe;
import com.tank.staffcore.util.Lang;
import com.tank.staffcore.util.StaffModeItems;
import com.tank.staffcore.util.StaffNotifier;

public class StaffModeCommand implements CommandExecutor {

    private final MovementProbe probe = new MovementProbe();

    private final TerrainProbe terrain = new TerrainProbe();

    private final Plugin plugin;
    private final StaffModeManager staffModeManager;
    private final StaffModeItems staffModeItems;
    private final VanishManager vanishManager;
    private final DiscordLogger discordLogger;
    private final RecordingManager recordingManager;
    private final boolean recordingEnabled;
    private final boolean recordingDebug;

    public StaffModeCommand(
            Plugin plugin,
            StaffModeManager staffModeManager,
            StaffModeItems staffModeItems,
            VanishManager vanishManager,
            DiscordLogger discordLogger,
            RecordingManager recordingManager,
            boolean recordingEnabled
    ) {
        this.plugin = plugin;
        this.staffModeManager = staffModeManager;
        this.staffModeItems = staffModeItems;
        this.vanishManager = vanishManager;
        this.discordLogger = discordLogger;
        this.recordingManager = recordingManager;
        this.recordingEnabled = recordingEnabled;
        this.recordingDebug = plugin.getConfig()
                .getBoolean("recording.debug", false);
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Lang.get("general.console"));
            return true;
        }

        if (args.length > 0
                && args[0].equalsIgnoreCase("terrain")) {

            if (!recordingDebug
                    || !recordingManager.isRecording(
                            player.getUniqueId()
                    )) {

                player.sendMessage(
                        "Enable recording.debug and enter staff mode first."
                );

            } else {

                terrain.start(plugin, player);
            }

            return true;
        }

        if (args.length > 0
                && args[0].equalsIgnoreCase("chunk")) {

            var session = recordingManager.getSession(
                    player.getUniqueId()
            ).orElse(null);

            if (!recordingDebug || session == null) {

                player.sendMessage(
                        "Enable recording.debug and enter staff mode first."
                );

            } else {

                new ChunkProbe(
                        plugin,
                        player,
                        session
                ).start(player);
            }

            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("probe")) {
            if (!recordingDebug || args.length != 2) {
                player.sendMessage(
                        "Enable recording.debug and use /sm probe <player>."
                );
            } else {
                probe.start(plugin, recordingManager, player, args[1]);
            }
            return true;
        }

        if (staffModeManager.isInStaffMode(player)) {
            exit(player);
        } else {
            enter(player);
        }

        return true;
    }

    private void enter(Player player) {
        if (!staffModeManager.saveInventory(player)) {
            Lang.send(player, "staffmode.backup-failed");
            return;
        }

        player.getInventory().clear();
        vanishManager.applyVisibility(plugin, player, true);
        staffModeItems.giveKit(player, true);

        if (recordingEnabled) {
            recordingManager.startRecording(player.getUniqueId());

            if (recordingDebug) {
                plugin.getLogger().info(
                        "[Recording] Started recording " + player.getName()
                                + " | Active sessions: "
                                + recordingManager.getActiveRecordingCount()
                );
            }
        }

        Lang.send(player, "staffmode.toggled-on");

        StaffNotifier.broadcast(
                "staff.mode",
                Lang.get(
                        "staffmode.broadcast-enabled",
                        "player",
                        player.getName()
                )
        );

        discordLogger.log(
                LogType.STAFFMODE,
                "Staffmode Enabled",
                DiscordLogger.ON,
                new Field("Staff", player.getName())
        );
    }

    private void exit(Player player) {
        boolean restored = staffModeManager.restoreInventory(player);

        if (!staffModeManager.isInStaffMode(player)
                && recordingManager.isRecording(player.getUniqueId())) {

            recordingManager.stopRecording(player.getUniqueId());

            if (recordingDebug) {
                plugin.getLogger().info(
                        "[Recording] Stopped recording " + player.getName()
                                + " | Active sessions: "
                                + recordingManager.getActiveRecordingCount()
                );
            }
        }

        if (!restored) {
            Lang.send(player, "staffmode.restore-failed");
            return;
        }

        vanishManager.applyVisibility(plugin, player, false);

        Lang.send(player, "staffmode.toggled-off");

        StaffNotifier.broadcast(
                "staff.mode",
                Lang.get(
                        "staffmode.broadcast-disabled",
                        "player",
                        player.getName()
                )
        );

        discordLogger.log(
                LogType.STAFFMODE,
                "Staffmode Disabled",
                DiscordLogger.OFF,
                new Field("Staff", player.getName())
        );
    }
}