package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange.EncodedBlock;

public record BlockBatch(

        SectionKey section,

        List<ChunkView.Change> changes

) implements RecordingEvent {

    public BlockBatch {

        Objects.requireNonNull(section);

        changes = List.copyOf(changes);

        // validate every change before applying the batch
        for (var change : changes) {

            var b = change.block();

            var actual = SectionKey.fromBlock(
                    change.worldId(),
                    b.x(),
                    b.y(),
                    b.z()
            );

            if (!section.equals(actual)) {

                throw new IllegalArgumentException(
                        "Change outside packet section"
                );
            }
        }
    }

    public static BlockBatch decode(
            SectionKey section,
            EncodedBlock[] blocks
    ) {

        var changes = new ArrayList<ChunkView.Change>(
                blocks.length
        );

        for (var entry : blocks) {
            
            var block = new ChunkView.Block(
                    entry.getX(),
                    entry.getY(),
                    entry.getZ()
            );

            changes.add(
                    new ChunkView.Change(
                            section.worldId(),
                            block,
                            entry.getBlockId()
                    )
            );
        }

        return new BlockBatch(
                section,
                changes
        );
    }

    public record Counts(

            int applied,

            int pending,

            int unknown,

            int wrongWorld
    ) {}

    public Counts applyTo(ChunkView view) {

        int applied = 0;

        int pending = 0;

        int unknown = 0;

        int wrongWorld = 0;

        // prevent a snapshot or completed chunk load from splitting this packet
        synchronized (view) {

            for (var change : changes) {

                switch (view.apply(change)) {

                    case APPLIED -> applied++;

                    case PENDING -> pending++;

                    case UNKNOWN_CHUNK -> unknown++;

                    case WRONG_WORLD -> wrongWorld++;
                }
            }
        }

        return new Counts(
                applied,
                pending,
                unknown,
                wrongWorld
        );
    }
}
