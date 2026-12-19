package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.*;
import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Column;
import com.tank.staffcore.recording.ChunkView.Key;
import com.tank.staffcore.recording.ChunkView.Snapshot;

public final class ScrecTerrainSnapshot {

    private ScrecTerrainSnapshot() {}

    // ASCII identifier for terrain snapshot version 1.
    private static final int TRN1 = 0x54524E31;

    // Defensive recording limits.
    private static final int MAX_CHUNKS = 4096;

    private static final int MAX_CHANGES = 250_000;

    private static final long MAX_PAYLOAD =
            64L * 1024 * 1024;

    // Consistent chunk ordering.
    private static final Comparator<Key> KEYS =
            Comparator.comparingInt(Key::x)
                    .thenComparingInt(Key::z);

    // Consistent block ordering.
    private static final Comparator<Block> BLOCKS =
            Comparator.comparingInt(Block::y)
                    .thenComparingInt(Block::z)
                    .thenComparingInt(Block::x);

    // Serialize the starting terrain snapshot.
    public static void write(
            DataOutput out,
            UUID world,
            Snapshot snapshot
    ) throws IOException {

        check(
                snapshot.worldId().equals(world),
                "Wrong snapshot world"
        );

        check(
                snapshot.chunks().size() <= MAX_CHUNKS,
                "Too many chunks"
        );

        // Write snapshot identifier.
        out.writeInt(TRN1);

        // Write world UUID.
        out.writeLong(world.getMostSignificantBits());

        out.writeLong(world.getLeastSignificantBits());

        // Write recorded chunk count.
        out.writeInt(snapshot.chunks().size());

        long remaining = MAX_PAYLOAD;

        int changesLeft = MAX_CHANGES;

        // Sort chunks for consistent binary output.
        var keys = new ArrayList<>(
                snapshot.chunks().keySet()
        );

        keys.sort(KEYS);

        for (var key : keys) {

            var column = snapshot.chunks().get(key);

            var chunk = column.base();

            // Verify the chunk matches its snapshot key.
            check(
                    chunk != null
                            && key.x() == chunk.chunkX()
                            && key.z() == chunk.chunkZ(),
                    "Chunk key mismatch"
            );

            // Check cumulative compressed terrain size.
            remaining -= chunk.payloadBytes();

            check(
                    remaining >= 0,
                    "Terrain payload too large"
            );

            // Write the original compressed chunk.
            ScrecChunk.write(
                    out,
                    world,
                    chunk
            );

            // Write changes applied before the clip began.
            int count = column.changes().size();

            check(
                    count <= changesLeft,
                    "Too many changes"
            );

            changesLeft -= count;

            out.writeInt(count);

            // Sort changed blocks.
            var blocks = new ArrayList<>(
                    column.changes().keySet()
            );

            blocks.sort(BLOCKS);

            for (var block : blocks) {

                check(
                        block.key().equals(key),
                        "Change outside chunk"
                );

                int state = column.changes().get(block);

                check(
                        state >= 0,
                        "Negative state"
                );

                // Store the absolute Y coordinate.
                out.writeInt(block.y());

                // Pack local X and Z into one byte.
                out.writeByte(
                        ((block.z() & 15) << 4)
                                | (block.x() & 15)
                );

                // Store the updated block state.
                out.writeInt(state);
            }
        }
    }

    // Deserialize a starting terrain snapshot.
    public static Snapshot read(
            DataInput in,
            UUID world
    ) throws IOException {

        // Verify snapshot identifier.
        check(
                in.readInt() == TRN1,
                "Missing TRN1"
        );

        // Read world UUID.
        var id = new UUID(
                in.readLong(),
                in.readLong()
        );

        check(
                id.equals(world),
                "Wrong snapshot world"
        );

        // Read and validate chunk count.
        int count = in.readInt();

        check(
                count >= 0 && count <= MAX_CHUNKS,
                "Bad chunk count"
        );

        long remaining = MAX_PAYLOAD;

        int changesLeft = MAX_CHANGES;

        var chunks = new HashMap<Key, Column>();

        Key lastKey = null;

        for (int i = 0; i < count; i++) {

            // Restore the original chunk.
            var chunk = ScrecChunk.read(
                    in,
                    world
            );

            remaining -= chunk.payloadBytes();

            check(
                    remaining >= 0,
                    "Terrain payload too large"
            );

            var key = new Key(
                    chunk.chunkX(),
                    chunk.chunkZ()
            );

            // Prevent duplicate or incorrectly ordered chunks.
            check(
                    lastKey == null
                            || KEYS.compare(lastKey, key) < 0,
                    "Duplicate or unordered chunk"
            );

            lastKey = key;

            // Read the number of existing block changes.
            int n = in.readInt();

            check(
                    n >= 0 && n <= changesLeft,
                    "Bad change count"
            );

            changesLeft -= n;

            var changes = new HashMap<Block, Integer>();

            Block last = null;

            for (int j = 0; j < n; j++) {

                int y = in.readInt();

                int local = in.readUnsignedByte();

                int state = in.readInt();

                check(
                        state >= 0,
                        "Negative state"
                );

                // Reconstruct absolute block coordinates.
                var block = new Block(

                        key.x() * 16 + (local & 15),

                        y,

                        key.z() * 16 + (local >>> 4)
                );

                // Reject duplicate or unordered changes.
                check(
                        last == null
                                || BLOCKS.compare(last, block) < 0,
                        "Duplicate or unordered change"
                );

                last = block;

                changes.put(
                        block,
                        state
                );
            }

            // Reconstruct the chunk and its changes.
            chunks.put(
                    key,
                    new Column(
                            chunk,
                            changes
                    )
            );
        }

        // Return an independent immutable snapshot.
        return new Snapshot(
                world,
                chunks
        );
    }

    // Binary data validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}