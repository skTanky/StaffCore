package com.tank.staffcore.recording;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Animation;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class CombinedPlaybackBenchmark {

    private static final UUID WORLD =
            new UUID(0, 1);

    private static volatile PlaybackFrame latest;

    public static void main(String[] args) {

        var clip = build();

        System.out.println(
                "Events: " + clip.events().size()
        );

        // First run warms up the JVM.
        for (int run = 0; run <= 3; run++) {

            measure(clip, run);
        }
    }

    private static RecordingClip build() {

        var players =
                new ArrayList<PlayerSnapshot.State>();

        var entities =
                new ArrayList<EntitySnapshot.State>();

        var zero = new Vec(0, 0, 0);

        // Create eight players.
        for (int id = 1; id <= 8; id++) {

            players.add(
                    new PlayerSnapshot.State(
                            id,
                            new UUID(1, id),
                            "Player" + id,
                            id,
                            64,
                            0,
                            0,
                            0,
                            "STANDING",
                            false,
                            false,
                            false,
                            false,
                            false,
                            false,
                            List.of()
                    )
            );
        }

        // Create 32 cows and 1,165 block displays.
        for (int id = 9; id <= 1205; id++) {

            entities.add(
                    new EntitySnapshot.State(
                            id,
                            new UUID(2, id),

                            id <= 40
                                    ? "minecraft:cow"
                                    : "minecraft:block_display",

                            new Vec(
                                    id % 40,
                                    64,
                                    id / 40
                            ),

                            zero,

                            0,
                            0,

                            "STANDING",

                            false,
                            false,
                            false,

                            null,

                            List.of(),

                            null
                    )
            );
        }

        var baseline = new EntityBaseline(
                new PlayerSnapshot(
                        WORLD,
                        players
                ),
                new EntitySnapshot(
                        WORLD,
                        entities
                )
        );

        // Create the initial terrain.
        var terrain = new TerrainBaseline(WORLD);

        var air = new BlockSection(
                new int[BlockSection.VOLUME]
        );

        // Simulate 473 loaded chunks.
        for (int i = 0; i < 473; i++) {

            terrain.apply(
                    new TerrainBaseline.Load(
                            new RecordedChunk(
                                    WORLD,
                                    i % 22,
                                    i / 22,
                                    Map.of(4, air)
                            )
                    )
            );
        }

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>(
                        120000
                );

        // Simulate 120 seconds at 20 TPS.
        for (int tick = 0; tick < 2400; tick++) {

            long t = tick * 50_000_000L;

            // Record camera movement.
            events.add(
                    new RecordedEntry<>(
                            t,
                            camera(tick)
                    )
            );

            // Reverse movement every 40 ticks.
            double dx = tick % 80 < 40
                    ? 0.125
                    : -0.125;

            // Move and rotate 40 entities.
            for (int id = 1; id <= 40; id++) {

                events.add(
                        new RecordedEntry<>(
                                t,

                                new MoveAndTurn(
                                        id,
                                        dx,
                                        0,
                                        0,
                                        (tick + id) % 360,
                                        0,
                                        true
                                )
                        )
                );
            }

            // Independent head rotations.
            for (int id = 1; id <= 7; id++) {

                events.add(
                        new RecordedEntry<>(
                                t,

                                new HeadTurn(
                                        id,
                                        (tick + id) % 360
                                )
                        )
                );
            }

            // Alternate between players performing actions.
            int actor = 1 + (tick / 4) % 8;

            RecordingEvent action = switch (tick % 4) {

                case 0 -> new AppearanceCapture.EquipmentChange(
                        actor,

                        List.of(
                                new AppearanceCapture.SlotChange(
                                        "MAIN_HAND",

                                        tick % 64 < 32
                                                ? "minecraft:golden_apple"
                                                : "minecraft:shield",

                                        1
                                )
                        )
                );

                case 1 -> new Swing(
                        actor,
                        "MAIN_HAND",
                        "SWING",
                        6
                );

                case 2 -> new Hurt(
                        actor,
                        90
                );

                default -> new Animation(
                        actor,
                        "SWING_MAIN_ARM"
                );
            };

            events.add(
                    new RecordedEntry<>(
                            t,
                            action
                    )
            );

            // Apply a terrain change every tick.
            events.add(
                    new RecordedEntry<>(
                            t,

                            new ChunkView.Change(
                                    WORLD,
                                    block(tick),
                                    1 + tick % 2
                            )
                    )
            );
        }

        return new RecordingClip(
                new UUID(3, 1),
                0,
                Duration.ofSeconds(120),
                baseline,
                camera(0),
                events,
                terrain.snapshot(),
                0,
                0
        );
    }

    // Generate an observer camera frame.
    private static CameraFrame camera(int tick) {

        return new CameraFrame(
                WORLD,
                0,
                65,
                0,
                tick % 360,
                0,
                "STANDING",
                false,
                null
        );
    }

    // Cycle through the loaded terrain.
    private static ChunkView.Block block(int tick) {

        int key = tick % 473;

        return new ChunkView.Block(
                key % 22 * 16,
                64,
                key / 22 * 16
        );
    }

    private static void measure(
            RecordingClip clip,
            int run
    ) {

        var times = new long[7200];

        var bean = (com.sun.management.ThreadMXBean)
                ManagementFactory.getThreadMXBean();

        long before =
                bean.getCurrentThreadAllocatedBytes();

        long start = System.nanoTime();

        // Prepare playback and movement tracks.
        var playback = new ClipPlayback(clip);

        long ready = System.nanoTime();

        int effects = 0;

        int snapshots = 0;

        ChunkView.Snapshot previous = null;

        // Generate 7,200 frames at 60 FPS.
        for (int i = 0; i < times.length; i++) {

            var time = Duration.ofNanos(
                    i * 1_000_000_000L / 60
            );

            long frameStart = System.nanoTime();

            var frame = playback.advanceTo(time);

            times[i] = System.nanoTime() - frameStart;

            latest = frame;

            effects += frame.effects().size();

            // Count terrain snapshot replacements.
            if (previous != frame.terrain()) {

                snapshots++;
            }

            previous = frame.terrain();

            // Verify terrain and entity reconstruction.
            int tick = i / 3;

            var b = block(tick);

            if (frame.entities().size() != 1205
                    || previous.chunks().size() != 473
                    || previous.stateAt(
                            b.x(),
                            b.y(),
                            b.z()
                    ).orElse(-1) != 1 + tick % 2) {

                throw new AssertionError(
                        "Incorrect frame " + i
                );
            }
        }

        long end = System.nanoTime();

        long bytes =
                bean.getCurrentThreadAllocatedBytes()
                        - before;

        // Verify all expected playback data.
        if (effects != 1800
                || snapshots != 2400
                || playback.trackCount() != 40) {

            throw new AssertionError(
                    "Unexpected effects, snapshots or tracks"
            );
        }

        // Skip reporting the warm-up run.
        if (run == 0) {

            return;
        }

        Arrays.sort(times);

        System.out.printf(
                Locale.ROOT,

                "Run %d | index %.2f ms | total %.3f s | p95 %.4f ms | allocated %.1f MiB%n",

                run,

                (ready - start) / 1e6,

                (end - start) / 1e9,

                times[6839] / 1e6,

                bytes / 1048576.0
        );
    }
}