package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;

public class ScrecSectionTest {

    public static void main(
            String[] args
    ) throws IOException {

        // Test every possible bit width.
        for (int bits = 0; bits <= 12; bits++) {

            int size = bits == 0
                    ? 1
                    : (1 << (bits - 1)) + 1;

            roundTrip(size);
        }

        // Maximum possible palette size.
        roundTrip(4096);

        byte[] data = encode(section(3));

        // Invalid palette sizes.
        reject(
                new byte[2],
                "Empty palette"
        );

        reject(
                new byte[]{16, 1},
                "4097 entries"
        );

        // Invalid block state IDs.
        reject(
                ByteBuffer.wrap(data.clone())
                        .putInt(2, -1)
                        .array(),
                "Negative ID"
        );

        reject(
                ByteBuffer.wrap(data.clone())
                        .putInt(6, 0)
                        .array(),
                "Duplicate ID"
        );

        // Missing binary data.
        reject(
                Arrays.copyOf(
                        data,
                        data.length - 1
                ),
                "Truncated word"
        );

        // Three palette entries use two bits per block.
        // The first packed word begins after 2 + 3 * 4 bytes.
        reject(
                ByteBuffer.wrap(data.clone())
                        .putLong(14, 3L)
                        .array(),
                "Invalid slot"
        );

        reject(
                ByteBuffer.wrap(data.clone())
                        .putLong(14, 1L)
                        .array(),
                "Wrong first slot"
        );

        // Remove all references to additional palette entries.
        Arrays.fill(
                data,
                14,
                data.length,
                (byte) 0
        );

        reject(
                data,
                "Unused entries"
        );

        // Corrupt an unused padding bit.
        byte[] padded = encode(section(5));

        padded[22] |= (byte) 0x80;

        reject(
                padded,
                "Nonzero padding"
        );

        // Write multiple sections consecutively.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        section(1).writePacked(out);

        section(17).writePacked(out);

        var in = new DataInputStream(
                new ByteArrayInputStream(
                        bytes.toByteArray()
                )
        );

        BlockSection a = BlockSection.readPacked(in);

        BlockSection b = BlockSection.readPacked(in);

        check(
                a.stateAt(15, 15, 15) == 0
                        && b.stateAt(1, 0, 0) == 37
                        && in.read() == -1,
                "Adjacent sections"
        );
    }

    // Generate a section with a specified palette size.
    private static BlockSection section(int size) {

        int[] states = new int[BlockSection.VOLUME];

        for (int i = 0; i < states.length; i++) {

            states[i] = (i % size) * 37;
        }

        return new BlockSection(states);
    }

    // Serialize one section.
    private static byte[] encode(
            BlockSection section
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        section.writePacked(
                new DataOutputStream(bytes)
        );

        return bytes.toByteArray();
    }

    // Verify complete serialization and deserialization.
    private static void roundTrip(
            int size
    ) throws IOException {

        var original = section(size);

        byte[] data = encode(original);

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var copy = BlockSection.readPacked(in);

        // Verify all 4096 individual blocks.
        for (int i = 0; i < BlockSection.VOLUME; i++) {

            int value = copy.stateAt(
                    i & 15,
                    i >>> 8,
                    (i >>> 4) & 15
            );

            if (value != (i % size) * 37) {

                throw new AssertionError(
                        "Block " + i
                );
            }
        }

        // Verify size, stream consumption and binary consistency.
        check(
                in.read() == -1
                        && data.length == original.payloadBytes() + 2
                        && Arrays.equals(data, encode(copy)),
                "Palette size " + size
        );
    }

    // Verify malformed sections are rejected.
    private static void reject(
            byte[] data,
            String label
    ) throws IOException {

        try {

            BlockSection.readPacked(
                    new DataInputStream(
                            new ByteArrayInputStream(data)
                    )
            );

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