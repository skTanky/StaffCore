package com.tank.staffcore.recording;

import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.ToIntFunction;

import org.bukkit.ChunkSnapshot;

import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

public final class InitialTerrainEncoder {

    private InitialTerrainEncoder() {}

    public record Result(

            RecordedChunk chunk,

            int distinctStates

    ) {}

    // Convert a Bukkit chunk snapshot into global block IDs.
    public static Result encode(
            UUID world,
            ChunkSnapshot snapshot,
            int minY,
            int maxY,
            ClientVersion version
    ) {

        return encode(
                world,

                snapshot.getX(),

                snapshot.getZ(),

                minY,

                maxY,

                (x, y, z) ->
                        snapshot.getBlockData(x, y, z)
                                .getAsString(false),

                name ->
                        WrappedBlockState.getByString(
                                version,
                                name,
                                false
                        ).getGlobalId(),

                id -> describe(version, id)
        );
    }

    // Convert a global block ID back into its block state.
    public static String describe(
            ClientVersion version,
            int id
    ) {

        return WrappedBlockState.getByGlobalId(
                version,
                id,
                false
        ).toString();
    }

    static Result encode(
            UUID world,
            int cx,
            int cz,
            int minY,
            int maxY,
            TerrainSample.Reader reader,
            ToIntFunction<String> lookup,
            IntFunction<String> reverse
    ) {

        if (minY >= maxY
                || minY % 16 != 0
                || maxY % 16 != 0) {

            throw new IllegalArgumentException(
                    "Expected whole sections"
            );
        }

        // Cache conversions for repeated block states.
        var cache = new HashMap<String, Integer>();

        var sections = new HashMap<Integer, BlockSection>();

        int[] ids = new int[BlockSection.VOLUME];

        for (int base = minY; base < maxY; base += 16) {

            for (int n = 0; n < ids.length; n++) {

                String name = reader.read(
                        n & 15,
                        base + (n >> 8),
                        (n >> 4) & 15
                );

                Integer id = cache.get(name);

                if (id == null) {

                    String key = normalize(name);

                    id = lookup.applyAsInt(key);

                    // Validate the conversion by reversing it.
                    String decoded = id < 0
                            ? null
                            : reverse.apply(id);

                    if (decoded == null
                            || !key.equals(normalize(decoded))) {

                        throw new IllegalStateException(
                                "Unmapped state "
                                        + name
                                        + " -> "
                                        + id
                                        + " -> "
                                        + decoded
                        );
                    }

                    cache.put(name, id);
                }

                ids[n] = id;
            }

            sections.put(
                    base / 16,
                    new BlockSection(ids)
            );
        }

        return new Result(
                new RecordedChunk(
                        world,
                        cx,
                        cz,
                        sections
                ),
                cache.size()
        );
    }

    // Normalize namespaces and property ordering.
    static String normalize(String name) {

        if (name.startsWith("minecraft:")) {

            name = name.substring(10);
        }

        int start = name.indexOf('[');

        if (start < 0) {

            return name;
        }

        if (!name.endsWith("]")) {

            throw new IllegalArgumentException(name);
        }

        String type = name.substring(
                0,
                start
        );

        String properties = name.substring(
                start + 1,
                name.length() - 1
        );

        if (properties.isEmpty()) {

            return type;
        }

        String[] parts = properties.split(",");

        Arrays.sort(parts);

        return type
                + "["
                + String.join(",", parts)
                + "]";
    }
}