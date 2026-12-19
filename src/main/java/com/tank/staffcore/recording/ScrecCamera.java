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
import java.util.UUID;

import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.CameraInputCapture.Confirmation;
import com.tank.staffcore.recording.CameraInputCapture.Correction;
import com.tank.staffcore.recording.CameraInputCapture.Feet;
import com.tank.staffcore.recording.CameraInputCapture.Input;
import com.tank.staffcore.recording.CameraInputCapture.Look;
import com.tank.staffcore.recording.CameraInputCapture.Rotation;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class ScrecCamera {
    
    private ScrecCamera() {}

    // ASCII identifier for camera section v1
    private static final int CAM1 = 0x43414D31;

    // prevent excessively large camera sections
    private static final int MAX_BYTES = 24 * 1024 * 1024;

    private static final int MAX_EVENTS = 120_000;

    // binary identifiers for each camera event type
    private static final int FRAME = 1;
    private static final int INPUT = 2;
    private static final int CORRECTION = 3;
    private static final int CONFIRMATION = 4;
    private static final int ROTATION = 5;

    // one camera event
    // preserve the original index across all recording events
    public record Item(

            int index,

            long nanos,

            RecordingEvent data
    ) {}

    // complete camera track
    public record Track(

            CameraFrame start,

            List<Item> items
    ) {

        public Track {
            items = List.copyOf(items);
        }
    }

    // extract camera-related events from a recording clip
    public static Track extract(
            RecordingClip clip
    ) {

        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            var e = entry.data();

            if (e instanceof CameraFrame
                    || e instanceof Input
                    || e instanceof Correction
                    || e instanceof Confirmation
                    || e instanceof Rotation) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                e
                        )
                );
            }

            index++;
        }

        return new Track(
                clip.camera(),
                items
        );
    }

    // serialize a complete camera section
    public static void write(
            DataOutput out,
            ScrecHeader h,
            Track track
    ) throws IOException {

        check(
                track.items().size() <= MAX_EVENTS,
                "Too many camera events"
        );

        // build the section separately
        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // store the camera state at the beginning of the clip
        writeFrame(
                body,
                h,
                track.start()
        );

        // store the no. of camera events
        body.writeInt(
                track.items().size()
        );

        Item previous = null;

        // serialize every camera event
        for (var item : track.items()) {

            validate(
                    h,
                    previous,
                    item
            );

            // preserve the original event index
            body.writeInt(
                    item.index()
            );

            // preserve the clip-relative timestamp
            body.writeLong(
                    item.nanos()
            );

            // serialize event itself
            writeEvent(
                    body,
                    h,
                    item.data()
            );

            previous = item;

        }
        
        check(
                bytes.size() <= MAX_BYTES,
                "Camera section too large"
        );

        // write section identifier
        out.writeInt(CAM1);

        // write section length
        out.writeInt(bytes.size());

        // write the complete camera payload
        out.write(
                bytes.toByteArray()
        );
    }

    // deserialize a complete camera section
    public static Track read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        // validate the section identifier
        check(
                in.readInt() == CAM1,
                "Expected CAM1"
        );

        int size = in.readInt();

        // validate the size before allocating memory
        check(
                size > 0 && size <= MAX_BYTES,
                "Invalid camera section size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        // restrict reading to this camera section
        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        // read the starting camera
        var start = readFrame(body, h);

        int count = body.readInt();

        check(
                count >= 0
                        && count <= MAX_EVENTS
                        && count <= h.eventCount(),

                "Invalid camera event count"
        );

        var items = new ArrayList<Item>();

        Item previous = null;

        for (int i = 0; i < count; i++) {

            var item = new Item(

                    body.readInt(),

                    body.readLong(),
                    
                    readEvent(body, h)
            );

            validate(
                    h,
                    previous,
                    item
            );

            items.add(item);

            previous = item;
        }

        // ensure all declared section bytes were consumed
        check(
                body.available() == 0,
                "Unexpected bytes in CAM1"
        );

        return new Track(
                start,
                items
        );
    }

    // validate event boundaries and chronological ordering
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

                    "Camera events out of order"
            );
        }
    }

    // serialize individual camera events
    private static void writeEvent(
            DataOutput out,
            ScrecHeader h,
            RecordingEvent e
    ) throws IOException {

        switch (e) {

            // server camera snapshot
            case CameraFrame frame -> {

                out.writeByte(FRAME);

                writeFrame(
                        out,
                        h,
                        frame
                );
            }

            // raw client movement or rotation
            case Input input -> {

                out.writeByte(INPUT);

                writeParts(
                        out,
                        input.feet(),
                        input.look()
                );

                out.writeBoolean(
                        input.onGround()
                );
            }

            // server position and rotation correction
            case Correction c -> {

                out.writeByte(CORRECTION);

                out.writeInt(
                        c.teleportId()
                );

                writeVec(
                        out,
                        c.position()
                );

                writeVec(
                        out,
                        c.velocity()
                );

                writeLook(
                        out,
                        c.look()
                );

                out.writeInt(
                        c.relativeMask()
                );
            }

            // client teleport confirmation
            case Confirmation c -> {

                out.writeByte(CONFIRMATION);

                out.writeInt(
                        c.teleportId()
                );

                writeParts(
                        out,
                        c.feet(),
                        c.look()
                );
            }

            // server-controlled camera rotation
            case Rotation r -> {

                out.writeByte(ROTATION);

                writeLook(
                        out,
                        r.look()
                );

                out.writeBoolean(
                        r.relativeYaw()
                );

                out.writeBoolean(
                        r.relativePitch()
                );
            }

            default -> throw new IOException(
                    "Not a camera event"
            );
        }
    }

    // deserialize individual camera events
    private static RecordingEvent readEvent(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        return switch (in.readUnsignedByte()) {

            case FRAME -> readFrame(
                    in,
                    h
            );

            case INPUT -> new Input(

                    readFeet(in),

                    optionalLook(in),

                    flag(in)
            );

            case CORRECTION -> new Correction(

                    in.readInt(),

                    readVec(in),

                    readVec(in),

                    readLook(in),

                    in.readInt()
            );

            case CONFIRMATION -> new Confirmation(

                    in.readInt(),

                    readFeet(in),

                    optionalLook(in)
            );

            case ROTATION -> new Rotation(

                    readLook(in),

                    flag(in),

                    flag(in)
            );

            default -> throw new IOException(
                    "Unknown camera event"
            );
        };
    }

    // serialize a complete camera frame
    private static void writeFrame(
            DataOutput out,
            ScrecHeader h,
            CameraFrame f
    ) throws IOException {

        // the world uuid is already stored in the header
        check(
                h.worldId().equals(f.worldId()),
                "Camera world mismatch"
        );

        // store eye position
        writeVec(
                out,
                new Vec(
                        f.x(),
                        f.y(),
                        f.z()
                )
        );

        // store camera rotation
        writeLook(
                out,
                new Look(
                        f.yaw(),
                        f.pitch()
                )
        );

        // validate the pose before writing it
        check(
                validPose(f.pose()),
                "Invalid camera pose"
        );

        // store the pose length and contents
        out.writeByte(
                f.pose().length()
        );

        out.writeBytes(
                f.pose()
        );

        // store flight status
        out.writeBoolean(
                f.flying()
        );

        // store an optional spectator target
        UUID target = f.spectatorTarget();

        out.writeBoolean(
                target != null
        );

        if (target != null) {

            out.writeLong(
                    target.getMostSignificantBits()
            );

            out.writeLong(
                    target.getLeastSignificantBits()
            );
        }
    }

    // deserialize a complete camera frame
    private static CameraFrame readFrame(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        var p = readVec(in);

        var look = readLook(in);

        // read the encoded pose
        byte[] bytes = new byte[
                in.readUnsignedByte()
        ];

        in.readFully(bytes);

        String pose = new String(
                bytes,
                java.nio.charset.StandardCharsets.US_ASCII
        );

        check(
                validPose(pose),
                "Invalid camera pose"
        );

        boolean flying = flag(in);

        // read the spectator target when present
        UUID target = flag(in)

                ? new UUID(
                        in.readLong(),
                        in.readLong()
                )

                : null;

        return new CameraFrame(

                h.worldId(),

                p.x(),

                p.y(),

                p.z(),

                look.yaw(),

                look.pitch(),

                pose,

                flying,

                target
        );
    }

    // restrict pose names to valid identifier characters
    private static boolean validPose(
            String pose
    ) {

        return pose != null
                && pose.matches("[A-Z0-9_]{1,64}");
    }

    // store optional feet positions and rotations
    private static void writeParts(
            DataOutput out,
            Feet feet,
            Look look
    ) throws IOException {

        // indicate whether position information exists
        out.writeBoolean(
                feet != null
        );

        if (feet != null) {

            writeVec(
                    out,
                    new Vec(
                            feet.x(),
                            feet.y(),
                            feet.z()
                    )
            );
        }
// Indicate whether rotation information exists.
        out.writeBoolean(
                look != null
        );

        if (look != null) {

            writeLook(
                    out,
                    look
            );
        }
    }

    // Read an optional feet position.
    private static Feet readFeet(
            DataInput in
    ) throws IOException {

        if (!flag(in)) {
            return null;
        }

        var v = readVec(in);

        return new Feet(
                v.x(),
                v.y(),
                v.z()
        );
    }

    // Read an optional rotation.
    private static Look optionalLook(
            DataInput in
    ) throws IOException {

        return flag(in)
                ? readLook(in)
                : null;
    }

    // Read a strictly validated boolean.
    private static boolean flag(
            DataInput in
    ) throws IOException {

        int b = in.readUnsignedByte();

        check(
                b <= 1,
                "Invalid camera flag"
        );

        return b == 1;
    }

    // Store a three-dimensional vector.
    private static void writeVec(
            DataOutput out,
            Vec v
    ) throws IOException {

        checkVec(v);

        out.writeDouble(v.x());

        out.writeDouble(v.y());

        out.writeDouble(v.z());
    }

    // Read a three-dimensional vector.
    private static Vec readVec(
            DataInput in
    ) throws IOException {

        var v = new Vec(

                in.readDouble(),

                in.readDouble(),

                in.readDouble()
        );

        checkVec(v);

        return v;
    }

    // Reject NaN and infinite coordinates.
    private static void checkVec(
            Vec v
    ) throws IOException {

        check(
                Double.isFinite(v.x())
                        && Double.isFinite(v.y())
                        && Double.isFinite(v.z()),

                "Non-finite camera vector"
        );
    }

    // Store camera yaw and pitch.
    private static void writeLook(
            DataOutput out,
            Look look
    ) throws IOException {

        checkLook(look);

        out.writeFloat(
                look.yaw()
        );

        out.writeFloat(
                look.pitch()
        );
    }

    // Read camera yaw and pitch.
    private static Look readLook(
            DataInput in
    ) throws IOException {

        var look = new Look(

                in.readFloat(),

                in.readFloat()
        );

        checkLook(look);

        return look;
    }

    // Reject invalid rotations.
    private static void checkLook(
            Look look
    ) throws IOException {

        check(
                Float.isFinite(look.yaw())
                        && Float.isFinite(look.pitch()),

                "Non-finite look"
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
