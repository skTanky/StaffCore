package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.*;
import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Change;
import com.tank.staffcore.recording.ChunkView.Snapshot;
import com.tank.staffcore.recording.TerrainBaseline.Load;
import com.tank.staffcore.recording.TerrainBaseline.Unload;

public class ScrecTerrainTest {

    private static final UUID W = UUID.randomUUID();

    private static final Block B = new Block(
            -160,
            -64,
            -512
    );

    private static final Unload OUT = new Unload(
            W,
            -10,
            -32
    );

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            W,

            100,

            1_000_000_000L,

            9,

            0,

            2,

            3
    );

    public static void main(
            String[] args
    ) throws IOException {

        // Create terrain existing before the clip begins.
        var initial = new TerrainBaseline(W);

        initial.apply(load(37));

        initial.apply(change(81));

        var cam = new CameraFrame(
                W,
                0, 65, 0,
                0, 0,
                "STANDING",
                false,
                null
        );

        var base = new EntityBaseline(
                new PlayerSnapshot(W, List.of()),
                new EntitySnapshot(W, List.of())
        );

        // Simulate multiple changes to the same block.
        var batch = new BlockBatch(

                new SectionKey(
                        W,
                        -10,
                        -4,
                        -32
                ),

                List.of(
                        change(48),
                        change(0)
                )
        );

        // Simulate terrain changes throughout the recording.
        var events = List.of(

                at(0, change(12)),

                at(1, cam),

                // All four events share the same timestamp.
                at(10, change(55)),

                at(10, OUT),

                at(10, load(99)),

                at(10, batch),

                at(20, OUT),

                at(30, load(73)),

                // Event exactly at the clip endpoint.
                at(H.durationNanos(), change(70000))
        );

        var clip = new RecordingClip(

                H.observerId(),

                100,

                Duration.ofSeconds(1),

                base,

                cam,

                events,

                initial.snapshot(),

                2,

                3
        );

        // Serialize the complete terrain recording.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        H.write(out);

        ScrecTerrain.write(
                out,
                H,
                clip
        );

        // Simulate another section following the terrain.
        out.writeInt(123456);

        // Deserialize the complete terrain recording.
        var in = input(
                bytes.toByteArray()
        );

        var replay = ScrecTerrain.read(
                in,
                ScrecHeader.read(in)
        );

        // Ensure the terrain reader stops at the correct byte.
        check(
                in.readInt() == 123456
                        && in.read() == -1,
                "Next section untouched"
        );

        check(
                replay.header().equals(H),
                "Header and terrain diagnostics"
        );

        check(
                replay.items().size() == 8,
                "Camera excluded"
        );

        // Existing changes must survive serialization.
        check(
                value(replay.start()) == 81,
                "Pre-clip override"
        );

        check(
                same(
                        clip.terrain(),
                        replay.start()
                ),
                "Starting snapshot"
        );

        // Create two independent playback environments.
        var original = new TerrainBaseline(
                clip.terrain()
        );

        var decoded = new TerrainBaseline(
                replay.start()
        );

        int next = 0;

        // Compare both environments after every event.
        for (int i = 0; i < events.size(); i++) {

            var source = events.get(i);

            if (source.data() instanceof CameraFrame) {

                continue;
            }

            var item = replay.items().get(next++);

            // Verify the original event position and type.
            check(
                    item.index() == i
                            && item.nanos() == source.timestampNanos()
                            && item.data().getClass()
                            == source.data().getClass(),
                    "Event " + i
            );

            original.apply(source.data());

            decoded.apply(item.data());

            // Compare the complete serialized terrain state.
            check(
                    same(
                            original.snapshot(),
                            decoded.snapshot()
                    ),
                    "Terrain after " + i
            );
        }

        // Seek to the beginning of the recording.
        check(
                value(
                        replay.at(Duration.ZERO)
                ) == 12,
                "Time zero"
        );

        // Seek immediately before the shared timestamp.
        check(
                value(
                        replay.at(Duration.ofNanos(9))
                ) == 12,
                "Before tied events"
        );

        // Verify all shared timestamp events ran in order.
        check(
                value(
                        replay.at(Duration.ofNanos(10))
                ) == 0,
                "Batch follows reload"
        );

        // Verify chunk removal.
        check(
                replay.at(
                        Duration.ofNanos(20)
                ).chunks().isEmpty(),
                "Unload"
        );

        // Seek to the final recording timestamp.
        check(
                value(
                        replay.at(clip.duration())
                ) == 70000,
                "Endpoint included"
        );

        // Seek backwards after reaching the endpoint.
        check(
                value(
                        replay.at(Duration.ofNanos(30))
                ) == 73,
                "Backward seek"
        );

        // Verify playback never modified the starting snapshot.
        check(
                value(replay.start()) == 81,
                "Start still independent"
        );

        // Compare multiple seeks against the original clip.
        for (long t : new long[]{

                0,
                9,
                10,
                19,
                20,
                29,
                30,
                H.durationNanos()

        }) {

            var offset = Duration.ofNanos(t);

            if (!same(
                    clip.terrainAt(offset),
                    replay.at(offset)
            )) {

                throw new AssertionError(
                        "Seek mismatch at " + t
                );
            }
        }

        check(
                true,
                "All seeks match RecordingClip"
        );

        // Reject conflicting events across separate sections.
        rejectMixed(
                0,
                10,
                "Duplicate index across sections"
        );

        rejectMixed(
                1,
                9,
                "Time reversed across sections"
        );

        // Remove the trailing integer and one terrain byte.
        byte[] truncated = Arrays.copyOf(
                bytes.toByteArray(),
                bytes.size() - 5
        );

        try {

            var shortIn = input(truncated);

            ScrecTerrain.read(
                    shortIn,
                    ScrecHeader.read(shortIn)
            );

            throw new AssertionError(
                    "Accepted truncated terrain"
            );

        } catch (EOFException expected) {

            check(
                    true,
                    "Truncated terrain rejected"
            );
        }
    }

    // Each section is valid independently.
    // The conflict appears when the sections are combined.
    private static void rejectMixed(
            int index,
            long nanos,
            String label
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        ScrecTerrainSnapshot.write(
                out,
                W,
                new Snapshot(
                        W,
                        Map.of()
                )
        );

        ScrecBlocks.write(
                out,
                H,
                List.of(
                        new ScrecBlocks.Item(
                                0,
                                10,
                                change(1)
                        )
                )
        );

        ScrecChunkEvents.write(
                out,
                H,
                List.of(
                        new ScrecChunkEvents.Item(
                                index,
                                nanos,
                                OUT
                        )
                )
        );

        try {

            ScrecTerrain.read(
                    input(bytes.toByteArray()),
                    H
            );

            throw new AssertionError(label);

        } catch (IOException expected) {

            check(true, label);
        }
    }

    // Generate a recorded chunk with a specific block state.
    private static Load load(int state) {

        int[] blocks = new int[4096];

        blocks[0] = state;

        return new Load(
                new RecordedChunk(
                        W,
                        -10,
                        -32,
                        Map.of(
                                -4,
                                new BlockSection(blocks)
                        )
                )
        );
    }

    // Generate a single block change.
    private static Change change(int state) {

        return new Change(
                W,
                B,
                state
        );
    }

    // Generate a timestamped recording event.
    private static RecordedEntry<RecordingEvent> at(
            long nanos,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                nanos,
                event
        );
    }

    // Retrieve the test block state.
    private static int value(
            Snapshot snapshot
    ) {

        return snapshot.stateAt(
                B.x(),
                B.y(),
                B.z()
        ).orElseThrow();
    }

    // Compare complete terrain snapshots.
    private static boolean same(
            Snapshot a,
            Snapshot b
    ) throws IOException {

        return Arrays.equals(
                encoded(a),
                encoded(b)
        );
    }

    // Produce deterministic snapshot bytes for comparison.
    private static byte[] encoded(
            Snapshot snapshot
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecTerrainSnapshot.write(
                new DataOutputStream(bytes),
                W,
                snapshot
        );

        return bytes.toByteArray();
    }

    // Create a binary input stream.
    private static DataInputStream input(
            byte[] bytes
    ) {

        return new DataInputStream(
                new ByteArrayInputStream(bytes)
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