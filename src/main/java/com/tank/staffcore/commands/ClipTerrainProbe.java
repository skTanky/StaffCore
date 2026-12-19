package com.tank.staffcore.commands;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.tank.staffcore.recording.BlockBatch;
import com.tank.staffcore.recording.ChunkView;
import com.tank.staffcore.recording.ClipManager;
import com.tank.staffcore.recording.RecordedChunk;
import com.tank.staffcore.recording.ScrecBlocks;
import com.tank.staffcore.recording.ScrecChunk;
import com.tank.staffcore.recording.ScrecChunkEvents;
import com.tank.staffcore.recording.ScrecExport;
import com.tank.staffcore.recording.ScrecHeader;
import com.tank.staffcore.recording.ScrecMappedTerrain;
import com.tank.staffcore.recording.ScrecTerrainSnapshot;
import com.tank.staffcore.recording.ServerTerrainWriter;
import com.tank.staffcore.recording.TerrainBaseline;

public final class ClipTerrainProbe {

    private ClipTerrainProbe() {}

    // Only allow one terrain test at a time.
    private static final AtomicBoolean BUSY =
            new AtomicBoolean();

    public static boolean run(
            JavaPlugin plugin,
            ClipManager clips,
            Player player,
            String[] args
    ) {

        // Restrict this development command.
        if (!plugin.getConfig().getBoolean("recording.debug")
                || !player.isOp()) {

            player.sendMessage(
                    "Terrain test requires OP and recording.debug."
            );

            return true;
        }

        if (args.length != 2) {

            player.sendMessage(
                    "Use /clip terrain <id>"
            );

            return true;
        }

        var owner = player.getUniqueId();

        // Retrieve an owned recording.
        var saved = clips.find(
                owner,
                args[1]
        ).orElse(null);

        if (saved == null) {

            player.sendMessage(
                    "Clip unavailable. Check /clip list."
            );

            return true;
        }

        var scheduler = plugin.getServer().getScheduler();

        var log = plugin.getLogger();

        if (!BUSY.compareAndSet(false, true)) {

            player.sendMessage(
                    "A terrain test is already running."
            );

            return true;
        }

        try {

            scheduler.runTaskAsynchronously(plugin, () -> {

                String result;

                try {

                    result = test(saved);

                    log.info(
                            "[TerrainCheck] "
                                    + saved.id()
                                    + " "
                                    + result
                    );

                } catch (Exception | LinkageError ex) {

                    result = "FAIL - check the server log";

                    log.log(
                            Level.SEVERE,
                            "[TerrainCheck] "
                                    + saved.id()
                                    + " FAIL",
                            ex
                    );

                } finally {

                    BUSY.set(false);
                }

                String message =
                        "[TerrainCheck] "
                                + saved.id()
                                + " "
                                + result;

                // Return to the main thread for player messages.
                if (plugin.isEnabled()) {

                    scheduler.runTask(plugin, () -> {

                        var online = plugin.getServer()
                                .getPlayer(owner);

                        if (online != null) {

                            online.sendMessage(message);
                        }
                    });
                }
            });

            player.sendMessage(
                    "Testing terrain for "
                            + saved.id()
                            + "..."
            );

        } catch (RuntimeException ex) {

            BUSY.set(false);

            log.log(
                    Level.SEVERE,
                    "[TerrainCheck] Could not schedule test",
                    ex
            );

            player.sendMessage(
                    "Could not start terrain test."
            );
        }

        return true;
    }

    // Perform the complete terrain round-trip test.
    private static String test(
            ClipManager.Saved saved
    ) throws Exception {

        var clip = saved.evidence().clip();

        var header = ScrecExport.header(
                saved,
                Instant.now()
        );

        var version = PacketEvents.getAPI()
                .getServerManager()
                .getVersion()
                .toClientVersion();

        // Create a temporary recording file.
        var file = Files.createTempFile(
                "staffcore-terrain-",
                ".tmp"
        );

        try {

            long start = System.nanoTime();

            // Serialize the actual recording.
            try (var out = new DataOutputStream(
                    new BufferedOutputStream(
                            Files.newOutputStream(file)
                    )
            )) {

                header.write(out);

                ServerTerrainWriter.write(
                        out,
                        header,
                        clip
                );
            }

            long written = System.nanoTime();

            ScrecMappedTerrain.Replay replay;

            // Deserialize the recording.
            try (var in = new DataInputStream(
                    new BufferedInputStream(
                            Files.newInputStream(file)
                    )
            )) {

                var decoded = ScrecHeader.read(in);

                check(
                        header.equals(decoded),
                        "Header mismatch"
                );

                replay = ScrecMappedTerrain.read(
                        in,
                        decoded
                );

                check(
                        in.read() == -1,
                        "Trailing bytes"
                );
            }

            long read = System.nanoTime();

            // Verify source protocol.
            check(
                    replay.protocol() == version.getProtocolVersion(),
                    "Wrong protocol"
            );

            // Reverse every block-state mapping.
            for (var entry : replay.states().entrySet()) {

                String name = entry.getValue();

                var state = WrappedBlockState.getByString(
                        version,
                        name,
                        false
                );

                check(
                        state.getGlobalId() == entry.getKey(),
                        "Mapping mismatch: " + entry
                );

                check(
                        entry.getKey() != 0
                                || name.equals("minecraft:air"),
                        "Invalid air mapping"
                );
            }

            var terrain = replay.terrain();

            // Verify the complete starting terrain snapshot.
            check(
                    Arrays.equals(
                            hash(clip.terrain()),
                            hash(terrain.start())
                    ),
                    "Start mismatch"
            );

            // Verify the complete final terrain snapshot.
            check(
                    Arrays.equals(
                            hash(
                                    clip.terrainAt(
                                            clip.duration()
                                    )
                            ),
                            hash(
                                    terrain.at(
                                            clip.duration()
                                    )
                            )
                    ),
                    "End mismatch"
            );

            int blocks = 0;

            int batches = 0;

            int loads = 0;

            int unloads = 0;

            // Compare individual recorded terrain events.
            for (var item : terrain.items()) {

                var original = clip.events().get(
                        item.index()
                );

                check(
                        original.timestampNanos() == item.nanos(),
                        "Timestamp mismatch"
                );

                if (item.data() instanceof TerrainBaseline.Load load) {

                    loads++;

                    check(
                            original.data() instanceof TerrainBaseline.Load old
                                    && Arrays.equals(
                                            hash(old.chunk()),
                                            hash(load.chunk())
                                    ),
                            "Load mismatch"
                    );

                } else {

                    check(
                            item.data().equals(original.data()),
                            "Event mismatch at " + item.index()
                    );

                    if (item.data() instanceof ChunkView.Change) {

                        blocks++;
                    }

                    if (item.data() instanceof BlockBatch) {

                        batches++;
                    }

                    if (item.data() instanceof TerrainBaseline.Unload) {

                        unloads++;
                    }
                }
            }

            // Verify that no terrain events were lost.
            check(
                    terrain.items().size()
                            == ScrecBlocks.extract(clip).size()
                            + ScrecChunkEvents.extract(clip).size(),
                    "Event count mismatch"
            );

            // Empty terrain should not count as a successful test.
            String status = replay.states().isEmpty()
                    ? "EMPTY"
                    : "PASS";

            return status

                    + " protocol="
                    + replay.protocol()

                    + " chunks="
                    + terrain.start().chunks().size()

                    + " states="
                    + replay.states().size()

                    + " singles="
                    + blocks

                    + " batches="
                    + batches

                    + " loads="
                    + loads

                    + " unloads="
                    + unloads

                    + " pending="
                    + header.pendingChunks()

                    + " missed="
                    + header.sessionMissed()

                    + " bytes="
                    + Files.size(file)

                    + " writeMs="
                    + (written - start) / 1_000_000

                    + " readMs="
                    + (read - written) / 1_000_000;

        } finally {

            // Remove temporary recording data.
            Files.deleteIfExists(file);
        }
    }

    // Compare terrain using SHA-256 fingerprints.
    private static byte[] hash(
            Object value
    ) throws Exception {

        var digest = MessageDigest.getInstance(
                "SHA-256"
        );

        try (var out = new DataOutputStream(
                new DigestOutputStream(
                        OutputStream.nullOutputStream(),
                        digest
                )
        )) {

            if (value instanceof RecordedChunk c) {

                ScrecChunk.write(
                        out,
                        c.worldId(),
                        c
                );

            } else {

                var snapshot = (ChunkView.Snapshot) value;

                ScrecTerrainSnapshot.write(
                        out,
                        snapshot.worldId(),
                        snapshot
                );
            }
        }

        return digest.digest();
    }

    // Shared validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}