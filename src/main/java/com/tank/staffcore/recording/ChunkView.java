package com.tank.staffcore.recording;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

public final class ChunkView {

    public record Key(int x, int z) {}

    public record Block(int x, int y, int z) {

        Key key() {

            return new Key(
                    Math.floorDiv(x, 16),
                    Math.floorDiv(z, 16)
            );
        }
    }

    public record Change(
            UUID worldId,
            Block block,
            int stateId
    ) implements RecordingEvent {

        public Change {

            Objects.requireNonNull(worldId);

            Objects.requireNonNull(block);

            if (stateId < 0) {

                throw new IllegalArgumentException(
                        "Negative state ID"
                );
            }
        }
    }

    public enum Result {

        APPLIED,
        PENDING,
        UNKNOWN_CHUNK,
        WRONG_WORLD
    }

    public static final class Load {

        private final Key key;

        private Load(Key key) {

            this.key = key;
        }
    }

    public record Column(
            RecordedChunk base,
            Map<Block, Integer> changes
    ) {

        public Column {

            changes = Map.copyOf(changes);
        }
    }

    public record Snapshot(
            UUID worldId,
            Map<Key, Column> chunks
    ) {

        public Snapshot {

            Objects.requireNonNull(worldId);

            chunks = Map.copyOf(chunks);
        }

        public OptionalInt stateAt(
                int x,
                int y,
                int z
        ) {

            var block = new Block(x, y, z);

            var column = chunks.get(block.key());

            if (column == null) {

                return OptionalInt.empty();
            }

            // Check for a more recent block change.
            var changed = column.changes().get(block);

            if (changed != null) {

                return OptionalInt.of(changed);
            }

            // Otherwise use the original compressed terrain.
            return column.base().stateAt(
                    worldId,
                    x,
                    y,
                    z
            );
        }
    }

    private final UUID worldId;

    private final Map<Key, RecordedChunk> chunks =
            new HashMap<>();

    private final Map<Key, Load> pending =
            new HashMap<>();

    private final Map<Key, Map<Block, Integer>> changes =
            new HashMap<>();

    public ChunkView(UUID worldId) {

        this.worldId = Objects.requireNonNull(worldId);
    }

    public synchronized Load beginLoad(
            int chunkX,
            int chunkZ
    ) {

        var key = new Key(chunkX, chunkZ);

        var load = new Load(key);

        pending.put(key, load);

        chunks.remove(key);

        changes.remove(key);

        return load;
    }

    public synchronized Result apply(Change change) {

        if (!worldId.equals(change.worldId())) {

            return Result.WRONG_WORLD;
        }

        var block = change.block();

        var key = block.key();

        boolean loading = pending.containsKey(key);

        if (!loading && !chunks.containsKey(key)) {

            return Result.UNKNOWN_CHUNK;
        }

        changes.computeIfAbsent(
                key,
                ignored -> new HashMap<>()
        ).put(
                block,
                change.stateId()
        );

        return loading
                ? Result.PENDING
                : Result.APPLIED;
    }

    public synchronized boolean finishLoad(
            Load load,
            RecordedChunk chunk
    ) {

        var key = load.key;

        if (pending.get(key) != load) {

            return false;
        }

        if (!worldId.equals(chunk.worldId())
                || key.x() != chunk.chunkX()
                || key.z() != chunk.chunkZ()) {

            throw new IllegalArgumentException(
                    "Wrong world or chunk coordinates"
            );
        }

        pending.remove(key);

        chunks.put(key, chunk);

        return true;
    }

    public synchronized boolean cancelLoad(Load load) {

        if (!pending.remove(load.key, load)) {

            return false;
        }

        changes.remove(load.key);

        return true;
    }

    public synchronized boolean unload(
            int chunkX,
            int chunkZ
    ) {

        var key = new Key(chunkX, chunkZ);

        var loading = pending.remove(key);

        var loaded = chunks.remove(key);

        changes.remove(key);

        return loading != null || loaded != null;
    }

    public synchronized Snapshot snapshot() {

        var copy = new HashMap<Key, Column>();

        chunks.forEach((key, chunk) ->
                copy.put(
                        key,
                        new Column(
                                chunk,
                                changes.getOrDefault(
                                        key,
                                        Map.of()
                                )
                        )
                )
        );

        return new Snapshot(
                worldId,
                copy
        );
    }

    public synchronized void clear() {

        pending.clear();

        chunks.clear();

        changes.clear();
    }
}