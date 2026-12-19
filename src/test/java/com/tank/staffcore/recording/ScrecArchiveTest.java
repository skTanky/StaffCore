package com.tank.staffcore.recording;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.Move;

public class ScrecArchiveTest {

    static final Instant TIME =
            Instant.ofEpochMilli(123456);

    static final long LIMIT =
            128L << 20;

    // Simulated Minecraft mappings.
    static final ScrecFile.TerrainWriter TERRAIN =
            (out, h, clip) ->
                    ScrecMappedTerrain.write(
                            out,
                            h,
                            clip,
                            777,
                            id -> List.of(
                                    "minecraft:air",
                                    "minecraft:stone",
                                    "minecraft:dirt",
                                    "minecraft:sand"
                            ).get(id)
                    );

    public static void main(
            String[] args
    ) throws IOException {

        // Create an isolated temporary testing directory.
        var dir = Files.createTempDirectory(
                "staffcore-test-"
        );

        var file = dir.resolve(
                "test.screc"
        );

        var bad = dir.resolve(
                "bad.screc"
        );

        try {

            // Generate a simulated recording.
            var saved = fixture(
                    8,
                    6000
            );

            // Write the compressed recording.
            var stats = ScrecArchive.write(
                    file,
                    saved,
                    TIME,
                    TERRAIN,
                    1,
                    LIMIT,
                    LIMIT
            );

            // Load and verify the recording.
            var replay = ScrecArchive.read(file);

            byte[] data = Files.readAllBytes(file);

            check(
                    stats.fileBytes() == data.length,
                    "File size"
            );

            check(
                    stats.rawBytes() > 65536,
                    "Multiple buffers"
            );

            check(
                    stats.fileBytes() < stats.rawBytes(),
                    "Compressed fixture"
            );

            // Verify recording identity.
            check(
                    replay.header().equals(
                            ScrecExport.header(saved, TIME)
                    ),
                    "Header"
            );

            // Verify all original recording events.
            check(
                    replay.evidence()
                            .clip()
                            .events()
                            .equals(
                                    saved.evidence()
                                            .clip()
                                            .events()
                            ),
                    "Events"
            );

            // Verify generated evidence timeline.
            check(
                    replay.evidence().context().equals(
                            saved.evidence().context()
                    ),
                    "Context"
            );

            // Verify recorded terrain.
            check(
                    replay.evidence()
                            .clip()
                            .terrain()
                            .chunks()
                            .size() == 8,
                    "Terrain"
            );

            check(
                    replay.states().size() == 4,
                    "State dictionary"
            );

            // Exact byte limits should be accepted.
            check(
                    ScrecArchive.read(
                            file,
                            data.length,
                            stats.rawBytes()
                    ).header().equals(
                            replay.header()
                    ),
                    "Exact limits accepted"
            );

            // Prevent overwriting existing recordings.
            reject(
                    () -> ScrecArchive.write(
                            file,
                            saved,
                            TIME,
                            TERRAIN,
                            1,
                            LIMIT,
                            LIMIT
                    ),
                    "No overwrite"
            );

            check(
                    Arrays.equals(
                            data,
                            Files.readAllBytes(file)
                    ),
                    "Existing file unchanged"
            );

            // Reject excessive compressed file sizes.
            reject(
                    () -> ScrecArchive.read(
                            file,
                            data.length - 1,
                            LIMIT
                    ),
                    "Read file limit"
            );

            // Reject excessive decompressed data.
            reject(
                    () -> ScrecArchive.read(
                            file,
                            LIMIT,
                            stats.rawBytes() - 1
                    ),
                    "Expansion limit"
            );

            // Simulate exceeding the raw recording budget.
            reject(
                    () -> ScrecArchive.write(
                            bad,
                            saved,
                            TIME,
                            TERRAIN,
                            1,
                            LIMIT,
                            64
                    ),
                    "Write raw limit"
            );

            check(
                    Files.notExists(bad),
                    "Raw failure cleaned up"
            );

            // Simulate exceeding the compressed recording budget.
            reject(
                    () -> ScrecArchive.write(
                            bad,
                            saved,
                            TIME,
                            TERRAIN,
                            1,
                            64,
                            LIMIT
                    ),
                    "Write file limit"
            );

            check(
                    Files.notExists(bad),
                    "File failure cleaned up"
            );

            // Corrupt the identifier, compressed payload
            // and stored checksum independently.
            for (int offset : new int[]{

                    0,

                    data.length / 2,

                    data.length - 1

            }) {

                byte[] changed = data.clone();

                changed[offset] ^= 1;

                Files.write(
                        bad,
                        changed
                );

                reject(
                        () -> ScrecArchive.read(bad),
                        "Corruption at byte " + offset
                );
            }

            // Remove the final byte.
            Files.write(
                    bad,
                    Arrays.copyOf(
                            data,
                            data.length - 1
                    )
            );

            reject(
                    () -> ScrecArchive.read(bad),
                    "Truncation"
            );

            // Append unexpected recording data.
            Files.write(
                    bad,
                    Arrays.copyOf(
                            data,
                            data.length + 1
                    )
            );

            reject(
                    () -> ScrecArchive.read(bad),
                    "Trailing byte"
            );

            // Reject completely empty files.
            Files.write(
                    bad,
                    new byte[0]
            );

            reject(
                    () -> ScrecArchive.read(bad),
                    "Empty file"
            );

        } finally {

            // Remove all temporary test files.
            Files.deleteIfExists(bad);

            Files.deleteIfExists(file);

            Files.deleteIfExists(dir);
        }
    }

    // Generate simulated recording data.
    // Also used by the compression benchmark.
    static ClipManager.Saved fixture(
            int chunks,
            int count
    ) {

        UUID world = new UUID(1, 2);

        UUID owner = new UUID(3, 4);

        // Fixed random seed for reproducible benchmarks.
        var random = new Random(42);

        var terrain = new TerrainBaseline(world);

        var air = new BlockSection(
                new int[4096]
        );

        // Generate simulated overworld chunks.
        for (int x = 0; x < chunks; x++) {

            var sections = new HashMap<Integer, BlockSection>();

            for (int y = -4; y < 20; y++) {

                // Uniform air sections.
                if (y >= 4) {

                    sections.put(y, air);

                    continue;
                }

                int[] blocks = new int[4096];

                // Mostly stone with occasional other states.
                for (int i = 0; i < blocks.length; i++) {

                    blocks[i] = random.nextInt(10) == 0
                            ? random.nextInt(4)
                            : 1;
                }

                sections.put(
                        y,
                        new BlockSection(blocks)
                );
            }

            terrain.apply(
                    new TerrainBaseline.Load(
                            new RecordedChunk(
                                    world,
                                    x,
                                    -1,
                                    sections
                            )
                    )
            );
        }

        var events = new ArrayList<RecordedEntry<RecordingEvent>>();

        // Generate simulated entity movement packets.
        for (int i = 0; i < count; i++) {

            var move = new Move(

                    1 + i % 40,

                    (random.nextInt(513) - 256) / 4096.0,

                    0,

                    (random.nextInt(513) - 256) / 4096.0,

                    true
            );

            events.add(
                    new RecordedEntry<>(
                            i * 1_000_000L,
                            move
                    )
            );
        }

        var base = new EntityBaseline(
                new PlayerSnapshot(world, List.of()),
                new EntitySnapshot(world, List.of())
        );

        var camera = new CameraFrame(
                world,
                0, 65, 0,
                0, 0,
                "STANDING",
                false,
                null
        );

        var clip = new RecordingClip(

                owner,

                0,

                Duration.ofSeconds(120),

                base,

                camera,

                events,

                terrain.snapshot(),

                0,

                0
        );

        return new ClipManager.Saved(

                "CLIP-012345ABCDEF",

                new EvidenceClip(
                        clip,
                        List.of()
                ),

                0
        );
    }

    private interface Action {

        void run() throws IOException;
    }

    // Verify invalid recordings are rejected.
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