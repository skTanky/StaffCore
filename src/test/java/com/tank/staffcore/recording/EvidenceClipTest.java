package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.ContextTimeline.Source;
import com.tank.staffcore.recording.PingSample.Reading;

public class EvidenceClipTest {

    private static final long MS =
            1_000_000L;

    public static void main(String[] args) {

        var staff = UUID.randomUUID();

        var target = UUID.randomUUID();

        var world = UUID.randomUUID();

        var clock = new AtomicLong();

        var retention = Duration.ofSeconds(10);

        var monitor = new TickMonitor(retention);

        var session = new RecordingSession(
                staff,
                retention,
                false,
                1000,
                clock::get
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

        // Establish initial recording state.
        session.record(camera);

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

        monitor.tick(0);

        // Simulate two healthy seconds,
        // followed by 20 ticks at 16 TPS,
        // followed by an unfinished half-second measurement.
        for (int tick = 1; tick <= 70; tick++) {

            long step = tick > 40 && tick <= 60
                    ? 62_500_000L
                    : 50 * MS;

            monitor.tick(
                    clock.addAndGet(step)
            );

            session.record(camera);

            // Capture simulated ping readings every ten ticks.
            if (tick % 10 == 0) {

                session.record(
                        new PingSample(

                                new Reading(
                                        staff,
                                        "skTank",
                                        10
                                ),

                                List.of(
                                        new Reading(
                                                target,
                                                "Pringles_2004",

                                                tick == 60
                                                        ? 220
                                                        : 40
                                        )
                                )
                        )
                );
            }
        }

        // Capture an independent recording window.
        var window = session.window();

        var history = new ArrayList<>(
                monitor.snapshot()
        );

        // Extract the final 1.25 seconds.
        var saved = EvidenceClip.from(
                window,
                Duration.ofMillis(1250),
                history
        );

        // Simulate clearing all original recording information.
        history.clear();

        monitor.reset();

        session.stop();

        // Test 1
        check(
                saved.clip().startNanos() == 2500 * MS,

                "Clip starts at 2.50s"
        );

        // Test 2
        check(
                saved.samples().size() == 1,

                "Only overlapping sample retained"
        );

        // Test 3
        check(
                saved.samples()
                        .getFirst()
                        .tps() == 16,

                "Partial overlap preserves TPS"
        );

        // Generate a general context timeline.
        var general = saved.context();

        // Test 4
        check(
                general.tpsCoveredNanos() == 750 * MS,

                "Unfinished interval excluded"
        );

        // Test 5
        check(
                general.entries().size() == 1

                        && general.entries()
                                .getFirst()
                                .source() == Source.TPS,

                "General report excludes suspect"
        );

        // Test 6
        check(
                general.entries()
                        .getFirst()
                        .time() == 0,

                "Slowdown starts at clip boundary"
        );

        // Test 7
        check(
                general.observerReadings() == 3,

                "Observer readings preserved"
        );

        // Select a suspect after the original session has stopped.
        var selected = saved.context(target);

        // Display the generated evidence timeline.
        selected.entries().forEach(
                line -> System.out.println(
                        line.text()
                )
        );

        // Test 8
        check(
                selected.targetReadings() == 3,

                "Target selected after shutdown"
        );

        // Test 9
        check(
                selected.entries().size() == 2

                        && selected.entries()
                                .getLast()
                                .source() == Source.TARGET_PING

                        && selected.entries()
                                .getLast()
                                .time() == 750 * MS,

                "Target spike at 0.75s"
        );

        // Test 10
        check(
                saved.context().equals(general),

                "General report unchanged"
        );

        // Test 11
        check(
                saved.context(
                        UUID.randomUUID()
                ).targetReadings() == 0,

                "Unknown target"
        );

        // Test 12 - Ensure playback remains available.
        check(
                new ClipPlayback(
                        saved.clip()
                ).seek(
                        Duration.ZERO
                ).camera()
                        .worldId()
                        .equals(world),

                "Playback survives shutdown"
        );

        // Create measurements that touch the clip boundaries
        // without overlapping its contents.
        var outside = new EvidenceClip(

                saved.clip(),

                List.of(

                        new TpsTimeline.Sample(
                                1500 * MS,
                                2500 * MS,
                                10
                        ),

                        new TpsTimeline.Sample(
                                3750 * MS,
                                4750 * MS,
                                10
                        )
                )
        );

        // Test 13
        check(
                outside.samples().isEmpty(),

                "Boundary-only samples excluded"
        );

        // Test 14
        check(
                outside.context()
                        .tpsCoveredNanos() == 0,

                "Missing history stays missing"
        );

        // Test 15 - Prevent modification of saved measurements.
        try {

            saved.samples().clear();

            throw new AssertionError(
                    "Mutable TPS history"
            );

        } catch (UnsupportedOperationException expected) {

            System.out.println(
                    "PASS Saved samples immutable"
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