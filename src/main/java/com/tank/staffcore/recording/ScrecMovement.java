package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Path;
import com.tank.staffcore.recording.MovementCapture.Step;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.MovementCapture.Velocity;

public final class ScrecMovement {

    private ScrecMovement() {}

    // ASCII identifier for movement section version 1.
    private static final int MOV1 = 0x4D4F5631;

    // Defensive binary format limits.
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int MAX_EVENTS = 120_000;
    private static final int MAX_STEPS = 4096;

    // One movement event with its original recording index.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract movement events from the recording.
    public static List<Item> extract(RecordingClip clip) {

        var result = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof Move
                    || e instanceof MoveAndTurn
                    || e instanceof Turn
                    || e instanceof HeadTurn
                    || e instanceof Velocity) {

                result.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                e
                        )
                );
            }

            // Include non-movement events in the original index.
            index++;
        }

        return List.copyOf(result);
    }

    // Serialize the complete movement section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(items.size(), h);

        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // Number of movement events.
        body.writeInt(items.size());

        Item previous = null;

        for (var item : items) {

            validate(h, previous, item);

            // Original event index.
            body.writeInt(item.index());

            // Clip-relative timestamp.
            body.writeLong(item.nanos());

            // Movement event data.
            writeEvent(body, item.data());

            check(
                    bytes.size() <= MAX_BYTES,
                    "MOV1 too large"
            );

            previous = item;
        }

        // Section identifier.
        out.writeInt(MOV1);

        // Section size.
        out.writeInt(bytes.size());

        // Serialized movement data.
        out.write(bytes.toByteArray());
    }

    // Deserialize the complete movement section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == MOV1,
                "Expected MOV1"
        );

        int size = in.readInt();

        // Validate before allocating memory.
        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid MOV1 size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        int n = body.readInt();

        count(n, h);

        var result = new ArrayList<Item>();

        Item previous = null;

        // Deserialize individual movement events.
        for (int i = 0; i < n; i++) {

            var item = new Item(

                    body.readInt(),

                    body.readLong(),

                    readEvent(body)
            );

            validate(h, previous, item);

            result.add(item);

            previous = item;
        }

        // Ensure no unexpected bytes remain.
        check(
                body.available() == 0,
                "Trailing MOV1 bytes"
        );

        return List.copyOf(result);
    }

    // Validate the declared movement event count.
    private static void count(
            int n,
            ScrecHeader h
    ) throws IOException {

        check(
                n >= 0
                        && n <= MAX_EVENTS
                        && n <= h.eventCount(),

                "Invalid event count"
        );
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

                    "Movement events out of order"
            );
        }
    }

    // Serialize individual movement event types.
    private static void writeEvent(
            DataOutput out,
            RecordingEvent event
    ) throws IOException {

        switch (event) {

            // Relative movement.
            case Move m -> {

                out.writeByte(1);

                out.writeInt(m.entityId());

                xyz(
                        out,
                        m.dx(),
                        m.dy(),
                        m.dz()
                );

                out.writeBoolean(m.onGround());

                path(out, m.path());
            }

            // Relative movement with rotation.
            case MoveAndTurn m -> {

                out.writeByte(2);

                out.writeInt(m.entityId());

                xyz(
                        out,
                        m.dx(),
                        m.dy(),
                        m.dz()
                );

                out.writeFloat(angle(m.yaw()));

                out.writeFloat(angle(m.pitch()));

                out.writeBoolean(m.onGround());

                path(out, m.path());
            }

            // Body rotation.
            case Turn t -> {

                out.writeByte(3);

                out.writeInt(t.entityId());

                out.writeFloat(angle(t.yaw()));

                out.writeFloat(angle(t.pitch()));

                out.writeBoolean(t.onGround());
            }

            // Independent head rotation.
            case HeadTurn t -> {

                out.writeByte(4);

                out.writeInt(t.entityId());

                out.writeFloat(angle(t.headYaw()));
            }

            // Entity velocity.
            case Velocity v -> {

                out.writeByte(5);

                out.writeInt(v.entityId());

                var p = v.velocity();

                xyz(
                        out,
                        p.x(),
                        p.y(),
                        p.z()
                );
            }

            default -> throw new IOException(
                    "Unsupported MOV1 event"
            );
        }
    }

    // Deserialize individual movement events.
    private static RecordingEvent readEvent(
            DataInput in
    ) throws IOException {

        int tag = in.readUnsignedByte();

        int id = in.readInt();

        return switch (tag) {

            // Relative movement.
            case 1 -> new Move(

                    id,

                    number(in),

                    number(in),

                    number(in),

                    flag(in),

                    path(in)
            );

            // Relative movement with rotation.
            case 2 -> new MoveAndTurn(

                    id,

                    number(in),

                    number(in),

                    number(in),

                    angle(in.readFloat()),

                    angle(in.readFloat()),

                    flag(in),

                    path(in)
            );

            // Body rotation.
            case 3 -> new Turn(

                    id,

                    angle(in.readFloat()),

                    angle(in.readFloat()),

                    flag(in)
            );

            // Head rotation.
            case 4 -> new HeadTurn(

                    id,

                    angle(in.readFloat())
            );

            // Entity velocity.
            case 5 -> new Velocity(

                    id,

                    new Vec(
                            number(in),
                            number(in),
                            number(in)
                    )
            );

            default -> throw new IOException(
                    "Unknown MOV1 tag"
            );
        };
    }

    // Serialize an optional stepped movement path.
    private static void path(
            DataOutput out,
            Path path
    ) throws IOException {

        // Linear movement has no additional path.
        out.writeBoolean(path != null);

        if (path == null) {
            return;
        }

        check(
                path.steps().size() <= MAX_STEPS,
                "Too many movement steps"
        );

        // Preserve interpolation behaviour.
        out.writeBoolean(
                path.startImmediately()
        );

        // Number of individual movement steps.
        out.writeShort(
                path.steps().size()
        );

        for (var step : path.steps()) {

            check(
                    step.ticks() >= 0,
                    "Negative step ticks"
            );

            // Preserve the original step duration.
            out.writeInt(step.ticks());

            // Preserve the exact raw packet coordinates.
            out.writeShort(step.dxRaw());

            out.writeShort(step.dyRaw());

            out.writeShort(step.dzRaw());
        }
    }

    // Deserialize an optional stepped movement path.
    private static Path path(
            DataInput in
    ) throws IOException {

        if (!flag(in)) {
            return null;
        }

        boolean immediate = flag(in);

        int n = in.readUnsignedShort();

        check(
                n <= MAX_STEPS,
                "Too many movement steps"
        );

        var steps = new ArrayList<Step>();

        for (int i = 0; i < n; i++) {

            int ticks = in.readInt();

            check(
                    ticks >= 0,
                    "Negative step ticks"
            );

            steps.add(
                    new Step(

                            ticks,

                            in.readShort(),

                            in.readShort(),

                            in.readShort()
                    )
            );
        }

        return new Path(
                steps,
                immediate
        );
    }

    // Serialize three precise coordinate values.
    private static void xyz(
            DataOutput out,
            double x,
            double y,
            double z
    ) throws IOException {

        out.writeDouble(finite(x));

        out.writeDouble(finite(y));

        out.writeDouble(finite(z));
    }

    // Read and validate one coordinate.
    private static double number(
            DataInput in
    ) throws IOException {

        return finite(
                in.readDouble()
        );
    }

    // Reject NaN and infinite movement values.
    private static double finite(
            double value
    ) throws IOException {

        check(
                Double.isFinite(value),
                "Invalid movement value"
        );

        return value;
    }

    // Validate rotation values.
    private static float angle(
            float value
    ) throws IOException {

        check(
                Float.isFinite(value),
                "Invalid angle"
        );

        return value;
    }

    // Read a strictly validated boolean.
    private static boolean flag(
            DataInput in
    ) throws IOException {

        int value = in.readUnsignedByte();

        check(
                value <= 1,
                "Invalid movement flag"
        );

        return value == 1;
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