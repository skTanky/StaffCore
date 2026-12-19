package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.PingSample.Reading;

public class PingSampleTest {

    public static void main(String[] args) {

        // Create an observer with legitimate zero ping.
        var observer = new Reading(
                UUID.randomUUID(),
                "skTank",
                0
        );

        // Create two simulated targets.
        var target = new Reading(
                UUID.randomUUID(),
                "Pringles_2004",
                45
        );

        var other = new Reading(
                UUID.randomUUID(),
                "Other",
                90
        );

        var list = new ArrayList<>(
                List.of(target, other)
        );

        var first = new PingSample(
                observer,
                list
        );

        // Modify the original collection.
        list.clear();

        // Test 1
        check(
                first.targets().size() == 2,
                "Independent target list"
        );

        // Test 2
        check(
                first.ping(observer.id())
                        .orElseThrow() == 0,

                "Zero ping retained"
        );

        // Test 3
        check(
                first.ping(target.id())
                        .orElseThrow() == 45,

                "First target"
        );

        // Test 4
        check(
                first.ping(other.id())
                        .orElseThrow() == 90,

                "Second target"
        );

        // Simulate a ping increase and name change.
        var next = new PingSample(
                observer,

                List.of(
                        new Reading(
                                target.id(),
                                "Renamed",
                                220
                        )
                )
        );

        // Test 5
        check(
                next.ping(target.id())
                        .orElseThrow() == 220,

                "UUID survives rename"
        );

        // Test 6
        check(
                next.ping(other.id()).isEmpty(),

                "Departed target unknown"
        );

        // Simulate an unavailable reading.
        var missing = new PingSample(
                new Reading(
                        observer.id(),
                        "skTank",
                        -1
                ),
                List.of()
        );

        // Test 7
        check(
                missing.ping(observer.id()).isEmpty(),

                "Negative ping unknown"
        );

        // Create a simulated recording session.
        var clock = new AtomicLong();

        var world = UUID.randomUUID();

        var session = new RecordingSession(
                observer.id(),
                Duration.ofSeconds(10),
                false,
                100,
                clock::get
        );

        // Establish the initial recording state.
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

        // Record the first measurement at time zero.
        session.record(first);

        // Record the updated measurement at 500ms.
        clock.set(500_000_000L);

        session.record(next);

        // Extract a one-second clip.
        clock.set(1_000_000_000L);

        var clip = RecordingClip.from(
                session.window(),
                Duration.ofSeconds(1)
        );

        // Stop the original session.
        session.stop();

        // Test 8
        check(
                clip.events().size() == 2,

                "Both samples retained after stop"
        );

        // Test 9
        check(
                clip.events()
                        .getFirst()
                        .data()
                        .equals(first),

                "Initial sample retained"
        );

        // Test 10
        check(
                clip.events()
                        .getLast()
                        .timestampNanos() == 500_000_000L

                        && clip.events()
                                .getLast()
                                .data()
                                .equals(next),

                "Timed update retained"
        );

        // Ensure ping measurements do not create
        // animations, sounds or other playback effects.
        var frame = new ClipPlayback(clip)
                .advanceTo(clip.duration());

        // Test 11
        check(
                frame.effects().isEmpty(),

                "Ping creates no playback effects"
        );

        // Example console output.
        System.out.println(
                first.report()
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