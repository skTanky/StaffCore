package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class ScrecSync {

    private ScrecSync() {}

    // ASCII identifier for synchronisation section version 1.
    private static final int SYN1 = 0x53594E31;

    // Event type identifiers.
    private static final int TELEPORT = 1;
    private static final int SYNC = 2;

    // Every event occupies exactly 78 bytes.
    private static final int RECORD_BYTES = 78;

    private static final int MAX_EVENTS = 120_000;

    // One teleport or position synchronisation event.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract teleport and synchronisation events.
    public static List<Item> extract(RecordingClip clip) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof Teleport
                    || e instanceof PositionSync) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                e
                        )
                );
            }

            // Preserve the index across all recording events.
            index++;
        }

        return List.copyOf(items);
    }

    // Serialize the complete synchronisation section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        // Calculate the exact section size.
        int size = payloadSize(
                h,
                items.size()
        );

        // Section identifier.
        out.writeInt(SYN1);

        // Section length.
        out.writeInt(size);

        // Number of events.
        out.writeInt(items.size());

        Item previous = null;

        for (var item : items) {

            validate(h, previous, item);

            // Original event index.
            out.writeInt(item.index());

            // Clip-relative timestamp.
            out.writeLong(item.nanos());

            switch (item.data()) {

                // Entity teleport.
                case Teleport t -> writeEvent(

                        out,

                        TELEPORT,

                        t.entityId(),

                        t.position(),

                        t.velocity(),

                        t.yaw(),

                        t.pitch(),

                        t.relativeMask(),

                        t.onGround()
                );

                // Absolute position synchronisation.
                case PositionSync s -> writeEvent(

                        out,

                        SYNC,

                        s.entityId(),

                        s.position(),

                        s.velocity(),

                        s.yaw(),

                        s.pitch(),

                        0,

                        s.onGround()
                );

                default -> throw new IOException(
                        "Unsupported SYN1 event"
                );
            }

            previous = item;
        }
    }

    // Deserialize the synchronisation section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == SYN1,
                "Expected SYN1"
        );

        int size = in.readInt();

        check(
                size >= 4,
                "Short SYN1 section"
        );

        int count = in.readInt();

        // Validate the declared size against the event count.
        check(
                size == payloadSize(h, count),
                "SYN1 size mismatch"
        );

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < count; i++) {

            var item = new Item(

                    in.readInt(),

                    in.readLong(),

                    readEvent(in)
            );

            validate(h, previous, item);

            items.add(item);

            previous = item;
        }

        return List.copyOf(items);
    }

    // Calculate the expected section payload size.
    private static int payloadSize(
            ScrecHeader h,
            int count
    ) throws IOException {

        check(
                count >= 0
                        && count <= MAX_EVENTS
                        && count <= h.eventCount(),

                "Invalid SYN1 count"
        );

        // Four bytes for the event count.
        return 4 + RECORD_BYTES * count;
    }

    // Validate timestamps and original event ordering.
    private static void validate(
            ScrecHeader h,
            Item prev,
            Item item
    ) throws IOException {

        check(
                item.index() >= 0
                        && item.index() < h.eventCount(),

                "Invalid event index"
        );

        check(
                item.nanos() >= 0
                        && item.nanos() <= h.durationNanos(),

                "Invalid event time"
        );

        if (prev != null) {

            check(
                    item.index() > prev.index()
                            && item.nanos() >= prev.nanos(),

                    "SYN1 events out of order"
            );
        }
    }

    // Serialize a teleport or synchronisation event.
    private static void writeEvent(
            DataOutput out,
            int tag,
            int id,
            Vec position,
            Vec velocity,
            float yaw,
            float pitch,
            int mask,
            boolean ground
    ) throws IOException {

        // Event type.
        out.writeByte(tag);

        // Minecraft entity ID.
        out.writeInt(id);

        // Position.
        vector(out, position);

        // Velocity.
        vector(out, velocity);

        // Body rotation.
        out.writeFloat(angle(yaw));

        out.writeFloat(angle(pitch));

        // Relative coordinate and velocity flags.
        out.writeInt(mask);

        // Ground status.
        out.writeBoolean(ground);
    }

    // Deserialize a teleport or synchronisation event.
    private static RecordingEvent readEvent(
            DataInput in
    ) throws IOException {

        int tag = in.readUnsignedByte();

        check(
                tag == TELEPORT || tag == SYNC,
                "Unknown SYN1 event"
        );

        int id = in.readInt();

        Vec position = vector(in);

        Vec velocity = vector(in);

        float yaw = angle(in.readFloat());

        float pitch = angle(in.readFloat());

        int mask = in.readInt();

        int ground = in.readUnsignedByte();

        check(
                ground <= 1,
                "Invalid ground flag"
        );

        // Reconstruct the original teleport.
        if (tag == TELEPORT) {

            return new Teleport(

                    id,

                    position,

                    velocity,

                    yaw,

                    pitch,

                    mask,

                    ground == 1
            );
        }

        // Position synchronisation is always absolute.
        check(
                mask == 0,
                "PositionSync must be absolute"
        );

        return new PositionSync(

                id,

                position,

                velocity,

                yaw,

                pitch,

                ground == 1
        );
    }

    // Serialize a three-dimensional vector.
    private static void vector(
            DataOutput out,
            Vec v
    ) throws IOException {

        check(
                v != null,
                "Missing vector"
        );

        out.writeDouble(finite(v.x()));

        out.writeDouble(finite(v.y()));

        out.writeDouble(finite(v.z()));
    }

    // Deserialize a three-dimensional vector.
    private static Vec vector(
            DataInput in
    ) throws IOException {

        return new Vec(

                finite(in.readDouble()),

                finite(in.readDouble()),

                finite(in.readDouble())
        );
    }

    // Reject invalid position and velocity values.
    private static double finite(
            double value
    ) throws IOException {

        check(
                Double.isFinite(value),
                "Invalid vector component"
        );

        return value;
    }

    // Reject invalid rotation values.
    private static float angle(
            float value
    ) throws IOException {

        check(
                Float.isFinite(value),
                "Invalid rotation"
        );

        return value;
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