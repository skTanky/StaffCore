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

import com.tank.staffcore.recording.EffectsCapture.*;
import com.tank.staffcore.recording.EffectsCapture.EntitySound;
import com.tank.staffcore.recording.EffectsCapture.Particles;
import com.tank.staffcore.recording.EffectsCapture.SoundInfo;
import com.tank.staffcore.recording.EffectsCapture.WorldSound;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Animation;
import com.tank.staffcore.recording.MovementCapture.Damage;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class ScrecEffects {

    private ScrecEffects() {}

    // ASCII identifier for playback effects version 1.
    private static final int EFX1 = 0x45465831;

    // Maximum serialized effect section size.
    private static final int MAX_BYTES =
            16 * 1024 * 1024;

    // One recorded playback effect.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Extract all supported effects from a recording.
    public static List<Item> extract(
            RecordingClip clip
    ) {

        var result = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            if (tag(entry.data()) != 0) {

                result.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                entry.data()
                        )
                );
            }

            index++;
        }

        return List.copyOf(result);
    }

    // Assign a binary identifier to each effect type.
    private static int tag(RecordingEvent e) {

        return switch (e) {

            case Animation a -> 1;

            case Swing s -> 2;

            case Hurt h -> 3;

            case Damage d -> 4;

            case WorldSound w -> 5;

            case EntitySound s -> 6;

            case Particles p -> 7;

            default -> 0;
        };
    }

    // Serialize the complete effects section.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            List<Item> items
    ) throws IOException {

        count(h, items.size());

        var bytes = new ByteArrayOutputStream();

        var body = new DataOutputStream(bytes);

        // Number of recorded effects.
        body.writeInt(items.size());

        Item prev = null;

        for (var item : items) {

            order(
                    h,
                    prev,
                    item.index(),
                    item.nanos()
            );

            // Original recording index.
            body.writeInt(item.index());

            // Clip-relative timestamp.
            body.writeLong(item.nanos());

            // Effect type.
            body.writeByte(
                    tag(item.data())
            );

            // Effect-specific information.
            writeEvent(
                    body,
                    item.data()
            );

            check(
                    bytes.size() <= MAX_BYTES,
                    "EFX1 too large"
            );

            prev = item;
        }

        // Write section identifier and length.
        out.writeInt(EFX1);

        out.writeInt(bytes.size());

        out.write(bytes.toByteArray());
    }

    // Deserialize the complete effects section.
    public static List<Item> read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == EFX1,
                "Missing EFX1"
        );

        int size = in.readInt();

        check(
                size >= 4 && size <= MAX_BYTES,
                "Invalid EFX1 size"
        );

        byte[] bytes = new byte[size];

        in.readFully(bytes);

        var body = new DataInputStream(
                new ByteArrayInputStream(bytes)
        );

        int n = body.readInt();

        count(h, n);

        var items = new ArrayList<Item>();

        Item prev = null;

        for (int i = 0; i < n; i++) {

            int index = body.readInt();

            long nanos = body.readLong();

            order(
                    h,
                    prev,
                    index,
                    nanos
            );

            prev = new Item(
                    index,
                    nanos,
                    readEvent(body)
            );

            items.add(prev);
        }

        // Reject unconsumed effect data.
        check(
                body.read() == -1,
                "Unused EFX1 bytes"
        );

        return List.copyOf(items);
    }

    // Serialize an individual effect.
    private static void writeEvent(
            DataOutput out,
            RecordingEvent e
    ) throws IOException {

        switch (e) {

            // General entity animations.
            case Animation a -> {

                out.writeInt(a.entityId());

                text(out, a.type(), false);
            }

            // Main-hand and offhand swings.
            case Swing s -> {

                out.writeInt(s.entityId());

                text(out, s.hand(), false);

                text(out, s.type(), false);

                out.writeInt(
                        nonnegative(s.durationTicks())
                );
            }

            // Directional hurt animation.
            case Hurt h -> {

                out.writeInt(h.entityId());

                out.writeFloat(
                        finite(h.yaw())
                );
            }

            // Damage event and its optional source.
            case Damage d -> {

                out.writeInt(d.entityId());

                text(out, d.damageType(), false);

                out.writeInt(d.rawCauseId());

                out.writeInt(d.rawDirectId());

                out.writeBoolean(
                        d.sourcePosition() != null
                );

                if (d.sourcePosition() != null) {

                    vec(out, d.sourcePosition());
                }
            }

            // Sound originating at a world position.
            case WorldSound w -> {

                vec(out, w.position());

                sound(out, w.sound());
            }

            // Sound attached to a moving entity.
            case EntitySound s -> {

                out.writeInt(s.entityId());

                sound(out, s.sound());
            }

            // Particle effect.
            case Particles p -> {

                text(out, p.type(), false);

                vec(out, p.position());

                vec(out, p.offset());

                vec(out, p.maxSpeed());

                out.writeInt(
                        nonnegative(p.count())
                );

                out.writeBoolean(p.longDistance());

                out.writeBoolean(p.alwaysShow());

                text(out, p.randomization(), false);

                text(out, p.itemType(), true);
            }

            default -> throw new IOException(
                    "Unsupported effect"
            );
        }
    }

    // Deserialize an individual effect.
    private static RecordingEvent readEvent(
            DataInput in
    ) throws IOException {

        return switch (in.readUnsignedByte()) {

            case 1 -> new Animation(
                    in.readInt(),
                    text(in, false)
            );

            case 2 -> new Swing(
                    in.readInt(),
                    text(in, false),
                    text(in, false),
                    nonnegative(in.readInt())
            );

            case 3 -> new Hurt(
                    in.readInt(),
                    finite(in.readFloat())
            );

            case 4 -> new Damage(
                    in.readInt(),
                    text(in, false),
                    in.readInt(),
                    in.readInt(),
                    flag(in) ? vec(in) : null
            );

            case 5 -> new WorldSound(
                    vec(in),
                    sound(in)
            );

            case 6 -> new EntitySound(
                    in.readInt(),
                    sound(in)
            );

            case 7 -> new Particles(
                    text(in, false),
                    vec(in),
                    vec(in),
                    vec(in),
                    nonnegative(in.readInt()),
                    flag(in),
                    flag(in),
                    text(in, false),
                    text(in, true)
            );

            default -> throw new IOException(
                    "Unknown effect tag"
            );
        };
    }

    // Serialize shared sound information.
    private static void sound(
            DataOutput out,
            SoundInfo s
    ) throws IOException {

        check(
                s != null,
                "Missing sound"
        );

        text(out, s.key(), true);

        text(out, s.category(), true);

        out.writeFloat(
                finite(s.volume())
        );

        out.writeFloat(
                finite(s.pitch())
        );

        out.writeLong(s.seed());

        // Optional custom sound range.
        out.writeBoolean(
                s.range() != null
        );

        if (s.range() != null) {

            out.writeFloat(
                    finite(s.range())
            );
        }
    }

    // Deserialize shared sound information.
    private static SoundInfo sound(
            DataInput in
    ) throws IOException {

        return new SoundInfo(

                text(in, true),

                text(in, true),

                finite(in.readFloat()),

                finite(in.readFloat()),

                in.readLong(),

                flag(in)
                        ? finite(in.readFloat())
                        : null
        );
    }

    // Serialize a full-precision vector.
    private static void vec(
            DataOutput out,
            Vec v
    ) throws IOException {

        validate(v);

        out.writeDouble(v.x());

        out.writeDouble(v.y());

        out.writeDouble(v.z());
    }

    // Deserialize a full-precision vector.
    private static Vec vec(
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

    // Reject missing or non-finite vectors.
    private static void validate(
            Vec v
    ) throws IOException {

        check(
                v != null
                        && Double.isFinite(v.x())
                        && Double.isFinite(v.y())
                        && Double.isFinite(v.z()),
                "Invalid effect vector"
        );
    }

    // Serialize effect identifiers and enum names.
    // Zero length represents an absent optional field.
    private static void text(
            DataOutput out,
            String s,
            boolean optional
    ) throws IOException {

        if (s == null && optional) {

            out.writeShort(0);

            return;
        }

        check(
                s != null
                        && s.length() <= 1024
                        && !s.isEmpty()
                        && s.chars().allMatch(
                                c -> c >= 33 && c <= 126
                        ),
                "Invalid effect text"
        );

        out.writeShort(s.length());

        out.writeBytes(s);
    }

    // Deserialize effect identifiers and enum names.
    private static String text(
            DataInput in,
            boolean optional
    ) throws IOException {

        int n = in.readUnsignedShort();

        if (n == 0 && optional) {

            return null;
        }

        check(
                n > 0 && n <= 1024,
                "Invalid text length"
        );

        byte[] bytes = new byte[n];

        in.readFully(bytes);

        for (byte b : bytes) {

            check(
                    b >= 33 && b <= 126,
                    "Invalid effect text"
            );
        }

        return new String(
                bytes,
                StandardCharsets.US_ASCII
        );
    }

    // Strict boolean decoding.
    private static boolean flag(
            DataInput in
    ) throws IOException {

        int b = in.readUnsignedByte();

        check(
                b <= 1,
                "Invalid flag"
        );

        return b == 1;
    }

    // Reject NaN and infinite values.
    private static float finite(
            float value
    ) throws IOException {

        check(
                Float.isFinite(value),
                "Invalid effect number"
        );

        return value;
    }

    // Reject negative durations and particle counts.
    private static int nonnegative(
            int value
    ) throws IOException {

        check(
                value >= 0,
                "Negative duration or particle count"
        );

        return value;
    }

    // Validate effect count.
    private static void count(
            ScrecHeader h,
            int n
    ) throws IOException {

        check(
                n >= 0
                        && n <= 120_000
                        && n <= h.eventCount(),
                "Invalid effect count"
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
                index >= 0
                        && index < h.eventCount(),
                "Invalid effect index"
        );

        check(
                nanos >= 0
                        && nanos <= h.durationNanos(),
                "Invalid effect time"
        );

        check(
                prev == null
                        || (index > prev.index()
                        && nanos >= prev.nanos()),
                "Effects out of order"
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