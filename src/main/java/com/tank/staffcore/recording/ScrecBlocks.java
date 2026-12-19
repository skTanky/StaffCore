package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Change;

public final class ScrecBlocks {

    private ScrecBlocks() {}

    // ASCII identifier for block updates version 1.
    private static final int BLK1 = 0x424C4B31;

    // Identifies a single block update.
    private static final int SINGLE = -1;

    // Fixed bytes shared by both event types.
    private static final int FIXED = 26;

    // Maximum total number of individual block changes.
    private static final int MAX_CHANGES = 250_000;

    // One recorded block update or batch.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract block updates from the original recording.
    public static List<Item> extract(
            RecordingClip clip
    ) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var event = entry.data();

            if (event instanceof Change
                    || event instanceof BlockBatch) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                event
                        )
                );
            }

            // Preserve the original recording index.
            index++;
        }

        return List.copyOf(items);
    }

    // Serialize block updates.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        items = List.copyOf(items);

        // Event count and fixed event fields.
        int size = 4 + FIXED * items.size();

        int left = MAX_CHANGES;

        Item previous = null;

        // Validate events and calculate exact section size.
        for (var item : items) {

            order(
                    h,
                    previous,
                    item.index(),
                    item.nanos()
            );

            previous = item;

            if (item.data() instanceof Change c) {

                check(
                        h.worldId().equals(c.worldId()),
                        "Wrong block world"
                );

                left--;

                // Four bytes for the block state.
                size += 4;

            } else if (item.data() instanceof BlockBatch batch) {

                var key = batch.section();

                check(
                        h.worldId().equals(key.worldId()),
                        "Wrong batch world"
                );

                section(key);

                int n = batch.changes().size();

                check(
                        n <= 4096,
                        "Batch too large"
                );

                left -= n;

                // Two bytes for position and four for state.
                size += 6 * n;

            } else {

                throw new IOException(
                        "Unsupported block event"
                );
            }

            check(
                    left >= 0,
                    "Too many changes"
            );
        }

        // Write section identifier.
        out.writeInt(BLK1);

        // Write section size.
        out.writeInt(size);

        // Write number of events.
        out.writeInt(items.size());

        for (var item : items) {

            // Original recording index.
            out.writeInt(item.index());

            // Clip-relative timestamp.
            out.writeLong(item.nanos());

            if (item.data() instanceof Change c) {

                // Single block update.
                out.writeShort(SINGLE);

                // Absolute block coordinates.
                out.writeInt(c.block().x());

                out.writeInt(c.block().y());

                out.writeInt(c.block().z());

                // Updated block state.
                out.writeInt(c.stateId());

            } else {

                // Multiple changes within one section.
                var batch = (BlockBatch) item.data();

                var key = batch.section();

                // Number of individual block changes.
                out.writeShort(batch.changes().size());

                // Section coordinates.
                out.writeInt(key.x());

                out.writeInt(key.y());

                out.writeInt(key.z());

                // Preserve the original packet ordering.
                for (var c : batch.changes()) {

                    var b = c.block();

                    // Pack local X, Z and Y into 12 bits.
                    int local =
                            ((b.x() & 15) << 8)
                                    | ((b.z() & 15) << 4)
                                    | (b.y() & 15);

                    out.writeShort(local);

                    out.writeInt(c.stateId());
                }
            }
        }
    }

    // Deserialize block updates.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        // Verify section identifier.
        check(
                in.readInt() == BLK1,
                "Missing BLK1"
        );

        int size = in.readInt();

        check(
                size >= 4,
                "Short BLK1"
        );

        int total = in.readInt();

        count(h, total);

        // Calculate remaining variable-length data.
        int extra = size - 4 - FIXED * total;

        check(
                extra >= 0
                        && extra <= MAX_CHANGES * 6,
                "Bad BLK1 size"
        );

        int left = MAX_CHANGES;

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < total; i++) {

            int index = in.readInt();

            long nanos = in.readLong();

            order(
                    h,
                    previous,
                    index,
                    nanos
            );

            // -1 indicates a single update.
            // Anything from 0 to 4096 indicates a batch.
            int n = in.readShort();

            check(
                    n >= SINGLE && n <= 4096,
                    "Bad batch count"
            );

            left -= n == SINGLE ? 1 : n;

            extra -= n == SINGLE ? 4 : 6 * n;

            check(
                    left >= 0 && extra >= 0,
                    "Block budget exceeded"
            );

            int x = in.readInt();

            int y = in.readInt();

            int z = in.readInt();

            RecordingEvent event;

            if (n == SINGLE) {

                // Restore a single block update.
                event = new Change(
                        h.worldId(),
                        new Block(x, y, z),
                        state(in)
                );

            } else {

                // Restore the original section.
                var key = new SectionKey(
                        h.worldId(),
                        x,
                        y,
                        z
                );

                section(key);

                var changes = new ArrayList<Change>(n);

                for (int j = 0; j < n; j++) {

                    int local = in.readUnsignedShort();

                    check(
                            local < 4096,
                            "Invalid local position"
                    );

                    // Reconstruct absolute coordinates.
                    var block = new Block(

                            x * 16 + (local >>> 8),

                            y * 16 + (local & 15),

                            z * 16 + ((local >>> 4) & 15)
                    );

                    changes.add(
                            new Change(
                                    h.worldId(),
                                    block,
                                    state(in)
                            )
                    );
                }

                // Preserve the entire original batch.
                event = new BlockBatch(
                        key,
                        changes
                );
            }

            previous = new Item(
                    index,
                    nanos,
                    event
            );

            items.add(previous);
        }

        // Reject incorrect section lengths.
        check(
                extra == 0,
                "Unused BLK1 bytes"
        );

        return List.copyOf(items);
    }

    // Read and validate a block state ID.
    private static int state(
            DataInput in
    ) throws IOException {

        int id = in.readInt();

        check(
                id >= 0,
                "Negative state"
        );

        return id;
    }

    // Prevent absolute coordinate overflow.
    private static void section(
            SectionKey key
    ) throws IOException {

        for (int v : new int[]{
                key.x(),
                key.y(),
                key.z()
        }) {

            check(
                    v >= (Integer.MIN_VALUE >> 4)
                            && v <= (Integer.MAX_VALUE >> 4),
                    "Section coordinate overflow"
            );
        }
    }

    // Validate recording event counts.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= 120_000
                        && n <= h.eventCount(),
                "Bad BLK1 count"
        );
    }

    // Validate original event ordering and timestamps.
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
                "Block events out of order"
        );
    }

    // Shared validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}