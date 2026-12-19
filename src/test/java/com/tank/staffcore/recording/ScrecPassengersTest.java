package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.ScrecPassengers.Item;

public class ScrecPassengersTest {

    private static final UUID WORLD = UUID.randomUUID();

    // Simulated recording header.
    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            WORLD,

            100,

            1000000000L,

            7,

            0,

            0,

            0
    );

    public static void main(
            String[] args
    ) throws IOException {

        // Player 7 starts mounted on vehicle 42.
        // Player 8 starts on foot.
        var base = new EntityBaseline(

                new PlayerSnapshot(

                        WORLD,

                        List.of(
                                player(7, 42),
                                player(8, null)
                        )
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

        // Construct simulated passenger updates.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                // Two passengers on vehicle 42.
                new RecordedEntry<>(
                        0L,

                        new Passengers(
                                42,
                                List.of(8, 7)
                        )
                ),

                // Unrelated camera event.
                new RecordedEntry<>(
                        1L,
                        camera
                ),

                // Player 7 transfers to vehicle 43.
                new RecordedEntry<>(
                        2L,

                        new Passengers(
                                43,
                                List.of(7)
                        )
                ),

                // Vehicle 42 now contains only player 8.
                new RecordedEntry<>(
                        2L,

                        new Passengers(
                                42,
                                List.of(8)
                        )
                ),

                // Player 8 dismounts.
                new RecordedEntry<>(
                        3L,

                        new Passengers(
                                42,
                                List.of()
                        )
                ),

                // Vehicle 43 is removed.
                new RecordedEntry<>(
                        4L,

                        new Remove(43)
                ),

                // Known and unknown passengers board vehicle 44.
                new RecordedEntry<>(
                        H.durationNanos(),

                        new Passengers(
                                44,
                                List.of(99, 8)
                        )
                )
        );

        // Construct the recording clip.
        var clip = new RecordingClip(

                H.observerId(),

                123,

                Duration.ofSeconds(1),

                base,

                camera,

                events
        );

        // Extract passenger updates.
        var items = ScrecPassengers.extract(clip);

        // Serialize and deserialize.
        byte[] data = encode(items);

        var copy = decode(data);

        // Verify the exact binary section length.
        check(
                data.length == 12 + 5 * 18 + 6 * 4,
                "Section size"
        );

        // Verify unrelated events were excluded.
        check(
                copy.size() == 5
                        && copy.get(1).index() == 2,

                "Other events skipped"
        );

        // Verify original passenger order.
        check(
                copy.get(0)
                        .data()
                        .riders()
                        .equals(List.of(8, 7)),

                "Rider order"
        );

        // Preserve updates sharing timestamps.
        check(
                copy.get(1).nanos() == copy.get(2).nanos(),
                "Equal timestamps"
        );

        // Empty passenger lists must be retained.
        check(
                copy.get(3)
                        .data()
                        .riders()
                        .isEmpty(),

                "Empty update retained"
        );

        // Verify the recording endpoint.
        check(
                copy.get(4).nanos() == H.durationNanos(),
                "Endpoint"
        );

        // Compare every passenger event.
        check(
                copy.equals(items),
                "Exact round trip"
        );

        // Verify consistent binary output.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),

                "Stable encoding"
        );

        // Test an empty passenger section.
        check(
                decode(
                        encode(List.of())
                ).isEmpty(),

                "Empty section"
        );

        // Construct independent reconstruction states.
        var original = base.copy();

        var restored = base.copy();

        int next = 0;

        // Replay every event at its original position.
        for (int i = 0; i < events.size(); i++) {

            var source = events.get(i);

            var e = source.data();

            // Substitute decoded passenger events.
            if (e instanceof Passengers) {

                var row = copy.get(next++);

                check(
                        row.index() == i
                                && row.nanos() == source.timestampNanos()
                                && row.data().equals(e),

                        "Exact update " + i
                );

                e = row.data();
            }

            // Apply original and restored events.
            original.apply(source.data());

            restored.apply(e);

            // Compare complete reconstructed entity states.
            check(
                    ScrecBaseline.extract(original).equals(
                            ScrecBaseline.extract(restored)
                    ),

                    "State after " + i
            );

            switch (i) {

                // Verify the second player boarded.
                case 0 -> check(

                        restored.get(8).vehicleId() == 42,

                        "Second rider boards"
                );

                // Verify the old vehicle's update did not
                // undo the transfer to the new vehicle.
                case 3 -> check(

                        restored.get(7).vehicleId() == 43,

                        "Transfer preserved"
                );

                // Verify empty passenger updates dismount riders.
                case 4 -> check(

                        restored.get(8).vehicleId() == null,

                        "Dismounted"
                );

                // Verify vehicle removal detaches passengers.
                case 5 -> check(

                        restored.get(7).vehicleId() == null,

                        "Vehicle removed"
                );

                // Unknown riders should not prevent known
                // passengers from boarding.
                case 6 -> check(

                        restored.get(99) == null
                                && restored.get(8).vehicleId() == 44,

                        "Unknown rider does not hide known rider"
                );
            }
        }

        // The original baseline should remain unchanged.
        check(
                base.get(7).vehicleId() == 42
                        && base.get(8).vehicleId() == null,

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

        ScrecPassengers.read(in, H);

        // Verify the next section remains untouched.
        check(
                in.read() == 42,
                "Section boundary"
        );

        // Reject incomplete binary data.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),

                "Truncated"
        );

        // Reject an invalid section signature.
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

        // Reject a section too small for its event count.
        reject(
                () -> decode(
                        put(data, 4, 4)
                ),

                "No room for events"
        );

        // Reject unconsumed passenger data.
        reject(
                () -> decode(
                        put(
                                data,
                                4,
                                data.length - 4
                        )
                ),

                "Unused bytes"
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
                        put(data, 8, 8)
                ),

                "Count exceeds header"
        );

        // Reject invalid event indices.
        reject(
                () -> decode(
                        put(data, 12, 7)
                ),

                "Invalid index"
        );

        // First passenger count begins at byte 28.
        // Rider IDs begin at bytes 30 and 34.

        var bad = ByteBuffer.wrap(
                data.clone()
        ).putShort(

                28,

                (short) 7

        ).array();

        // Reject a passenger count exceeding the payload.
        reject(
                () -> decode(bad),
                "Rider count exceeds payload"
        );

        // Reject an entity riding itself.
        reject(
                () -> decode(
                        put(data, 30, 42)
                ),

                "Self riding"
        );

        // Reject duplicate passenger IDs.
        reject(
                () -> decode(
                        put(data, 34, 8)
                ),

                "Duplicate rider"
        );

        var p = copy.get(0).data();

        // Reject negative timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        -1,
                                        p
                                )
                        )
                ),

                "Negative time"
        );

        // Reject events beyond the recording duration.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        H.durationNanos() + 1,
                                        p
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
                                        p
                                ),

                                new Item(
                                        1,
                                        1,
                                        p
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
                                        p
                                ),

                                new Item(
                                        0,
                                        2,
                                        p
                                )
                        )
                ),

                "Duplicate index"
        );

        // Construct an excessively large passenger update.
        var huge = new Passengers(

                42,

                Collections.nCopies(
                        4097,
                        7
                )
        );

        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        huge
                                )
                        )
                ),

                "Too many riders"
        );
    }

    // Construct a simulated player.
    private static PlayerSnapshot.State player(
            int id,
            Integer vehicle
    ) {

        return new PlayerSnapshot.State(

                id,

                UUID.randomUUID(),

                "player" + id,

                0,

                64,

                0,

                0,

                0,

                "STANDING",

                false,

                false,

                false,

                false,

                false,

                false,

                List.of(),

                vehicle
        );
    }

    // Serialize passenger updates into memory.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecPassengers.write(

                new DataOutputStream(bytes),

                H,

                items
        );

        return bytes.toByteArray();
    }

    // Deserialize passenger updates.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        return ScrecPassengers.read(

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

    // Support operations throwing IOException.
    private interface Action {

        void run() throws IOException;
    }

    // Confirm malformed binary data is rejected.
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