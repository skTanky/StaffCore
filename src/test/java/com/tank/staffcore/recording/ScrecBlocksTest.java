package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Change;
import com.tank.staffcore.recording.ScrecBlocks.Item;

public class ScrecBlocksTest {

    private static final UUID W = UUID.randomUUID();

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            W,

            100,

            1_000_000_000L,

            4,

            0,

            0,

            0
    );

    public static void main(
            String[] args
    ) throws IOException {

        var key = new SectionKey(
                W,
                -10,
                -4,
                -32
        );

        var first = new Block(
                -160,
                -64,
                -512
        );

        var far = new Block(
                -145,
                -49,
                -497
        );

        var middle = new Block(
                -150,
                -62,
                -509
        );

        // Simulate an individual block placement.
        var single = new Change(
                W,
                first,
                37
        );

        // Simulate multiple changes in the same packet.
        var batch = new BlockBatch(

                key,

                List.of(
                        new Change(W, first, 81),
                        new Change(W, far, 70000),
                        new Change(W, middle, 53),
                        new Change(W, first, 0)
                )
        );

        // Empty batch at the recording endpoint.
        var empty = new BlockBatch(
                key,
                List.of()
        );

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

        // Mix camera and block events.
        var clip = new RecordingClip(

                H.observerId(),

                100,

                Duration.ofSeconds(1),

                base,

                cam,

                List.of(
                        new RecordedEntry<>(0L, single),
                        new RecordedEntry<>(0L, cam),
                        new RecordedEntry<>(0L, batch),
                        new RecordedEntry<>(
                                H.durationNanos(),
                                empty
                        )
                )
        );

        // Extract, serialize and deserialize.
        var items = ScrecBlocks.extract(clip);

        byte[] data = encode(items);

        var copy = decode(data);

        check(
                copy.size() == 3,
                "Camera excluded"
        );

        check(
                copy.get(1).index() == 2,
                "Original index"
        );

        check(
                copy.get(0).nanos() == copy.get(1).nanos(),
                "Equal timestamps"
        );

        check(
                copy.get(2).nanos() == H.durationNanos(),
                "Endpoint"
        );

        check(
                copy.get(2).data().equals(empty),
                "Empty batch"
        );

        check(
                copy.equals(items),
                "Exact event order"
        );

        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),
                "Stable bytes"
        );

        check(
                decode(encode(List.of())).isEmpty(),
                "Empty section"
        );

        // Reconstruct terrain using the decoded events.
        var terrain = new TerrainBaseline(W);

        terrain.apply(
                new TerrainBaseline.Load(
                        new RecordedChunk(
                                W,
                                -10,
                                -32,
                                Map.of()
                        )
                )
        );

        // Apply the single block placement.
        terrain.apply(copy.get(0).data());

        var before = terrain.snapshot();

        // Apply the entire batch.
        terrain.apply(copy.get(1).data());

        var after = terrain.snapshot();

        check(
                before.stateAt(
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 37,
                "Single change"
        );

        // Multiple changes to the same block must retain order.
        check(
                after.stateAt(
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 0,
                "Last change wins"
        );

        check(
                after.stateAt(
                        -145,
                        -49,
                        -497
                ).orElseThrow() == 70000,
                "Large state ID"
        );

        check(
                after.stateAt(
                        -150,
                        -62,
                        -509
                ).orElseThrow() == 53,
                "X Z Y order"
        );

        check(
                after.stateAt(
                        -149,
                        -62,
                        -509
                ).isEmpty(),
                "Neighbour unknown"
        );

        // Test every possible local block position.
        var all = new ArrayList<Change>();

        for (int i = 0; i < 4096; i++) {

            var b = new Block(

                    -160 + (i >>> 8),

                    -64 + (i & 15),

                    -512 + ((i >>> 4) & 15)
            );

            all.add(
                    new Change(W, b, i)
            );
        }

        var full = List.of(
                new Item(
                        0,
                        0,
                        new BlockBatch(key, all)
                )
        );

        check(
                decode(encode(full)).equals(full),
                "All 4096 positions"
        );

        // Reject oversized batches.
        all.add(single);

        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new BlockBatch(key, all)
                                )
                        )
                ),
                "Oversized batch"
        );

        // Reject unrelated recording events.
        reject(
                () -> encode(
                        List.of(
                                new Item(0, 0, cam)
                        )
                ),
                "Unsupported event"
        );

        // Reject block changes from another world.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Change(
                                                UUID.randomUUID(),
                                                first,
                                                1
                                        )
                                )
                        )
                ),
                "Foreign world"
        );

        // Reject timestamps going backwards.
        reject(
                () -> encode(
                        List.of(
                                new Item(0, 2, single),
                                new Item(1, 1, batch)
                        )
                ),
                "Time reversed"
        );

        // Corrupt section identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad marker"
        );

        // Invalid section length.
        reject(
                () -> decode(
                        put(data, 4, 3)
                ),
                "Short body"
        );

        // Declare one additional byte.
        reject(
                () -> decode(
                        put(data, 4, data.length - 7)
                ),
                "Unused bytes"
        );

        // More events than permitted by the header.
        reject(
                () -> decode(
                        put(data, 8, 5)
                ),
                "Bad count"
        );

        // Invalid original event index.
        reject(
                () -> decode(
                        put(data, 12, -1)
                ),
                "Negative index"
        );

        // Negative block state ID.
        reject(
                () -> decode(
                        put(data, 38, -1)
                ),
                "Negative state"
        );

        // Duplicate original recording index.
        reject(
                () -> decode(
                        put(data, 42, 0)
                ),
                "Duplicate index"
        );

        // Invalid section coordinates.
        reject(
                () -> decode(
                        put(data, 56, Integer.MAX_VALUE)
                ),
                "Coordinate overflow"
        );

        // Invalid batch identifier.
        reject(
                () -> decode(
                        ByteBuffer.wrap(data.clone())
                                .putShort(54, (short) -2)
                                .array()
                ),
                "Invalid batch count"
        );

        // Local coordinates require at most 12 bits.
        reject(
                () -> decode(
                        ByteBuffer.wrap(data.clone())
                                .putShort(68, (short) 4096)
                                .array()
                ),
                "Invalid local position"
        );

        // Remove the final byte.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated section"
        );
    }

    // Serialize block events.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecBlocks.write(
                new DataOutputStream(bytes),
                H,
                items
        );

        return bytes.toByteArray();
    }

    // Deserialize block events.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var result = ScrecBlocks.read(
                in,
                H
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return result;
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
    ) throws IOException {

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