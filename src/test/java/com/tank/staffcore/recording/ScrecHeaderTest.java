package com.tank.staffcore.recording;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.time.*;
import java.util.*;

public class ScrecHeaderTest {

    public static void main(
            String[] args
    ) throws IOException {

        // Create predictable UUIDs for testing.
        UUID owner = new UUID(1, 2);

        UUID world = new UUID(3, 4);

        // Construct an empty entity baseline.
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

        // Construct a starting camera.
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

        // Construct a simulated recording.
        var clip = new RecordingClip(

                owner,

                100,

                Duration.ofSeconds(2),

                base,

                camera,

                List.of(
                        new RecordedEntry<>(
                                0L,
                                camera
                        )
                ),

                new ChunkView.Snapshot(
                        world,
                        Map.of()
                ),

                2,

                7L
        );

        // Add a simulated TPS measurement.
        var evidence = new EvidenceClip(

                clip,

                List.of(
                        new TpsTimeline.Sample(
                                100,
                                1000000100L,
                                20
                        )
                )
        );

        // Save the evidence using the existing clip manager.
        var saved = new ClipManager().save(evidence);

        // Create a recording header.
        var header = ScrecExport.header(
                saved,
                Instant.ofEpochMilli(1234)
        );

        // Test recording identity.
        check(
                header.clipId().equals(saved.id())
                        && header.observerId().equals(owner)
                        && header.worldId().equals(world),

                "Identity"
        );

        // Test timestamp and duration units.
        check(
                header.durationNanos() == 2000000000L
                        && header.exportedAtMillis() == 1234,

                "Time units"
        );

        // Test recording statistics.
        check(
                header.eventCount() == 1
                        && header.sampleCount() == 1,

                "Counts"
        );

        // Test terrain statistics.
        check(
                header.pendingChunks() == 2
                        && header.sessionMissed() == 7,

                "Terrain"
        );

        // Write the header into memory.
        var bytes = new ByteArrayOutputStream();

        header.write(
                new DataOutputStream(bytes)
        );

        byte[] data = bytes.toByteArray();

        // Verify the exact binary size.
        check(
                data.length == 96,
                "Header length"
        );

        // Verify the signature, version, size and flags.
        check(
                HexFormat.of()
                        .formatHex(data, 0, 16)
                        .equals(
                                "53435245430000000001006000000000"
                        ),

                "Signature and prefix"
        );

        // Verify the duration occupies the correct byte offset.
        check(
                ByteBuffer.wrap(data)
                        .getLong(68) == 2000000000L,

                "Duration offset"
        );

        // Encode and decode the entire header.
        check(
                decode(data).equals(header),
                "Round trip"
        );

        // Create a real temporary recording file.
        var file = Files.createTempFile(
                "staffcore-header-",
                ".screc"
        );

        try {

            // Write the recording header to disk.
            try (var out = new DataOutputStream(
                    Files.newOutputStream(file)
            )) {

                header.write(out);

                // Simulated first byte of the recording body.
                out.writeByte(42);
            }

            // Read the header back from disk.
            try (var in = new DataInputStream(
                    Files.newInputStream(file)
            )) {

                check(
                        ScrecHeader.read(in).equals(header)
                                && in.read() == 42,

                        "File boundary"
                );
            }

        } finally {

            // Always remove the temporary test file.
            Files.deleteIfExists(file);
        }

        // Simulate a future optional header extension.
        byte[] extended = Arrays.copyOf(
                data,
                99
        );

        // Declare a header length of 98 bytes.
        extended[11] = 98;

        // Simulate the first recording body byte.
        extended[98] = 42;

        var in = new DataInputStream(
                new ByteArrayInputStream(extended)
        );

        check(
                ScrecHeader.read(in).equals(header)
                        && in.read() == 42,

                "Optional extension"
        );

        // Reject an incomplete optional extension.
        reject(
                Arrays.copyOf(extended, 97),
                "Truncated extension"
        );

        // Test every possible truncated base header.
        for (int n = 0; n < data.length; n++) {

            try {

                decode(
                        Arrays.copyOf(data, n)
                );

                throw new AssertionError(
                        "Accepted length " + n
                );

            } catch (EOFException expected) {

                // Every incomplete prefix must fail.
            }
        }

        check(
                true,
                "All 96 truncated prefixes rejected"
        );

        // Invalid file signature.
        reject(
                change(data, 0, 0),
                "Bad signature"
        );

        // Unsupported format version.
        reject(
                change(data, 9, 2),
                "Unknown version"
        );

        // Invalid header length.
        reject(
                change(data, 11, 95),
                "Short header"
        );

        // Unsupported recording flags.
        reject(
                change(data, 15, 1),
                "Unknown flags"
        );

        // Invalid hexadecimal clip ID.
        reject(
                change(data, 16, 'Z'),
                "Bad ID"
        );

        // Negative export timestamp.
        reject(
                change(data, 60, 255),
                "Negative export time"
        );

        // Zero recording duration.
        reject(
                ByteBuffer.wrap(data.clone())
                        .putLong(68, 0)
                        .array(),

                "Zero duration"
        );

        // Negative recording event count.
        reject(
                change(data, 76, 255),
                "Negative event count"
        );

        // Negative TPS sample count.
        reject(
                change(data, 80, 255),
                "Negative sample count"
        );

        // Negative pending chunk count.
        reject(
                change(data, 84, 255),
                "Negative pending count"
        );

        // Negative missed chunk count.
        reject(
                change(data, 88, 255),
                "Negative missed count"
        );
    }

    // Decode a binary header from memory.
    private static ScrecHeader decode(
            byte[] data
    ) throws IOException {

        return ScrecHeader.read(

                new DataInputStream(
                        new ByteArrayInputStream(data)
                )
        );
    }

    // Modify a single byte without changing the original.
    private static byte[] change(
            byte[] data,
            int offset,
            int value
    ) {

        byte[] copy = data.clone();

        copy[offset] = (byte) value;

        return copy;
    }

    // Confirm invalid data is rejected.
    private static void reject(
            byte[] data,
            String label
    ) {

        try {

            decode(data);

            throw new AssertionError(label);

        } catch (IOException expected) {

            System.out.println("PASS " + label);
        }
    }

    // Standard assertion helper.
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