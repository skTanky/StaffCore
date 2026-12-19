package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class TerrainFrameTest {

    private static final UUID WORLD =
            UUID.randomUUID();

    private static final BlockSection AIR =
            new BlockSection(
                    new int[BlockSection.VOLUME]
            );

    public static void main(String[] args) {

        var terrain = new TerrainBaseline(WORLD);

        var load = load(-11, -33);

        terrain.apply(load);

        // Create the test block.
        var block = new ChunkView.Block(
                -168,
                64,
                -514
        );

        var place = new ChunkView.Change(
                WORLD,
                block,
                2409
        );

        var remove = new ChunkView.Change(
                WORLD,
                block,
                0
        );

        var hurt = new MovementCapture.Hurt(
                7,
                0
        );

        // Create a five-second clip.
        var clip = clip(
                terrain,

                List.of(

                        // 00:00 - Place block.
                        event(0, place),

                        // 00:01 - Hurt effect.
                        event(1, hurt),

                        // 00:02 - Remove block.
                        event(2, remove),

                        // 00:03 - Unload chunk.
                        event(
                                3,
                                new TerrainBaseline.Unload(
                                        WORLD,
                                        -11,
                                        -33
                                )
                        ),

                        // 00:04 - Reload chunk.
                        event(4, load),

                        // 00:05 - Place block.
                        event(5, place)
                ),

                5
        );

        var playback = new ClipPlayback(clip);

        // Test 1
        var first = playback.advanceTo(
                Duration.ZERO
        );

        check(
                state(first) == 2409,
                "Placement at zero"
        );

        // Test 2
        var second = playback.advanceTo(
                Duration.ofSeconds(1)
        );

        check(
                second.terrain() == first.terrain(),
                "Snapshot reused"
        );

        // Test 3
        check(
                second.effects().size() == 1
                        && second.effects()
                        .getFirst()
                        .data() == hurt,

                "Effect delivered"
        );

        // Test 4
        check(
                state(
                        playback.advanceTo(
                                Duration.ofSeconds(2)
                        )
                ) == 0,

                "Removal"
        );

        // Test 5
        check(
                state(
                        playback.advanceTo(
                                Duration.ofSeconds(3)
                        )
                ) == -1,

                "Unknown after unload"
        );

        // Test 6
        check(
                state(
                        playback.advanceTo(
                                Duration.ofSeconds(4)
                        )
                ) == 0,

                "Reload"
        );

        // Test 7
        check(
                state(
                        playback.advanceTo(
                                clip.duration()
                        )
                ) == 2409,

                "End included"
        );

        // Test 8
        check(
                playback.seek(
                        Duration.ofSeconds(1)
                ).effects().isEmpty(),

                "Silent seek"
        );

        // Test 9
        check(
                state(first) == 2409
                        && state(second) == 2409,

                "Saved frames unchanged"
        );

        // Test 10
        // Compare playback against complete reconstruction
        // at 60 FPS across the entire five-second clip.
        for (int i = 0; i <= 300; i++) {

            var time = Duration.ofNanos(
                    i * 1_000_000_000L / 60
            );

            var frame = i == 0
                    ? playback.seek(time)
                    : playback.advanceTo(time);

            if (!frame.terrain().equals(
                    clip.terrainAt(time)
            )) {

                throw new AssertionError(
                        "Mismatch at " + time
                );
            }
        }

        System.out.println(
                "PASS 301 frame times match terrainAt"
        );
    }

    // Shared helper for creating synthetic chunks.
    static TerrainBaseline.Load load(
            int x,
            int z
    ) {

        return new TerrainBaseline.Load(
                new RecordedChunk(
                        WORLD,
                        x,
                        z,
                        Map.of(4, AIR)
                )
        );
    }

    // Shared helper for creating synthetic clips.
    static RecordingClip clip(
            TerrainBaseline terrain,
            List<RecordedEntry<RecordingEvent>> events,
            int seconds
    ) {

        var entities = new EntityBaseline(
                new PlayerSnapshot(
                        WORLD,
                        List.of()
                ),
                new EntitySnapshot(
                        WORLD,
                        List.of()
                )
        );

        var camera = new CameraFrame(
                WORLD,
                0,
                65,
                0,
                0,
                0,
                "STANDING",
                false,
                null
        );

        return new RecordingClip(
                UUID.randomUUID(),
                0,
                Duration.ofSeconds(seconds),
                entities,
                camera,
                events,
                terrain.snapshot(),
                0,
                0
        );
    }

    private static RecordedEntry<RecordingEvent> event(
            int second,
            RecordingEvent data
    ) {

        return new RecordedEntry<>(
                Duration.ofSeconds(second).toNanos(),
                data
        );
    }

    private static int state(
            PlaybackFrame frame
    ) {

        return frame.terrain().stateAt(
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