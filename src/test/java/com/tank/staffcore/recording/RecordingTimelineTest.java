package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.CameraInputCapture.Confirmation;
import com.tank.staffcore.recording.CameraInputCapture.Correction;
import com.tank.staffcore.recording.CameraInputCapture.Input;
import com.tank.staffcore.recording.CameraInputCapture.Look;
import com.tank.staffcore.recording.CameraInputCapture.Rotation;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.RecordingTimeline.Kind;

public class RecordingTimelineTest {

    private static final UUID WORLD =
            UUID.randomUUID();

    private static final CameraFrame CAMERA =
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
            );

    private static final Vec ZERO =
            new Vec(
                    0,
                    0,
                    0
            );

    private static final Look LOOK =
            new Look(
                    0,
                    0
            );

    private static final long MS =
            1_000_000L;

    public static void main(String[] args) {

        // Simulate a 900ms recording.
        var report = build(

                900,

                // Initial camera update.
                at(50, CAMERA),

                // Two position corrections.
                at(100, correction(7)),

                at(110, correction(8)),

                // Confirmations arrive in reverse order.
                at(
                        130,
                        new Confirmation(
                                8,
                                null,
                                null
                        )
                ),

                at(
                        145,
                        new Confirmation(
                                7,
                                null,
                                null
                        )
                ),

                // Server adjusts observer rotation.
                at(
                        150,
                        new Rotation(
                                LOOK,
                                false,
                                false
                        )
                ),

                // Camera resumes after a gap.
                at(450, CAMERA),

                // Correction without a captured confirmation.
                at(500, correction(9)),

                // Final camera update.
                at(550, CAMERA)
        );

        var notes = report.notes();

        // Print the generated context timeline.
        notes.forEach(
                note -> System.out.println(
                        note.text()
                )
        );

        // Test 1
        check(
                notes.size() == 6,

                "Six notes"
        );

        // Test 2
        check(
                notes.get(0).time() == 50 * MS

                        && notes.get(0).kind()
                                == Kind.CAMERA_GAP,

                "Gap sorted before updates"
        );

        // Test 3
        check(
                notes.get(0)
                        .message()
                        .contains("0.40s"),

                "Camera interval"
        );

        // Test 4
        check(
                notes.get(1)
                        .message()
                        .contains(
                                "#7 (confirmation recorded 45.0ms"
                        ),

                "First ID matched"
        );

        // Test 5
        check(
                notes.get(2)
                        .message()
                        .contains(
                                "#8 (confirmation recorded 20.0ms"
                        ),

                "Out-of-order reply matched"
        );

        // Test 6
        check(
                notes.get(3).kind() == Kind.ROTATION,

                "Separate rotation note"
        );

        // Test 7
        check(
                notes.get(4)
                        .message()
                        .contains("no matching"),

                "Unconfirmed at clip end"
        );

        // Test 8
        check(
                notes.get(5)
                        .message()
                        .contains("0.35s"),

                "Trailing gap"
        );

        // Test 9
        check(
                report.pendingChunks() == 2

                        && report.missedChunks() == 3,

                "Terrain counts"
        );

        // Simulate ordinary movement and unrelated packets.
        var normal = build(

                200,

                at(
                        0,
                        new Confirmation(
                                99,
                                null,
                                null
                        )
                ),

                at(
                        50,
                        new Input(
                                null,
                                LOOK,
                                true
                        )
                ),

                at(
                        100,
                        new Move(
                                7,
                                1,
                                0,
                                0,
                                true
                        )
                ),

                at(
                        150,
                        new PositionSync(
                                7,
                                ZERO,
                                ZERO,
                                0,
                                0,
                                true
                        )
                ),

                at(
                        200,
                        new Teleport(
                                7,
                                ZERO,
                                ZERO,
                                0,
                                0,
                                0,
                                true
                        )
                )
        );

        // Test 10
        check(
                normal.notes().isEmpty(),

                "No false observer corrections"
        );

        // Test 11 - Just below the gap threshold.
        check(
                build(249)
                        .notes()
                        .isEmpty(),

                "Below threshold"
        );

        // Test 12 - Exactly at the gap threshold.
        check(
                build(250)
                        .notes()
                        .size() == 1,

                "Exact threshold"
        );

        // Test 13 - Missing frames at the clip's beginning.
        check(
                build(
                        400,
                        at(300, CAMERA)
                ).notes()
                        .getFirst()
                        .time() == 0,

                "Leading gap"
        );

        // Test 14 - Duplicate confirmation.
        check(
                build(
                        200,

                        at(50, correction(5)),

                        at(
                                50,
                                new Confirmation(
                                        5,
                                        null,
                                        null
                                )
                        ),

                        at(
                                60,
                                new Confirmation(
                                        5,
                                        null,
                                        null
                                )
                        )

                ).notes().size() == 1,

                "Duplicate reply ignored"
        );
    }

    // Create a simulated observer correction.
    private static Correction correction(int id) {

        return new Correction(
                id,
                ZERO,
                ZERO,
                LOOK,
                0
        );
    }

    // Create a timestamped event.
    private static RecordedEntry<RecordingEvent> at(
            int ms,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                ms * MS,
                event
        );
    }

    // Construct a synthetic recording clip.
    @SafeVarargs
    private static RecordingTimeline.Report build(
            int ms,
            RecordedEntry<RecordingEvent>... events
    ) {

        var baseline = new EntityBaseline(
                new PlayerSnapshot(
                        WORLD,
                        List.of()
                ),
                new EntitySnapshot(
                        WORLD,
                        List.of()
                )
        );

        var clip = new RecordingClip(

                UUID.randomUUID(),

                0,

                Duration.ofMillis(ms),

                baseline,

                CAMERA,

                List.of(events),

                new ChunkView.Snapshot(
                        WORLD,
                        Map.of()
                ),

                2,

                3
        );

        return RecordingTimeline.build(clip);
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