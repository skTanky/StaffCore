package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.EntityBaseline.Flags;
import com.tank.staffcore.recording.EntityBaseline.State;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class ScrecBaseline {

    private ScrecBaseline() {}

    // ASCII identifier for entity baseline version 1.
    private static final int ENT1 = 0x454E5431;

    // Defensive limits for binary recording data.
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_ENTITIES = 65536;
    private static final int MAX_SLOTS = 32;

    // Independent snapshot of the starting entity states.
    public record Snapshot(
            UUID worldId,
            Map<Integer, State> states
    ) {

        public Snapshot {
            states = Map.copyOf(states);
        }
    }

    // Extract all currently tracked entities.
    public static Snapshot extract(EntityBaseline base) {

        var states = new HashMap<Integer, State>();

        for (int id : base.entityIds()) {
            states.put(id, base.get(id));
        }

        return new Snapshot(
                base.worldId(),
                states
        );
    }

    // Serialize the complete entity baseline.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            Snapshot snapshot
    ) throws IOException {

        check(
                h.worldId().equals(snapshot.worldId()),
                "Wrong baseline world"
        );

        check(
                snapshot.states().size() <= MAX_ENTITIES,
                "Too many entities"
        );

        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // Write the total number of entities.
        body.writeInt(snapshot.states().size());

        // Sort entity IDs for consistent binary output.
        for (int id : new TreeSet<>(
                snapshot.states().keySet()
        )) {

            var state = snapshot.states().get(id);

            check(
                    state.entityId() == id,
                    "Entity key mismatch"
            );

            writeState(body, state);

            check(
                    bytes.size() <= MAX_BYTES,
                    "Baseline too large"
            );
        }

        // Write section identifier.
        out.writeInt(ENT1);

        // Write section length.
        out.writeInt(bytes.size());

        // Write the serialized entity data.
        out.write(bytes.toByteArray());
    }

    // Deserialize the complete entity baseline.
    public static Snapshot read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == ENT1,
                "Expected ENT1"
        );

        int size = in.readInt();

        // Validate before allocating memory.
        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid baseline size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        int count = body.readInt();

        check(
                count >= 0 && count <= MAX_ENTITIES,
                "Invalid entity count"
        );

        var states = new HashMap<Integer, State>();

        // Reconstruct every entity.
        for (int i = 0; i < count; i++) {

            State s = readState(body);

            // Entity IDs must be unique.
            check(
                    states.putIfAbsent(
                            s.entityId(),
                            s
                    ) == null,

                    "Duplicate entity ID"
            );
        }

        // Ensure the complete section was consumed.
        check(
                body.available() == 0,
                "Trailing baseline data"
        );

        return new Snapshot(
                h.worldId(),
                states
        );
    }

    // Serialize an individual entity state.
    private static void writeState(
            DataOutput out,
            State s
    ) throws IOException {

        // Minecraft entity ID.
        out.writeInt(s.entityId());

        // Some spawned entities may have no UUID.
        out.writeBoolean(s.uuid() != null);

        if (s.uuid() != null) {

            out.writeLong(
                    s.uuid().getMostSignificantBits()
            );

            out.writeLong(
                    s.uuid().getLeastSignificantBits()
            );
        }

        // Entity type and optional player name.
        text(out, s.type());

        optionalText(out, s.playerName());

        // Exact entity position.
        vector(out, s.position());

        // Optional velocity.
        out.writeBoolean(s.velocity() != null);

        if (s.velocity() != null) {
            vector(out, s.velocity());
        }

        // Body rotation.
        out.writeFloat(angle(s.yaw()));

        out.writeFloat(angle(s.pitch()));

        // Independent head rotation.
        out.writeBoolean(s.headYaw() != null);

        if (s.headYaw() != null) {
            out.writeFloat(angle(s.headYaw()));
        }

        // Current entity pose.
        optionalText(out, s.pose());

        // Preserve unknown, false and true independently.
        var f = s.flags();

        for (Boolean value : new Boolean[]{

                s.onGround(),

                f.invisible(),

                f.glowing(),

                f.sneaking(),

                f.sprinting(),

                f.swimming(),

                f.gliding()

        }) {

            out.writeByte(
                    value == null
                            ? 0
                            : value ? 2 : 1
            );
        }

        // Optional vehicle relationship.
        optionalInt(out, s.vehicleId());

        // Equipment.
        check(
                s.equipment().size() <= MAX_SLOTS,
                "Too many slots"
        );

        out.writeByte(s.equipment().size());

        // Sort equipment slots for consistent output.
        for (String key : new TreeSet<>(
                s.equipment().keySet()
        )) {

            var slot = s.equipment().get(key);

            check(
                    key.equals(slot.slot()),
                    "Slot key mismatch"
            );

            item(out, slot);
        }

        // Optional dropped item.
        out.writeBoolean(s.droppedItem() != null);

        if (s.droppedItem() != null) {
            item(out, s.droppedItem());
        }

        // Active hand and item usage metadata.
        optionalInt(
                out,
                metadata(s.byteAt8())
        );

        // Additional entity spawn data.
        optionalInt(out, s.spawnData());
    }

    // Deserialize an individual entity state.
    private static State readState(
            DataInput in
    ) throws IOException {

        int id = in.readInt();

        UUID uuid = present(in)

                ? new UUID(
                        in.readLong(),
                        in.readLong()
                )

                : null;

        String type = text(in);

        String name = optionalText(in);

        Vec position = vector(in);

        Vec velocity = present(in)
                ? vector(in)
                : null;

        float yaw = angle(in.readFloat());

        float pitch = angle(in.readFloat());

        Float head = present(in)
                ? angle(in.readFloat())
                : null;

        String pose = optionalText(in);

        Boolean ground = flag(in);

        // Restore the entity's metadata flags.
        var flags = new Flags(

                flag(in),

                flag(in),

                flag(in),

                flag(in),

                flag(in),

                flag(in)
        );

        Integer vehicle = optionalInt(in);

        // Restore equipment.
        int count = in.readUnsignedByte();

        check(
                count <= MAX_SLOTS,
                "Too many slots"
        );

        var gear = new HashMap<String, SlotChange>();

        for (int i = 0; i < count; i++) {

            var slot = item(in);

            check(
                    gear.putIfAbsent(
                            slot.slot(),
                            slot
                    ) == null,

                    "Duplicate slot"
            );
        }

        // Restore an optional dropped item.
        var dropped = present(in)
                ? item(in)
                : null;

        return new State(

                id,

                uuid,

                type,

                name,

                position,

                velocity,

                yaw,

                pitch,

                head,

                pose,

                ground,

                flags,

                vehicle,

                gear,

                dropped,

                metadata(optionalInt(in)),

                optionalInt(in)
        );
    }

    // Serialize an equipment slot or dropped item.
    private static void item(
            DataOutput out,
            SlotChange slot
    ) throws IOException {

        text(out, slot.slot());

        text(out, slot.item());

        check(
                slot.amount() >= 0,
                "Negative amount"
        );

        out.writeInt(slot.amount());
    }

    // Deserialize an equipment slot or dropped item.
    private static SlotChange item(
            DataInput in
    ) throws IOException {

        var slot = new SlotChange(

                text(in),

                text(in),

                in.readInt()
        );

        check(
                slot.amount() >= 0,
                "Negative amount"
        );

        return slot;
    }

    // Serialize an exact three-dimensional vector.
    private static void vector(
            DataOutput out,
            Vec v
    ) throws IOException {

        validate(v);

        out.writeDouble(v.x());

        out.writeDouble(v.y());

        out.writeDouble(v.z());
    }

    // Deserialize a three-dimensional vector.
    private static Vec vector(
            DataInput in
    ) throws IOException {

        var v = new Vec(

                in.readDouble(),

                in.readDouble(),

                in.readDouble()
        );

        validate(v);

        return v;
    }

    // Reject invalid coordinates.
    private static void validate(
            Vec v
    ) throws IOException {

        check(
                v != null
                        && Double.isFinite(v.x())
                        && Double.isFinite(v.y())
                        && Double.isFinite(v.z()),

                "Invalid entity vector"
        );
    }

    // Reject invalid rotation values.
    private static float angle(
            float value
    ) throws IOException {

        check(
                Float.isFinite(value),
                "Invalid angle"
        );

        return value;
    }

    // Validate unsigned entity metadata.
    private static Integer metadata(
            Integer value
    ) throws IOException {

        check(
                value == null
                        || (value >= 0 && value <= 255),

                "Invalid metadata byte"
        );

        return value;
    }

    // Serialize an optional integer.
    private static void optionalInt(
            DataOutput out,
            Integer value
    ) throws IOException {

        out.writeBoolean(value != null);

        if (value != null) {
            out.writeInt(value);
        }
    }

    // Deserialize an optional integer.
    private static Integer optionalInt(
            DataInput in
    ) throws IOException {

        return present(in)
                ? in.readInt()
                : null;
    }

    // Serialize an optional string.
    private static void optionalText(
            DataOutput out,
            String value
    ) throws IOException {

        out.writeBoolean(value != null);

        if (value != null) {
            text(out, value);
        }
    }

    // Deserialize an optional string.
    private static String optionalText(
            DataInput in
    ) throws IOException {

        return present(in)
                ? text(in)
                : null;
    }

    // Serialize a UTF-8 string.
    private static void text(
            DataOutput out,
            String value
    ) throws IOException {

        check(
                value != null && value.length() <= 1024,
                "Invalid string"
        );

        byte[] bytes = value.getBytes(
                StandardCharsets.UTF_8
        );

        check(
                bytes.length <= 1024
                        && value.equals(
                                new String(
                                        bytes,
                                        StandardCharsets.UTF_8
                                )
                        ),

                "Invalid UTF-8 string"
        );

        out.writeShort(bytes.length);

        out.write(bytes);
    }

    // Deserialize a UTF-8 string.
    private static String text(
            DataInput in
    ) throws IOException {

        int size = in.readUnsignedShort();

        check(
                size <= 1024,
                "String too long"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        return StandardCharsets.UTF_8
                .newDecoder()
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    // Read an optional-value presence indicator.
    private static boolean present(
            DataInput in
    ) throws IOException {

        int b = in.readUnsignedByte();

        check(
                b <= 1,
                "Invalid presence flag"
        );

        return b == 1;
    }

    // Restore a three-state boolean.
    private static Boolean flag(
            DataInput in
    ) throws IOException {

        return switch (in.readUnsignedByte()) {

            case 0 -> null;

            case 1 -> false;

            case 2 -> true;

            default -> throw new IOException(
                    "Invalid entity flag"
            );
        };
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