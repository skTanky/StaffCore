package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.PingSample.Reading;
import com.tank.staffcore.recording.PingTimeline.Kind;

public class PingTimelineTest {

    private static final UUID STAFF =
            UUID.randomUUID();

    private static final UUID TARGET =
            UUID.randomUUID();

    private static final long MS =
            1_000_000L;

    public static void main(String[] args) {

        // Simulate measurements every 500 milliseconds.
        var clip = clip(
                500,
                45,
                218,
                245,
                347,
                210,
                180,
                59
        );

        var notes = PingTimeline.build(
                clip,
                TARGET
        );

        // Display the generated timeline.
        notes.forEach(
                note -> System.out.println(
                        note.text()
                )
        );

        // Test 1
        check(
                notes.size() == 4,

                "Two jumps, one high period and one recovery"
        );

        // Test 2
        check(
                notes.get(0).kind() == Kind.SPIKE

                        && notes.get(0).time()
                                == 500 * MS,

                "Clip-relative spike time"
        );

        // Test 3
        check(
                notes.get(1).kind() == Kind.HIGH_PING

                        && notes.get(1).text().equals(
                                "00:00.50 | Target high ping for 2.00s (peak 347ms)"
                        ),

                "Duration and peak"
        );

        // Test 4
        check(
                notes.get(2).time() == 1500 * MS,

                "Later spike stays in order"
        );

        // Test 5
        check(
                notes.get(3).kind() == Kind.RECOVERY

                        && notes.get(3).time()
                                == 3000 * MS,

                "Recovery at first sample below threshold"
        );

        // Test 6
        check(
                PingTimeline.build(
                        clip,
                        STAFF
                ).isEmpty(),

                "Observer isolated"
        );

        // Test 7
        check(
                PingTimeline.build(
                        clip,
                        UUID.randomUUID()
                ).isEmpty(),

                "Unknown player"
        );

        // Test 8 - Just below the spike threshold.
        check(
                target(
                        500,
                        0,
                        79
                ).isEmpty(),

                "Small change ignored"
        );

        // Test 9 - Exactly at the spike threshold.
        check(
                target(
                        500,
                        0,
                        80
                ).size() == 1,

                "Zero ping and exact jump threshold"
        );

        // Test 10 - High latency continues until clip ends.
        check(
                target(
                        500,
                        150,
                        150,
                        150,
                        150,
                        150
                ).size() == 1,

                "High through clip end"
        );

        // Test 11 - High latency lasts less than two seconds.
        check(
                target(
                        500,
                        160,
                        160,
                        160,
                        160,
                        40
                ).isEmpty(),

                "Short high period"
        );

        // Test 12 - Player leaves and returns.
        check(
                target(
                        500,
                        30,
                        null,
                        220
                ).isEmpty(),

                "Tracking gap breaks comparison"
        );

        // Test 13 - Invalid latency measurement.
        check(
                target(
                        500,
                        30,
                        -1,
                        220
                ).isEmpty(),

                "Unknown ping breaks comparison"
        );

        // Test 14 - Measurements are too far apart.
        check(
                target(
                        2000,
                        30,
                        220,
                        220
                ).isEmpty(),

                "Long sample gap"
        );

        // Test 15 - A player disappears during high ping.
        var lost = target(
                500,
                180,
                180,
                180,
                180,
                180,
                null,
                40
        );

        check(
                lost.size() == 1

                        && lost.getFirst().kind()
                                == Kind.HIGH_PING,

                "No recovery inferred across missing readings"
        );
    }

    // Generate a timeline for a simulated target.
    private static List<PingTimeline.Note> target(
            int step,
            Integer... values
    ) {

        return PingTimeline.build(
                clip(step, values),
                TARGET
        );
    }

    // Construct a recording clip from simulated readings.
    private static RecordingClip clip(
            int step,
            Integer... values
    ) {

        var world = UUID.randomUUID();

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

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>();

        // Observer maintains a stable connection.
        var staff = new Reading(
                STAFF,
                "skTank",
                10
        );

        for (int i = 0; i < values.length; i++) {

            // Null represents a player outside tracking range.
            List<Reading> targets =
                    values[i] == null

                            ? List.of()

                            : List.of(
                                    new Reading(
                                            TARGET,
                                            "Pringles_2004",
                                            values[i]
                                    )
                            );

            events.add(
                    new RecordedEntry<>(
                            i * MS * step,

                            new PingSample(
                                    staff,
                                    targets
                            )
                    )
            );
        }

        return new RecordingClip(
                STAFF,

                9000 * MS,

                Duration.ofMillis(
                        (long) step * values.length
                ),

                baseline,

                camera,

                events
        );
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