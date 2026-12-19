package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecSync.Item;

public class ScrecSyncTest {

    private static final UUID WORLD = UUID.randomUUID();

    // Simulated recording header.
    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            WORLD,

            100,

            1000000000L,

            5,

            0,

            0,

            0
    );

    public static void main(
            String[] args
    ) throws IOException {

        // Construct an empty entity baseline.
        var base = new EntityBaseline(

                new PlayerSnapshot(
                        WORLD,
                        List.of()
                ),

                new EntitySnapshot(
                        WORLD,
                        List.of()
                )
        );

        var zero = new Vec(0, 0, 0);

        // Spawn a simulated player.
        base.apply(
                new Spawn(

                        7,

                        UUID.randomUUID(),

                        "minecraft:player",

                        zero,

                        0,

                        0,

                        0,

                        0,

                        zero
                )
        );

        // A camera frame that should be excluded.
        var camera = new CameraFrame(

                WORLD,

                0,

                65,

                0,

                0,

                0,

                "STANDING",

                false,

                null
        );

        // Absolute position synchronisation.
        var sync = new PositionSync(

                7,

                new Vec(
                        -158.0360287317245,
                        64,
                        -509.5
                ),

                new Vec(
                        1,
                        0.42,
                        -0.0
                ),

                30,

                -0.0f,

                true
        );

        // Mixed relative and absolute teleport.
        var mixed = new Teleport(

                7,

                new Vec(
                        5,
                        70,
                        -3
                ),

                new Vec(
                        2,
                        1,
                        0
                ),

                15,

                0,

                1 | 4 | 8 | 32,

                false
        );

        // Fully absolute teleport.
        var absolute = new Teleport(

                7,

                zero,

                new Vec(
                        1,
                        0,
                        0
                ),

                0,

                0,

                0,

                true
        );

        // Teleport that rotates existing velocity.
        var rotate = new Teleport(

                7,

                zero,

                zero,

                90,

                0,

                256 | 224,

                true
        );

        // Construct a mixed recording.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                new RecordedEntry<>(
                        0L,
                        sync
                ),

                new RecordedEntry<>(
                        1L,
                        camera
                ),

                new RecordedEntry<>(
                        1L,
                        mixed
                ),

                new RecordedEntry<>(
                        1L,
                        absolute
                ),

                new RecordedEntry<>(
                        H.durationNanos(),
                        rotate
                )
        );

        // Construct a recording clip.
        var clip = new RecordingClip(

                H.observerId(),

                123,

                Duration.ofSeconds(1),

                base,

                camera,

                events
        );

        // Extract synchronisation events.
        var items = ScrecSync.extract(clip);

        // Serialize and deserialize the events.
        byte[] data = encode(items);

        var copy = decode(data);

        // Verify the exact expected binary length.
        check(
                data.length == 12 + 4 * 78,
                "Fixed size"
        );

        // Verify camera events were excluded.
        check(
                copy.size() == 4
                        && copy.get(1).index() == 2,

                "Camera skipped"
        );

        // Verify equal timestamps remain valid.
        check(
                copy.get(1).nanos() == copy.get(2).nanos(),
                "Equal timestamps"
        );

        // Verify complete event equality.
        check(
                copy.equals(items),
                "Exact round trip"
        );

        // Re-encoding should produce identical bytes.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),

                "Stable bytes"
        );

        // Test an empty synchronisation section.
        check(
                decode(
                        encode(List.of())
                ).isEmpty(),

                "Empty section"
        );

        // Construct two independent reconstruction states.
        var before = base.copy();

        var after = base.copy();

        // Compare every original and reconstructed event.
        for (var item : copy) {

            var source = events.get(item.index());

            check(
                    source.timestampNanos() == item.nanos()
                            && source.data().equals(item.data()),

                    "Exact event " + item.index()
            );

            before.apply(source.data());

            after.apply(item.data());

            check(
                    before.get(7).equals(
                            after.get(7)
                    ),

                    "State after " + item.index()
            );
        }

        // Verify velocity rotation was preserved.
        check(
                Math.abs(
                        Math.abs(
                                after.get(7).velocity().z()
                        ) - 1
                ) < 1e-9,

                "Rotated velocity"
        );

        // Test all 512 combinations of the nine relative flags.
        for (int mask = 0; mask < 512; mask++) {

            var t = new Teleport(

                    7,

                    mixed.position(),

                    mixed.velocity(),

                    15,

                    -5,

                    mask,

                    false
            );

            var row = new Item(
                    0,
                    0,
                    t
            );

            // Serialize and restore this flag combination.
            var restored = decode(
                    encode(
                            List.of(row)
                    )
            ).get(0);

            var a = base.copy();

            var b = base.copy();

            // Establish identical starting positions.
            a.apply(sync);

            b.apply(sync);

            // Compare original and restored teleports.
            a.apply(t);

            b.apply(restored.data());

            if (!row.equals(restored)
                    || !a.get(7).equals(b.get(7))) {

                throw new AssertionError(
                        "Mask " + mask
                );
            }
        }

        System.out.println(
                "PASS All 512 mask combinations"
        );

        // Simulate another recording section.
        byte[] joined = Arrays.copyOf(

                data,

                data.length + 1
        );

        joined[data.length] = 42;

        var in = new DataInputStream(
                new ByteArrayInputStream(joined)
        );

        ScrecSync.read(in, H);

        check(
                in.read() == 42,
                "Section boundary"
        );

        // Reject truncated data.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),

                "Truncated"
        );

        // Reject an incorrect section identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),

                "Wrong tag"
        );

        // Reject an impossibly short section.
        reject(
                () -> decode(
                        put(data, 4, 3)
                ),

                "Short section"
        );

        // Reject an incorrect declared section size.
        reject(
                () -> decode(
                        put(
                                data,
                                4,
                                Integer.MAX_VALUE
                        )
                ),

                "Size mismatch"
        );

        // Reject negative event counts.
        reject(
                () -> decode(
                        put(data, 8, -1)
                ),

                "Negative count"
        );

        // Reject counts exceeding the recording header.
        reject(
                () -> decode(
                        put(data, 8, 6)
                ),

                "Count exceeds header"
        );

        // Reject invalid original event indices.
        reject(
                () -> decode(
                        put(data, 12, 5)
                ),

                "Invalid index"
        );

        // Corrupt the first event's type identifier.
        var bad = data.clone();

        bad[24] = 99;

        reject(
                () -> decode(bad),
                "Unknown event"
        );

        // Corrupt the position.
        reject(
                () -> decode(
                        ByteBuffer.wrap(
                                data.clone()
                        ).putDouble(
                                29,
                                Double.NaN
                        ).array()
                ),

                "Invalid position"
        );

        // Corrupt the velocity.
        reject(
                () -> decode(
                        ByteBuffer.wrap(
                                data.clone()
                        ).putDouble(
                                53,
                                Double.NaN
                        ).array()
                ),

                "Invalid velocity"
        );

        // Corrupt the yaw.
        reject(
                () -> decode(
                        put(
                                data,
                                77,
                                Float.floatToIntBits(Float.NaN)
                        )
                ),

                "Invalid yaw"
        );

        // Position synchronisation cannot use relative flags.
        reject(
                () -> decode(
                        put(data, 85, 1)
                ),

                "Relative sync rejected"
        );

        // Corrupt the ground status.
        var ground = data.clone();

        ground[89] = 2;

        reject(
                () -> decode(ground),
                "Invalid ground flag"
        );

        // Reject negative timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        -1,
                                        sync
                                )
                        )
                ),

                "Negative time"
        );

        // Reject events beyond the recording endpoint.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        H.durationNanos() + 1,
                                        sync
                                )
                        )
                ),

                "After end"
        );

        // Reject backwards timestamps.
        reject(
                () -> encode(
                        List.of(

                                new Item(
                                        0,
                                        2,
                                        sync
                                ),

                                new Item(
                                        1,
                                        1,
                                        mixed
                                )
                        )
                ),

                "Backwards time"
        );

        // Reject duplicate event indices.
        reject(
                () -> encode(
                        List.of(

                                new Item(
                                        0,
                                        1,
                                        sync
                                ),

                                new Item(
                                        0,
                                        2,
                                        mixed
                                )
                        )
                ),

                "Duplicate index"
        );

        // Reject unsupported camera events.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        camera
                                )
                        )
                ),

                "Wrong event type"
        );
    }

    // Serialize a synchronisation section into memory.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecSync.write(

                new DataOutputStream(bytes),

                H,

                items
        );

        return bytes.toByteArray();
    }

    // Deserialize a synchronisation section.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        return ScrecSync.read(

                new DataInputStream(
                        new ByteArrayInputStream(data)
                ),

                H
        );
    }

    // Replace an integer at a specific binary offset.
    private static byte[] put(
            byte[] data,
            int offset,
            int value
    ) {

        return ByteBuffer.wrap(
                data.clone()
        ).putInt(
                offset,
                value
        ).array();
    }

    // Support operations throwing IOException.
    private interface Action {

        void run() throws IOException;
    }

    // Confirm malformed data is rejected.
    private static void reject(
            Action action,
            String label
    ) {

        try {

            action.run();

            throw new AssertionError(label);

        } catch (IOException expected) {

            System.out.println("PASS " + label);
        }
    }

    // Standard assertion helper.
    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {
            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}