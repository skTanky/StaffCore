package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.ClipManager.Limit;

public class ClipManagerTest {

    private static final Duration TTL =
            Duration.ofSeconds(10);

    public static void main(String[] args) throws Exception {

        // Simulated clock for expiration tests.
        var clock = new AtomicLong();

        // Simulate two staff members.
        var a = UUID.randomUUID();

        var b = UUID.randomUUID();

        var first = evidence(a);

        var second = evidence(b);

        long cost = ClipManager.estimate(first);

        // Two clips per owner, three clips globally.
        var store = new ClipManager(
                TTL,
                2,
                3,
                cost * 3,
                clock::get
        );

        // Save two clips for the first staff member.
        var one = store.save(first);

        var two = store.save(first);

        // Test 1
        check(
                one.id().matches(
                        "CLIP-[A-F0-9]{12}"
                ),

                "ID format"
        );

        // Test 2
        check(
                !one.id().equals(two.id()),

                "Distinct IDs"
        );

        // Test 3
        check(
                one.owner().equals(a),

                "Owner from recording"
        );

        // Test 4 - Case-insensitive retrieval.
        check(
                store.find(
                        a,
                        one.id().toLowerCase(Locale.ROOT)
                ).orElseThrow().evidence() == first,

                "Owner retrieval"
        );

        // Test 5
        check(
                store.find(
                        b,
                        one.id()
                ).isEmpty(),

                "Foreign lookup denied"
        );

        // Test 6
        check(
                !store.remove(
                        b,
                        one.id()
                ),

                "Foreign removal denied"
        );

        // Test 7 - First observer has reached their limit.
        reject(
                store,
                first,
                Limit.PER_OWNER
        );

        // Advance time by five seconds.
        clock.set(
                TTL.toNanos() / 2
        );

        // Save a clip belonging to the second observer.
        var three = store.save(second);

        // Test 8
        check(
                store.estimatedBytes() == cost * 3,

                "Exact budget accepted"
        );

        // Test 9 - Global limit reached.
        reject(
                store,
                second,
                Limit.TOTAL
        );

        // Test 10
        check(
                store.find(
                        a,
                        one.id()
                ).isPresent(),

                "Existing evidence preserved"
        );

        // Advance until one nanosecond before expiration.
        clock.set(
                TTL.toNanos() - 1
        );

        // Test 11
        check(
                store.size() == 3,

                "Still present before expiry"
        );

        // Reach the exact expiration timestamp.
        clock.incrementAndGet();

        // Test 12
        check(
                store.purgeExpired() == 2,

                "Exact expiry boundary"
        );

        // Test 13
        check(
                store.find(
                        a,
                        one.id()
                ).isEmpty(),

                "Expired lookup denied"
        );

        // Test 14
        check(
                store.find(
                        b,
                        three.id()
                ).isPresent(),

                "Newer clip retained"
        );

        // Test 15
        check(
                store.estimatedBytes() == cost,

                "Expired budget released"
        );

        // Test 16
        check(
                store.remove(
                        b,
                        three.id()
                )

                        && !store.remove(
                                b,
                                three.id()
                        ),

                "Remove once"
        );

        // Test 17
        check(
                store.estimatedBytes() == 0,

                "Removal releases budget"
        );

        // Create a manager with memory for exactly one clip.
        var small = new ClipManager(
                TTL,
                3,
                3,
                cost,
                clock::get
        );

        small.save(first);

        // Test 18
        reject(
                small,
                second,
                Limit.BUDGET
        );

        // Test 19
        small.clear();

        check(
                small.size() == 0

                        && small.estimatedBytes() == 0,

                "Clear releases budget"
        );

        // Test 20 - Expired evidence should free storage.
        small.save(second);

        clock.addAndGet(
                TTL.toNanos()
        );

        check(
                small.save(first)
                        .owner()
                        .equals(a),

                "Save reclaims expired space"
        );

        // Test 21 - Two simultaneous saves competing
        // for a single available storage slot.
        var single = new ClipManager(
                TTL,
                1,
                1,
                cost,
                clock::get
        );

        var gate = new CountDownLatch(1);

        try (var pool = Executors.newFixedThreadPool(2)) {

            Callable<Boolean> attempt = () -> {

                gate.await();

                try {

                    single.save(first);

                    return true;

                } catch (ClipManager.Full ex) {

                    if (ex.limit != Limit.TOTAL) {

                        throw ex;
                    }

                    return false;
                }
            };

            var left = pool.submit(attempt);

            var right = pool.submit(attempt);

            // Release both threads simultaneously.
            gate.countDown();

            check(
                    left.get() != right.get()

                            && single.size() == 1,

                    "One slot, one winner"
            );
        }
    }

    // Construct a small simulated evidence clip.
    private static EvidenceClip evidence(
            UUID owner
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

        var chunk = new RecordedChunk(
                world,
                0,
                0,

                Map.of(
                        4,

                        new BlockSection(
                                new int[BlockSection.VOLUME]
                        )
                )
        );

        var clip = new RecordingClip(

                owner,

                0,

                Duration.ofSeconds(1),

                baseline,

                camera,

                List.of(
                        new RecordedEntry<>(
                                0L,

                                new TerrainBaseline.Load(
                                        chunk
                                )
                        )
                )
        );

        return new EvidenceClip(
                clip,
                List.of()
        );
    }

    // Verify a particular storage limit is enforced.
    private static void reject(
            ClipManager store,
            EvidenceClip clip,
            Limit expected
    ) {

        try {

            store.save(clip);

            throw new AssertionError(
                    "Accepted " + expected
            );

        } catch (ClipManager.Full ex) {

            check(
                    ex.limit == expected,

                    "Rejected " + expected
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