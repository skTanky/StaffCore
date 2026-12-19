package com.tank.staffcore;

import java.time.Duration;

import org.bstats.bukkit.Metrics;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import com.tank.staffcore.commands.ClearchatCommand;
import com.tank.staffcore.commands.ClipCommand;
import com.tank.staffcore.commands.FreezeCommand;
import com.tank.staffcore.commands.MutechatCommand;
import com.tank.staffcore.commands.ReportCommand;
import com.tank.staffcore.commands.ReportsCommand;
import com.tank.staffcore.commands.SlowchatCommand;
import com.tank.staffcore.commands.StaffChatCommand;
import com.tank.staffcore.commands.StaffCoreCommand;
import com.tank.staffcore.commands.StaffModeCommand;
import com.tank.staffcore.commands.VanishCommand;
import com.tank.staffcore.commands.VanishInfoCommand;
import com.tank.staffcore.discord.DiscordLogger;
import com.tank.staffcore.listeners.FreezeListener;
import com.tank.staffcore.listeners.MenuListener;
import com.tank.staffcore.listeners.MutechatListener;
import com.tank.staffcore.listeners.SlowchatListener;
import com.tank.staffcore.listeners.StaffChatListener;
import com.tank.staffcore.listeners.StaffModeInventoryListener;
import com.tank.staffcore.listeners.StaffModeItemListener;
import com.tank.staffcore.listeners.StaffModeJoinQuitListener;
import com.tank.staffcore.listeners.StaffModeProtectionListener;
import com.tank.staffcore.listeners.VanishJoinQuitListener;
import com.tank.staffcore.listeners.VanishProtectionListener;
import com.tank.staffcore.managers.FreezeManager;
import com.tank.staffcore.managers.InvseeManager;
import com.tank.staffcore.managers.MutechatManager;
import com.tank.staffcore.managers.ReasonManager;
import com.tank.staffcore.managers.RecordingManager;
import com.tank.staffcore.managers.ReportManager;
import com.tank.staffcore.managers.SlowchatManager;
import com.tank.staffcore.managers.StaffChatManager;
import com.tank.staffcore.managers.StaffModeManager;
import com.tank.staffcore.managers.VanishManager;
import com.tank.staffcore.menus.AnvilPrompt;
import com.tank.staffcore.menus.OnlineStaffMenu;
import com.tank.staffcore.menus.ReportFlow;
import com.tank.staffcore.menus.ReportsMenu;
import com.tank.staffcore.recording.ClipManager;
import com.tank.staffcore.recording.ClipSettings;
import com.tank.staffcore.recording.MovementCapture;
import com.tank.staffcore.tasks.FreezeReminderTask;
import com.tank.staffcore.tasks.VanishReminderTask;
import com.tank.staffcore.util.Lang;
import com.tank.staffcore.util.StaffModeItems;

public class StaffCore extends JavaPlugin {

    private StaffModeManager staffModeManager;
    private DiscordLogger discordLogger;

    private RecordingManager recordingManager;
    private Runnable unregisterCapture;

    private ClipManager clipManager;
    private BukkitTask clipCleanup;

    @Override
    public void onEnable() {

        saveDefaultConfig();

        new Metrics(this, 35800);

        Lang.init(this);

        discordLogger = new DiscordLogger(this);

        // Load recording settings.
        int bufferDuration = getConfig().getInt(
                "recording.buffer-duration",
                120
        );

        if (bufferDuration <= 0) {

            getLogger().warning(
                    "Invalid recording buffer duration. Defaulting to 120 seconds."
            );

            bufferDuration = 120;
        }

        // Initialise recording.
        recordingManager = new RecordingManager(
                Duration.ofSeconds(bufferDuration)
        );

        boolean recordingEnabled = enableMovementCapture(
                bufferDuration
        );

        // Start temporary clip storage.
        if (recordingEnabled) {
            startClipStorage();
        }

        // Managers.
        var vanishManager = new VanishManager();
        var staffChatManager = new StaffChatManager();
        var slowchatManager = new SlowchatManager();
        var mutechatManager = new MutechatManager();

        var staffModeItems = new StaffModeItems(this);

        staffModeManager = new StaffModeManager(
                this,
                staffModeItems
        );

        var invseeManager = new InvseeManager(staffModeItems);

        var reasonManager = new ReasonManager(this);
        var reportManager = new ReportManager(this);

        var onlineStaffMenu = new OnlineStaffMenu(
                staffModeManager,
                vanishManager
        );

        var staffChatCommand = new StaffChatCommand(
                staffChatManager
        );

        var reportFlow = new ReportFlow(
                this,
                reportManager,
                reasonManager,
                discordLogger
        );

        var reportCommand = new ReportCommand(
                reportManager,
                reasonManager,
                reportFlow
        );

        var anvilPrompt = new AnvilPrompt(this);

        var reportsMenu = new ReportsMenu(
                reportManager,
                reasonManager,
                anvilPrompt,
                discordLogger
        );

        var freezeManager = new FreezeManager();

        var staffCoreCommand = new StaffCoreCommand(
                this,
                discordLogger
        );

        // Register commands.
        getCommand("vanish").setExecutor(
                new VanishCommand(
                        this,
                        vanishManager,
                        discordLogger
                )
        );

        getCommand("vanishinfo").setExecutor(
                new VanishInfoCommand(vanishManager)
        );

        getCommand("staffchat").setExecutor(
                staffChatCommand
        );

        getCommand("slowchat").setExecutor(
                new SlowchatCommand(
                        slowchatManager,
                        discordLogger
                )
        );

        getCommand("mutechat").setExecutor(
                new MutechatCommand(
                        mutechatManager,
                        discordLogger
                )
        );

        getCommand("clearchat").setExecutor(
                new ClearchatCommand()
        );

        getCommand("staffmode").setExecutor(
                new StaffModeCommand(
                        this,
                        staffModeManager,
                        staffModeItems,
                        vanishManager,
                        discordLogger,
                        recordingManager,
                        recordingEnabled
                )
        );

        // Register the clip command.
        var clipCommand = new ClipCommand(
                this,
                clipManager
        );

        getCommand("clip").setExecutor(clipCommand);

        getCommand("clip").setTabCompleter(clipCommand);

        getCommand("report").setExecutor(reportCommand);

        getCommand("report").setTabCompleter(reportCommand);

        getCommand("reports").setExecutor(
                new ReportsCommand(reportsMenu)
        );

        getCommand("freeze").setExecutor(
                new FreezeCommand(
                        freezeManager,
                        discordLogger
                )
        );

        getCommand("staffcore").setExecutor(
                staffCoreCommand
        );

        getCommand("staffcore").setTabCompleter(
                staffCoreCommand
        );

        // Register listeners.
        var pm = getServer().getPluginManager();

        pm.registerEvents(
                new VanishProtectionListener(vanishManager),
                this
        );

        pm.registerEvents(
                new VanishJoinQuitListener(this, vanishManager),
                this
        );

        pm.registerEvents(
                new StaffChatListener(
                        this,
                        staffChatManager,
                        staffChatCommand
                ),
                this
        );

        pm.registerEvents(
                new MutechatListener(mutechatManager),
                this
        );

        pm.registerEvents(
                new SlowchatListener(slowchatManager),
                this
        );

        pm.registerEvents(
                new StaffModeProtectionListener(
                        staffModeManager,
                        vanishManager
                ),
                this
        );

        pm.registerEvents(
                new StaffModeInventoryListener(
                        staffModeManager,
                        staffModeItems
                ),
                this
        );

        pm.registerEvents(
                new StaffModeJoinQuitListener(
                        this,
                        staffModeManager,
                        recordingManager
                ),
                this
        );

        pm.registerEvents(
                new StaffModeItemListener(
                        staffModeManager,
                        staffModeItems,
                        vanishManager,
                        onlineStaffMenu,
                        invseeManager
                ),
                this
        );

        pm.registerEvents(invseeManager, this);

        pm.registerEvents(new MenuListener(this), this);

        pm.registerEvents(anvilPrompt, this);

        pm.registerEvents(
                new FreezeListener(freezeManager),
                this
        );

        // Start reminder tasks.
        new VanishReminderTask(vanishManager)
                .runTaskTimer(this, 0L, 20L);

        new FreezeReminderTask(freezeManager)
                .runTaskTimer(this, 0L, 20L);

        getLogger().info("StaffCore has successfully loaded!");
    }

    // Initialise clip storage and automatic expiration.
    private void startClipStorage() {

        var settings = ClipSettings.read(
                getConfig()::get,
                getLogger()::warning
        );

        clipManager = settings.createManager();

        long period = settings.cleanupTicks();

        clipCleanup = getServer().getScheduler().runTaskTimer(
                this,
                () -> {

                    int removed = clipManager.purgeExpired();

                    if (removed > 0
                            && getConfig().getBoolean(
                                    "recording.debug",
                                    false
                            )) {

                        getLogger().info(
                                "[Clips] Expired "
                                        + removed
                                        + " clips"
                        );
                    }
                },
                period,
                period
        );

        getLogger().info(
                "[Clips] Ready | lifetime="
                        + settings.lifetimeSeconds()
                        + "s | perOwner=" + settings.perOwner()
                        + " | total=" + settings.total()
                        + " | budgetMiB=" + settings.memoryMiB()
                        + " | cleanupTicks=" + period
        );
    }

    // Enable PacketEvents recording.
    private boolean enableMovementCapture(int bufferDuration) {

        if (!getConfig().getBoolean("recording.enabled", true)) {

            getLogger().info("[Recording] Disabled in config.");

            return false;
        }

        if (!getServer().getPluginManager()
                .isPluginEnabled("packetevents")) {

            getLogger().warning(
                    "[Recording] PacketEvents is missing or disabled. "
                            + "Staff mode will work without capture."
            );

            return false;
        }

        unregisterCapture = MovementCapture.register(
                recordingManager
        );

        getLogger().info(
                "[Recording] Movement capture enabled. Buffer duration: "
                        + bufferDuration
                        + "s"
        );

        if (getConfig().getBoolean("recording.debug", false)) {

            getServer().getScheduler().runTaskTimer(
                    this,
                    this::logBuffers,
                    100L,
                    100L
            );
        }

        return true;
    }

    // Print recording buffer diagnostics.
    private void logBuffers() {

        for (Player player : Bukkit.getOnlinePlayers()) {

            recordingManager.getSession(
                    player.getUniqueId()
            ).ifPresent(session ->

                    getLogger().info(
                            "[Recording] "
                                    + player.getName()
                                    + " | buffered: "
                                    + session.getEntryCount()
                                    + " | capacity drops: "
                                    + session.getCapacityDrops()
                    )
            );
        }
    }

    @Override
    public void onDisable() {

        // Stop automatic clip cleanup.
        if (clipCleanup != null) {

            clipCleanup.cancel();

            clipCleanup = null;
        }

        // Release saved clips.
        if (clipManager != null) {

            clipManager.clear();

            clipManager = null;
        }

        // Unregister packet capture.
        if (unregisterCapture != null) {

            unregisterCapture.run();

            unregisterCapture = null;
        }

        // Stop recording sessions.
        if (recordingManager != null) {

            recordingManager.stopAll();

            getLogger().info(
                    "[Recording] All recording sessions stopped."
            );
        }

        // Restore staff inventories.
        if (staffModeManager != null) {

            for (Player player : Bukkit.getOnlinePlayers()) {

                if (staffModeManager.isInStaffMode(player)) {

                    staffModeManager.restoreInventory(player);
                }
            }
        }

        if (discordLogger != null) {
            discordLogger.shutdown();
        }

        getLogger().info("StaffCore has been disabled.");
    }

    public RecordingManager getRecordingManager() {
        return recordingManager;
    }
}