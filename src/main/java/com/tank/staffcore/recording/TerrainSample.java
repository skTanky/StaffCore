package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

public record TerrainSample(
        RecordedChunk chunk,
        List<String> palette
) {
    public TerrainSample {
        palette = List.copyOf(palette);
    }

    @FunctionalInterface
    public interface Reader {

        String read(
                int localX,
                int worldY,
                int localZ
        );
    }

    public static TerrainSample capture(
            UUID world,
            int cx,
            int cz,
            int minY,
            int maxY,
            Reader reader
    ) {
        if (minY >= maxY
                || minY % 16 != 0
                || maxY % 16 != 0) {

            throw new IllegalArgumentException(
                    "Expected whole sections"
            );
        }

        var ids = new HashMap<String, Integer>();

        var names = new ArrayList<String>();

        var sections = new HashMap<Integer, BlockSection>();

        var states = new int[BlockSection.VOLUME];

        for (int base = minY; base < maxY; base += 16) {

            for (int y = 0; y < 16; y++) {

                for (int z = 0; z < 16; z++) {

                    for (int x = 0; x < 16; x++) {

                        String name = reader.read(
                                x,
                                base + y,
                                z
                        );

                        Integer id = ids.get(name);

                        if (id == null) {

                            id = names.size();

                            ids.put(name, id);

                            names.add(name);
                        }

                        states[BlockSection.index(x, y, z)] = id;
                    }
                }
            }

            sections.put(
                    base / 16,
                    new BlockSection(states)
            );
        }

        return new TerrainSample(
                new RecordedChunk(
                        world,
                        cx,
                        cz,
                        sections
                ),
                names
        );
    }

    public String blockAt(int x, int y, int z) {

        int id = chunk.stateAt(
                chunk.worldId(),
                x,
                y,
                z
        ).orElseThrow();

        return palette.get(id);
    }
}