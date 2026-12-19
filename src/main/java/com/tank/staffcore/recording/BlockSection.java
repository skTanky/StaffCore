package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;

public final class BlockSection {

    public static final int VOLUME = 16 * 16 * 16;

    private final int[] palette;
    private final long[] words;
    private final int bits;
    private final int perWord;

    // Construct a section from 4096 block states.
    public BlockSection(int[] states) {

        if (states.length != VOLUME) {

            throw new IllegalArgumentException(
                    "Expected 4096 block states"
            );
        }

        var indices = new HashMap<Integer, Integer>();

        for (int state : states) {

            if (state < 0) {

                throw new IllegalArgumentException(
                        "Negative state ID"
                );
            }

            indices.putIfAbsent(
                    state,
                    indices.size()
            );
        }

        // Build the block state palette.
        palette = new int[indices.size()];

        indices.forEach((state, slot) ->
                palette[slot] = state
        );

        bits = width(palette.length);

        perWord = bits == 0 ? 0 : 64 / bits;

        words = new long[wordCount(perWord)];

        // Uniform sections require no packed words.
        if (bits == 0) return;

        // Pack palette indices into longs.
        for (int i = 0; i < VOLUME; i++) {

            long slot = indices.get(states[i]);

            words[i / perWord] |=
                    slot << ((i % perWord) * bits);
        }
    }

    // Construct directly from validated binary data.
    private BlockSection(
            int[] palette,
            long[] words
    ) {

        this.palette = palette;

        this.words = words;

        bits = width(palette.length);

        perWord = bits == 0 ? 0 : 64 / bits;
    }

    // Calculate the required bits per block.
    private static int width(int size) {

        return 32 - Integer.numberOfLeadingZeros(
                size - 1
        );
    }

    // Calculate the number of packed longs.
    private static int wordCount(int perWord) {

        return perWord == 0
                ? 0
                : (VOLUME + perWord - 1) / perWord;
    }

    // Retrieve a block state using local coordinates.
    public int stateAt(
            int x,
            int y,
            int z
    ) {

        int i = index(x, y, z);

        if (bits == 0) {

            return palette[0];
        }

        int shift = (i % perWord) * bits;

        int slot = (int) (
                (words[i / perWord] >>> shift)
                        & ((1L << bits) - 1)
        );

        return palette[slot];
    }

    // Convert local coordinates to an array index.
    public static int index(
            int x,
            int y,
            int z
    ) {

        if (x < 0 || x >= 16
                || y < 0 || y >= 16
                || z < 0 || z >= 16) {

            throw new IndexOutOfBoundsException(
                    "Local coordinates must be 0 through 15"
            );
        }

        return (y * 16 + z) * 16 + x;
    }

    // Calculate the raw compressed payload size.
    public int payloadBytes() {

        return palette.length * Integer.BYTES
                + words.length * Long.BYTES;
    }

    // SCREC v1 section body.
    // The containing chunk stores the section Y.
    void writePacked(
            DataOutput out
    ) throws IOException {

        // Number of unique block states.
        out.writeShort(palette.length);

        // Write global block state IDs.
        for (int state : palette) {

            out.writeInt(state);
        }

        // Write already compressed block indices.
        for (long word : words) {

            out.writeLong(word);
        }
    }

    // Read a compressed section from binary data.
    static BlockSection readPacked(
            DataInput in
    ) throws IOException {

        int size = in.readUnsignedShort();

        // A section contains at most 4096 distinct states.
        if (size < 1 || size > VOLUME) {

            throw new IOException(
                    "Bad palette size"
            );
        }

        int[] palette = new int[size];

        var seen = new HashSet<Integer>();

        // Read and validate the palette.
        for (int i = 0; i < size; i++) {

            int id = in.readInt();

            if (id < 0 || !seen.add(id)) {

                throw new IOException(
                        "Bad palette ID"
                );
            }

            palette[i] = id;
        }

        // Uniform sections have no packed data.
        if (size == 1) {

            return new BlockSection(
                    palette,
                    new long[0]
            );
        }

        int bits = width(size);

        int perWord = 64 / bits;

        long[] words = new long[wordCount(perWord)];

        long mask = (1L << bits) - 1;

        int next = 0;

        // Read and validate each packed word.
        for (int i = 0; i < words.length; i++) {

            long word = in.readLong();

            words[i] = word;

            int count = Math.min(
                    perWord,
                    VOLUME - i * perWord
            );

            for (int j = 0; j < count; j++) {

                int slot = (int) (word & mask);

                // Palette slots are assigned in first-use order.
                if (slot >= size || slot > next) {

                    throw new IOException(
                            "Bad palette slot"
                    );
                }

                if (slot == next) {

                    next++;
                }

                word >>>= bits;
            }

            // Unused bits must remain zero.
            if (word != 0) {

                throw new IOException(
                        "Nonzero padding"
                );
            }
        }

        // Every palette entry must have been used.
        if (next != size) {

            throw new IOException(
                    "Unused palette entry"
            );
        }

        return new BlockSection(
                palette,
                words
        );
    }
}