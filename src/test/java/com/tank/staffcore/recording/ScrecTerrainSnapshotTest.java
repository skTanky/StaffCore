package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.ChunkView.*;
import com.tank.staffcore.recording.ChunkView.Block;
import com.tank.staffcore.recording.ChunkView.Change;
import com.tank.staffcore.recording.ChunkView.Column;
import com.tank.staffcore.recording.ChunkView.Key;
import com.tank.staffcore.recording.ChunkView.Snapshot;

public class ScrecTerrainSnapshotTest {

    private static final UUID WORLD = UUID.randomUUID();

    public static void main(
            String[] args
    ) throws IOException {

        // Create a uniform underground section.
        int[] states = new int[4096];

        Arrays.fill(states, 37);

        var base = new RecordedChunk(
                WORLD,
                -10,
                -32,
                Map.of(
                        -4,
                        new BlockSection(states)
                )
        );

        // Create another recorded chunk.
        var other = new RecordedChunk(
                WORLD,
                2,
                3,
                Map.of()
        );

        var key = new Key(-10, -32);

        var first = new Block(
                -160,
                -64,
                -512
        );

        var last = new Block(
                -145,
                -49,
                -497
        );

        var gap = new Block(
                -159,
                -20,
                -505
        );

        // Create a starting terrain baseline.
        var live = new TerrainBaseline(WORLD);

        live.apply(
                new TerrainBaseline.Load(other)
        );

        live.apply(
                new TerrainBaseline.Load(base)
        );

        // Apply multiple changes before the clip begins.
        live.apply(
                new Change(WORLD, first, 81)
        );

        live.apply(
                new Change(WORLD, first, 0)
        );

        live.apply(
                new Change(WORLD, last, 99)
        );

        live.apply(
                new Change(WORLD, gap, 17)
        );

        // Serialize and deserialize the snapshot.
        var start = live.snapshot();

        byte[] data = encode(start);

        var copy = decode(data);

        check(
                copy.worldId().equals(WORLD),
                "World"
        );

        check(
                copy.chunks().size() == 2,
                "Two chunks"
        );

        check(
                copy.chunks().containsKey(
                        new Key(2, 3)
                ),
                "Empty column retained"
        );

        var column = copy.chunks().get(key);

        // Verify every individual change.
        check(
                column.changes().equals(
                        start.chunks().get(key).changes()
                ),
                "Exact changes"
        );

        // Original compressed chunk remains unchanged.
        check(
                column.base().stateAt(
                        WORLD,
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 37,
                "Base preserved"
        );

        // State zero must override the original block.
        check(
                copy.stateAt(
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 0,
                "Zero override"
        );

        check(
                copy.stateAt(
                        -145,
                        -49,
                        -497
                ).orElseThrow() == 99,
                "Far corner"
        );

        // Known changes inside otherwise missing terrain.
        check(
                copy.stateAt(
                        -159,
                        -20,
                        -505
                ).orElseThrow() == 17,
                "Change in missing section"
        );

        // Surrounding unknown blocks must remain unknown.
        check(
                copy.stateAt(
                        -158,
                        -20,
                        -505
                ).isEmpty(),
                "Neighbour unknown"
        );

        // Unmodified terrain must retain its original state.
        check(
                copy.stateAt(
                        -159,
                        -64,
                        -512
                ).orElseThrow() == 37,
                "Unchanged block"
        );

        // Verify deterministic binary output.
        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),
                "Stable bytes"
        );

        // Rebuild terrain for playback.
        var playback = new TerrainBaseline(copy);

        playback.apply(
                new Change(WORLD, first, 52)
        );

        check(
                playback.snapshot().stateAt(
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 52,
                "Playback accepts changes"
        );

        // Playback must never modify the starting snapshot.
        check(
                copy.stateAt(
                        -160,
                        -64,
                        -512
                ).orElseThrow() == 0,
                "Start independent"
        );

        // Unloading a chunk should remove its changes.
        playback.apply(
                new TerrainBaseline.Unload(
                        WORLD,
                        -10,
                        -32
                )
        );

        check(
                playback.snapshot().stateAt(
                        -159,
                        -20,
                        -505
                ).isEmpty(),
                "Unload clears changes"
        );

        // Empty snapshots must be supported.
        var empty = new Snapshot(
                WORLD,
                Map.of()
        );

        check(
                decode(
                        encode(empty)
                ).chunks().isEmpty(),
                "Empty snapshot"
        );

        // Reject incorrect world UUIDs.
        reject(
                () -> encode(
                        new Snapshot(
                                UUID.randomUUID(),
                                Map.of()
                        )
                ),
                "Wrong write world"
        );

        // Reject mismatched chunk keys.
        reject(
                () -> encode(
                        new Snapshot(
                                WORLD,
                                Map.of(
                                        new Key(0, 0),
                                        column
                                )
                        )
                ),
                "Wrong key"
        );

        // Reject changed blocks belonging to another chunk.
        reject(
                () -> encode(
                        new Snapshot(
                                WORLD,
                                Map.of(
                                        key,
                                        new Column(
                                                base,
                                                Map.of(
                                                        new Block(0, 0, 0),
                                                        3
                                                )
                                        )
                                )
                        )
                ),
                "Foreign block"
        );

        // Reject negative block state IDs.
        reject(
                () -> encode(
                        new Snapshot(
                                WORLD,
                                Map.of(
                                        key,
                                        new Column(
                                                base,
                                                Map.of(first, -1)
                                        )
                                )
                        )
                ),
                "Negative write state"
        );

        // Corrupt snapshot identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad marker"
        );

        // Corrupt world UUID.
        reject(
                () -> decode(
                        put(
                                data,
                                4,
                                ByteBuffer.wrap(data)
                                        .getInt(4) ^ 1
                        )
                ),
                "Wrong read world"
        );

        // Invalid chunk counts.
        reject(
                () -> decode(
                        put(data, 20, -1)
                ),
                "Negative chunk count"
        );

        reject(
                () -> decode(
                        put(data, 20, 4097)
                ),
                "Excessive chunk count"
        );

        // Incomplete recording data.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated snapshot"
        );

        // Create a snapshot with predictable binary offsets.
        // 24-byte snapshot header and 30-byte empty chunk.
        var tiny = new Snapshot(
                WORLD,
                Map.of(
                        new Key(2, 3),
                        new Column(
                                other,
                                Map.of(
                                        new Block(32, 0, 48), 1,
                                        new Block(33, 0, 48), 2
                                )
                        )
                )
        );

        byte[] raw = encode(tiny);

        // Invalid block change counts.
        reject(
                () -> decode(
                        put(raw, 54, -1)
                ),
                "Negative change count"
        );

        reject(
                () -> decode(
                        put(raw, 54, 250001)
                ),
                "Excessive change count"
        );

        // Invalid block state during decoding.
        reject(
                () -> decode(
                        put(raw, 63, -1)
                ),
                "Negative read state"
        );

        // Force duplicate block coordinates.
        raw[71] = 0;

        reject(
                () -> decode(raw),
                "Duplicate change"
        );

        // Construct a snapshot containing duplicate chunks.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        out.write(
                put(
                        encode(empty),
                        20,
                        2
                )
        );

        for (int i = 0; i < 2; i++) {

            ScrecChunk.write(
                    out,
                    WORLD,
                    other
            );

            out.writeInt(0);
        }

        reject(
                () -> decode(
                        bytes.toByteArray()
                ),
                "Duplicate chunk"
        );
    }

    // Serialize a terrain snapshot.
    private static byte[] encode(
            Snapshot snapshot
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecTerrainSnapshot.write(
                new DataOutputStream(bytes),
                WORLD,
                snapshot
        );

        return bytes.toByteArray();
    }

    // Deserialize a terrain snapshot.
    private static Snapshot decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var result = ScrecTerrainSnapshot.read(
                in,
                WORLD
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return result;
    }

    // Replace a four-byte integer.
    private static byte[] put(
            byte[] data,
            int offset,
            int value
    ) {

        return ByteBuffer.wrap(
                data.clone()
        ).putInt(
                offset,
                value
        ).array();
    }

    private interface Action {

        void run() throws IOException;
    }

    // Verify malformed snapshots are rejected.
    private static void reject(
            Action action,
            String label
    ) {

        try {

            action.run();

            throw new AssertionError(label);

        } catch (IOException expected) {

            check(true, label);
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