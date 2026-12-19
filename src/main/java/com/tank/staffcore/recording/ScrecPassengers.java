package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.tank.staffcore.recording.MovementCapture.Passengers;

public final class ScrecPassengers {

    private ScrecPassengers() {}

    // ASCII identifier for passenger section version 1.
    private static final int PAS1 = 0x50415331;

    // Defensive recording limits.
    private static final int MAX_EVENTS = 120_000;
    private static final int MAX_RIDERS = 4096;
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    // Fixed bytes per passenger update.
    private static final int FIXED = 18;

    // One recorded passenger update.
    public record Item(
            int index,
            long nanos,
            Passengers data
    ) {}

    // Extract passenger events from a recording clip.
    public static List<Item> extract(RecordingClip clip) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            if (entry.data() instanceof Passengers p) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                p
                        )
                );
            }

            // Preserve the original recording event index.
            index++;
        }

        return List.copyOf(items);
    }

    // Serialize the complete passenger section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        // Protect the event list against modification.
        items = List.copyOf(items);

        // Four bytes for the event count.
        int size = 4;

        Item previous = null;

        // Validate all events and calculate the exact size.
        for (var item : items) {

            validate(h, previous, item);

            size += FIXED
                    + 4 * item.data().riders().size();

            check(
                    size <= MAX_BYTES,
                    "PAS1 too large"
            );

            previous = item;
        }

        // Section identifier.
        out.writeInt(PAS1);

        // Section length.
        out.writeInt(size);

        // Number of passenger updates.
        out.writeInt(items.size());

        for (var item : items) {

            var p = item.data();

            // Original event index.
            out.writeInt(item.index());

            // Clip-relative timestamp.
            out.writeLong(item.nanos());

            // Vehicle entity ID.
            out.writeInt(p.vehicleId());

            // Number of passengers.
            out.writeShort(p.riders().size());

            // Preserve passenger ordering.
            for (int id : p.riders()) {

                out.writeInt(id);
            }
        }
    }

    // Deserialize the complete passenger section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == PAS1,
                "Expected PAS1"
        );

        int size = in.readInt();

        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid PAS1 size"
        );

        int n = in.readInt();

        count(h, n);

        // Subtract the event count and fixed event fields.
        // The remaining bytes must contain passenger IDs.
        int remaining = size - 4 - n * FIXED;

        check(
                remaining >= 0 && remaining % 4 == 0,
                "Invalid rider payload size"
        );

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < n; i++) {

            // Original recording event index.
            int index = in.readInt();

            // Clip-relative timestamp.
            long nanos = in.readLong();

            // Vehicle entity ID.
            int vehicle = in.readInt();

            // Passenger count.
            int riders = in.readUnsignedShort();

            // Verify enough bytes remain for these passengers.
            check(
                    riders <= MAX_RIDERS
                            && riders * 4 <= remaining,

                    "Invalid rider count"
            );

            remaining -= riders * 4;

            var ids = new ArrayList<Integer>(riders);

            // Restore each passenger in its original order.
            for (int j = 0; j < riders; j++) {

                ids.add(
                        in.readInt()
                );
            }

            // Reconstruct the original passenger update.
            var item = new Item(

                    index,

                    nanos,

                    new Passengers(
                            vehicle,
                            ids
                    )
            );

            validate(h, previous, item);

            items.add(item);

            previous = item;
        }

        // Reject unconsumed passenger data.
        check(
                remaining == 0,
                "Unused PAS1 bytes"
        );

        return List.copyOf(items);
    }

    // Validate the total number of passenger events.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= MAX_EVENTS
                        && n <= h.eventCount(),

                "Invalid PAS1 count"
        );
    }

    // Validate an individual passenger update.
    private static void validate(
            ScrecHeader h,
            Item prev,
            Item item
    ) throws IOException {

        check(
                item.index() >= 0
                        && item.index() < h.eventCount(),

                "Invalid index"
        );

        check(
                item.nanos() >= 0
                        && item.nanos() <= h.durationNanos(),

                "Invalid time"
        );

        // Ensure chronological ordering.
        if (prev != null) {

            check(
                    item.index() > prev.index()
                            && item.nanos() >= prev.nanos(),

                    "Passenger events out of order"
            );
        }

        var p = item.data();

        check(
                p.riders().size() <= MAX_RIDERS,
                "Too many riders"
        );

        // Track duplicates without modifying passenger order.
        var seen = new HashSet<Integer>();

        for (int id : p.riders()) {

            // An entity cannot ride itself.
            check(
                    id != p.vehicleId(),
                    "Vehicle cannot ride itself"
            );

            // An entity cannot occupy multiple seats
            // in the same passenger update.
            check(
                    seen.add(id),
                    "Duplicate rider"
            );
        }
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