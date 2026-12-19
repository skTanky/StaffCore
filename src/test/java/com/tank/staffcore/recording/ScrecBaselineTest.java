package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.EntityBaseline.Flags;
import com.tank.staffcore.recording.EntityBaseline.State;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecBaseline.Snapshot;

public class ScrecBaselineTest {

    private static final UUID WORLD = UUID.randomUUID();

    // Simulated recording header.
    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            WORLD,

            100,

            1000000000L,

            0,

            0,

            0,

            0
    );

    public static void main(
            String[] args
    ) throws IOException {

        // High-precision position and velocity.
        var pos = new Vec(

                -158.0360287317245,

                65.62,

                -0.0
        );

        var vel = new Vec(

                -0.125,

                0.0,

                0.00001
        );

        // Simulated equipment.
        var shield = new SlotChange(

                "OFF_HAND",

                "minecraft:shield",

                1
        );

        var air = new SlotChange(

                "MAIN_HAND",

                "minecraft:air",

                0
        );

        var apple = new SlotChange(

                "DROPPED",

                "minecraft:golden_apple",

                3
        );

        // Simulated player with an active offhand shield.
        var player = new State(

                7,

                UUID.randomUUID(),

                "minecraft:player",

                "Pringles_2004",

                pos,

                null,

                545.3671f,

                -0.0f,

                18.5f,

                "CROUCHING",

                null,

                new Flags(
                        false,
                        true,
                        true,
                        false,
                        null,
                        false
                ),

                42,

                Map.of(
                        "OFF_HAND", shield,
                        "MAIN_HAND", air
                ),

                null,

                3,

                null
        );

        // Simulated dropped item with no UUID.
        var drop = new State(

                8,

                null,

                "minecraft:item",

                null,

                pos,

                vel,

                -45f,

                10f,

                null,

                null,

                false,

                new Flags(
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                ),

                null,

                Map.of(),

                apple,

                0,

                -1
        );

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

        check(
                ScrecBaseline.extract(base)
                        .states()
                        .isEmpty(),

                "Empty extraction"
        );

        // Spawn a simulated boat.
        base.apply(
                new Spawn(

                        42,

                        UUID.randomUUID(),

                        "minecraft:boat",

                        pos,

                        1f,

                        2f,

                        3f,

                        17,

                        vel
                )
        );

        // Extract the boat.
        var boat = ScrecBaseline.extract(base);

        // Remove it from the original baseline.
        base.remove(42);

        // The previously extracted snapshot must remain intact.
        check(
                boat.states().size() == 1,
                "Independent snapshot"
        );

        // Verify spawned entities survive serialization.
        check(
                read(write(boat)).equals(boat),
                "Spawned entity"
        );

        // Construct a snapshot containing all three entities.
        var snapshot = new Snapshot(

                WORLD,

                Map.of(

                        7, player,

                        8, drop,

                        42, boat.states().get(42)
                )
        );

        // Serialize and deserialize the snapshot.
        byte[] data = write(snapshot);

        var copy = read(data);

        // Compare every field of every entity.
        check(
                copy.equals(snapshot),
                "All fields"
        );

        // Re-encoding should produce identical bytes.
        check(
                Arrays.equals(
                        write(copy),
                        data
                ),

                "Stable encoding"
        );

        var p = copy.states().get(7);

        // Verify active item use.
        check(
                p.activeItem().equals(shield),
                "Active shield"
        );

        // Verify empty equipment slots.
        check(
                p.equipment()
                        .get("MAIN_HAND")
                        .equals(air),

                "Empty hand"
        );

        // Verify vehicle relationships.
        check(
                p.vehicleId() == 42,
                "Passenger"
        );

        // Verify coordinate precision and absent velocity.
        check(
                p.position().equals(pos)
                        && p.velocity() == null,

                "Exact position"
        );

        // Verify all three possible metadata flag values.
        check(
                p.flags().swimming() == null
                        && !p.flags().invisible()
                        && p.flags().glowing(),

                "Three flag values"
        );

        // Verify dropped item information.
        check(
                copy.states()
                        .get(8)
                        .droppedItem()
                        .equals(apple),

                "Dropped item"
        );

        // Verify absent UUIDs remain absent.
        check(
                copy.states().get(8).uuid() == null,
                "Missing UUID"
        );

        // Verify zero values remain different from absent values.
        check(
                copy.states().get(8).byteAt8() == 0
                        && p.spawnData() == null,

                "Zero vs absent"
        );

        // Verify an empty baseline can be serialized.
        check(
                read(
                        write(
                                new Snapshot(
                                        WORLD,
                                        Map.of()
                                )
                        )
                ).states().isEmpty(),

                "Empty section"
        );

        // Append a simulated following section.
        byte[] joined = Arrays.copyOf(

                data,

                data.length + 1
        );

        joined[data.length] = 42;

        var in = new DataInputStream(
                new ByteArrayInputStream(joined)
        );

        ScrecBaseline.read(in, H);

        // The next section should remain untouched.
        check(
                in.read() == 42,
                "Section boundary"
        );

        // Reject incomplete binary data.
        reject(
                () -> read(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),

                "Truncated"
        );

        // Reject an invalid section identifier.
        reject(
                () -> read(
                        put(data, 0, 0)
                ),

                "Wrong tag"
        );

        // Reject excessive section sizes.
        reject(
                () -> read(
                        put(
                                data,
                                4,
                                Integer.MAX_VALUE
                        )
                ),

                "Oversized"
        );

        // Reject negative entity counts.
        reject(
                () -> read(
                        put(data, 8, -1)
                ),

                "Negative count"
        );

        // Reject unconsumed entity data.
        reject(
                () -> read(
                        put(data, 8, 0)
                ),

                "Trailing bytes"
        );

        // Corrupt the first UUID presence flag.
        byte[] bad = data.clone();

        bad[16] = 2;

        reject(
                () -> read(bad),
                "Invalid UUID flag"
        );

        // Reject snapshots belonging to a different world.
        reject(
                () -> write(
                        new Snapshot(
                                UUID.randomUUID(),
                                Map.of()
                        )
                ),

                "World mismatch"
        );

        // Reject mismatched entity map keys.
        reject(
                () -> write(
                        new Snapshot(

                                WORLD,

                                Map.of(
                                        99,
                                        player
                                )
                        )
                ),

                "ID mismatch"
        );

        // Serialize a single entity.
        byte[] one = write(boat);

        // Calculate its encoded length.
        int length = one.length - 12;

        // Duplicate the entity's binary data.
        byte[] twice = Arrays.copyOf(

                one,

                one.length + length
        );

        System.arraycopy(

                one,

                12,

                twice,

                one.length,

                length
        );

        // Update the declared section size and entity count.
        ByteBuffer.wrap(twice)

                .putInt(
                        4,
                        twice.length - 8
                )

                .putInt(
                        8,
                        2
                );

        // Duplicate entity IDs must be rejected.
        reject(
                () -> read(twice),
                "Duplicate entity"
        );
    }

    // Serialize a snapshot into memory.
    private static byte[] write(
            Snapshot snapshot
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecBaseline.write(

                new DataOutputStream(bytes),

                H,

                snapshot
        );

        return bytes.toByteArray();
    }

    // Deserialize a snapshot from memory.
    private static Snapshot read(
            byte[] bytes
    ) throws IOException {

        return ScrecBaseline.read(

                new DataInputStream(
                        new ByteArrayInputStream(bytes)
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

    // Support test operations throwing IOException.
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