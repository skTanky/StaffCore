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
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ScrecChunkEvents.Item;
import com.tank.staffcore.recording.TerrainBaseline.Load;
import com.tank.staffcore.recording.TerrainBaseline.Unload;

public class ScrecChunkEventsTest {

    private static final UUID W = UUID.randomUUID();

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            W,

            100,

            1_000_000_000L,

            6,

            0,

            0,

            0
    );

    public static void main(
            String[] args
    ) throws IOException {

        var cam = new CameraFrame(
                W,
                0, 65, 0,
                0, 0,
                "STANDING",
                false,
                null
        );

        var base = new EntityBaseline(
                new PlayerSnapshot(W, List.of()),
                new EntitySnapshot(W, List.of())
        );

        // Simulate an existing block change.
        var change = new ChunkView.Change(
                W,
                new ChunkView.Block(
                        -160,
                        -64,
                        -512
                ),
                81
        );

        var unload = new Unload(
                W,
                -10,
                -32
        );

        // Simulate a chunk containing no recorded sections.
        var empty = new Load(
                new RecordedChunk(
                        W,
                        2,
                        3,
                        Map.of()
                )
        );

        // Create a recording containing mixed event types.
        var clip = new RecordingClip(

                H.observerId(),

                100,

                Duration.ofSeconds(1),

                base,

                cam,

                List.of(
                        new RecordedEntry<>(0L, load(37)),
                        new RecordedEntry<>(1L, cam),
                        new RecordedEntry<>(2L, change),
                        new RecordedEntry<>(3L, unload),
                        new RecordedEntry<>(3L, load(99)),
                        new RecordedEntry<>(
                                H.durationNanos(),
                                empty
                        )
                )
        );

        // Extract, serialize and deserialize.
        var items = ScrecChunkEvents.extract(clip);

        byte[] data = encode(items);

        var copy = decode(data);

        check(
                copy.size() == 4,
                "Only chunk events"
        );

        check(
                copy.get(0).index() == 0
                        && copy.get(1).index() == 3,
                "Index gaps"
        );

        check(
                copy.get(1).data().equals(unload),
                "Negative unload"
        );

        check(
                copy.get(1).nanos() == 3
                        && copy.get(2).nanos() == 3,
                "Equal times"
        );

        check(
                copy.get(3).nanos() == H.durationNanos(),
                "Endpoint"
        );

        // Verify consistent binary serialization.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),
                "Stable bytes"
        );

        check(
                decode(encode(List.of())).isEmpty(),
                "Empty stream"
        );

        // Reconstruct the environment from decoded events.
        var terrain = new TerrainBaseline(W);

        // Initial chunk load.
        terrain.apply(
                copy.get(0).data()
        );

        check(
                value(terrain) == 37,
                "Initial load"
        );

        // Apply an existing block change.
        terrain.apply(change);

        check(
                value(terrain) == 81,
                "Override"
        );

        // Unload the chunk.
        terrain.apply(
                copy.get(1).data()
        );

        check(
                terrain.snapshot().stateAt(
                        -160,
                        -64,
                        -512
                ).isEmpty(),
                "Unload clears block"
        );

        // Reload the same chunk with different terrain.
        terrain.apply(
                copy.get(2).data()
        );

        check(
                value(terrain) == 99,
                "Reload clears stale override"
        );

        // Load a chunk without recorded sections.
        terrain.apply(
                copy.get(3).data()
        );

        check(
                terrain.snapshot().chunks().containsKey(
                        new ChunkView.Key(2, 3)
                ),
                "Empty chunk"
        );

        // Replace a chunk without an explicit unload.
        terrain.apply(change);

        terrain.apply(
                copy.get(0).data()
        );

        check(
                value(terrain) == 37,
                "Replacement without unload"
        );

        // Verify consecutive binary sections.
        var bytes = new ByteArrayOutputStream();

        bytes.write(data);

        bytes.write(
                encode(List.of())
        );

        var in = new DataInputStream(
                new ByteArrayInputStream(
                        bytes.toByteArray()
                )
        );

        check(
                ScrecChunkEvents.read(in, H).size() == 4
                        && ScrecChunkEvents.read(in, H).isEmpty()
                        && in.read() == -1,
                "Adjacent streams"
        );

        // Reject unrelated recording events.
        reject(
                () -> encode(
                        List.of(
                                new Item(0, 0, cam)
                        )
                ),
                "Wrong event type"
        );

        // Reject unloading a chunk from another world.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Unload(
                                                UUID.randomUUID(),
                                                0,
                                                0
                                        )
                                )
                        )
                ),
                "Foreign unload"
        );

        // Reject loading a chunk from another world.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Load(
                                                new RecordedChunk(
                                                        UUID.randomUUID(),
                                                        0,
                                                        0,
                                                        Map.of()
                                                )
                                        )
                                )
                        )
                ),
                "Foreign load"
        );

        // Reject reversed timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(1, 5, unload),
                                new Item(2, 4, empty)
                        )
                ),
                "Time reversed"
        );

        // Reject an event index outside the recording.
        reject(
                () -> encode(
                        List.of(
                                new Item(6, 0, unload)
                        )
                ),
                "Index at count"
        );

        // Corrupt the section identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad marker"
        );

        // More events than permitted by the header.
        reject(
                () -> decode(
                        put(data, 4, 7)
                ),
                "Excess count"
        );

        // Negative event index.
        reject(
                () -> decode(
                        put(data, 8, -1)
                ),
                "Negative index"
        );

        // Negative timestamp.
        reject(
                () -> decode(
                        put(data, 12, -1)
                ),
                "Negative time"
        );

        // Negative chunk length.
        reject(
                () -> decode(
                        put(data, 20, -1)
                ),
                "Negative length"
        );

        // Excessively large chunk length.
        reject(
                () -> decode(
                        put(data, 20, Integer.MAX_VALUE)
                ),
                "Excess length"
        );

        // Corrupt the nested CHK1 identifier.
        reject(
                () -> decode(
                        put(data, 24, 0)
                ),
                "Bad nested marker"
        );

        // Retrieve the original chunk length.
        int length = ByteBuffer.wrap(data).getInt(20);

        // Declare a chunk shorter than its actual data.
        reject(
                () -> decode(
                        put(data, 20, length - 1)
                ),
                "Short nested chunk"
        );

        // Declare a chunk longer than its actual data.
        reject(
                () -> decode(
                        put(data, 20, length + 1)
                ),
                "Extra nested byte"
        );

        // Duplicate the first recording index.
        reject(
                () -> decode(
                        put(data, 24 + length, 0)
                ),
                "Duplicate index"
        );

        // Invalid unload coordinate.
        reject(
                () -> decode(
                        put(
                                data,
                                40 + length,
                                Integer.MAX_VALUE
                        )
                ),
                "Unload overflow"
        );

        // Remove the final byte.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated stream"
        );
    }

    // Generate a chunk containing a specific block state.
    private static Load load(int id) {

        int[] states = new int[4096];

        states[0] = id;

        return new Load(
                new RecordedChunk(
                        W,
                        -10,
                        -32,
                        Map.of(
                                -4,
                                new BlockSection(states)
                        )
                )
        );
    }

    // Retrieve the test block from reconstructed terrain.
    private static int value(
            TerrainBaseline terrain
    ) {

        return terrain.snapshot().stateAt(
                -160,
                -64,
                -512
        ).orElseThrow();
    }

    // Serialize chunk events.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecChunkEvents.write(
                new DataOutputStream(bytes),
                H,
                items
        );

        return bytes.toByteArray();
    }

    // Deserialize chunk events.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var items = ScrecChunkEvents.read(
                in,
                H
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return items;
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

    private interface Action {

        void run() throws IOException;
    }

    // Verify malformed binary data is rejected.
    private static void reject(
            Action action,
            String label
    ) {

        try {

            action.run();

            throw new AssertionError(label);

        } catch (IOException expected) {

            check(true, label);
        }
    }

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