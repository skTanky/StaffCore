package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import com.tank.staffcore.recording.AppearanceCapture.*;
import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.Flags;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;

public final class ScrecAppearance {

    private ScrecAppearance() {}

    // ASCII identifier for appearance section version 1.
    private static final int APP1 = 0x41505031;

    // Event identifiers.
    private static final int EQUIPMENT = 1;
    private static final int METADATA = 2;

    // Defensive recording limits.
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_EVENTS = 120_000;
    private static final int MAX_SLOTS = 32;

    // Valid equipment slot and pose names.
    private static final Pattern NAME = Pattern.compile(
            "[A-Z0-9_]{1,64}"
    );

    // Valid namespaced Minecraft item identifiers.
    private static final Pattern TYPE = Pattern.compile(
            "[a-z0-9_.-]+:[a-z0-9_./-]+"
    );

    // One recorded appearance change.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract equipment and metadata changes.
    public static List<Item> extract(RecordingClip clip) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof EquipmentChange
                    || e instanceof MetadataChange) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                e
                        )
                );
            }

            // Preserve the original recording event index.
            index++;
        }

        return List.copyOf(items);
    }

    // Serialize the appearance section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // Number of appearance events.
        body.writeInt(items.size());

        Item previous = null;

        for (var item : items) {

            validate(h, previous, item);

            // Original event index.
            body.writeInt(item.index());

            // Clip-relative timestamp.
            body.writeLong(item.nanos());

            switch (item.data()) {

                // Equipment changes.
                case EquipmentChange e -> {

                    body.writeByte(EQUIPMENT);

                    body.writeInt(e.entityId());

                    check(
                            e.slots().size() <= MAX_SLOTS,
                            "Too many slots"
                    );

                    // Number of changed equipment slots.
                    body.writeByte(e.slots().size());

                    for (var slot : e.slots()) {

                        // Equipment slot.
                        text(
                                body,
                                slot.slot(),
                                NAME
                        );

                        // Minecraft item identifier.
                        text(
                                body,
                                slot.item(),
                                TYPE
                        );

                        check(
                                slot.amount() >= 0,
                                "Negative amount"
                        );

                        // Item stack amount.
                        body.writeInt(slot.amount());
                    }
                }

                // Entity metadata changes.
                case MetadataChange m -> {

                    body.writeByte(METADATA);

                    body.writeInt(m.entityId());

                    writeMetadata(body, m);
                }

                default -> throw new IOException(
                        "Unsupported APP1 event"
                );
            }

            check(
                    bytes.size() <= MAX_BYTES,
                    "APP1 too large"
            );

            previous = item;
        }

        // Section identifier.
        out.writeInt(APP1);

        // Section size.
        out.writeInt(bytes.size());

        // Serialized appearance data.
        out.write(bytes.toByteArray());
    }

    // Deserialize the appearance section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == APP1,
                "Expected APP1"
        );

        int size = in.readInt();

        // Validate before allocating memory.
        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid APP1 size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        int n = body.readInt();

        count(h, n);

        // Validate the minimum possible event size.
        check(
                n <= (size - 4) / 18,
                "Too few bytes for appearance events"
        );

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < n; i++) {

            int index = body.readInt();

            long nanos = body.readLong();

            int tag = body.readUnsignedByte();

            int id = body.readInt();

            // Reconstruct the original appearance event.
            RecordingEvent event = switch (tag) {

                case EQUIPMENT -> readEquipment(
                        body,
                        id
                );

                case METADATA -> readMetadata(
                        body,
                        id
                );

                default -> throw new IOException(
                        "Unknown APP1 tag"
                );
            };

            var item = new Item(
                    index,
                    nanos,
                    event
            );

            validate(h, previous, item);

            items.add(item);

            previous = item;
        }

        // Ensure no unexpected data remains.
        check(
                body.available() == 0,
                "Trailing APP1 bytes"
        );

        return List.copyOf(items);
    }

    // Deserialize an equipment update.
    private static EquipmentChange readEquipment(
            DataInput in,
            int id
    ) throws IOException {

        int n = in.readUnsignedByte();

        check(
                n <= MAX_SLOTS,
                "Too many slots"
        );

        var slots = new ArrayList<SlotChange>();

        // Preserve the original equipment update order.
        for (int i = 0; i < n; i++) {

            String slot = text(in, NAME);

            String type = text(in, TYPE);

            int amount = in.readInt();

            check(
                    amount >= 0,
                    "Negative amount"
            );

            slots.add(
                    new SlotChange(
                            slot,
                            type,
                            amount
                    )
            );
        }

        return new EquipmentChange(
                id,
                slots
        );
    }

    // Serialize partial metadata updates.
    private static void writeMetadata(
            DataOutput out,
            MetadataChange m
    ) throws IOException {

        // Each bit indicates whether a field is present.
        int mask = (m.flags() != null ? 1 : 0)
                | (m.pose() != null ? 2 : 0)
                | (m.byteAt8() != null ? 4 : 0);

        check(
                mask != 0,
                "Empty metadata"
        );

        out.writeByte(mask);

        // Entity flags.
        if (m.flags() != null) {

            unsigned(
                    out,
                    m.flags().bits()
            );
        }

        // Entity pose.
        if (m.pose() != null) {

            text(
                    out,
                    m.pose(),
                    NAME
            );
        }

        // Active hand and item usage.
        if (m.byteAt8() != null) {

            unsigned(
                    out,
                    m.byteAt8()
            );
        }
    }

    // Deserialize partial metadata updates.
    private static MetadataChange readMetadata(
            DataInput in,
            int id
    ) throws IOException {

        int mask = in.readUnsignedByte();

        check(
                mask >= 1 && mask <= 7,
                "Invalid metadata mask"
        );

        // Restore optional entity flags.
        Flags flags = (mask & 1) != 0

                ? new Flags(
                        in.readUnsignedByte()
                )

                : null;

        // Restore optional pose.
        String pose = (mask & 2) != 0
                ? text(in, NAME)
                : null;

        // Restore optional item-use metadata.
        Integer use = (mask & 4) != 0
                ? in.readUnsignedByte()
                : null;

        return new MetadataChange(

                id,

                flags,

                pose,

                use
        );
    }

    // Validate and write an unsigned byte.
    private static void unsigned(
            DataOutput out,
            int value
    ) throws IOException {

        check(
                value >= 0 && value <= 255,
                "Invalid unsigned byte"
        );

        out.writeByte(value);
    }

    // Serialize equipment identifiers and poses.
    private static void text(
            DataOutput out,
            String value,
            Pattern format
    ) throws IOException {

        check(
                value != null
                        && value.length() <= 1024
                        && format.matcher(value).matches(),

                "Invalid appearance string"
        );

        out.writeShort(value.length());

        out.writeBytes(value);
    }

    // Deserialize equipment identifiers and poses.
    private static String text(
            DataInput in,
            Pattern format
    ) throws IOException {

        int length = in.readUnsignedShort();

        check(
                length > 0 && length <= 1024,
                "Invalid string length"
        );

        byte[] bytes = new byte[length];

        in.readFully(bytes);

        String value = new String(
                bytes,
                StandardCharsets.US_ASCII
        );

        check(
                format.matcher(value).matches(),
                "Invalid appearance string"
        );

        return value;
    }

    // Validate the total appearance event count.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= MAX_EVENTS
                        && n <= h.eventCount(),

                "Invalid APP1 count"
        );
    }

    // Validate event ordering and timestamps.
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

        if (prev != null) {

            check(
                    item.index() > prev.index()
                            && item.nanos() >= prev.nanos(),

                    "Appearance events out of order"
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