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
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Path;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Step;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.MovementCapture.Velocity;
import com.tank.staffcore.recording.ScrecMovement.Item;

public class ScrecMovementTest {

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

        // Spawn a simulated player.
        base.apply(
                new Spawn(

                        7,

                        UUID.randomUUID(),

                        "minecraft:player",

                        new Vec(
                                -158.036,
                                64,
                                -509.5
                        ),

                        0,

                        0,

                        0,

                        0,

                        null
                )
        );

        // A camera event that should be excluded.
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

        // Upward and downward movement.
        // Total displacement is zero.
        var bounce = new Path(

                List.of(

                        new Step(
                                1,
                                (short) 0,
                                (short) 2048,
                                (short) 0
                        ),

                        new Step(
                                2,
                                (short) 0,
                                (short) -2048,
                                (short) 0
                        )
                ),

                false
        );

        // Immediate movement using the full signed short range.
        var immediate = new Path(

                List.of(

                        new Step(
                                0,
                                Short.MIN_VALUE,
                                (short) 0,
                                Short.MAX_VALUE
                        )
                ),

                true
        );

        // Construct a mixed recording.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                // Ordinary relative movement.
                new RecordedEntry<>(
                        0L,

                        new Move(
                                7,
                                -0.125,
                                -0.0,
                                0.123456789,
                                true
                        )
                ),

                // Non-movement event.
                new RecordedEntry<>(
                        1L,
                        camera
                ),

                // Stepped movement and rotation.
                new RecordedEntry<>(
                        1L,

                        new MoveAndTurn(
                                7,
                                0,
                                0,
                                0,
                                545.3671f,
                                -0.0f,
                                true,
                                bounce
                        )
                ),

                // Body rotation.
                new RecordedEntry<>(
                        1L,

                        new Turn(
                                7,
                                -179.75f,
                                45f,
                                false
                        )
                ),

                // Independent head rotation.
                new RecordedEntry<>(
                        25L,

                        new HeadTurn(
                                7,
                                17.25f
                        )
                ),

                // Velocity.
                new RecordedEntry<>(
                        26L,

                        new Velocity(
                                7,

                                new Vec(
                                        -0.25,
                                        0.42,
                                        -0.0
                                )
                        )
                ),

                // Movement at the exact recording endpoint.
                new RecordedEntry<>(
                        H.durationNanos(),

                        new Move(
                                7,
                                -8,
                                0,
                                32767 / 4096.0,
                                false,
                                immediate
                        )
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

        // Extract movement events.
        var items = ScrecMovement.extract(clip);

        // Serialize the movement section.
        byte[] data = encode(items);

        // Deserialize the movement section.
        var copy = decode(data);

        // Verify camera events were excluded.
        check(
                copy.size() == 6,
                "Camera excluded"
        );

        // Verify original event indices.
        check(
                copy.get(1).index() == 2
                        && copy.get(2).index() == 3,

                "Original indices"
        );

        // Preserve events sharing timestamps.
        check(
                copy.get(1).nanos() == copy.get(2).nanos(),
                "Equal timestamps"
        );

        // Compare the complete movement section.
        check(
                copy.equals(items),
                "Exact round trip"
        );

        // Verify deterministic binary output.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),

                "Stable bytes"
        );

        // Linear movement should retain a null path.
        check(
                ((Move) copy.get(0).data()).path() == null,
                "Linear path"
        );

        // Verify intermediate steps with zero net movement.
        var jump = (MoveAndTurn) copy.get(1).data();

        check(
                jump.dy() == 0
                        && bounce.equals(jump.path()),

                "Zero net displacement"
        );

        // Verify immediate movement and signed short limits.
        check(
                immediate.equals(
                        ((Move) copy.get(5).data()).path()
                ),

                "Immediate and short limits"
        );

        // Verify an empty movement section.
        check(
                decode(
                        encode(List.of())
                ).isEmpty(),

                "Empty section"
        );

        // Construct independent reconstruction states.
        var original = base.copy();

        var restored = base.copy();

        // Compare each original and reconstructed movement.
        for (var item : copy) {

            var source = events.get(item.index());

            check(
                    source.timestampNanos() == item.nanos()
                            && source.data().equals(item.data()),

                    "Exact event " + item.index()
            );

            // Apply the original recording event.
            original.apply(source.data());

            // Apply the decoded recording event.
            restored.apply(item.data());

            // Compare the resulting entity states.
            check(
                    original.get(7).equals(
                            restored.get(7)
                    ),

                    "State after " + item.index()
            );
        }

        // Simulate another recording section afterwards.
        var combined = Arrays.copyOf(

                data,

                data.length + 1
        );

        combined[data.length] = 42;

        var in = new DataInputStream(

                new ByteArrayInputStream(combined)
        );

        ScrecMovement.read(in, H);

        // Ensure the next section remains untouched.
        check(
                in.read() == 42,
                "Section boundary"
        );

        // Reject incomplete movement data.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),

                "Truncated"
        );

        // Reject an invalid section identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),

                "Wrong section"
        );

        // Reject an excessive section size.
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

        // Reject movement counts exceeding the file header.
        reject(
                () -> decode(
                        put(data, 8, 8)
                ),

                "Count exceeds header"
        );

        // Reject unconsumed movement data.
        reject(
                () -> decode(
                        put(data, 8, 0)
                ),

                "Trailing bytes"
        );

        // Reject invalid original event indices.
        reject(
                () -> decode(
                        put(data, 12, 7)
                ),

                "Invalid index"
        );

        // The first event begins at byte 12.
        // Its event tag follows the index and timestamp.
        var bad = data.clone();

        bad[24] = 99;

        reject(
                () -> decode(bad),
                "Unknown event"
        );

        // Corrupt the first movement coordinate.
        var nan = ByteBuffer.wrap(
                data.clone()
        ).putDouble(
                29,
                Double.NaN
        ).array();

        reject(
                () -> decode(nan),
                "Invalid coordinate"
        );

        // Corrupt the first ground flag.
        var invalid = data.clone();

        invalid[53] = 2;

        reject(
                () -> decode(invalid),
                "Invalid ground flag"
        );

        var head = new HeadTurn(7, 45);

        // Reject negative timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        -1,
                                        head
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
                                        head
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
                                        1,
                                        2,
                                        head
                                ),

                                new Item(
                                        2,
                                        1,
                                        head
                                )
                        )
                ),

                "Backwards time"
        );

        // Reject duplicate original indices.
        reject(
                () -> encode(
                        List.of(

                                new Item(
                                        1,
                                        1,
                                        head
                                ),

                                new Item(
                                        1,
                                        2,
                                        head
                                )
                        )
                ),

                "Duplicate index"
        );

        // Reject camera events inside the movement section.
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

        // Reject invalid rotation values.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,

                                        new HeadTurn(
                                                7,
                                                Float.NaN
                                        )
                                )
                        )
                ),

                "Invalid angle"
        );

        // Construct movement containing negative step ticks.
        var negative = new Path(

                List.of(

                        new Step(
                                -1,
                                (short) 0,
                                (short) 0,
                                (short) 0
                        )
                ),

                true
        );

        reject(
                () -> encode(
                        List.of(
                                new Item(

                                        0,

                                        0,

                                        new Move(
                                                7,
                                                0,
                                                0,
                                                0,
                                                true,
                                                negative
                                        )
                                )
                        )
                ),

                "Negative step ticks"
        );
    }

    // Serialize movement events into memory.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecMovement.write(

                new DataOutputStream(bytes),

                H,

                items
        );

        return bytes.toByteArray();
    }

    // Deserialize movement events.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        return ScrecMovement.read(

                new DataInputStream(
                        new ByteArrayInputStream(data)
                ),

                H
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

    // Support operations that throw IOException.
    private interface Action {

        void run() throws IOException;
    }

    // Verify malformed data is rejected.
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