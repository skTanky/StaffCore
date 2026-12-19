package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class TerrainBaselineTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var clock = new AtomicLong();

        var baseline = new TerrainBaseline(world);

        var buffer = new RollingBuffer<RecordingEvent>(
                Duration.ofSeconds(40),
                100,
                clock::get,
                baseline::apply
        );

        // Create an empty section.
        var air = new BlockSection(
                new int[BlockSection.VOLUME]
        );

        var chunk = new RecordedChunk(
                world,
                -11,
                -33,
                Map.of(4, air)
        );

        var load = new TerrainBaseline.Load(chunk);

        // Two blocks forming a small bridge.
        var a = new ChunkView.Block(
                -168,
                64,
                -514
        );

        var b = new ChunkView.Block(
                -167,
                64,
                -514
        );

        var key = SectionKey.fromBlock(
                world,
                a.x(),
                a.y(),
                a.z()
        );

        var bridge = new BlockBatch(
                key,
                List.of(
                        new ChunkView.Change(
                                world,
                                a,
                                2409
                        ),

                        new ChunkView.Change(
                                world,
                                b,
                                2409
                        )
                )
        );

        var removeA = new ChunkView.Change(
                world,
                a,
                0
        );

        var removeB = new ChunkView.Change(
                world,
                b,
                0
        );

        // 00:00 - Chunk loads.
        buffer.add(load);

        // 00:15 - Bridge is built.
        clock.set(seconds(15));

        buffer.add(bridge);

        // 00:45 - Bridge is destroyed.
        clock.set(seconds(45));

        buffer.add(removeA);

        buffer.add(removeB);

        var window = buffer.snapshot(0);

        var start = baseline.snapshot();

        var events = window.events();

        check(
                events.size() == 3,
                "Only the chunk load expired"
        );

        check(
                state(start, a) == 0,
                "Expired load retained"
        );

        check(
                state(
                        TerrainBaseline.at(
                                start,
                                events,
                                seconds(14)
                        ),
                        a
                ) == 0,
                "Before placement"
        );

        check(
                state(
                        TerrainBaseline.at(
                                start,
                                events,
                                seconds(15)
                        ),
                        a
                ) == 2409,
                "Placement included at 15 seconds"
        );

        // Reconstruct the world at 00:30.
        var middle = TerrainBaseline.at(
                start,
                events,
                seconds(30)
        );

        check(
                state(middle, a) == 2409
                        && state(middle, b) == 2409,
                "Bridge visible at 30 seconds"
        );

        // Reconstruct the world at 00:45.
        var end = TerrainBaseline.at(
                start,
                events,
                seconds(45)
        );

        check(
                state(end, a) == 0
                        && state(end, b) == 0,
                "Both removals included at 45 seconds"
        );

        check(
                state(middle, a) == 2409,
                "Earlier snapshot preserved"
        );

        // At 00:55, the bridge placement is exactly
        // on the 40-second retention boundary.
        clock.set(seconds(55));

        check(
                buffer.snapshot(0).events().size() == 3,
                "Exact retention boundary"
        );

        // At 00:56, the bridge placement expires.
        clock.set(seconds(56));

        var later = buffer.snapshot(0);

        var advanced = baseline.snapshot();

        check(
                later.events().size() == 2
                        && state(advanced, a) == 2409,
                "Expired bridge moved into baseline"
        );

        check(
                state(
                        TerrainBaseline.at(
                                advanced,
                                later.events(),
                                seconds(30)
                        ),
                        b
                ) == 2409,
                "Replay starts with an existing bridge"
        );

        check(
                state(
                        TerrainBaseline.at(
                                advanced,
                                later.events(),
                                seconds(45)
                        ),
                        b
                ) == 0,
                "Retained removal still works"
        );

        // Confirm compressed terrain is shared.
        check(
                advanced.chunks()
                        .get(new ChunkView.Key(-11, -33))
                        .base() == chunk,
                "Compressed chunk shared"
        );

        var copy = new TerrainBaseline(advanced);

        // An unload from another world must be ignored.
        copy.apply(
                new TerrainBaseline.Unload(
                        UUID.randomUUID(),
                        -11,
                        -33
                )
        );

        check(
                state(copy.snapshot(), a) == 2409,
                "Foreign unload ignored"
        );

        // Unload the actual chunk.
        copy.apply(
                new TerrainBaseline.Unload(
                        world,
                        -11,
                        -33
                )
        );

        check(
                copy.snapshot()
                        .stateAt(
                                a.x(),
                                a.y(),
                                a.z()
                        )
                        .isEmpty(),
                "Unloaded terrain unknown"
        );

        // Reload the original empty terrain.
        copy.apply(load);

        check(
                state(copy.snapshot(), a) == 0,
                "Reload clears old changes"
        );

        // Simulate the buffer reaching its entry limit.
        var small = new TerrainBaseline(world);

        var limited = new RollingBuffer<RecordingEvent>(
                Duration.ofSeconds(40),
                1,
                clock::get,
                small::apply
        );

        limited.add(load);

        limited.add(bridge);

        limited.add(removeA);

        check(
                limited.getCapacityDrops() == 2
                        && state(small.snapshot(), a) == 2409,
                "Capacity eviction preserves order"
        );

        check(
                state(
                        TerrainBaseline.at(
                                small.snapshot(),
                                limited.snapshot(0).events(),
                                clock.get()
                        ),
                        a
                ) == 0,
                "Same-time removal wins"
        );
    }

    private static long seconds(int value) {

        return Duration.ofSeconds(value).toNanos();
    }

    private static int state(
            ChunkView.Snapshot snapshot,
            ChunkView.Block block
    ) {

        return snapshot.stateAt(
                block.x(),
                block.y(),
                block.z()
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