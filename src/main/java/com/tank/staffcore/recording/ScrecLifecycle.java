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
import java.util.UUID;
import java.util.regex.Pattern;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class ScrecLifecycle {

    private ScrecLifecycle() {}

    // ASCII identifier for lifecycle section version 1.
    private static final int LIF1 = 0x4C494631;

    // Event identifiers.
    private static final int SPAWN = 1;
    private static final int REMOVE = 2;

    // Defensive recording limits.
    private static final int MAX_EVENTS = 120_000;
    private static final int MAX_BYTES = 16 * 1024 * 1024;

    // Validate namespaced Minecraft entity types.
    private static final Pattern TYPE = Pattern.compile(
            "[a-z0-9_.-]+:[a-z0-9_./-]+"
    );

    // One entity lifecycle event.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract entity spawn and removal events.
    public static List<Item> extract(RecordingClip clip) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof Spawn
                    || e instanceof Remove) {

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

    // Serialize the lifecycle section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // Number of lifecycle events.
        body.writeInt(items.size());

        Item previous = null;

        for (var item : items) {

            validate(h, previous, item);

            // Original event index.
            body.writeInt(item.index());

            // Clip-relative timestamp.
            body.writeLong(item.nanos());

            switch (item.data()) {

                // Entity entering tracking range.
                case Spawn s -> {

                    body.writeByte(SPAWN);

                    body.writeInt(s.entityId());

                    writeSpawn(body, s);
                }

                // Entity leaving tracking range.
                case Remove r -> {

                    body.writeByte(REMOVE);

                    body.writeInt(r.entityId());
                }

                default -> throw new IOException(
                        "Unsupported LIF1 event"
                );
            }

            check(
                    bytes.size() <= MAX_BYTES,
                    "LIF1 too large"
            );

            previous = item;
        }

        // Section identifier.
        out.writeInt(LIF1);

        // Section length.
        out.writeInt(bytes.size());

        // Serialized lifecycle events.
        out.write(bytes.toByteArray());
    }

    // Deserialize the lifecycle section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == LIF1,
                "Expected LIF1"
        );

        int size = in.readInt();

        // Validate before allocating memory.
        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid LIF1 size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        int n = body.readInt();

        count(h, n);

        // The smallest possible lifecycle event is
        // a 17-byte entity removal.
        check(
                n <= (size - 4) / 17,
                "Too few bytes for lifecycle events"
        );

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < n; i++) {

            int index = body.readInt();

            long time = body.readLong();

            int tag = body.readUnsignedByte();

            int id = body.readInt();

            // Reconstruct the original event.
            RecordingEvent event = switch (tag) {

                case SPAWN -> readSpawn(
                        body,
                        id
                );

                case REMOVE -> new Remove(id);

                default -> throw new IOException(
                        "Unknown LIF1 tag"
                );
            };

            var item = new Item(
                    index,
                    time,
                    event
            );

            validate(h, previous, item);

            items.add(item);

            previous = item;
        }

        // Ensure the complete section was consumed.
        check(
                body.available() == 0,
                "Trailing LIF1 bytes"
        );

        return List.copyOf(items);
    }

    // Serialize an entity spawn.
    private static void writeSpawn(
            DataOutput out,
            Spawn s
    ) throws IOException {

        // Bit 0 indicates UUID availability.
        // Bit 1 indicates velocity availability.
        int flags = (s.uuid() == null ? 0 : 1)
                | (s.velocity() == null ? 0 : 2);

        out.writeByte(flags);

        // Optional entity UUID.
        if (s.uuid() != null) {

            out.writeLong(
                    s.uuid().getMostSignificantBits()
            );

            out.writeLong(
                    s.uuid().getLeastSignificantBits()
            );
        }

        // Entity type.
        validateType(s.type());

        out.writeShort(
                s.type().length()
        );

        out.writeBytes(
                s.type()
        );

        // Spawn position.
        vector(out, s.position());

        // Body rotation.
        out.writeFloat(angle(s.yaw()));

        out.writeFloat(angle(s.pitch()));

        // Independent head rotation.
        out.writeFloat(angle(s.headYaw()));

        // Additional Minecraft spawn data.
        out.writeInt(s.data());

        // Optional starting velocity.
        if (s.velocity() != null) {

            vector(out, s.velocity());
        }
    }

    // Deserialize an entity spawn.
    private static Spawn readSpawn(
            DataInput in,
            int id
    ) throws IOException {

        int flags = in.readUnsignedByte();

        check(
                flags <= 3,
                "Invalid spawn flags"
        );

        // Restore optional UUID.
        UUID uuid = (flags & 1) != 0

                ? new UUID(
                        in.readLong(),
                        in.readLong()
                )

                : null;

        // Read the entity type.
        int length = in.readUnsignedShort();

        check(
                length > 0 && length <= 1024,
                "Invalid type length"
        );

        byte[] bytes = new byte[length];

        in.readFully(bytes);

        String type = new String(
                bytes,
                StandardCharsets.US_ASCII
        );

        validateType(type);

        // Restore position.
        Vec position = vector(in);

        // Restore rotations.
        float yaw = angle(in.readFloat());

        float pitch = angle(in.readFloat());

        float head = angle(in.readFloat());

        // Restore additional spawn data.
        int data = in.readInt();

        // Restore optional velocity.
        Vec velocity = (flags & 2) != 0
                ? vector(in)
                : null;

        return new Spawn(

                id,

                uuid,

                type,

                position,

                yaw,

                pitch,

                head,

                data,

                velocity
        );
    }

    // Validate an entity's namespaced identifier.
    private static void validateType(
            String type
    ) throws IOException {

        check(
                type != null
                        && type.length() <= 1024
                        && TYPE.matcher(type).matches(),

                "Invalid entity type"
        );
    }

    // Validate lifecycle event counts.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= MAX_EVENTS
                        && n <= h.eventCount(),

                "Invalid LIF1 count"
        );
    }

    // Validate timestamps and event ordering.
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

                    "Lifecycle events out of order"
            );
        }
    }

    // Serialize a three-dimensional vector.
    private static void vector(
            DataOutput out,
            Vec v
    ) throws IOException {

        check(
                v != null,
                "Missing position"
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

    // Reject invalid coordinates.
    private static double finite(
            double value
    ) throws IOException {

        check(
                Double.isFinite(value),
                "Invalid vector"
        );

        return value;
    }

    // Reject invalid rotations.
    private static float angle(
            float value
    ) throws IOException {

        check(
                Float.isFinite(value),
                "Invalid angle"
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