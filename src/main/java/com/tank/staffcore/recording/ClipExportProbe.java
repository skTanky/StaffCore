package com.tank.staffcore.recording;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ClipExportProbe {
    private ClipExportProbe() {}

    private static final AtomicBoolean BUSY = new AtomicBoolean();

    public static boolean run(JavaPlugin plugin, ClipManager clips, Player player, String[] args) {
        if (!player.isOp() || !plugin.getConfig().getBoolean("recording.debug")) {
            player.sendMessage("Export requires OP and recording.debug.");
            return true;
        }

        if (args.length != 2) {
            player.sendMessage("Use /clip export <id>");
            return true;
        }

        var owner = player.getUniqueId();
        var saved = clips.find(owner, args[1]).orElse(null);

        if (saved == null) {
            player.sendMessage("Clip unavailable. Check /clip list.");
            return true;
        }

        var dir = plugin.getDataFolder().toPath().resolve("exports");
        var scheduler = plugin.getServer().getScheduler();
        var log = plugin.getLogger();

        if (!BUSY.compareAndSet(false, true)) {
            player.sendMessage("Another export is running.");
            return true;
        }

        try {
            scheduler.runTaskAsynchronously(plugin, () -> {
                String reply;

                try {
                    String result = export(dir, saved, ScrecArchive::write);

                    log.info("[ClipExport] PASS " + result);

                    reply = "Verified exports/" + saved.id() + ".screc";

                } catch (FileAlreadyExistsException ex) {
                    reply = "Export already exists. Existing file kept.";

                } catch (Exception | LinkageError ex) {
                    log.log(
                            Level.SEVERE,
                            "[ClipExport] FAIL " + saved.id(),
                            ex
                    );

                    reply = "Export failed. Check the server log.";

                } finally {
                    BUSY.set(false);
                }

                String message = reply;

                if (plugin.isEnabled()) {
                    scheduler.runTask(plugin, () -> {
                        var online = plugin.getServer().getPlayer(owner);

                        if (online != null) {
                            online.sendMessage(message);
                        }
                    });
                }
            });

        } catch (RuntimeException ex) {
            BUSY.set(false);

            log.log(
                    Level.SEVERE,
                    "[ClipExport] Scheduling failed",
                    ex
            );

            player.sendMessage("Could not start export.");
            return true;
        }

        player.sendMessage("Exporting " + saved.id() + "...");
        return true;
    }

    @FunctionalInterface
    interface Writer {
        ScrecArchive.Stats write(
                Path path,
                ClipManager.Saved saved,
                Instant time
        ) throws IOException;
    }

    static String export(
            Path dir,
            ClipManager.Saved saved,
            Writer writer
    ) throws Exception {

        if (!saved.id().matches("CLIP-[0-9A-F]{12}")) {
            throw new IOException("Invalid clip ID");
        }

        Files.createDirectories(dir);

        Path target = dir.resolve(saved.id() + ".screc");

        if (Files.exists(target)) {
            throw new FileAlreadyExistsException(target.toString());
        }

        Path staging = Files.createTempDirectory(dir, ".writing-");
        Path temp = staging.resolve("clip.part");

        try {
            Instant time = Instant.now();

            long start = System.nanoTime();

            var stats = writer.write(temp, saved, time);

            long written = System.nanoTime();

            var replay = ScrecArchive.read(temp);

            long read = System.nanoTime();

            if (!replay.header().equals(ScrecExport.header(saved, time))
                    || stats.fileBytes() != Files.size(temp)) {
                throw new IOException("Header or file size mismatch");
            }

            var restored = new ClipManager.Saved(
                    saved.id(),
                    replay.evidence(),
                    saved.estimatedBytes()
            );

            if (!Arrays.equals(
                    hash(saved, time, replay),
                    hash(restored, time, replay)
            )) {
                throw new IOException(
                        "Reconstructed recording differs from original"
                );
            }

            long verified = System.nanoTime();

            var h = replay.header();

            String result = String.format(
                    Locale.ROOT,
                    "%s duration=%.2fs events=%d states=%d pending=%d missed=%d "
                        + "raw=%d file=%d saved=%.1f%% writeMs=%d readMs=%d verifyMs=%d",
                    saved.id(),
                    h.durationNanos() / 1e9,
                    h.eventCount(),
                    replay.states().size(),
                    h.pendingChunks(),
                    h.sessionMissed(),
                    stats.rawBytes(),
                    stats.fileBytes(),
                    100.0 * (1.0 - (double) stats.fileBytes() / stats.rawBytes()),
                    (written - start) / 1_000_000,
                    (read - written) / 1_000_000,
                    (verified - read) / 1_000_000
            );

            Files.move(temp, target);

            return result;

        } finally {
            Files.deleteIfExists(temp);
            Files.deleteIfExists(staging);
        }
    }

    // re-encode both recordings using the same timestamp and block dictionary
    private static byte[] hash(
            ClipManager.Saved saved,
            Instant time,
            ScrecFile.Replay replay
    ) throws Exception {

        var digest = MessageDigest.getInstance("SHA-256");

        try (var out = new BufferedOutputStream(
                new DigestOutputStream(
                        OutputStream.nullOutputStream(),
                        digest
                ),
                65536
        )) {
            ScrecFile.write(
                    out,
                    saved,
                    time,
                    (stream, header, clip) ->
                            ScrecMappedTerrain.write(
                                    stream,
                                    header,
                                    clip,
                                    replay.protocol(),
                                    replay.states()::get
                            )
            );
        }

        return digest.digest();
    }
}
