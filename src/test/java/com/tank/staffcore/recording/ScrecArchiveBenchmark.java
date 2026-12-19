package com.tank.staffcore.recording;

import java.nio.file.Files;
import java.util.Locale;

import static com.tank.staffcore.recording.ScrecArchiveTest.LIMIT;
import static com.tank.staffcore.recording.ScrecArchiveTest.TERRAIN;
import static com.tank.staffcore.recording.ScrecArchiveTest.TIME;
import static com.tank.staffcore.recording.ScrecArchiveTest.fixture;

public class ScrecArchiveBenchmark {

    public static void main(
            String[] args
    ) throws Exception {

        // Simulate a large two-minute recording.
        var saved = fixture(
                473,
                120_000
        );

        // Create an isolated temporary benchmark directory.
        var dir = Files.createTempDirectory(
                "staffcore-bench-"
        );

        var path = dir.resolve(
                "bench.screc"
        );

        try {

            // Run zero allows the JVM to warm up.
            for (int run = 0; run <= 3; run++) {

                // Compare fast and standard compression.
                for (int level : new int[]{1, 6}) {

                    long start = System.nanoTime();

                    // Serialize and compress.
                    var stats = ScrecArchive.write(

                            path,

                            saved,

                            TIME,

                            TERRAIN,

                            level,

                            LIMIT,

                            LIMIT
                    );

                    long written = System.nanoTime();

                    // Decompress and reconstruct.
                    var replay = ScrecArchive.read(path);

                    long read = System.nanoTime();

                    // Confirm movement events survived compression.
                    if (!replay.evidence()
                            .clip()
                            .events()
                            .equals(
                                    saved.evidence()
                                            .clip()
                                            .events()
                            )) {

                        throw new AssertionError(
                                "Event mismatch"
                        );
                    }

                    // Display benchmark results.
                    System.out.printf(

                            Locale.ROOT,

                            "Run %d level %d | %.2f -> %.2f MiB | saved %.1f%% | write %.1f ms | read %.1f ms%n",

                            run,

                            level,

                            stats.rawBytes() / 1048576.0,

                            stats.fileBytes() / 1048576.0,

                            100.0 * (
                                    1.0
                                            - (double) stats.fileBytes()
                                            / stats.rawBytes()
                            ),

                            (written - start) / 1e6,

                            (read - written) / 1e6
                    );

                    // Remove the completed benchmark recording.
                    Files.delete(path);
                }
            }

        } finally {

            // Clean up even if the benchmark fails.
            Files.deleteIfExists(path);

            Files.deleteIfExists(dir);
        }
    }
}