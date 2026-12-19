package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.tank.staffcore.recording.MovementCapture.Move;

public class TerrainSessionTest {

    private static final long SECOND =
            1_000_000_000L;

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var clock = new AtomicLong();

        var session = start(
                world,
                clock,
                100
        );

        // Create an empty chunk.
        var air = new BlockSection(
                new int[BlockSection.VOLUME]
        );

        var chunk = new RecordedChunk(
                world,
                -11,
                -33,
                Map.of(4, air)
        );

        var load = new TerrainBaseline.Load(chunk);

        var block = new ChunkView.Block(
                -168,
                64,
                -514
        );

        var place = new ChunkView.Change(
                world,
                block,
                2409
        );

        var remove = new ChunkView.Change(
                world,
                block,
                0
        );

        var batch = new BlockBatch(
                new SectionKey(
                        world,
                        -11,
                        4,
                        -33
                ),
                List.of(place)
        );

        // 00:00 - Chunk enters the recording.
        session.record(load);

        // 00:15 - Bridge placed and player moves.
        clock.set(15 * SECOND);

        session.record(batch);

        session.record(
                new Move(
                        7,
                        2,
                        0,
                        0,
                        true
                )
        );

        var early = session.window();

        check(
                early.terrain().chunks().isEmpty(),
                "Retained load stays in events"
        );

        check(
                at(early, 14) == 0,
                "Air before bridge"
        );

        check(
                at(early, 15) == 2409,
                "Bridge at placement time"
        );

        // 00:45 - Bridge removed.
        clock.set(45 * SECOND);

        session.record(remove);

        var first = session.window();

        check(
                state(first.terrain()) == 0,
                "Expired load supplies original terrain"
        );

        check(
                first.baseline()
                        .get(7)
                        .position()
                        .x() == 10,
                "Move still buffered"
        );

        check(
                first.previousCamera() != null,
                "Expired camera retained"
        );

        check(
                at(first, 30) == 2409
                        && at(first, 45) == 0,
                "Removal replayed in order"
        );

        // Advance time without recording another event.
        clock.set(56 * SECOND);

        var later = session.window();

        check(
                later.events().size() == 1
                        && later.events()
                                .getFirst()
                                .data() == remove,
                "Only removal remains"
        );

        check(
                state(later.terrain()) == 2409,
                "Expired batch advanced terrain"
        );

        check(
                later.baseline()
                        .get(7)
                        .position()
                        .x() == 12,
                "Expired move advanced entity"
        );

        check(
                state(first.terrain()) == 0,
                "Earlier window unchanged"
        );

        // Reject terrain events from another world.
        session.record(
                new TerrainBaseline.Unload(
                        UUID.randomUUID(),
                        -11,
                        -33
                )
        );

        check(
                session.getEntryCount() == 1,
                "Foreign terrain ignored"
        );

        // 01:26 - Removal event expires.
        clock.set(86 * SECOND);

        check(
                state(session.window().terrain()) == 0,
                "Expired removal applied"
        );

        session.record(
                new TerrainBaseline.Unload(
                        world,
                        -11,
                        -33
                )
        );

        // 02:07 - Chunk unload expires.
        clock.set(127 * SECOND);

        check(
                session.window()
                        .terrain()
                        .chunks()
                        .isEmpty(),
                "Expired unload applied"
        );

        // Stop recording.
        session.stop();

        session.record(load);

        check(
                session.getEntryCount() == 0
                        && state(later.terrain()) == 2409,
                "Stop clears session and preserves saved window"
        );

        // Test capacity-based eviction.
        clock.set(0);

        var small = start(
                world,
                clock,
                1
        );

        small.record(load);

        small.record(place);

        small.record(remove);

        var limited = small.window();

        check(
                small.getCapacityDrops() == 5
                        && state(limited.terrain()) == 2409,
                "Capacity eviction advances terrain"
        );

        check(
                at(limited, 0) == 0,
                "Same-time removal wins"
        );
    }

    private static RecordingSession start(
            UUID world,
            AtomicLong clock,
            int limit
    ) {

        var session = new RecordingSession(
                UUID.randomUUID(),
                Duration.ofSeconds(40),
                false,
                limit,
                clock::get
        );

        var player = new PlayerSnapshot.State(

                7,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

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
        );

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
                        List.of(player)
                )
        );

        session.record(
                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        return session;
    }

    private static int at(
            RecordingSession.Window window,
            int seconds
    ) {

        return state(
                TerrainBaseline.at(
                        window.terrain(),
                        window.events(),
                        seconds * SECOND
                )
        );
    }

    private static int state(
            ChunkView.Snapshot snapshot
    ) {

        return snapshot.stateAt(
                -168,
                64,
                -514
        ).orElseThrow();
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