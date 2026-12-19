package com.tank.staffcore.recording;

import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Change;
import com.tank.staffcore.recording.ChunkView.Result;

public class BlockChangeTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var view = new ChunkView(world);

        var block = new Block(-1, -64, -17);

        var place = new Change(
                world,
                block,
                70000
        );

        var remove = new Change(
                world,
                block,
                0
        );

        var section = new BlockSection(
                new int[BlockSection.VOLUME]
        );

        var base = new RecordedChunk(
                world,
                -1,
                -2,
                Map.of(-4, section)
        );

        check(
                view.apply(place) == Result.UNKNOWN_CHUNK,
                "Unknown chunk ignored"
        );

        var load = view.beginLoad(-1, -2);

        check(
                view.apply(place) == Result.PENDING,
                "Change during compression"
        );

        check(
                view.snapshot().chunks().isEmpty(),
                "Pending chunk hidden"
        );

        view.finishLoad(load, base);

        var placed = view.snapshot();

        check(
                state(placed) == 70000,
                "Pending change survived"
        );

        check(
                placed.stateAt(-2, -64, -17)
                        .orElseThrow() == 0,
                "Neighbor intact"
        );

        check(
                view.apply(remove) == Result.APPLIED,
                "Removal applied"
        );

        check(
                state(view.snapshot()) == 0,
                "Explicit zero preserved"
        );

        check(
                state(placed) == 70000,
                "Earlier snapshot preserved"
        );

        view.apply(place);

        view.apply(
                new Change(world, block, 83)
        );

        check(
                state(view.snapshot()) == 83,
                "Latest change wins"
        );

        check(
                view.apply(
                        new Change(
                                UUID.randomUUID(),
                                block,
                                7
                        )
                ) == Result.WRONG_WORLD
                        && state(view.snapshot()) == 83,
                "Other world isolated"
        );

        var old = view.beginLoad(-1, -2);

        view.apply(place);

        var fresh = view.beginLoad(-1, -2);

        view.apply(
                new Change(world, block, 42)
        );

        check(
                !view.cancelLoad(old)
                        && !view.finishLoad(old, base),
                "Old worker rejected"
        );

        view.finishLoad(fresh, base);

        check(
                state(view.snapshot()) == 42,
                "Newer change retained"
        );

        view.unload(-1, -2);

        check(
                view.apply(place) == Result.UNKNOWN_CHUNK,
                "Unloaded change ignored"
        );

        view.finishLoad(
                view.beginLoad(-1, -2),
                base
        );

        check(
                state(view.snapshot()) == 0,
                "Reload discards old changes"
        );

        try {

            new Change(world, block, -1);

            throw new AssertionError(
                    "Negative ID accepted"
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Negative ID rejected"
            );
        }
    }

    private static int state(
            ChunkView.Snapshot snapshot
    ) {

        return snapshot.stateAt(
                -1,
                -64,
                -17
        ).orElseThrow();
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