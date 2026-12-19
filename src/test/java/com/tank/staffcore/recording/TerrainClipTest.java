package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class TerrainClipTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var clock = new AtomicLong();

        var session = new RecordingSession(
                UUID.randomUUID(),
                Duration.ofSeconds(40),
                false,
                100,
                clock::get
        );

        // Establish the initial camera.
        session.record(
                new CameraFrame(
                        world,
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

        // Establish the entity baseline.
        session.record(
                new PlayerSnapshot(
                        world,
                        List.of()
                )
        );

        session.record(
                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        // Create an empty chunk.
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

        // Block inside the negative-coordinate chunk.
        var block = new ChunkView.Block(
                -168,
                64,
                -514
        );

        var place = new ChunkView.Change(
                world,
                block,
                2409
        );

        var remove = new ChunkView.Change(
                world,
                block,
                0
        );

        var batch = new BlockBatch(
                new SectionKey(
                        world,
                        -11,
                        4,
                        -33
                ),
                List.of(place)
        );

        // 00:00 - Original chunk loads.
        session.record(load);

        // 00:15 - Bridge placed before the clip begins.
        clock.set(seconds(15));

        session.record(batch);

        // 00:20 - Requested clip begins here.
        clock.set(seconds(20));

        session.record(remove);

        // 00:25 - Two changes at the same timestamp.
        clock.set(seconds(25));

        session.record(place);

        session.record(remove);

        // 00:30 - Bridge placed again.
        clock.set(seconds(30));

        session.record(batch);

        // 00:35 - Chunk leaves the observer's view.
        clock.set(seconds(35));

        session.record(
                new TerrainBaseline.Unload(
                        world,
                        -11,
                        -33
                )
        );

        // 00:40 - Chunk reloads.
        clock.set(seconds(40));

        session.record(load);

        // 00:50 - Final placement.
        clock.set(seconds(50));

        session.record(place);

        // Extract the last 30 seconds.
        var window = session.window();

        var clip = RecordingClip.from(
                window,
                Duration.ofSeconds(30)
        );

        // Test 1
        check(
                state(window.terrain()) == 0,
                "Expired load retained"
        );

        // Test 2
        check(
                state(clip.terrain()) == 2409,
                "Earlier batch applied to starting terrain"
        );

        // Test 3
        check(
                clip.events().size() == 7,
                "Only in-range events retained"
        );

        // Test 4
        check(
                clip.events()
                        .getFirst()
                        .timestampNanos() == 0,

                "Boundary event at zero"
        );

        // Test 5
        check(
                at(clip, 0) == 0,
                "Removal at zero"
        );

        // Test 6
        check(
                at(clip, 5) == 0,
                "Same-time changes preserve order"
        );

        // Test 7
        check(
                at(clip, 10) == 2409,
                "Batch places bridge"
        );

        // Test 8
        check(
                at(clip, 15) == -1,
                "Unloaded terrain is unknown"
        );

        // Test 9
        check(
                at(clip, 20) == 0,
                "Reload clears old changes"
        );

        // Test 10
        check(
                at(clip, 30) == 2409,
                "End included"
        );

        // Test 11
        check(
                at(clip, 1) == 0,
                "Earlier query still correct"
        );

        // Test 12
        check(
                state(window.terrain()) == 0,
                "Window unchanged"
        );

        // Test 13 - Negative playback time.
        reject(
                clip,
                Duration.ofNanos(-1)
        );

        // Test 14 - Beyond the clip duration.
        reject(
                clip,
                Duration.ofSeconds(30)
                        .plusNanos(1)
        );

        // Simulate a chunk still being compressed.
        clock.set(seconds(51));

        var ticket = session.reserveChunk(
                world,
                -11,
                -33
        );

        var pending = RecordingClip.from(
                session.window(),
                Duration.ofSeconds(1)
        );

        // Test 15
        check(
                pending.pendingChunks() == 1
                        && at(pending, 1) == -1,

                "Pending stays unknown"
        );

        // Complete compression after extraction.
        session.finishChunk(
                ticket,
                chunk
        );

        // Test 16
        check(
                at(pending, 1) == -1,
                "Late completion cannot rewrite a saved clip"
        );

        // Simulate an unsuccessful chunk capture.
        var ticket2 = session.reserveChunk(
                world,
                -11,
                -33
        );

        session.cancelChunk(ticket2);

        var missed = RecordingClip.from(
                session.window(),
                Duration.ofSeconds(1)
        );

        // Test 17
        check(
                missed.missedChunks() == 1
                        && at(missed, 1) == -1,

                "Missed chunk reported"
        );

        // Stop the original recording session.
        session.stop();

        // Test 18
        check(
                at(clip, 10) == 2409,
                "Clip survives session stop"
        );
    }

    private static long seconds(int value) {

        return Duration.ofSeconds(value).toNanos();
    }

    private static int state(
            ChunkView.Snapshot snapshot
    ) {

        return snapshot.stateAt(
                -168,
                64,
                -514
        ).orElse(-1);
    }

    private static int at(
            RecordingClip clip,
            int second
    ) {

        return state(
                clip.terrainAt(
                        Duration.ofSeconds(second)
                )
        );
    }

    private static void reject(
            RecordingClip clip,
            Duration offset
    ) {

        try {

            clip.terrainAt(offset);

            throw new AssertionError(
                    "Accepted " + offset
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Rejected " + offset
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

        System.out.println("PASS " + label);
    }
}