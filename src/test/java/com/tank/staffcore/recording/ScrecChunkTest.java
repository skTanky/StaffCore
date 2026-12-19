package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class ScrecChunkTest {

    private static final UUID WORLD = UUID.randomUUID();

    public static void main(
            String[] args
    ) throws IOException {

        // Create a uniform air section.
        var air = new BlockSection(
                new int[4096]
        );

        // Create a section containing different block states.
        int[] blocks = new int[4096];

        blocks[0] = 37;

        blocks[4095] = 99;

        // Simulate a chunk with negative coordinates
        // and missing sections.
        var chunk = new RecordedChunk(

                WORLD,

                -10,

                -32,

                Map.of(
                        0, air,
                        -4, new BlockSection(blocks)
                )
        );

        byte[] data = encode(chunk);

        var copy = decode(data);

        check(
                copy.worldId().equals(WORLD),
                "World"
        );

        check(
                copy.chunkX() == -10
                        && copy.chunkZ() == -32,
                "Negative chunk"
        );

        check(
                copy.sections().size() == 2,
                "Sparse section count"
        );

        // Verify the first block of the underground section.
        check(
                copy.stateAt(
                        WORLD,
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 37,
                "First block"
        );

        // Verify the final block of the underground section.
        check(
                copy.stateAt(
                        WORLD,
                        -145,
                        -49,
                        -497
                ).orElseThrow() == 99,
                "Last block"
        );

        // Missing terrain must remain unknown.
        check(
                copy.stateAt(
                        WORLD,
                        -160,
                        -48,
                        -512
                ).isEmpty(),
                "Missing section"
        );

        // Known state zero must remain available.
        check(
                copy.stateAt(
                        WORLD,
                        -160,
                        0,
                        -512
                ).orElseThrow() == 0,
                "Known zero"
        );

        // Prevent access outside the chunk.
        check(
                copy.stateAt(
                        WORLD,
                        -161,
                        -64,
                        -512
                ).isEmpty(),
                "Outside chunk"
        );

        // Repeated serialization must produce identical bytes.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),
                "Stable bytes"
        );

        // Verify completely empty chunks.
        var empty = new RecordedChunk(
                WORLD,
                0,
                0,
                Map.of()
        );

        check(
                decode(encode(empty)).sections().isEmpty(),
                "Empty chunk"
        );

        // Construct a complete 24-section overworld chunk.
        var sections = new HashMap<Integer, BlockSection>();

        for (int y = -4; y < 20; y++) {

            for (int i = 0; i < blocks.length; i++) {

                blocks[i] = (y + 4) * 4096 + i;
            }

            sections.put(
                    y,
                    new BlockSection(blocks)
            );
        }

        var full = new RecordedChunk(
                WORLD,
                2,
                3,
                sections
        );

        var restored = decode(encode(full));

        // Verify every individual block from Y -64 to 319.
        for (int y = -64; y < 320; y++) {

            for (int z = 0; z < 16; z++) {

                for (int x = 0; x < 16; x++) {

                    int actual = restored.stateAt(
                            WORLD,
                            32 + x,
                            y,
                            48 + z
                    ).orElseThrow();

                    int expected =
                            (y + 64) * 256
                                    + z * 16
                                    + x;

                    if (actual != expected) {

                        throw new AssertionError(
                                "Block " + expected
                        );
                    }
                }
            }
        }

        check(
                restored.sections().size() == 24,
                "All 98304 blocks"
        );

        // Write two chunks consecutively.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        ScrecChunk.write(
                out,
                WORLD,
                chunk
        );

        ScrecChunk.write(
                out,
                WORLD,
                full
        );

        var in = new DataInputStream(
                new ByteArrayInputStream(
                        bytes.toByteArray()
                )
        );

        check(
                ScrecChunk.read(in, WORLD).chunkX() == -10
                        && ScrecChunk.read(in, WORLD).chunkX() == 2
                        && in.read() == -1,
                "Adjacent records"
        );

        // Reject chunks belonging to another world.
        reject(
                () -> encode(
                        new RecordedChunk(
                                UUID.randomUUID(),
                                0,
                                0,
                                Map.of()
                        )
                ),
                "Wrong world on write"
        );

        // Corrupt the chunk identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad marker"
        );

        // Corrupt the world UUID.
        reject(
                () -> decode(
                        put(
                                data,
                                4,
                                ByteBuffer.wrap(data)
                                        .getInt(4) ^ 1
                        )
                ),
                "Wrong world on read"
        );

        // Invalid chunk coordinates.
        reject(
                () -> decode(
                        put(data, 20, Integer.MAX_VALUE)
                ),
                "Invalid X"
        );

        reject(
                () -> decode(
                        put(data, 24, Integer.MIN_VALUE)
                ),
                "Invalid Z"
        );

        reject(
                () -> decode(
                        put(data, 30, Integer.MAX_VALUE)
                ),
                "Invalid Y"
        );

        // Excessive section count.
        reject(
                () -> decode(
                        ByteBuffer.wrap(data.clone())
                                .putShort(28, (short) 257)
                                .array()
                ),
                "Invalid count"
        );

        // 30-byte header followed by a 4-byte Y coordinate
        // and a 6-byte uniform section.
        byte[] pair = encode(
                new RecordedChunk(
                        WORLD,
                        0,
                        0,
                        Map.of(
                                0, air,
                                1, air
                        )
                )
        );

        // Duplicate section Y.
        reject(
                () -> decode(
                        put(pair, 40, 0)
                ),
                "Duplicate Y"
        );

        // Incorrect section ordering.
        reject(
                () -> decode(
                        put(pair, 40, -1)
                ),
                "Unordered Y"
        );

        // Missing final byte.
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

    // Serialize a recorded chunk.
    private static byte[] encode(
            RecordedChunk chunk
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecChunk.write(
                new DataOutputStream(bytes),
                WORLD,
                chunk
        );

        return bytes.toByteArray();
    }

    // Deserialize a recorded chunk.
    private static RecordedChunk decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var chunk = ScrecChunk.read(
                in,
                WORLD
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return chunk;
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