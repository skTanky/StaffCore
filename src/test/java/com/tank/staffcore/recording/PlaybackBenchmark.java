package com.tank.staffcore.recording;

import java.lang.management.ManagementFactory;
import java.lang.ref.Reference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Animation;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class PlaybackBenchmark {

    private static final int TICKS = 2400;

    private static final int FRAMES = 7200;

    private static final int DISPLAYS = 1165;

    private static final double MIB = 1048576.0;

    private static volatile PlaybackFrame latest;

    public static void main(String[] args) {

        var clip = buildClip();

        System.out.println(
                "Java " + System.getProperty("java.version")
        );

        System.out.println(
                "Events: " + clip.events().size()
        );

        // Warm up the JVM using a separate playback instance.
        run(clip, false);

        latest = null;

        // Estimate memory usage of prepared playback.
        long before = usedAfterGC();

        var prepared = new ClipPlayback(clip);

        long after = usedAfterGC();

        System.out.printf(
                Locale.ROOT,

                "Tracks: %d | estimated extra live heap: %.2f MiB%n",

                prepared.trackCount(),

                (after - before) / MIB
        );

        Reference.reachabilityFence(prepared);

        // Perform three measured benchmark runs.
        for (int i = 1; i <= 3; i++) {

            System.out.println(
                    "Run " + i
            );

            run(clip, true);
        }
    }

    private static void run(
            RecordingClip clip,
            boolean report
    ) {

        var times = new long[FRAMES];

        long allocatedBefore = allocated();

        long start = System.nanoTime();

        // Measure playback preparation.
        var playback = new ClipPlayback(clip);

        long ready = System.nanoTime();

        int effects = 0;

        // Generate 7,200 playback frames.
        for (int i = 0; i < FRAMES; i++) {

            long time = i * 1_000_000_000L / 60;

            long frameStart = System.nanoTime();

            var frame = playback.advanceTo(
                    Duration.ofNanos(time)
            );

            times[i] = System.nanoTime() - frameStart;

            latest = frame;

            effects += frame.effects().size();

            // Verify that every entity is present.
            if (frame.entities().size() != DISPLAYS + 40) {

                throw new AssertionError(
                        "Missing entity at frame " + i
                );
            }
        }

        long end = System.nanoTime();

        long allocatedAfter = allocated();

        // Verify that interpolation tracks and effects
        // have been generated correctly.
        if (effects != 1800 || playback.trackCount() != 40) {

            throw new AssertionError(
                    "Unexpected effect or track count"
            );
        }

        // Skip reporting during the warm-up run.
        if (!report) {

            return;
        }

        Arrays.sort(times);

        double average = Arrays.stream(times)
                .average()
                .orElseThrow();

        System.out.printf(

                Locale.ROOT,

                "Index %.2f ms | total %.3f s | frames %d | effects %d%n",

                (ready - start) / 1e6,

                (end - start) / 1e9,

                FRAMES,

                effects
        );

        System.out.printf(

                Locale.ROOT,

                "Frame avg %.4f ms | p95 %.4f ms | max %.4f ms%n",

                average / 1e6,

                times[FRAMES * 95 / 100 - 1] / 1e6,

                times[FRAMES - 1] / 1e6
        );

        if (allocatedBefore >= 0
                && allocatedAfter >= allocatedBefore) {

            System.out.printf(

                    Locale.ROOT,

                    "Thread allocated %.1f MiB%n",

                    (allocatedAfter - allocatedBefore) / MIB
            );
        }
    }

    private static long allocated() {

        if (ManagementFactory.getThreadMXBean()
                instanceof com.sun.management.ThreadMXBean bean

                && bean.isThreadAllocatedMemorySupported()

                && bean.isThreadAllocatedMemoryEnabled()) {

            return bean.getCurrentThreadAllocatedBytes();
        }

        return -1;
    }

    private static long usedAfterGC() {

        System.gc();

        var runtime = Runtime.getRuntime();

        return runtime.totalMemory()
                - runtime.freeMemory();
    }

    private static RecordingClip buildClip() {

        var world = new UUID(
                0,
                1
        );

        var players =
                new ArrayList<PlayerSnapshot.State>();

        var entities =
                new ArrayList<EntitySnapshot.State>();

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>(
                        120000
                );

        var zero = new Vec(
                0,
                0,
                0
        );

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
        for (int id = 9; id <= 40 + DISPLAYS; id++) {

            String type = id <= 40

                    ? "minecraft:cow"

                    : "minecraft:block_display";

            entities.add(

                    new EntitySnapshot.State(

                            id,

                            new UUID(2, id),

                            type,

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
                        world,
                        players
                ),

                new EntitySnapshot(
                        world,
                        entities
                )
        );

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

        // Simulate 120 seconds at 20 TPS.
        for (int tick = 0; tick < TICKS; tick++) {

            long time = tick * 50_000_000L;

            // Reverse movement direction every 40 ticks.
            double dx = tick % 80 < 40

                    ? 0.125

                    : -0.125;

            // Record observer camera rotation.
            events.add(

                    new RecordedEntry<>(

                            time,

                            new CameraFrame(

                                    world,

                                    0,
                                    65,
                                    0,

                                    tick % 360,
                                    0,

                                    "STANDING",

                                    false,

                                    null
                            )
                    )
            );

            // Move and rotate all 40 active entities.
            for (int id = 1; id <= 40; id++) {

                events.add(

                        new RecordedEntry<>(

                                time,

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

            // Update independent player head rotations.
            for (int id = 1; id <= 8; id++) {

                events.add(

                        new RecordedEntry<>(

                                time,

                                new HeadTurn(

                                        id,

                                        (tick + id * 3) % 360
                                )
                        )
                );
            }

            // Alternate between players performing actions.
            int actor = 1 + (tick / 4) % 8;

            RecordingEvent action = switch (tick % 4) {

                case 0 -> new EquipmentChange(

                        actor,

                        List.of(

                                new SlotChange(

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
                            time,
                            action
                    )
            );
        }

        return new RecordingClip(

                new UUID(3, 1),

                0,

                Duration.ofSeconds(120),

                baseline,

                camera,

                events
        );
    }
}