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

import com.tank.staffcore.recording.AppearanceCapture.*;
import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.Flags;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecAppearance.Item;

public class ScrecAppearanceTest {

    private static final UUID WORLD = UUID.randomUUID();

    // Simulated recording header.
    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            WORLD,

            100,

            1000000000L,

            9,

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

        // Simulated equipment.
        var shield = new SlotChange(

                "OFF_HAND",

                "minecraft:shield",

                1
        );

        var helmet = new SlotChange(

                "HELMET",

                "minecraft:diamond_helmet",

                1
        );

        var apple = new SlotChange(

                "MAIN_HAND",

                "minecraft:golden_apple",

                3
        );

        var air = new SlotChange(

                "HELMET",

                "minecraft:air",

                0
        );

        // Construct a sequence of appearance changes.
        List<RecordedEntry<RecordingEvent>> events = List.of(

                // Equip a shield and helmet.
                new RecordedEntry<>(
                        0L,

                        new EquipmentChange(
                                7,
                                List.of(shield, helmet)
                        )
                ),

                // Raise the offhand shield.
                new RecordedEntry<>(
                        1L,

                        new MetadataChange(
                                7,
                                null,
                                null,
                                3
                        )
                ),

                // Unrelated movement event.
                new RecordedEntry<>(
                        2L,

                        new Move(
                                7,
                                1,
                                0,
                                0,
                                true
                        )
                ),

                // Sneak while holding the shield.
                new RecordedEntry<>(
                        2L,

                        new MetadataChange(
                                7,
                                new Flags(2),
                                "CROUCHING",
                                null
                        )
                ),

                // Lower the shield.
                new RecordedEntry<>(
                        3L,

                        new MetadataChange(
                                7,
                                null,
                                null,
                                2
                        )
                ),

                // Equip golden apples and remove the helmet.
                new RecordedEntry<>(
                        4L,

                        new EquipmentChange(
                                7,
                                List.of(apple, air)
                        )
                ),

                // Begin using the golden apple.
                new RecordedEntry<>(
                        4L,

                        new MetadataChange(
                                7,
                                null,
                                null,
                                1
                        )
                ),

                // Update multiple flags and clear item usage.
                new RecordedEntry<>(
                        5L,

                        new MetadataChange(
                                7,
                                new Flags(0xF8),
                                "STANDING",
                                0
                        )
                ),

                // Clear flags at the recording endpoint.
                new RecordedEntry<>(
                        H.durationNanos(),

                        new MetadataChange(
                                7,
                                new Flags(0),
                                null,
                                null
                        )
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

        // Extract appearance changes.
        var items = ScrecAppearance.extract(clip);

        // Serialize and deserialize.
        byte[] data = encode(items);

        var copy = decode(data);

        // Verify movement was excluded.
        check(
                copy.size() == 8
                        && copy.get(2).index() == 3,

                "Movement skipped"
        );

        // Preserve shared timestamps.
        check(
                copy.get(4).nanos() == copy.get(5).nanos(),
                "Equal times"
        );

        // Verify complete event equality.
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

        // Empty appearance section.
        check(
                decode(
                        encode(List.of())
                ).isEmpty(),

                "Empty section"
        );

        // Independent reconstruction states.
        var original = base.copy();

        var restored = base.copy();

        int next = 0;

        // Replay each event in its original position.
        for (int i = 0; i < events.size(); i++) {

            var source = events.get(i);

            var e = source.data();

            if (e instanceof EquipmentChange
                    || e instanceof MetadataChange) {

                var row = copy.get(next++);

                check(
                        row.index() == i
                                && row.nanos() == source.timestampNanos()
                                && row.data().equals(e),

                        "Exact event " + i
                );

                e = row.data();
            }

            // Apply original and restored events.
            original.apply(source.data());

            restored.apply(e);

            var p = restored.get(7);

            // Verify the complete reconstructed player state.
            check(
                    original.get(7).equals(p),
                    "State after " + i
            );

            switch (i) {

                // Initial item usage is unknown.
                case 0 -> check(

                        p.byteAt8() == null,

                        "Use initially unknown"
                );

                // Shield was raised.
                case 1 -> check(

                        shield.equals(p.activeItem()),

                        "Shield raised"
                );

                // Sneaking should preserve shield usage.
                case 3 -> check(

                        p.flags().sneaking()
                                && shield.equals(p.activeItem()),

                        "Partial update preserves shield"
                );

                // Shield was lowered.
                case 4 -> check(

                        p.activeHand() == null,

                        "Shield lowered"
                );

                // Helmet removed while keeping the shield.
                case 5 -> check(

                        air.equals(
                                p.equipment().get("HELMET")
                        )
                                && shield.equals(
                                        p.equipment().get("OFF_HAND")
                                ),

                        "Helmet removed"
                );

                // Main-hand golden apple is active.
                case 6 -> check(

                        apple.equals(p.activeItem()),

                        "Apple active"
                );

                // Explicit zero clears item usage.
                case 7 -> check(

                        p.byteAt8() == 0
                                && p.activeItem() == null
                                && p.flags().gliding()
                                && p.flags().sprinting(),

                        "Zero clears use"
                );

                // Explicit zero clears entity flags.
                case 8 -> check(

                        !p.flags().gliding()
                                && !p.flags().sprinting(),

                        "Flags cleared"
                );
            }
        }

        // Test every supported metadata presence combination.
        for (int mask = 1; mask <= 7; mask++) {

            var m = new MetadataChange(

                    7,

                    (mask & 1) != 0
                            ? new Flags(255)
                            : null,

                    (mask & 2) != 0
                            ? "SWIMMING"
                            : null,

                    (mask & 4) != 0
                            ? 255
                            : null
            );

            var rows = List.of(
                    new Item(
                            0,
                            0,
                            m
                    )
            );

            check(
                    decode(
                            encode(rows)
                    ).equals(rows),

                    "Metadata mask " + mask
            );
        }

        // Simulate a following recording section.
        byte[] joined = Arrays.copyOf(

                data,

                data.length + 1
        );

        joined[data.length] = 42;

        var in = new DataInputStream(
                new ByteArrayInputStream(joined)
        );

        ScrecAppearance.read(in, H);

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

        // Reject an incorrect section signature.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),

                "Wrong signature"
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

        // Reject counts exceeding the recording header.
        reject(
                () -> decode(
                        put(data, 8, 10)
                ),

                "Count exceeds header"
        );

        // Reject unconsumed appearance data.
        reject(
                () -> decode(
                        put(data, 8, 0)
                ),

                "Trailing bytes"
        );

        // Reject invalid event indices.
        reject(
                () -> decode(
                        put(data, 12, 9)
                ),

                "Invalid index"
        );

        // Corrupt the first event's identifier.
        reject(
                () -> decode(
                        change(data, 24, 99)
                ),

                "Unknown tag"
        );

        // Corrupt the equipment slot count.
        reject(
                () -> decode(
                        change(data, 29, 33)
                ),

                "Too many slots"
        );

        // Corrupt the slot name length.
        reject(
                () -> decode(
                        change(data, 30, 127)
                ),

                "Long string"
        );

        // Insert an invalid character into the slot name.
        reject(
                () -> decode(
                        change(data, 32, ' ')
                ),

                "Bad slot"
        );

        // Create a standalone metadata update.
        var meta = encode(
                List.of(copy.get(1))
        );

        // Reject metadata with no fields.
        reject(
                () -> decode(
                        change(meta, 29, 0)
                ),

                "Empty mask"
        );

        // Reject unknown metadata presence bits.
        reject(
                () -> decode(
                        change(meta, 29, 8)
                ),

                "Unknown mask bit"
        );

        // Create an invalid item amount.
        var bad = new SlotChange(

                "HELMET",

                "minecraft:air",

                -1
        );

        reject(
                () -> single(
                        new EquipmentChange(
                                7,
                                List.of(bad)
                        )
                ),

                "Negative amount"
        );

        // Reject item usage values above 255.
        reject(
                () -> single(
                        new MetadataChange(
                                7,
                                null,
                                null,
                                256
                        )
                ),

                "Use overflow"
        );

        // Reject negative flag bytes.
        reject(
                () -> single(
                        new MetadataChange(
                                7,
                                new Flags(-1),
                                null,
                                null
                        )
                ),

                "Negative flags"
        );

        // Reject completely empty metadata.
        reject(
                () -> single(
                        new MetadataChange(
                                7,
                                null,
                                null,
                                null
                        )
                ),

                "Empty metadata"
        );

        // Reject unrelated events.
        reject(
                () -> single(camera),
                "Wrong event type"
        );

        // Reject duplicate original event indices.
        reject(
                () -> encode(
                        List.of(
                                copy.get(0),
                                copy.get(0)
                        )
                ),

                "Duplicate index"
        );

        // Reject negative timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        -1,
                                        items.get(0).data()
                                )
                        )
                ),

                "Negative time"
        );
    }

    // Serialize a single recording event.
    private static void single(
            RecordingEvent event
    ) throws IOException {

        encode(
                List.of(
                        new Item(
                                0,
                                0,
                                event
                        )
                )
        );
    }

    // Serialize appearance events into memory.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecAppearance.write(

                new DataOutputStream(bytes),

                H,

                items
        );

        return bytes.toByteArray();
    }

    // Deserialize appearance events.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        return ScrecAppearance.read(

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

    // Replace an individual byte.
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