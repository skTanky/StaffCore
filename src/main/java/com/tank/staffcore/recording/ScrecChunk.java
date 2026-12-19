package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.HashMap;
import java.util.TreeMap;
import java.util.UUID;

public final class ScrecChunk {

    private ScrecChunk() {}

    // ASCII identifier for chunk format version 1.
    private static final int CHK1 = 0x43484B31;

    // Defensive limit for custom world heights.
    private static final int MAX_SECTIONS = 256;

    // Serialize a complete recorded chunk.
    public static void write(
            DataOutput out,
            UUID world,
            RecordedChunk chunk
    ) throws IOException {

        // Verify the chunk belongs to the recording world.
        if (!chunk.worldId().equals(world)) {

            throw new IOException(
                    "Wrong world"
            );
        }

        // Validate section count and coordinates.
        checkCount(chunk.sections().size());

        checkCoordinate(chunk.chunkX());

        checkCoordinate(chunk.chunkZ());

        for (int y : chunk.sections().keySet()) {

            checkCoordinate(y);
        }

        // Write chunk identifier.
        out.writeInt(CHK1);

        // Write world UUID.
        out.writeLong(world.getMostSignificantBits());

        out.writeLong(world.getLeastSignificantBits());

        // Write chunk coordinates.
        out.writeInt(chunk.chunkX());

        out.writeInt(chunk.chunkZ());

        // Write number of recorded sections.
        out.writeShort(chunk.sections().size());

        // Sort sections from bottom to top.
        var sorted = new TreeMap<>(
                chunk.sections()
        );

        // Write each section using existing compression.
        for (var entry : sorted.entrySet()) {

            out.writeInt(entry.getKey());

            entry.getValue().writePacked(out);
        }
    }

    // Deserialize a complete recorded chunk.
    public static RecordedChunk read(
            DataInput in,
            UUID world
    ) throws IOException {

        // Verify chunk identifier.
        if (in.readInt() != CHK1) {

            throw new IOException(
                    "Missing CHK1"
            );
        }

        // Read world UUID.
        var id = new UUID(
                in.readLong(),
                in.readLong()
        );

        if (!id.equals(world)) {

            throw new IOException(
                    "Wrong world"
            );
        }

        // Read chunk coordinates.
        int x = in.readInt();

        int z = in.readInt();

        checkCoordinate(x);

        checkCoordinate(z);

        // Read section count.
        int count = in.readUnsignedShort();

        checkCount(count);

        var sections = new HashMap<Integer, BlockSection>();

        int previous = Integer.MIN_VALUE;

        // Read sections in ascending Y order.
        for (int i = 0; i < count; i++) {

            int y = in.readInt();

            checkCoordinate(y);

            // Reject duplicate or incorrectly ordered sections.
            if (y <= previous) {

                throw new IOException(
                        "Duplicate or unordered section"
                );
            }

            sections.put(
                    y,
                    BlockSection.readPacked(in)
            );

            previous = y;
        }

        // Reconstruct the original chunk.
        return new RecordedChunk(
                id,
                x,
                z,
                sections
        );
    }

    // Prevent excessive section allocations.
    private static void checkCount(
            int count
    ) throws IOException {

        if (count > MAX_SECTIONS) {

            throw new IOException(
                    "Too many sections"
            );
        }
    }

    // Ensure absolute block coordinates cannot overflow.
    private static void checkCoordinate(
            int value
    ) throws IOException {

        if (value < (Integer.MIN_VALUE >> 4)
                || value > (Integer.MAX_VALUE >> 4)) {

            throw new IOException(
                    "Section coordinate out of range"
            );
        }
    }
}