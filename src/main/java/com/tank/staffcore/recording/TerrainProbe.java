package com.tank.staffcore.recording;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import com.github.retrooper.packetevents.PacketEvents;

public final class TerrainProbe {

    private final AtomicBoolean busy =
            new AtomicBoolean();

    public void start(Plugin plugin, Player player) {

        var loc = player.getLocation();

        var world = player.getWorld();

        int x = loc.getBlockX();

        int y = loc.getBlockY() - 1;

        int z = loc.getBlockZ();

        int cx = x >> 4;

        int cz = z >> 4;

        int min = world.getMinHeight();

        int max = world.getMaxHeight();

        if (y < min
                || y >= max
                || !world.isChunkLoaded(cx, cz)) {

            player.sendMessage(
                    "Stand on a block in a loaded chunk."
            );

            return;
        }

        if (!busy.compareAndSet(false, true)) {

            player.sendMessage(
                    "A terrain probe is already running."
            );

            return;
        }

        var log = plugin.getLogger();

        try {

            var id = world.getUID();

            String name = player.getName();

            // Use the server's block state mapping version.
            var version = PacketEvents.getAPI()
                    .getServerManager()
                    .getVersion()
                    .toClientVersion();

            String expected = world.getBlockAt(x, y, z)
                    .getBlockData()
                    .getAsString(false);

            long start = System.nanoTime();

            var snapshot = world.getChunkAt(cx, cz)
                    .getChunkSnapshot(
                            false,
                            false,
                            false
                    );

            long copyUs =
                    (System.nanoTime() - start) / 1000;

            Bukkit.getScheduler().runTaskAsynchronously(
                    plugin,
                    () -> {

                        try {

                            long before = System.nanoTime();

                            var result = InitialTerrainEncoder.encode(
                                    id,
                                    snapshot,
                                    min,
                                    max,
                                    version
                            );

                            long packUs =
                                    (System.nanoTime() - before) / 1000;

                            var chunk = result.chunk();

                            int stateId = chunk.stateAt(
                                    id,
                                    x,
                                    y,
                                    z
                            ).orElseThrow();

                            String actual =
                                    InitialTerrainEncoder.describe(
                                            version,
                                            stateId
                                    );

                            boolean match =
                                    InitialTerrainEncoder.normalize(expected)
                                            .equals(
                                                    InitialTerrainEncoder.normalize(
                                                            actual
                                                    )
                                            );

                            log.info(
                                    "[TerrainProbe] "
                                            + name
                                            + " chunk="
                                            + cx
                                            + ","
                                            + cz
                                            + " version="
                                            + version
                                            + " sections="
                                            + chunk.sections().size()
                                            + " states="
                                            + result.distinctStates()
                                            + " payloadBytes="
                                            + chunk.payloadBytes()
                                            + " copyUs="
                                            + copyUs
                                            + " packUs="
                                            + packUs
                                            + " globalId="
                                            + stateId
                                            + " below="
                                            + actual
                                            + " expected="
                                            + expected
                                            + " match="
                                            + match
                            );

                        } catch (RuntimeException e) {

                            log.log(
                                    Level.WARNING,
                                    "[TerrainProbe] Conversion failed",
                                    e
                            );

                        } finally {

                            busy.set(false);
                        }
                    }
            );

        } catch (RuntimeException e) {

            busy.set(false);

            log.log(
                    Level.WARNING,
                    "[TerrainProbe] Capture failed",
                    e
            );

            return;
        }

        player.sendMessage(
                "Global block state probe started. Check the console."
        );
    }
}