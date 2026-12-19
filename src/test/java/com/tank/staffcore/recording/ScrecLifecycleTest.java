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
import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecLifecycle.Item;

public class ScrecLifecycleTest {

    private static final UUID WORLD = UUID.randomUUID();

    // Simulated recording header.
    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            WORLD,

            100,

            1000000000L,

            8,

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

        // High-precision spawn position.
        var pos = new Vec(

                -158.0360287317245,

                64,

                -0.0
        );

        var vel = new Vec(

                0.125,

                -0.42,

                0
        );

        // Boat without UUID or velocity.
        var boat = new Spawn(

                7,

                null,

                "minecraft:boat",

                pos,

                0,

                0,

                0,

                0,

                null
        );

        // Player reusing the boat's entity ID.
        var player = new Spawn(

                7,

                UUID.randomUUID(),

                "minecraft:player",

                pos,

                545.3671f,

                -0.0f,

                22.5f,

                -1,

                vel
        );

        // Pig with UUID and no velocity.
        var pig = new Spawn(

                9,

                UUID.randomUUID(),

                "minecraft:pig",

                pos,

                1,

                2,

                3,

                4,

                null
        );

        // Display entity with velocity and no UUID.
        var display = new Spawn(

                10,

                null,

                "minecraft:block_display",

                pos,

                1,

                2,

                3,

                4,

                vel
        );

        // Construct the simulated recording.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                // Spawn the boat.
                new RecordedEntry<>(
                        0L,
                        boat
                ),

                // Non-lifecycle camera event.
                new RecordedEntry<>(
                        1L,
                        camera
                ),

                // Spawn the pig.
                new RecordedEntry<>(
                        2L,
                        pig
                ),

                // Pig boards the boat.
                new RecordedEntry<>(
                        3L,

                        new Passengers(
                                7,
                                List.of(9)
                        )
                ),

                // Remove the boat.
                new RecordedEntry<>(
                        4L,
                        new Remove(7)
                ),

                // Player reuses the boat's entity ID.
                new RecordedEntry<>(
                        4L,
                        player
                ),

                // Spawn a display entity.
                new RecordedEntry<>(
                        5L,
                        display
                ),

                // Remove it at the exact recording endpoint.
                new RecordedEntry<>(
                        H.durationNanos(),
                        new Remove(10)
                )
        );

        var clip = new RecordingClip(

                H.observerId(),

                123,

                Duration.ofSeconds(1),

                base,

                camera,

                events
        );

        // Extract lifecycle events.
        var items = ScrecLifecycle.extract(clip);

        // Serialize and deserialize.
        byte[] data = encode(items);

        var copy = decode(data);

        // Camera and passenger events belong elsewhere.
        check(
                copy.size() == 6,
                "Camera and passengers excluded"
        );

        // Verify original event indices.
        check(
                copy.get(1).index() == 2
                        && copy.get(2).index() == 4,

                "Original indices"
        );

        // Verify all lifecycle fields.
        check(
                copy.equals(items),
                "Exact round trip"
        );

        // Verify deterministic output.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),

                "Stable encoding"
        );

        // Verify empty sections.
        check(
                decode(
                        encode(List.of())
                ).isEmpty(),

                "Empty section"
        );

        // Removal and spawning share a timestamp.
        check(
                copy.get(2).nanos() == copy.get(3).nanos(),
                "Equal times"
        );

        // Preserve events at the exact clip endpoint.
        check(
                copy.get(5).nanos() == H.durationNanos(),
                "Endpoint"
        );

        // Construct independent reconstruction states.
        var original = base.copy();

        var restored = base.copy();

        int next = 0;

        // Replay decoded lifecycle events in their original order.
        for (int i = 0; i < events.size(); i++) {

            var source = events.get(i);

            var event = source.data();

            // Substitute serialized lifecycle events.
            if (event instanceof Spawn
                    || event instanceof Remove) {

                var row = copy.get(next++);

                check(
                        row.index() == i
                                && row.nanos() == source.timestampNanos()
                                && row.data().equals(event),

                        "Exact event " + i
                );

                event = row.data();
            }

            // Apply original and restored events.
            original.apply(source.data());

            restored.apply(event);

            // Compare the complete entity states.
            check(
                    ScrecBaseline.extract(original).equals(
                            ScrecBaseline.extract(restored)
                    ),

                    "State after " + i
            );

            // Verify the pig boarded the boat.
            if (i == 3) {

                check(
                        restored.get(9).vehicleId() == 7,
                        "Mounted"
                );
            }

            // Verify vehicle removal detached its passenger.
            if (i == 4) {

                check(
                        restored.get(7) == null
                                && restored.get(9).vehicleId() == null,

                        "Vehicle removed and rider detached"
                );
            }

            // Verify ID reuse does not restore old passengers.
            if (i == 5) {

                check(
                        player.uuid().equals(
                                restored.get(7).uuid()
                        )
                                && restored.get(9).vehicleId() == null,

                        "Reused ID"
                );
            }
        }

        // Verify the display entity was removed.
        check(
                restored.get(10) == null,
                "Display removed"
        );

        // The original starting baseline should remain empty.
        check(
                base.size() == 0,
                "Original baseline untouched"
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

        ScrecLifecycle.read(in, H);

        // Ensure the following section remains untouched.
        check(
                in.read() == 42,
                "Section boundary"
        );

        // Reject truncated binary data.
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

                "Wrong signature"
        );

        // Reject excessive section sizes.
        reject(
                () -> decode(
                        put(
                                data,
                                4,
                                Integer.MAX_VALUE
                        )
                ),

                "Oversized"
        );

        // Reject negative event counts.
        reject(
                () -> decode(
                        put(data, 8, -1)
                ),

                "Negative count"
        );

        // Reject counts exceeding the original recording.
        reject(
                () -> decode(
                        put(data, 8, 9)
                ),

                "Count exceeds header"
        );

        // Reject unconsumed binary data.
        reject(
                () -> decode(
                        put(data, 8, 0)
                ),

                "Trailing bytes"
        );

        // Reject invalid original event indices.
        reject(
                () -> decode(
                        put(data, 12, 8)
                ),

                "Invalid index"
        );

        // First spawn has no UUID.
        // Its entity type begins at byte 32.

        // Corrupt the event type.
        reject(
                () -> decode(
                        change(data, 24, 99)
                ),

                "Unknown event"
        );

        // Corrupt the optional field flags.
        reject(
                () -> decode(
                        change(data, 29, 4)
                ),

                "Unknown flags"
        );

        // Corrupt the entity type length.
        reject(
                () -> decode(
                        change(data, 30, 127)
                ),

                "Type too long"
        );

        // Insert an invalid character into the entity type.
        reject(
                () -> decode(
                        change(data, 32, ' ')
                ),

                "Bad type"
        );

        // Corrupt the initial spawn position.
        var bad = ByteBuffer.wrap(
                data.clone()
        ).putDouble(

                32 + boat.type().length(),

                Double.NaN
        );

        reject(
                () -> decode(bad.array()),
                "Invalid position"
        );

        // Reject negative event timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        -1,
                                        boat
                                )
                        )
                ),

                "Negative time"
        );

        // Reject events after the recording endpoint.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        H.durationNanos() + 1,
                                        pig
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
                                        boat
                                ),

                                new Item(
                                        1,
                                        1,
                                        pig
                                )
                        )
                ),

                "Backwards time"
        );

        // Reject duplicate recording indices.
        reject(
                () -> encode(
                        List.of(

                                new Item(
                                        1,
                                        1,
                                        boat
                                ),

                                new Item(
                                        1,
                                        2,
                                        pig
                                )
                        )
                ),

                "Duplicate index"
        );

        // Reject unrelated event types.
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

    // Serialize lifecycle events into memory.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecLifecycle.write(

                new DataOutputStream(bytes),

                H,

                items
        );

        return bytes.toByteArray();
    }

    // Deserialize lifecycle events.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        return ScrecLifecycle.read(

                new DataInputStream(
                        new ByteArrayInputStream(data)
                ),

                H
        );
    }

    // Replace a four-byte integer.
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

    // Replace a single byte.
    private static byte[] change(
            byte[] data,
            int offset,
            int value
    ) {

        var copy = data.clone();

        copy[offset] = (byte) value;

        return copy;
    }

    // Support operations throwing IOException.
    private interface Action {

        void run() throws IOException;
    }

    // Check that malformed data is rejected.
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