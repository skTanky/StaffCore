package com.tank.staffcore.recording;

import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;

public class RecordedChunkTest {
    public static void main(String[] args) {
        var world = UUID.randomUUID();
        var other = UUID.randomUUID();
        var states = new int[BlockSection.VOLUME];
        Arrays.fill(states, 17);
        states[BlockSection.index(15, 15, 15)] = 70000;

        var bottom = new BlockSection(states);
        var upper = new BlockSection(new int[BlockSection.VOLUME]);
        var source = new HashMap<Integer, BlockSection>();
        source.put(-4, bottom);
        source.put(-3, upper);

        var original = new RecordedChunk(world, -1, -2, source);
        source.clear();

        check(original.sections().size() == 2, "Independent section map");
        check(original.stateAt(world, -16, -64, -32).orElseThrow() == 17,
                "First block of lower section");
        check(original.stateAt(world, -1, -49, -17).orElseThrow() == 70000,
                "Last block of lower section");
        check(original.stateAt(world, -1, -48, -17).orElseThrow() == 0,
                "Known state zero in next section");
        check(original.stateAt(world, -1, -32, -17).isEmpty(), "Missing section");
        check(original.stateAt(world, 0, -49, -17).isEmpty(), "Adjacent chunk");
        check(original.stateAt(other, -1, -49, -17).isEmpty(), "Different world");
        check(original.payloadBytes() == 524, "Combined payload");

        states[BlockSection.index(15, 15, 15)] = 99;
        var key = SectionKey.fromBlock(world, -1, -49, -17);
        var updated = original.withSection(key, new BlockSection(states));

        check(updated.stateAt(world, -1, -49, -17).orElseThrow() == 99,
                "Replacement visible");
        check(original.stateAt(world, -1, -49, -17).orElseThrow() == 70000,
                "Original block preserved");
        check(updated.sections().get(-3) == upper, "Unchanged section shared");

        try {
            original.sections().clear();
            throw new AssertionError("Mutable section map");
        } catch (UnsupportedOperationException expected) {
            System.out.println("PASS Section map is read-only");
        }

        try {
            original.withSection(new SectionKey(world, 0, -4, -2), bottom);
            throw new AssertionError("Accepted a foreign section");
        } catch (IllegalArgumentException expected) {
            System.out.println("PASS Foreign section rejected");
        }
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        System.out.println("PASS " + label);
    }
}