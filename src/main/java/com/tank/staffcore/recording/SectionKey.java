package com.tank.staffcore.recording;

import java.util.Objects;
import java.util.UUID;

public record SectionKey(

        UUID worldId,

        int x,

        int y,

        int z

) {

    public SectionKey {

        Objects.requireNonNull(worldId);
    }

    // convert absolute block coordinates into section coordinates
    public static SectionKey fromBlock(
            UUID world,
            int x,
            int y,
            int z
    ) {

        return new SectionKey(

                world,

                Math.floorDiv(x, 16),

                Math.floorDiv(y, 16),

                Math.floorDiv(z, 16)
        );
    }

    // convert an absolute coordinate into a local coordinate
    public static int local(int coordinate) {

        return Math.floorMod(
                coordinate,
                16
        );
    }
}