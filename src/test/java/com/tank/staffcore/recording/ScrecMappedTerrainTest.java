package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ScrecMappedTerrainTest {

    private static final UUID W = UUID.randomUUID();

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            W,

            100,

            1_000_000_000L,

            4,

            0,

            0,

            0
    );

    // Synthetic block IDs for testing without a running server.
    private static final Map<Integer, String> NAMES = Map.of(

            0, "minecraft:air",

            1, "minecraft:stone",

            2, "minecraft:oak_stairs[facing=south,half=bottom,shape=straight,waterlogged=false]",

            3, "minecraft:glass",

            4, "minecraft:water[level=0]",

            5, "minecraft:sand"
    );

    public static void main(
            String[] args
    ) throws IOException {

        // Construct terrain existing before the clip.
        var initial = new TerrainBaseline(W);

        initial.apply(load(1));

        initial.apply(change(2));

        // Simulate two updates to the same block.
        var batch = new BlockBatch(

                new SectionKey(
                        W,
                        -1,
                        -1,
                        -1
                ),

                List.of(
                        change(4),
                        change(0)
                )
        );

        var clip = new RecordingClip(

                H.observerId(),

                100,

                Duration.ofSeconds(1),

                new EntityBaseline(
                        new PlayerSnapshot(W, List.of()),
                        new EntitySnapshot(W, List.of())
                ),

                new CameraFrame(
                        W,
                        0, 65, 0,
                        0, 0,
                        "STANDING",
                        false,
                        null
                ),

                List.of(

                        new RecordedEntry<>(
                                1L,
                                change(3)
                        ),

                        new RecordedEntry<>(
                                2L,
                                batch
                        ),

                        new RecordedEntry<>(
                                3L,
                                load(5)
                        ),

                        new RecordedEntry<>(
                                4L,
                                new TerrainBaseline.Unload(
                                        W,
                                        -1,
                                        -1
                                )
                        )
                ),

                initial.snapshot(),

                0,

                0
        );

        // Track dictionary lookup calls.
        var calls = new ArrayList<Integer>();

        byte[] data = encode(
                clip,
                id -> {

                    calls.add(id);

                    return NAMES.get(id);
                }
        );

        var replay = decode(data);

        // Every unique ID should only be resolved once.
        check(
                calls.equals(
                        List.of(0, 1, 2, 3, 4, 5)
                ),
                "Resolve each ID once"
        );

        check(
                replay.protocol() == 777,
                "Source protocol"
        );

        check(
                replay.states().equals(NAMES),
                "Complete dictionary"
        );

        // Preserve original blocks hidden by later changes.
        check(
                replay.state(1).equals(
                        "minecraft:stone"
                ),
                "Hidden base block"
        );

        // Preserve intermediate states in multi-block updates.
        check(
                replay.state(4).equals(
                        "minecraft:water[level=0]"
                ),
                "Intermediate batch state"
        );

        // Preserve complete stair properties.
        check(
                at(replay, 0).equals(
                        NAMES.get(2)
                ),
                "Stair properties"
        );

        check(
                at(replay, 1).equals(
                        "minecraft:glass"
                ),
                "Single change"
        );

        check(
                at(replay, 2).equals(
                        "minecraft:air"
                ),
                "Known air"
        );

        check(
                at(replay, 3).equals(
                        "minecraft:sand"
                ),
                "Loaded chunk"
        );

        // Missing terrain should remain unavailable.
        check(
                replay.terrain().at(
                        Duration.ofNanos(4)
                ).chunks().isEmpty(),
                "Unloaded"
        );

        // Verify deterministic binary output.
        check(
                Arrays.equals(
                        data,
                        encode(clip, NAMES::get)
                ),
                "Stable bytes"
        );

        // Reject unknown state IDs during lookup.
        try {

            replay.state(999);

            throw new AssertionError(
                    "Accepted missing ID"
            );

        } catch (IllegalArgumentException expected) {

            check(
                    true,
                    "Missing ID rejected"
            );
        }

        // Reject missing state descriptions.
        reject(
                () -> encode(
                        clip,
                        id -> null
                ),
                "Missing name"
        );

        // Reject missing namespaces.
        reject(
                () -> encode(
                        clip,
                        id -> "stone"
                ),
                "Missing namespace"
        );

        // Reject malformed state properties.
        reject(
                () -> encode(
                        clip,
                        id -> "minecraft:stairs[broken]"
                ),
                "Malformed property"
        );

        // Calculate where the mapping dictionary begins.
        var bytes = new ByteArrayOutputStream();

        ScrecTerrain.write(
                new DataOutputStream(bytes),
                H,
                clip
        );

        int p = bytes.size();

        // Corrupt the dictionary identifier.
        reject(
                () -> decode(
                        put(data, p, 0)
                ),
                "Wrong marker"
        );

        // Invalid source protocol.
        reject(
                () -> decode(
                        put(data, p + 4, 0)
                ),
                "Invalid protocol"
        );

        // Dictionary missing a required mapping.
        reject(
                () -> decode(
                        put(data, p + 8, 5)
                ),
                "Incomplete dictionary"
        );

        // Dictionary containing an unused ID.
        reject(
                () -> decode(
                        put(data, p + 12, 999)
                ),
                "Unrelated ID"
        );

        // Calculate the second dictionary entry offset.
        int second =
                p + 18 + NAMES.get(0).length();

        // Duplicate the first block state ID.
        reject(
                () -> decode(
                        put(data, second, 0)
                ),
                "Duplicate ID"
        );

        // Remove the final byte of a block state description.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated name"
        );
    }

    // Generate a chunk containing a specific block state.
    private static TerrainBaseline.Load load(
            int id
    ) {

        int[] blocks = new int[4096];

        blocks[4095] = id;

        return new TerrainBaseline.Load(
                new RecordedChunk(
                        W,
                        -1,
                        -1,
                        Map.of(
                                -1,
                                new BlockSection(blocks)
                        )
                )
        );
    }

    // Generate a single block change.
    private static ChunkView.Change change(
            int id
    ) {

        return new ChunkView.Change(
                W,
                new ChunkView.Block(
                        -1,
                        -1,
                        -1
                ),
                id
        );
    }

    // Resolve the block at a requested playback timestamp.
    private static String at(
            ScrecMappedTerrain.Replay replay,
            long nanos
    ) {

        var snapshot = replay.terrain().at(
                Duration.ofNanos(nanos)
        );

        return replay.state(
                snapshot.stateAt(
                        -1,
                        -1,
                        -1
                ).orElseThrow()
        );
    }

    // Serialize terrain with simulated mappings.
    private static byte[] encode(
            RecordingClip clip,
            ScrecMappedTerrain.Resolver resolver
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecMappedTerrain.write(
                new DataOutputStream(bytes),
                H,
                clip,
                777,
                resolver
        );

        return bytes.toByteArray();
    }

    // Deserialize the terrain and its dictionary.
    private static ScrecMappedTerrain.Replay decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var replay = ScrecMappedTerrain.read(
                in,
                H
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return replay;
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

    // Verify malformed binary data is rejected.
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