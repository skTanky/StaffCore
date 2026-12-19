package com.tank.staffcore.recording;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

public class ChunkViewTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var view = new ChunkView(world);

        var first = chunk(world, -1, 17);

        var second = chunk(world, -1, 42);

        var neighbor = chunk(world, 0, 0);

        var load = view.beginLoad(-1, -2);

        check(
                view.finishLoad(load, first),
                "Initial load"
        );

        check(
                !view.finishLoad(load, first),
                "Duplicate completion ignored"
        );

        view.finishLoad(
                view.beginLoad(0, -2),
                neighbor
        );

        var before = view.snapshot();

        check(
                before.stateAt(-1, -64, -17)
                        .orElseThrow() == 17,
                "Negative coordinates"
        );

        check(
                view.unload(-1, -2),
                "Known chunk unloaded"
        );

        check(
                view.snapshot()
                        .stateAt(-1, -64, -17)
                        .isEmpty(),
                "Unloaded block unknown"
        );

        check(
                view.snapshot()
                        .stateAt(0, -64, -17)
                        .orElseThrow() == 0,
                "Neighbor retains known zero"
        );

        check(
                !view.unload(-1, -2),
                "Repeated unload harmless"
        );

        check(
                before.stateAt(-1, -64, -17)
                        .orElseThrow() == 17,
                "Earlier snapshot intact"
        );

        var slow = view.beginLoad(-1, -2);

        view.unload(-1, -2);

        var fresh = view.beginLoad(-1, -2);

        check(
                view.finishLoad(fresh, second),
                "Reload succeeds"
        );

        check(
                !view.finishLoad(slow, first),
                "Late result rejected"
        );

        check(
                view.snapshot()
                        .stateAt(-1, -64, -17)
                        .orElseThrow() == 42,
                "Reloaded state preserved"
        );

        var older = view.beginLoad(-1, -2);

        var newer = view.beginLoad(-1, -2);

        check(
                view.snapshot()
                        .stateAt(-1, -64, -17)
                        .isEmpty(),
                "Replacement pending"
        );

        check(
                !view.cancelLoad(older),
                "Old cancellation ignored"
        );

        check(
                !view.finishLoad(older, first),
                "Superseded load rejected"
        );

        reject(
                view,
                newer,
                neighbor,
                "Wrong coordinates rejected"
        );

        reject(
                view,
                newer,
                chunk(UUID.randomUUID(), -1, 17),
                "Wrong world rejected"
        );

        check(
                view.cancelLoad(newer)
                        && !view.finishLoad(newer, first),
                "Cancelled load stays cancelled"
        );

        var last = view.beginLoad(-1, -2);

        view.clear();

        check(
                view.snapshot().chunks().isEmpty()
                        && !view.finishLoad(last, first),
                "Clear removes loaded and pending chunks"
        );
    }

    private static RecordedChunk chunk(
            UUID world,
            int x,
            int state
    ) {

        int[] ids = new int[BlockSection.VOLUME];

        Arrays.fill(ids, state);

        return new RecordedChunk(
                world,
                x,
                -2,
                Map.of(
                        -4,
                        new BlockSection(ids)
                )
        );
    }

    private static void reject(
            ChunkView view,
            ChunkView.Load load,
            RecordedChunk chunk,
            String label
    ) {

        try {

            view.finishLoad(load, chunk);

            throw new AssertionError(label);

        } catch (IllegalArgumentException expected) {

            System.out.println("PASS " + label);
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