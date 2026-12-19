package com.tank.staffcore.recording;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.UUID;

public record RecordedChunk(
        UUID worldId,
        int chunkX,
        int chunkZ,
        Map<Integer, BlockSection> sections
) {
    public RecordedChunk {
        Objects.requireNonNull(worldId);
        sections = Map.copyOf(sections);
    }

    public OptionalInt stateAt(UUID world, int x, int y, int z) {
        var key = SectionKey.fromBlock(world, x, y, z);
        if (!contains(key)) return OptionalInt.empty();

        var section = sections.get(key.y());
        if (section == null) return OptionalInt.empty();

        return OptionalInt.of(section.stateAt(
                SectionKey.local(x),
                SectionKey.local(y),
                SectionKey.local(z)
        ));
    }

    public RecordedChunk withSection(SectionKey key, BlockSection replacement) {
        if (!contains(key)) {
            throw new IllegalArgumentException("Section belongs to another chunk or world");
        }
        Objects.requireNonNull(replacement);
        if (sections.get(key.y()) == replacement) return this;

        var updated = new HashMap<>(sections);
        updated.put(key.y(), replacement);
        return new RecordedChunk(worldId, chunkX, chunkZ, updated);
    }

    private boolean contains(SectionKey key) {
        return worldId.equals(key.worldId()) && chunkX == key.x() && chunkZ == key.z();
    }

    public long payloadBytes() {
        long total = 0;
        for (var section : sections.values()) {
            total += section.payloadBytes();
        }
        return total;
    }
}