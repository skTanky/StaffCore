package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.tank.staffcore.recording.TerrainBaseline.Load;
import com.tank.staffcore.recording.TerrainBaseline.Unload;

public final class ScrecChunkEvents {

    private ScrecChunkEvents() {}

    // ASCII identifier for chunk events version 1.
    private static final int CEV1 = 0x43455631;

    // Defensive recording limits.
    private static final int MAX_BYTES =
            64 * 1024 * 1024;

    private static final int MAX_SECTIONS = 131_072;

    private static final int MAX_CHUNK =
            6 * 1024 * 1024;

    // One recorded chunk load or unload.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract chunk events from the original recording.
    public static List<Item> extract(
            RecordingClip clip
    ) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof Load
                    || e instanceof Unload) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                e
                        )
                );
            }

            // Preserve the original recording index.
            index++;
        }

        return List.copyOf(items);
    }

    // Serialize chunk loading and unloading events.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        items = List.copyOf(items);

        // Write section identifier.
        out.writeInt(CEV1);

        // Write event count.
        out.writeInt(items.size());

        int bytesLeft = MAX_BYTES;

        int sectionsLeft = MAX_SECTIONS;

        Item prev = null;

        for (var item : items) {

            // Validate event ordering.
            order(
                    h,
                    prev,
                    item.index(),
                    item.nanos()
            );

            prev = item;

            // Original recording event index.
            out.writeInt(item.index());

            // Clip-relative timestamp.
            out.writeLong(item.nanos());

            if (item.data() instanceof Load load) {

                var chunk = load.chunk();

                // Track cumulative section count.
                sectionsLeft -= chunk.sections().size();

                check(
                        sectionsLeft >= 0,
                        "Too many sections"
                );

                // CHK1 header, section coordinates,
                // palette counts and compressed block data.
                long length =
                        30L
                                + 6L * chunk.sections().size()
                                + chunk.payloadBytes();

                check(
                        length <= MAX_CHUNK
                                && length <= bytesLeft,
                        "Chunk byte limit"
                );

                bytesLeft -= (int) length;

                // Positive length indicates a chunk load.
                out.writeInt((int) length);

                // Reuse our existing chunk serializer.
                ScrecChunk.write(
                        out,
                        h.worldId(),
                        chunk
                );

            } else if (item.data() instanceof Unload u) {

                check(
                        h.worldId().equals(u.worldId()),
                        "Wrong unload world"
                );

                coordinates(
                        u.chunkX(),
                        u.chunkZ()
                );

                // Zero length indicates a chunk unload.
                out.writeInt(0);

                // Only coordinates are needed for removal.
                out.writeInt(u.chunkX());

                out.writeInt(u.chunkZ());

            } else {

                throw new IOException(
                        "Expected load or unload"
                );
            }
        }
    }

    // Deserialize chunk loading and unloading events.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        // Verify section identifier.
        check(
                in.readInt() == CEV1,
                "Missing CEV1"
        );

        int n = in.readInt();

        count(h, n);

        int bytesLeft = MAX_BYTES;

        int sectionsLeft = MAX_SECTIONS;

        var items = new ArrayList<Item>();

        Item prev = null;

        for (int i = 0; i < n; i++) {

            int index = in.readInt();

            long nanos = in.readLong();

            order(
                    h,
                    prev,
                    index,
                    nanos
            );

            int length = in.readInt();

            RecordingEvent event;

            if (length == 0) {

                // Restore a chunk unload.
                int x = in.readInt();

                int z = in.readInt();

                coordinates(x, z);

                event = new Unload(
                        h.worldId(),
                        x,
                        z
                );

            } else {

                // Validate the declared chunk size.
                check(
                        length >= 30
                                && length <= MAX_CHUNK
                                && length <= bytesLeft,
                        "Invalid CHK1 length"
                );

                bytesLeft -= length;

                // Keep the chunk decoder inside this record.
                byte[] data = new byte[length];

                in.readFully(data);

                var body = new DataInputStream(
                        new ByteArrayInputStream(data)
                );

                // Restore the complete compressed chunk.
                var chunk = ScrecChunk.read(
                        body,
                        h.worldId()
                );

                // Reject extra bytes inside the chunk.
                check(
                        body.read() == -1,
                        "Unused CHK1 bytes"
                );

                sectionsLeft -= chunk.sections().size();

                check(
                        sectionsLeft >= 0,
                        "Too many sections"
                );

                event = new Load(chunk);
            }

            prev = new Item(
                    index,
                    nanos,
                    event
            );

            items.add(prev);
        }

        return List.copyOf(items);
    }

    // Validate event counts.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= 120_000
                        && n <= h.eventCount(),
                "Invalid event count"
        );
    }

    // Prevent coordinate overflow.
    private static void coordinates(
            int x,
            int z
    ) throws IOException {

        check(
                (x << 4 >> 4) == x
                        && (z << 4 >> 4) == z,
                "Invalid unload coordinates"
        );
    }

    // Validate recording indexes and timestamps.
    private static void order(
            ScrecHeader h,
            Item prev,
            int index,
            long nanos
    ) throws IOException {

        check(
                index >= 0 && index < h.eventCount(),
                "Invalid index"
        );

        check(
                nanos >= 0 && nanos <= h.durationNanos(),
                "Invalid time"
        );

        check(
                prev == null
                        || (index > prev.index()
                        && nanos >= prev.nanos()),
                "Chunk events out of order"
        );
    }

    // Shared binary validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}