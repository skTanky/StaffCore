package com.tank.staffcore.recording;

import java.io.*;
import java.nio.ByteBuffer;
import java.time.*;
import java.util.*;

import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecCamera.*;

public class ScrecCameraTest {

    public static void main(
            String[] args
    ) throws IOException {

        UUID world = UUID.randomUUID();

        // Construct a simulated entity baseline.
        var base = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of()
                ),

                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        // Starting camera with negative coordinates.
        var start = new CameraFrame(

                world,

                -158.0360287317245,

                65.62,

                -507.96,

                -0.0f,

                -90f,

                "STANDING",

                false,

                null
        );

        // Ending camera with flight, pose and spectator target.
        var end = new CameraFrame(

                world,

                -0.0,

                81.27,

                -499.123456789,

                545.3671f,

                90f,

                "SNEAKING",

                true,

                UUID.randomUUID()
        );

        // Simulated client inputs.
        var feet = new Feet(

                -123.45678901234,

                64,

                -0.0
        );

        var look = new Look(

                273.83124f,

                -6.7200537f
        );

        // Construct a recording containing different events.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                // Position-only movement.
                new RecordedEntry<>(
                        0L,
                        new Input(
                                feet,
                                null,
                                true
                        )
                ),

                // Non-camera event.
                new RecordedEntry<>(
                        1L,
                        new MovementCapture.Remove(77)
                ),

                // Rotation-only input.
                new RecordedEntry<>(
                        1L,
                        new Input(
                                null,
                                look,
                                false
                        )
                ),

                // Combined position and rotation.
                new RecordedEntry<>(
                        1L,
                        new Input(
                                feet,
                                look,
                                true
                        )
                ),

                // Server teleport correction.
                new RecordedEntry<>(
                        2L,
                        new Correction(

                                33,

                                new Vec(
                                        5,
                                        0,
                                        -5
                                ),

                                new Vec(
                                        -0.25,
                                        0.01,
                                        0
                                ),

                                look,

                                511
                        )
                ),

                // Confirmation without position or rotation.
                new RecordedEntry<>(
                        99L,
                        new Confirmation(
                                33,
                                null,
                                null
                        )
                ),

                // Confirmation with position and rotation.
                new RecordedEntry<>(
                        101L,
                        new Confirmation(
                                34,
                                feet,
                                look
                        )
                ),

                // Server-controlled rotation.
                new RecordedEntry<>(
                        102L,
                        new Rotation(
                                look,
                                true,
                                false
                        )
                ),

                // Camera frame at the exact end of the clip.
                new RecordedEntry<>(
                        1000000000L,
                        end
                )
        );

        // Construct a one-second recording.
        var clip = new RecordingClip(

                UUID.randomUUID(),

                123,

                Duration.ofSeconds(1),

                base,

                start,

                events
        );

        // Save the recording.
        var saved = new ClipManager().save(

                new EvidenceClip(
                        clip,
                        List.of()
                )
        );

        // Create the recording header.
        var h = ScrecExport.header(
                saved,
                Instant.now()
        );

        // Extract the camera track.
        var track = ScrecCamera.extract(clip);

        // Serialize the camera track.
        byte[] data = encode(
                h,
                track
        );

        // Combine the recording header and camera section.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        h.write(out);

        out.write(data);

        // Simulate the next recording section.
        out.writeByte(42);

        var in = new DataInputStream(

                new ByteArrayInputStream(
                        bytes.toByteArray()
                )
        );

        // Read the header and camera section.
        var copy = ScrecCamera.read(

                in,

                ScrecHeader.read(in)
        );

        // Ensure the following section remains untouched.
        check(
                in.read() == 42,
                "Section boundary"
        );

        // Verify the starting frame was preserved exactly.
        check(
                copy.start().equals(start),
                "Starting frame"
        );

        // Verify non-camera events were excluded.
        check(
                copy.items().size() == 8,
                "Non-camera event skipped"
        );

        // Verify the original event index was preserved.
        check(
                copy.items().get(1).index() == 2,
                "Original index"
        );

        // Verify events sharing timestamps remain valid.
        check(
                copy.items().get(2).nanos() == 1,
                "Equal timestamps"
        );

        // Compare every decoded event to its original.
        for (var item : copy.items()) {

            var expected = events.get(
                    item.index()
            );

            check(
                    item.nanos() == expected.timestampNanos()
                            && item.data().equals(
                                    expected.data()
                            ),

                    "Exact event " + item.index()
            );
        }

        // Test a stationary camera with no updates.
        var empty = new Track(

                start,

                List.of()
        );

        check(
                decode(
                        h,
                        encode(h, empty)
                ).equals(empty),

                "No updates"
        );

        // Reject incomplete camera data.
        reject(
                () -> decode(
                        h,
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),

                "Truncated"
        );

        // Reject a corrupted section identifier.
        reject(
                () -> decode(
                        h,
                        put(data, 0, 0)
                ),

                "Bad signature"
        );

        // Reject excessive declared section sizes.
        reject(
                () -> decode(
                        h,
                        put(
                                data,
                                4,
                                Integer.MAX_VALUE
                        )
                ),

                "Oversized"
        );

        // Reject negative section sizes.
        reject(
                () -> decode(
                        h,
                        put(data, 4, -1)
                ),

                "Negative size"
        );

        // Calculate the first event's binary offset.
        int first = encode(
                h,
                empty
        ).length;

        // Reject negative event counts.
        reject(
                () -> decode(
                        h,
                        put(
                                data,
                                first - 4,
                                -1
                        )
                ),

                "Negative count"
        );

        // Reject unconsumed section data.
        reject(
                () -> decode(
                        h,
                        put(
                                data,
                                first - 4,
                                0
                        )
                ),

                "Trailing data"
        );

        // Reject an index outside the original recording.
        reject(
                () -> decode(
                        h,
                        put(
                                data,
                                first,
                                h.eventCount()
                        )
                ),

                "Invalid index"
        );

        // Corrupt the first event's type identifier.
        var bad = data.clone();

        bad[first + 12] = 99;

        reject(
                () -> decode(h, bad),
                "Unknown tag"
        );

        // Corrupt the starting X coordinate.
        var nan = ByteBuffer.wrap(
                data.clone()
        ).putDouble(
                8,
                Double.NaN
        ).array();

        reject(
                () -> decode(h, nan),
                "Invalid coordinate"
        );

        // Reject a negative camera timestamp.
        reject(
                () -> encode(
                        h,
                        new Track(
                                start,
                                List.of(
                                        new Item(
                                                0,
                                                -1,
                                                end
                                        )
                                )
                        )
                ),

                "Negative time"
        );

        // Reject an event beyond the recording duration.
        reject(
                () -> encode(
                        h,
                        new Track(
                                start,
                                List.of(
                                        new Item(
                                                0,
                                                h.durationNanos() + 1,
                                                end
                                        )
                                )
                        )
                ),

                "After end"
        );

        // Reject backwards timestamps.
        reject(
                () -> encode(
                        h,
                        new Track(
                                start,
                                List.of(

                                        new Item(
                                                0,
                                                2,
                                                end
                                        ),

                                        new Item(
                                                1,
                                                1,
                                                end
                                        )
                                )
                        )
                ),

                "Backwards time"
        );

        // Reject duplicate original event indices.
        reject(
                () -> encode(
                        h,
                        new Track(
                                start,
                                List.of(

                                        new Item(
                                                0,
                                                1,
                                                end
                                        ),

                                        new Item(
                                                0,
                                                1,
                                                end
                                        )
                                )
                        )
                ),

                "Duplicate index"
        );

        // Create a camera belonging to a different world.
        var other = new CameraFrame(

                UUID.randomUUID(),

                0,

                0,

                0,

                0,

                0,

                "STANDING",

                false,

                null
        );

        // Reject mismatched camera worlds.
        reject(
                () -> encode(
                        h,
                        new Track(
                                other,
                                List.of()
                        )
                ),

                "Wrong world"
        );
    }

    // Serialize a camera track into a byte array.
    private static byte[] encode(
            ScrecHeader h,
            Track track
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecCamera.write(

                new DataOutputStream(bytes),

                h,

                track
        );

        return bytes.toByteArray();
    }

    // Deserialize a camera track.
    private static Track decode(
            ScrecHeader h,
            byte[] data
    ) throws IOException {

        return ScrecCamera.read(

                new DataInputStream(
                        new ByteArrayInputStream(data)
                ),

                h
        );
    }

    // Replace a four-byte integer at a specific offset.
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

    // Allow tests to execute operations throwing IOException.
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