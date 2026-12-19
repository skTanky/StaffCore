package com.tank.staffcore.recording;

import java.util.Map;
import java.util.UUID;

import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange.EncodedBlock;

public class BlockBatchTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var key = new SectionKey(
                world,
                -11,
                -4,
                -33
        );

        var origin = new Vector3i(
                key.x(),
                key.y(),
                key.z()
        );

        var view = new ChunkView(world);

        var air = new BlockSection(
                new int[BlockSection.VOLUME]
        );

        var base = new RecordedChunk(
                world,
                -11,
                -33,
                Map.of(-4, air)
        );

        var entries = new EncodedBlock[] {

                new EncodedBlock(
                        origin,
                        17L << 12
                ),

                new EncodedBlock(
                        origin,
                        (70000L << 12) | 0xFFF
                ),

                new EncodedBlock(
                        origin,
                        (83L << 12) | 0xA32
                )
        };

        var batch = BlockBatch.decode(
                key,
                entries
        );

        entries[0] = null;

        check(
                batch.changes().getFirst().stateId() == 17,
                "Independent copy"
        );

        check(
                batch.applyTo(view).unknown() == 3,
                "Unknown chunk"
        );

        check(
                batch.applyTo(
                        new ChunkView(UUID.randomUUID())
                ).wrongWorld() == 3,
                "Other world"
        );

        var load = view.beginLoad(-11, -33);

        check(
                batch.applyTo(view).pending() == 3,
                "Batch during compression"
        );

        view.finishLoad(load, base);

        var before = view.snapshot();

        check(
                before.stateAt(-176, -64, -528)
                        .orElseThrow() == 17,
                "First corner"
        );

        check(
                before.stateAt(-161, -49, -513)
                        .orElseThrow() == 70000,
                "Last corner"
        );

        check(
                before.stateAt(-166, -62, -525)
                        .orElseThrow() == 83,
                "Axis order"
        );

        var repeat = BlockBatch.decode(
                key,
                new EncodedBlock[] {

                        new EncodedBlock(
                                origin,
                                42L << 12
                        ),

                        new EncodedBlock(
                                origin,
                                0L
                        )
                }
        );

        check(
                repeat.applyTo(view).applied() == 2,
                "Both changes counted"
        );

        check(
                view.snapshot()
                        .stateAt(-176, -64, -528)
                        .orElseThrow() == 0,
                "Last change wins"
        );

        check(
                before.stateAt(-176, -64, -528)
                        .orElseThrow() == 17,
                "Snapshot intact"
        );

        try {

            BlockBatch.decode(
                    key,
                    new EncodedBlock[] {

                            new EncodedBlock(
                                    1,
                                    -160,
                                    -64,
                                    -528
                            )
                    }
            );

            throw new AssertionError(
                    "Foreign section accepted"
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Foreign section rejected"
            );
        }

        // Generate a full section of 4096 changes.
        var full = new EncodedBlock[4096];

        for (int i = 0; i < full.length; i++) {

            full[i] = new EncodedBlock(
                    origin,
                    ((long) (i + 1) << 12) | i
            );
        }

        check(
                BlockBatch.decode(key, full)
                        .applyTo(view)
                        .applied() == 4096,
                "Full section applied"
        );

        var snapshot = view.snapshot();

        // Verify every position individually.
        for (int x = 0; x < 16; x++) {

            for (int y = 0; y < 16; y++) {

                for (int z = 0; z < 16; z++) {

                    int expected =
                            1 + x * 256 + z * 16 + y;

                    int actual = snapshot.stateAt(
                            x - 176,
                            y - 64,
                            z - 528
                    ).orElseThrow();

                    if (actual != expected) {

                        throw new AssertionError(
                                "Wrong ID " + actual
                        );
                    }
                }
            }
        }

        System.out.println(
                "PASS All 4096 positions verified"
        );

        view.unload(-11, -33);

        check(
                batch.applyTo(view).unknown() == 3,
                "Unloaded chunk ignored"
        );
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