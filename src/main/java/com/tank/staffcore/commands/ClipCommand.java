package com.tank.staffcore.commands;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;

import com.tank.staffcore.StaffCore;
import com.tank.staffcore.recording.ClipDuration;
import com.tank.staffcore.recording.ClipManager;
import com.tank.staffcore.recording.ContextTimeline;
import com.tank.staffcore.recording.EvidenceClip;
import com.tank.staffcore.recording.RecordingSession;
import com.tank.staffcore.util.Msg;

public final class ClipCommand implements TabExecutor {

    private final StaffCore plugin;
    private final ClipManager clips;
    private final YamlConfiguration messages;

    private final Set<UUID> busy = new HashSet<>();

    public ClipCommand(
            StaffCore plugin,
            ClipManager clips
    ) {

        this.plugin = plugin;
        this.clips = clips;

        String name = "clip-messages.yml";

        File file = new File(
                plugin.getDataFolder(),
                name
        );

        if (!file.exists()) {
            plugin.saveResource(name, false);
        }

        messages = YamlConfiguration.loadConfiguration(file);

        // Load missing message keys from the bundled resource.
        try (var reader = new InputStreamReader(
                Objects.requireNonNull(
                        plugin.getResource(name)
                ),
                StandardCharsets.UTF_8
        )) {

            messages.setDefaults(
                    YamlConfiguration.loadConfiguration(reader)
            );

        } catch (IOException ex) {

            throw new IllegalStateException(
                    "Cannot read clip messages",
                    ex
            );
        }
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {

        if (!(sender instanceof Player player)) {
            return send(sender, "player");
        }

        if (!player.hasPermission("staff.clip")) {
            return send(player, "denied");
        }

        if (clips == null) {
            return send(player, "disabled");
        }

        UUID owner = player.getUniqueId();

        if (args.length > 0 && args[0].equalsIgnoreCase("terrain")) {
            return ClipTerrainProbe.run(plugin, clips, player, args);
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("export")) {
            return com.tank.staffcore.recording.ClipExportProbe.run(plugin, clips, player, args);
        }

        // /clip list
        if (args.length == 1
                && args[0].equalsIgnoreCase("list")) {

            var rows = clips.list(owner);

            if (rows.isEmpty()) {
                return send(player, "empty");
            }

            send(
                    player,
                    "header",
                    "count",
                    rows.size(),
                    "limit",
                    clips.ownerLimit()
            );

            for (var row : rows) {

                send(
                        player,
                        "row",
                        "id",
                        row.saved().id(),
                        "expires",
                        row.expiresIn(),
                        "seconds",
                        row.saved()
                                .evidence()
                                .clip()
                                .duration()
                                .toSeconds()
                );
            }

            return true;
        }

        // /clip delete <id> [confirm]
        if (args.length > 0
                && args[0].equalsIgnoreCase("delete")) {

            // Validate the deletion command.
            if (args.length < 2
                    || args.length > 3
                    || (args.length == 3
                    && !args[2].equalsIgnoreCase("confirm"))) {

                return send(player, "delete-usage");
            }

            // Retrieve the clip and verify ownership.
            var saved = clips.find(
                    owner,
                    args[1]
            ).orElse(null);

            if (saved == null) {
                return send(player, "missing");
            }

            // Display confirmation instructions.
            if (args.length == 2) {

                return send(
                        player,
                        "delete-confirm",
                        "id",
                        saved.id(),
                        "seconds",
                        saved.evidence()
                                .clip()
                                .duration()
                                .toSeconds()
                );
            }

            // Delete the clip and release its storage budget.
            if (!clips.remove(owner, saved.id())) {

                return send(player, "missing");
            }

            // Log successful deletion.
            plugin.getLogger().info(
                    "[Clips] Deleted "
                            + saved.id()
                            + " | owner="
                            + owner
            );

            return send(
                    player,
                    "deleted",
                    "id",
                    saved.id()
            );
        }

        // /clip info <id>
        if (args.length > 0
                && args[0].equalsIgnoreCase("info")) {

            if (args.length != 2) {
                return send(player, "commands");
            }

            var saved = clips.find(
                    owner,
                    args[1]
            ).orElse(null);

            if (saved == null) {
                return send(player, "missing");
            }

            if (busy.contains(owner) || busy.size() >= 2) {
                return send(player, "busy");
            }

            // Generate the context timeline asynchronously.
            return run(owner, () -> {

                var report = saved.evidence().context();

                return () -> show(
                        owner,
                        saved,
                        report
                );
            });
        }

        // /clip <duration>
        if (args.length != 1) {
            return send(player, "commands");
        }

        var manager = plugin.getRecordingManager();

        var session = manager.getSession(owner)
                .orElse(null);

        if (session == null || !session.isActive()) {
            return send(player, "inactive");
        }

        if (busy.contains(owner) || busy.size() >= 2) {
            return send(player, "busy");
        }

        Duration length;

        // Validate the requested duration.
        try {

            length = ClipDuration.parse(
                    args[0],
                    session
            );

        } catch (ClipDuration.Invalid ex) {

            String key = switch (ex.reason) {

                case FORMAT -> "usage";

                case ZERO -> "zero";

                case TOO_LONG -> "maximum";

                case INSUFFICIENT_HISTORY -> "history";
            };

            return send(
                    player,
                    key,
                    "max",
                    session.getRetention().toSeconds(),
                    "available",
                    session.getAvailableDuration().toSeconds()
            );
        }

        RecordingSession.Window window;

        // Freeze the recording at command time.
        try {

            window = session.window();

        } catch (IllegalStateException ex) {

            return send(player, "unavailable");
        }

        if (length.compareTo(window.available()) > 0) {

            return send(
                    player,
                    "history",
                    "available",
                    window.available().toSeconds()
            );
        }

        var samples = manager.tickSamples();

        // Reconstruct the evidence asynchronously.
        return run(owner, () -> {

            var evidence = EvidenceClip.from(
                    window,
                    length,
                    samples
            );

            return () -> save(owner, evidence);
        });
    }

    // Perform expensive operations on a worker thread.
    private boolean run(
            UUID owner,
            Supplier<Runnable> work
    ) {

        var scheduler = plugin.getServer().getScheduler();

        busy.add(owner);

        try {

            scheduler.runTaskAsynchronously(plugin, () -> {

                try {

                    Runnable finish = work.get();

                    scheduler.runTask(plugin, () -> {

                        busy.remove(owner);

                        try {

                            finish.run();

                        } catch (RuntimeException ex) {

                            failed(owner, ex);
                        }
                    });

                } catch (IllegalPluginAccessException ignored) {

                    // Plugin stopped during processing.

                } catch (RuntimeException ex) {

                    try {

                        scheduler.runTask(
                                plugin,
                                () -> failed(owner, ex)
                        );

                    } catch (IllegalPluginAccessException ignored) {

                        // Plugin stopped during processing.
                    }
                }
            });

        } catch (RuntimeException ex) {

            failed(owner, ex);
        }

        return true;
    }

    // Display clip information and context timeline.
    private void show(
            UUID owner,
            ClipManager.Saved saved,
            ContextTimeline.Report report
    ) {

        Player player = plugin.getServer().getPlayer(owner);

        if (player == null
                || !player.hasPermission("staff.clip")) {

            return;
        }

        // Check whether the clip expired or was deleted.
        var row = clips.info(
                owner,
                saved.id()
        ).orElse(null);

        if (row == null || row.saved() != saved) {

            send(player, "missing");

            return;
        }

        var clip = saved.evidence().clip();

        // Clip identity.
        send(
                player,
                "title",
                "id",
                saved.id(),
                "name",
                player.getName()
        );

        // Duration, event count and memory.
        send(
                player,
                "stats",
                "seconds",
                clip.duration().toSeconds(),
                "events",
                clip.events().size(),
                "mib",
                decimal(
                        saved.estimatedBytes() / 1048576.0
                ),
                "expires",
                row.expiresIn()
        );

        // Terrain diagnostics.
        send(
                player,
                "chunks",
                "pending",
                clip.pendingChunks(),
                "missed",
                clip.missedChunks()
        );

        // Available TPS and ping measurements.
        send(
                player,
                "coverage",
                "tps",
                decimal(
                        report.tpsCoveredNanos() / 1e9
                ),
                "readings",
                report.observerReadings()
        );

        var notes = report.entries();

        if (notes.isEmpty()) {

            send(player, "quiet");
        }

        // Show a maximum of six timeline entries.
        for (var note : notes.subList(
                0,
                Math.min(6, notes.size())
        )) {

            send(
                    player,
                    "note",
                    "text",
                    note.text()
            );
        }

        if (notes.size() > 6) {

            send(
                    player,
                    "more",
                    "count",
                    notes.size() - 6
            );
        }
    }

    // Format decimal values consistently.
    private String decimal(double value) {

        return String.format(
                Locale.ROOT,
                "%.2f",
                value
        );
    }

    // Save reconstructed evidence.
    private void save(
            UUID owner,
            EvidenceClip evidence
    ) {

        Player player = plugin.getServer().getPlayer(owner);

        ClipManager.Saved saved;

        try {

            saved = clips.save(evidence);

        } catch (ClipManager.Full ex) {

            String key = switch (ex.limit) {

                case PER_OWNER -> "personal-limit";

                case TOTAL -> "server-limit";

                case BUDGET -> "budget";
            };

            send(player, key);

            return;
        }

        var clip = evidence.clip();

        long seconds = clip.duration().toSeconds();

        plugin.getLogger().info(
                "[Clips] Saved " + saved.id()
                        + " | owner=" + owner
                        + " | duration=" + seconds + "s"
                        + " | events=" + clip.events().size()
                        + " | estimatedBytes=" + saved.estimatedBytes()
                        + " | pending=" + clip.pendingChunks()
                        + " | sessionMissed=" + clip.missedChunks()
        );

        send(
                player,
                "saved",
                "id",
                saved.id(),
                "seconds",
                seconds
        );

        if (clip.pendingChunks() > 0
                || clip.missedChunks() > 0) {

            send(
                    player,
                    "terrain",
                    "pending",
                    clip.pendingChunks(),
                    "missed",
                    clip.missedChunks()
            );
        }
    }

    // Handle unexpected processing errors.
    private void failed(
            UUID owner,
            RuntimeException ex
    ) {

        busy.remove(owner);

        plugin.getLogger().log(
                Level.SEVERE,
                "[Clips] Failed for " + owner,
                ex
        );

        send(
                plugin.getServer().getPlayer(owner),
                "error"
        );
    }

    // Send configurable messages.
    private boolean send(
            CommandSender sender,
            String key,
            Object... values
    ) {

        if (sender == null) {
            return true;
        }

        String text = messages.getString(key);

        if (text == null) {
            text = "&cMissing clip message " + key;
        }

        for (int i = 0; i < values.length; i += 2) {

            text = text.replace(
                    "{" + values[i] + "}",
                    String.valueOf(values[i + 1])
            );
        }

        sender.sendMessage(
                Msg.color(text)
        );

        return true;
    }

    // Command and clip ID tab completion.
    @Override
    public List<String> onTabComplete(
            CommandSender sender,
            Command command,
            String alias,
            String[] args
    ) {

        if (!(sender instanceof Player player)
                || clips == null
                || !player.hasPermission("staff.clip")) {

            return List.of();
        }

        // Suggest subcommands and common durations.
        if (args.length == 1) {

            return List.of(
                    "list",
                    "info",
                    "delete",
                    "10s",
                    "30s",
                    "1m",
                    "1m30s",
                    "2m"
            ).stream()

                    .filter(
                            s -> s.startsWith(
                                    args[0].toLowerCase(Locale.ROOT)
                            )
                    )

                    .toList();
        }

        // Suggest only clips belonging to this observer.
        if (args.length == 2
                && (args[0].equalsIgnoreCase("info")
                || args[0].equalsIgnoreCase("delete"))) {

            return clips.list(
                    player.getUniqueId()
            ).stream()

                    .map(row -> row.saved().id())

                    .filter(
                            id -> id.startsWith(
                                    args[1].toUpperCase(Locale.ROOT)
                            )
                    )

                    .toList();
        }

        return List.of();
    }
}

