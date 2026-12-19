package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.*;

public class TerrainFrameBenchmark {

    public static void main(String[] args) {

        var world = TerrainFrameTest.load(
                0,
                0
        ).chunk().worldId();

        var terrain = new TerrainBaseline(world);

        // Simulate 473 loaded chunks.
        for (int i = 0; i < 473; i++) {

            terrain.apply(
                    TerrainFrameTest.load(
                            i % 22,
                            i / 22
                    )
            );
        }

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>();

        // Simulate one block change every 50 milliseconds.
        for (int i = 0; i < 2400; i++) {

            int key = i % 473;

            var block = new ChunkView.Block(
                    key % 22 * 16,
                    64,
                    key / 22 * 16
            );

            events.add(
                    new RecordedEntry<>(
                            i * 50_000_000L,

                            new ChunkView.Change(
                                    world,
                                    block,
                                    i % 2
                            )
                    )
            );
        }

        var clip = TerrainFrameTest.clip(
                terrain,
                events,
                120
        );

        // Run four times to allow JVM warmup.
        for (int run = 0; run < 4; run++) {

            var playback = new ClipPlayback(clip);

            var times = new long[7200];

            var bean = (com.sun.management.ThreadMXBean)
                    java.lang.management.ManagementFactory
                            .getThreadMXBean();

            long before =
                    bean.getCurrentThreadAllocatedBytes();

            ChunkView.Snapshot previous = null;

            int snapshots = 0;

            // Simulate 120 seconds of playback at 60 FPS.
            for (int i = 0; i < times.length; i++) {

                var time = Duration.ofNanos(
                        i * 1_000_000_000L / 60
                );

                long start = System.nanoTime();

                var frame = playback.advanceTo(time);

                times[i] = System.nanoTime() - start;

                // Count newly generated terrain snapshots.
                if (frame.terrain() != previous) {

                    snapshots++;
                }

                previous = frame.terrain();
            }

            long bytes =
                    bean.getCurrentThreadAllocatedBytes()
                            - before;

            Arrays.sort(times);

            System.out.printf(
                    "Run %d snapshots=%d p95=%.3f ms allocated=%.1f MiB%n",

                    run,

                    snapshots,

                    times[6839] / 1e6,

                    bytes / 1048576.0
            );
        }
    }
}