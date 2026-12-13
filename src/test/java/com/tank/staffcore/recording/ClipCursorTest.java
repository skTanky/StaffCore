package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Passengers;

public class ClipCursorTest {

    public static void main(String[] args) {
        var clock = new AtomicLong();
        var world = UUID.randomUUID();

        var session = new RecordingSession(
                UUID.randomUUID(),
                Duration.ofSeconds(60),
                false,
                100,
                clock::get
        );

        var rider = new PlayerSnapshot.State(
                7, UUID.randomUUID(), "Pringles_2004",
                10, 64, 20,
                0, 0, "STANDING",
                false, false, false, false, false, false,
                List.of()
        );

        var firstCamera = new CameraFrame(
                world, 0, 65, 0, 0, 0, "STANDING", false, null
        );

        var laterCamera = new CameraFrame(
                world, 0, 65, 0, 90, 0, "STANDING", false, null
        );

        session.record(firstCamera);
        session.record(new PlayerSnapshot(world, List.of(rider)));
        session.record(new EntitySnapshot(world, List.of()));

        // Five seconds before the clip begins, Pringles boards vehicle 42.
        clock.set(Duration.ofSeconds(5).toNanos());
        session.record(new Passengers(42, List.of(7)));

        // Exactly at the clip start, his recorded X moves from 10 to 11.
        clock.set(Duration.ofSeconds(10).toNanos());
        session.record(new Move(7, 1, 0, 0, true));

        // At clip time 00:10, Pringles dismounts and the observer turns.
        clock.set(Duration.ofSeconds(20).toNanos());
        session.record(new Passengers(42, List.of()));
        session.record(laterCamera);

        clock.set(Duration.ofSeconds(40).toNanos());

        var clip = RecordingClip.from(
                session.window(),
                Duration.ofSeconds(30)
        );

        session.stop();

        var cursor = new ClipCursor(clip);

        check(
                cursor.entity(7).vehicleId() == 42,
                "Boarding before clip start retained"
        );

        check(
                cursor.entity(7).position().x() == 11,
                "Movement at clip time zero applied"
        );

        cursor.seek(Duration.ofSeconds(10).minusNanos(1));

        check(
                cursor.entity(7).vehicleId() == 42,
                "Still mounted before dismount"
        );

        cursor.seek(Duration.ofSeconds(10));

        check(
                cursor.entity(7).vehicleId() == null
                        && cursor.camera().equals(laterCamera),
                "Dismount and camera change at the same timestamp"
        );

        cursor.seek(clip.duration());
        cursor.seek(Duration.ZERO);

        check(
                cursor.entity(7).vehicleId() == 42
                        && cursor.camera().equals(firstCamera),
                "Rewind restores rider and camera"
        );

        cursor.seek(Duration.ZERO);

        check(
                cursor.entity(7).position().x() == 11
                        && clip.baseline().get(7).position().x() == 10,
                "Repeated seek preserves position and original clip"
        );
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}