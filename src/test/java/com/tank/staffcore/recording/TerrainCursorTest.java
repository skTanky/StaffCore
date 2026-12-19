package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class TerrainCursorTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        // Create an empty entity baseline.
        var entities = new EntityBaseline(
                new PlayerSnapshot(
                        world,
                        List.of()
                ),
                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        // Create the starting camera.
        var camera = new CameraFrame(
                world,
                0,
                65,
                0,
                0,
                0,
                "STANDING",
                false,
                null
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

        var start = new TerrainBaseline(world);

        start.apply(load);

        // Create a block at negative coordinates.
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

        // Create a one-time playback effect.
        var hurt = new MovementCapture.Hurt(
                7,
                0
        );

        // Create a five-second recording clip.
        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                Duration.ofSeconds(5),

                entities,

                camera,

                List.of(

                        // 00:00 - Place a block.
                        event(0, place),

                        // 00:01 - Hurt effect.
                        event(1, hurt),

                        // 00:02 - Remove and replace the block.
                        event(2, remove),

                        event(2, batch),

                        // 00:03 - Unload the chunk.
                        event(
                                3,
                                new TerrainBaseline.Unload(
                                        world,
                                        -11,
                                        -33
                                )
                        ),

                        // 00:04 - Reload the original chunk.
                        event(4, load),

                        // 00:05 - Place the final block.
                        event(5, place)
                ),

                start.snapshot(),

                0,

                0
        );

        var cursor = new ClipCursor(clip);

        var first = cursor.terrain();

        // Test 1
        check(
                state(first) == 2409,
                "Placement at zero"
        );

        // Test 2
        check(
                state(clip.terrain()) == 0,
                "Original terrain unchanged"
        );

        // Advance to the hurt effect.
        var effects = cursor.advanceTo(
                Duration.ofSeconds(1)
        );

        // Test 3
        check(
                effects.size() == 1
                        && effects.getFirst().data() == hurt,

                "Only hurt emitted"
        );

        // Test 4 - Verify snapshot caching.
        check(
                cursor.terrain() == first,
                "Effect reuses terrain snapshot"
        );

        // Test 5
        check(
                cursor.advanceTo(
                        Duration.ofSeconds(2)
                ).isEmpty(),

                "No duplicate effects"
        );

        // Test 6
        check(
                state(cursor.terrain()) == 2409,
                "Same-time batch wins"
        );

        // Advance to chunk unload.
        cursor.advanceTo(
                Duration.ofSeconds(3)
        );

        // Test 7
        check(
                state(cursor.terrain()) == -1,
                "Unload is unknown"
        );

        // Advance to chunk reload.
        cursor.advanceTo(
                Duration.ofSeconds(4)
        );

        // Test 8
        check(
                state(cursor.terrain()) == 0,
                "Reload clears changes"
        );

        // Test 9
        check(
                state(first) == 2409,
                "Saved snapshot unchanged"
        );

        // Advance to the final event.
        cursor.advanceTo(
                clip.duration()
        );

        // Test 10
        check(
                state(cursor.terrain()) == 2409,
                "End included"
        );

        // Rewind to the unloaded chunk.
        cursor.seek(
                Duration.ofSeconds(3)
        );

        // Test 11
        check(
                state(cursor.terrain()) == -1,
                "Rewind to unload"
        );

        // Rewind to the very beginning.
        cursor.seek(Duration.ZERO);

        // Test 12
        check(
                state(cursor.terrain()) == 2409,
                "Rewind to zero"
        );

        // Test 13
        check(
                cursor.advanceTo(
                        clip.duration()
                ).size() == 1,

                "Effect replayed once"
        );

        // Test 14
        // Compare incremental playback against complete
        // terrain reconstruction every 50 milliseconds.
        for (int ms = 0; ms <= 5000; ms += 50) {

            var time = Duration.ofMillis(ms);

            cursor.seek(time);

            if (!cursor.terrain().equals(
                    clip.terrainAt(time)
            )) {

                throw new AssertionError(
                        "Mismatch at " + time
                );
            }
        }

        System.out.println(
                "PASS All 101 timestamps match terrainAt"
        );
    }

    // Create a timestamped recording event.
    private static RecordedEntry<RecordingEvent> event(
            int second,
            RecordingEvent data
    ) {

        return new RecordedEntry<>(
                Duration.ofSeconds(second).toNanos(),
                data
        );
    }

    // Retrieve the test block's state.
    private static int state(
            ChunkView.Snapshot terrain
    ) {

        return terrain.stateAt(
                -168,
                64,
                -514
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