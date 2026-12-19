package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

public class ClipViewTest {

    public static void main(String[] args) {

        // Simulated clock for testing expiration.
        var now = new AtomicLong();

        var store = new ClipManager(
                Duration.ofSeconds(65),
                3,
                8,
                1000000,
                now::get
        );

        var a = UUID.randomUUID();
        var b = UUID.randomUUID();

        // Empty storage.
        check(
                store.list(a).isEmpty(),
                "Empty"
        );

        // Configured individual limit.
        check(
                store.ownerLimit() == 3,
                "Limit"
        );

        // Save clips belonging to two different observers.
        var first = store.save(make(a));

        store.save(make(b));

        var second = store.save(make(a));

        var rows = store.list(a);

        // Observer A should only see their own clips.
        check(
                rows.size() == 2,
                "Owner filter"
        );

        // Both clips share the same simulated timestamp.
        check(
                rows.get(0).saved() == second,
                "Newest first on tie"
        );

        // Remaining lifetime formatting.
        check(
                rows.get(1).expiresIn().equals("1m 5s"),
                "Minutes"
        );

        // Observer B cannot access observer A's clip.
        check(
                store.info(b, first.id()).isEmpty(),
                "Private"
        );

        // Clip IDs should be case insensitive.
        check(
                store.info(
                        a,
                        first.id().toLowerCase(Locale.ROOT)
                ).isPresent(),
                "Lowercase"
        );

        // Unknown clip IDs should be rejected.
        check(
                store.info(a, "bad").isEmpty(),
                "Unknown"
        );

        // Advance to one nanosecond before expiration.
        now.set(64999999999L);

        check(
                store.list(a)
                        .get(0)
                        .expiresIn()
                        .equals("1s"),
                "Round up"
        );

        // Previously retrieved views remain independent.
        check(
                rows.get(0)
                        .expiresIn()
                        .equals("1m 5s"),
                "Snapshot"
        );

        // Save another clip immediately before expiration.
        var last = store.save(make(a));

        // Reach the expiration boundary.
        now.incrementAndGet();

        check(
                store.info(a, first.id()).isEmpty(),
                "Expired"
        );

        check(
                store.list(a).size() == 1,
                "Only later save remains"
        );

        // Expired clips should release their accounting.
        check(
                store.estimatedBytes() == last.estimatedBytes(),
                "Memory reclaimed"
        );

        // Confirm the context report belongs to the observer.
        check(
                last.evidence()
                        .context()
                        .observer()
                        .equals(a),
                "Report owner"
        );
    }

    // Construct a small simulated evidence clip.
    private static EvidenceClip make(UUID owner) {

        var world = UUID.randomUUID();

        var base = new EntityBaseline(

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

        return new EvidenceClip(

                new RecordingClip(
                        owner,
                        0,
                        Duration.ofSeconds(1),
                        base,
                        camera,
                        List.of()
                ),

                List.of()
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