package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ContextTimeline.Source;
import com.tank.staffcore.recording.PingSample.Reading;

public class ContextTimelineTest {

    private static final UUID STAFF =
            UUID.randomUUID();

    private static final UUID TARGET =
            UUID.randomUUID();

    private static final long MS =
            1_000_000L;

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        // Create the initial camera.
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

        // Create an empty entity baseline.
        var baseline = new EntityBaseline(
                new PlayerSnapshot(
                        world,
                        List.of()
                ),
                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>();

        // Simulate a two-second recording at 20 TPS.
        for (int ms = 0; ms <= 2000; ms += 50) {

            // Create a 400ms camera gap.
            if (ms <= 1000 || ms >= 1400) {

                events.add(
                        new RecordedEntry<>(
                                ms * MS,
                                camera
                        )
                );
            }

            // Capture simulated ping every 500ms.
            if (ms % 500 == 0) {

                var staff = new Reading(
                        STAFF,
                        "skTank",
                        ms == 500 ? 115 : 10
                );

                var player = new Reading(
                        TARGET,
                        "Pringles_2004",
                        ms == 500 ? 220 : 40
                );

                events.add(
                        new RecordedEntry<>(
                                ms * MS,

                                new PingSample(
                                        staff,
                                        List.of(player)
                                )
                        )
                );
            }

            // Simulate a server-controlled rotation.
            if (ms == 1500) {

                events.add(
                        new RecordedEntry<>(
                                ms * MS,

                                new CameraInputCapture.Rotation(
                                        new CameraInputCapture.Look(
                                                90,
                                                0
                                        ),
                                        false,
                                        false
                                )
                        )
                );
            }
        }

        // Clip begins ten seconds into the recording.
        var clip = new RecordingClip(

                STAFF,

                10000 * MS,

                Duration.ofSeconds(2),

                baseline,

                camera,

                events,

                new ChunkView.Snapshot(
                        world,
                        Map.of()
                ),

                2,

                3
        );

        // Simulated server performance history.
        var samples = List.of(

                // Partially overlaps the beginning of the clip.
                new TpsTimeline.Sample(
                        9500 * MS,
                        10500 * MS,
                        20
                ),

                // One second of reduced TPS.
                new TpsTimeline.Sample(
                        10500 * MS,
                        11500 * MS,
                        15
                ),

                // Begins at the clip's end.
                new TpsTimeline.Sample(
                        12000 * MS,
                        13000 * MS,
                        10
                )
        );

        // Generate the combined context report.
        var report = ContextTimeline.build(
                clip,
                samples,
                TARGET
        );

        var lines = report.entries();

        // Display the generated timeline.
        lines.forEach(
                line -> System.out.println(
                        line.text()
                )
        );

        // Test 1
        check(
                lines.size() == 5,

                "Five combined notes"
        );

        // Test 2
        check(
                lines.get(0).source() == Source.TPS

                        && lines.get(0).time()
                                == 500 * MS,

                "Server time converted once"
        );

        // Test 3
        check(
                lines.get(1).source()
                        == Source.OBSERVER_PING,

                "Observer spike"
        );

        // Test 4
        check(
                lines.get(2).source()
                        == Source.TARGET_PING,

                "Target spike"
        );

        // Test 5
        check(
                lines.get(1).time()
                        == lines.get(2).time(),

                "Simultaneous notes preserved"
        );

        // Test 6
        check(
                lines.get(3).time() == 1000 * MS

                        && lines.get(3)
                                .text()
                                .contains("0.40s"),

                "Camera gap in order"
        );

        // Test 7
        check(
                lines.get(4).source() == Source.RECORDING

                        && lines.get(4).time()
                                == 1500 * MS,

                "Rotation in order"
        );

        // Test 8
        check(
                report.tpsCoveredNanos()
                        == 1500 * MS,

                "Only overlapping TPS coverage"
        );

        // Test 9
        check(
                report.observerReadings() == 5

                        && report.targetReadings() == 5,

                "Reading counts"
        );

        // Test 10
        check(
                report.pendingChunks() == 2

                        && report.missedChunks() == 3,

                "Terrain counts"
        );

        // Test 11 - Generate a timeline without selecting a suspect.
        var solo = ContextTimeline.build(
                clip,
                samples
        );

        check(
                solo.target().isEmpty()

                        && solo.entries().size() == 4,

                "No suspect selected"
        );

        // Test 12 - Select an unobserved player.
        var unknown = ContextTimeline.build(
                clip,
                List.of(),
                UUID.randomUUID()
        );

        check(
                unknown.targetReadings() == 0

                        && unknown.entries().size() == 3,

                "Unknown target has no invented data"
        );

        // Test 13
        check(
                unknown.tpsCoveredNanos() == 0,

                "Missing TPS history"
        );

        // Test 14 - Ensure the report cannot be modified.
        try {

            lines.clear();

            throw new AssertionError(
                    "Mutable report"
            );

        } catch (UnsupportedOperationException expected) {

            System.out.println(
                    "PASS Immutable report"
            );
        }

        // Test 15 - Reject the observer as the suspect.
        try {

            ContextTimeline.build(
                    clip,
                    samples,
                    STAFF
            );

            throw new AssertionError(
                    "Accepted self as target"
            );

        } catch (IllegalArgumentException expected) {

            System.out.println(
                    "PASS Self-target rejected"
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