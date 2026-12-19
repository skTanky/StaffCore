package com.tank.staffcore.recording;

import java.util.Arrays;
import java.util.UUID;

public class BlockSectionTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var key = SectionKey.fromBlock(
                world,
                -1,
                -64,
                -17
        );

        // Test 1 - Negative section coordinates.
        check(
                key.equals(
                        new SectionKey(
                                world,
                                -1,
                                -4,
                                -2
                        )
                ),

                "Negative sections"
        );

        // Test 2 - Negative local coordinates.
        check(
                SectionKey.local(-1) == 15
                        && SectionKey.local(-64) == 0
                        && SectionKey.local(-17) == 15,

                "Negative local coordinates"
        );

        // Test 3 - World isolation.
        check(
                !key.equals(
                        new SectionKey(
                                UUID.randomUUID(),
                                -1,
                                -4,
                                -2
                        )
                ),

                "World isolation"
        );

        int[] states = new int[BlockSection.VOLUME];

        // Fill the entire section with one block state.
        Arrays.fill(
                states,
                70000
        );

        var uniform = new BlockSection(states);

        // Modify the original input after compression.
        states[0] = 123;

        // Test 4 - Original array changes cannot modify the snapshot.
        check(
                uniform.stateAt(
                        0,
                        0,
                        0
                ) == 70000,

                "Independent snapshot"
        );

        // Test 5 - Uniform section storage.
        check(
                uniform.payloadBytes() == 4,

                "Uniform payload"
        );

        var mixed = new BlockSection(states);

        // Test 6 - Two different block states.
        check(
                mixed.stateAt(
                        0,
                        0,
                        0
                ) == 123

                        && mixed.stateAt(
                                15,
                                15,
                                15
                        ) == 70000,

                "Two distinct states"
        );

        // Test 7 - Storage requirements.
        check(
                mixed.payloadBytes() == 520,

                "Two-state payload"
        );

        // Test 8 - Coordinate ordering.
        check(
                BlockSection.index(
                        1,
                        2,
                        3
                ) == 561,

                "Coordinate order"
        );

        // Test 9 - Verify every supported bit width.
        for (int count : new int[]{

                2,
                3,
                5,
                9,
                17,
                33,
                65,
                129,
                257,
                513,
                1025,
                2049,
                4096
        }) {

            // Generate block states.
            for (int i = 0; i < states.length; i++) {

                states[i] = 70000 + i % count;
            }

            var section = new BlockSection(states);

            // Verify every block after decompression.
            for (int i = 0; i < states.length; i++) {

                int actual = section.stateAt(

                        i % 16,

                        i / 256,

                        (i / 16) % 16
                );

                if (actual != states[i]) {

                    throw new AssertionError(

                            "Palette "
                                    + count
                                    + " failed at "
                                    + i
                    );
                }
            }
        }

        check(
                true,

                "Every block at all 12 bit widths"
        );

        // Test 10 - Invalid coordinates.
        try {

            uniform.stateAt(
                    16,
                    0,
                    0
            );

            throw new AssertionError(
                    "Accepted x=16"
            );

        } catch (IndexOutOfBoundsException expected) {

            System.out.println(
                    "PASS Invalid coordinates rejected"
            );
        }
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println(
                "PASS " + label
        );
    }
}