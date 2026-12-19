package com.tank.staffcore.recording;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.entity.Player;

import com.tank.staffcore.recording.ChunkView.Key;

public final class InitialTerrainPlan {

    private final UUID world;

    private final LinkedHashSet<Key> remaining =
            new LinkedHashSet<>();

    private final int total;

    // Run on the server thread when recording begins.
    public static InitialTerrainPlan capture(Player player) {

        var loc = player.getLocation();

        return new InitialTerrainPlan(
                player.getWorld().getUID(),
                loc.getBlockX(),
                loc.getBlockZ(),
                player.getSentChunkKeys()
        );
    }

    InitialTerrainPlan(
            UUID world,
            int blockX,
            int blockZ,
            Collection<Long> sent
    ) {

        this.world = Objects.requireNonNull(world);

        // Convert the observer's block coordinates
        // into chunk coordinates.
        int cx = Math.floorDiv(blockX, 16);

        int cz = Math.floorDiv(blockZ, 16);

        // Sort by squared distance from the observer.
        var nearest = Comparator.comparingLong(
                (Key key) -> {

                    long dx = (long) key.x() - cx;

                    long dz = (long) key.z() - cz;

                    return dx * dx + dz * dz;
                }

        ).thenComparingInt(
                Key::x

        ).thenComparingInt(
                Key::z
        );

        // Decode Paper's packed chunk coordinates
        // and build the priority queue.
        sent.stream()
                .mapToLong(Long::longValue)
                .mapToObj(bits ->
                        new Key(
                                (int) bits,
                                (int) (bits >>> 32)
                        )
                )
                .sorted(nearest)
                .forEachOrdered(remaining::add);

        total = remaining.size();
    }

    // Inspect the next chunk without removing it.
    public synchronized Key peek() {

        return remaining.isEmpty()
                ? null
                : remaining.getFirst();
    }

    // Claim a chunk immediately before reserving
    // its position in the recording buffer.
    public synchronized boolean claim(
            UUID currentWorld,
            Key key
    ) {

        return world.equals(currentWorld)
                && remaining.remove(key);
    }

    // A newer full chunk packet or unload
    // supersedes the queued initial snapshot.
    public synchronized boolean supersede(
            UUID packetWorld,
            int x,
            int z
    ) {

        return world.equals(packetWorld)
                && remaining.remove(
                        new Key(x, z)
                );
    }

    // Clear outstanding work when recording stops.
    public synchronized void clear() {

        remaining.clear();
    }

    // Original number of chunks requiring capture.
    public int total() {

        return total;
    }

    // Remaining chunks awaiting capture.
    public synchronized int remaining() {

        return remaining.size();
    }
}