package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class ChunkOrderTest {

    private static final UUID WORLD =
            UUID.randomUUID();

    private static final Duration LENGTH =
            Duration.ofSeconds(10);

    public static void main(String[] args) {

        var clock = new AtomicLong();

        var s = start(clock, 100);

        var chunk = new RecordedChunk(
                WORLD,
                -1,
                -2,
                Map.of(
                        4,
                        new BlockSection(
                                new int[BlockSection.VOLUME]
                        )
                )
        );

        var place = new ChunkView.Change(
                WORLD,
                new ChunkView.Block(
                        -1,
                        64,
                        -17
                ),
                42
        );

        // First chunk arrives.
        clock.set(100);

        var first = s.reserveChunk(
                WORLD,
                -1,
                -2
        );

        // Block placed before compression finishes.
        s.record(place);

        // Chunk unloads.
        clock.set(200);

        s.record(
                new TerrainBaseline.Unload(
                        WORLD,
                        -1,
                        -2
                )
        );

        // Same chunk loads again.
        clock.set(300);

        var second = s.reserveChunk(
                WORLD,
                -1,
                -2
        );

        // Second compression job finishes first.
        check(
                s.finishChunk(second, chunk),
                "Second job finishes first"
        );

        var early = s.window();

        var recent = s.getLast(LENGTH);

        check(
                early.pendingChunks() == 1
                        && at(early, 100) == -1,
                "Pending is unknown"
        );

        // First compression job finally finishes.
        clock.set(400);

        check(
                s.finishChunk(first, chunk),
                "Late first job accepted"
        );

        check(
                !s.finishChunk(first, chunk),
                "Duplicate rejected"
        );

        var saved = s.window();

        check(
                at(saved, 99) == -1,
                "No terrain before load"
        );

        check(
                at(saved, 100) == 42,
                "Same-time placement follows load"
        );

        check(
                at(saved, 200) == -1,
                "Unload preserved"
        );

        check(
                at(saved, 300) == 0,
                "Reload clears placement"
        );

        // Earlier snapshots must remain unchanged.
        check(
                at(early, 100) == -1,
                "Earlier window stays frozen"
        );

        check(
                recent.get(3).data()
                        instanceof TerrainBaseline.Unload,
                "getLast stays frozen"
        );

        // Simulate failed compression.
        var failed = s.reserveChunk(
                WORLD,
                -1,
                -2
        );

        check(
                s.cancelChunk(failed)
                        && !s.finishChunk(failed, chunk),
                "Cancelled job rejected"
        );

        check(
                at(s.window(), 400) == -1
                        && s.window().missedChunks() == 1,
                "Cancellation hides outdated terrain"
        );

        // Simulate a job that outlives buffer retention.
        var expired = s.reserveChunk(
                WORLD,
                -1,
                -2
        );

        clock.addAndGet(
                LENGTH.toNanos() + 1
        );

        check(
                !s.finishChunk(expired, chunk)
                        && s.window().missedChunks() == 2,
                "Expired job rejected"
        );

        // Test capacity-based eviction.
        var tiny = start(clock, 1);

        var evicted = tiny.reserveChunk(
                WORLD,
                -1,
                -2
        );

        tiny.record(place);

        check(
                !tiny.finishChunk(evicted, chunk)
                        && tiny.window().pendingChunks() == 0,
                "Capacity eviction releases ticket"
        );

        // Test the simultaneous reservation limit.
        var bounded = start(clock, 100);

        for (int i = 0; i < 32; i++) {

            bounded.reserveChunk(
                    WORLD,
                    i,
                    0
            );
        }

        check(
                bounded.reserveChunk(WORLD, 32, 0) == null
                        && bounded.window().pendingChunks() == 32
                        && bounded.window().missedChunks() == 1,
                "Pending limit enforced"
        );

        // Stop recording while a job is running.
        var last = s.reserveChunk(
                WORLD,
                -1,
                -2
        );

        s.stop();

        check(
                !s.finishChunk(last, chunk),
                "Stopped session ignores workers"
        );
    }

    private static RecordingSession start(
            AtomicLong clock,
            int limit
    ) {

        var s = new RecordingSession(
                UUID.randomUUID(),
                LENGTH,
                false,
                limit,
                clock::get
        );

        s.record(
                new CameraFrame(
                        WORLD,

                        0,
                        65,
                        0,

                        0,
                        0,

                        "STANDING",

                        false,

                        null
                )
        );

        s.record(
                new PlayerSnapshot(
                        WORLD,
                        List.of()
                )
        );

        s.record(
                new EntitySnapshot(
                        WORLD,
                        List.of()
                )
        );

        return s;
    }

    private static int at(
            RecordingSession.Window w,
            long time
    ) {

        return TerrainBaseline.at(
                w.terrain(),
                w.events(),
                time
        ).stateAt(
                -1,
                64,
                -17
        ).orElse(-1);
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