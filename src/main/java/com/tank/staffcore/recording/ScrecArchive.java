package com.tank.staffcore.recording;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

public final class ScrecArchive {

    private ScrecArchive() {}

    // ASCII identifier for compressed SCREC version 1.
    private static final int MAGIC = 0x53435A31;

    // 64 KiB streaming buffer.
    private static final int BUFFER = 65536;

    // SHA-256 checksum length.
    private static final int HASH = 32;

    // Maximum compressed file size: 128 MiB.
    private static final long MAX_FILE = 128L << 20;

    // Maximum decompressed recording size: 256 MiB.
    private static final long MAX_RAW = 256L << 20;

    // Export statistics.
    public record Stats(
            long rawBytes,
            long fileBytes
    ) {}

    // Export a compressed recording using live server mappings.
    public static Stats write(
            Path file,
            ClipManager.Saved saved,
            Instant time
    ) throws IOException {

        return write(
                file,
                saved,
                time,
                ServerTerrainWriter::write,
                Deflater.BEST_SPEED,
                MAX_FILE,
                MAX_RAW
        );
    }

    // Internal export method supporting tests and benchmarks.
    static Stats write(
            Path file,
            ClipManager.Saved saved,
            Instant time,
            ScrecFile.TerrainWriter terrain,
            int level,
            long maxFile,
            long maxRaw
    ) throws IOException {

        var digest = sha256();

        var deflater = new Deflater(level);

        boolean created = false;

        try {

            // Prevent accidental overwriting of existing recordings.
            var stream = Files.newOutputStream(
                    file,
                    StandardOpenOption.CREATE_NEW
            );

            created = true;

            try (var disk = new BufferedOutputStream(
                    stream,
                    BUFFER
            )) {

                // Reserve space for the final checksum.
                var packed = new LimitedOutput(
                        disk,
                        maxFile - HASH
                );

                // Calculate a checksum over the compressed archive.
                var hashed = new DigestOutputStream(
                        packed,
                        digest
                );

                // Write the compressed recording identifier.
                new DataOutputStream(hashed)
                        .writeInt(MAGIC);

                // Create the compression stream.
                var zip = new DeflaterOutputStream(
                        hashed,
                        deflater,
                        BUFFER
                );

                // Limit the uncompressed recording size.
                var raw = new LimitedOutput(
                        zip,
                        maxRaw
                );

                var buffered = new BufferedOutputStream(
                        raw,
                        BUFFER
                );

                // Serialize the complete recording directly
                // into the compression stream.
                ScrecFile.write(
                        buffered,
                        saved,
                        time,
                        terrain
                );

                buffered.flush();

                // Finish compression before calculating the checksum.
                zip.finish();

                // Append the SHA-256 checksum.
                disk.write(
                        digest.digest()
                );

                return new Stats(
                        raw.count,
                        packed.count + HASH
                );
            }

        } catch (IOException | RuntimeException | Error ex) {

            // Remove incomplete recordings created by this export.
            if (created) {

                try {

                    Files.deleteIfExists(file);

                } catch (IOException cleanup) {

                    ex.addSuppressed(cleanup);
                }
            }

            throw ex;

        } finally {

            // Release native compression resources.
            deflater.end();
        }
    }

    // Load a compressed recording.
    public static ScrecFile.Replay read(
            Path file
    ) throws IOException {

        return read(
                file,
                MAX_FILE,
                MAX_RAW
        );
    }

    // Internal reader supporting configurable test limits.
    static ScrecFile.Replay read(
            Path file,
            long maxFile,
            long maxRaw
    ) throws IOException {

        try (var disk = new DataInputStream(
                new BufferedInputStream(
                        Files.newInputStream(file),
                        BUFFER
                )
        )) {

            long size = Files.size(file);

            check(
                    size > 4 + HASH
                            && size <= maxFile,
                    "Invalid archive size"
            );

            var digest = sha256();

            // Exclude the stored checksum from the payload.
            var payload = new LimitedInput(
                    disk,
                    size - HASH
            );

            // Calculate the checksum while reading.
            var hashed = new DigestInputStream(
                    payload,
                    digest
            );

            // Verify the compressed recording identifier.
            check(
                    new DataInputStream(hashed).readInt() == MAGIC,
                    "Missing SCZ1"
            );

            var inflater = new Inflater();

            try {

                // Decompress the payload as it is read.
                var zip = new InflaterInputStream(
                        hashed,
                        inflater,
                        BUFFER
                );

                // Prevent excessive decompression.
                var raw = new LimitedInput(
                        zip,
                        maxRaw
                );

                // Restore the complete recording.
                var replay = ScrecFile.read(
                        new BufferedInputStream(
                                raw,
                                BUFFER
                        )
                );

                // Verify complete decompression.
                check(
                        zip.read() == -1
                                && inflater.finished(),
                        "Incomplete or oversized recording"
                );

                // Reject unexpected compressed data.
                check(
                        payload.left == 0
                                && inflater.getRemaining() == 0,
                        "Extra compressed data"
                );

                // Retrieve the stored checksum.
                byte[] expected = new byte[HASH];

                disk.readFully(expected);

                check(
                        disk.read() == -1,
                        "Trailing archive bytes"
                );

                // Verify recording integrity.
                check(
                        MessageDigest.isEqual(
                                expected,
                                digest.digest()
                        ),
                        "Checksum mismatch"
                );

                return replay;

            } finally {

                // Release native decompression resources.
                inflater.end();
            }
        }
    }

    // Create a SHA-256 checksum calculator.
    private static MessageDigest sha256() {

        try {

            return MessageDigest.getInstance(
                    "SHA-256"
            );

        } catch (NoSuchAlgorithmException e) {

            throw new IllegalStateException(e);
        }
    }

    // Output stream enforcing a maximum byte count.
    private static final class LimitedOutput
            extends OutputStream {

        private final OutputStream out;

        private final long limit;

        private long count;

        LimitedOutput(
                OutputStream out,
                long limit
        ) {

            this.out = out;

            this.limit = limit;
        }

        @Override
        public void write(
                int b
        ) throws IOException {

            check(
                    count < limit,
                    "Recording size limit exceeded"
            );

            out.write(b);

            count++;
        }

        @Override
        public void write(
                byte[] bytes,
                int off,
                int len
        ) throws IOException {

            check(
                    len <= limit - count,
                    "Recording size limit exceeded"
            );

            out.write(
                    bytes,
                    off,
                    len
            );

            count += len;
        }
    }

    // Input stream enforcing a maximum byte count.
    private static final class LimitedInput
            extends InputStream {

        private final InputStream in;

        private long left;

        LimitedInput(
                InputStream in,
                long limit
        ) {

            this.in = in;

            left = limit;
        }

        @Override
        public int read() throws IOException {

            if (left <= 0) {

                return -1;
            }

            int b = in.read();

            if (b >= 0) {

                left--;
            }

            return b;
        }

        @Override
        public int read(
                byte[] bytes,
                int off,
                int len
        ) throws IOException {

            if (len == 0) {

                return 0;
            }

            if (left <= 0) {

                return -1;
            }

            int n = in.read(
                    bytes,
                    off,
                    (int) Math.min(
                            len,
                            left
                    )
            );

            if (n > 0) {

                left -= n;
            }

            return n;
        }
    }

    // Shared recording validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}