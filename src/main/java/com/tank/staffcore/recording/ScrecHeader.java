package com.tank.staffcore.recording;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

public record ScrecHeader(

    String clipId,

    UUID observerId,

    UUID worldId,

    long exportedAtMillis,

    long durationNanos,

    int eventCount,

    int sampleCount,

    int pendingChunks,

    long sessionMissed
) {

    // ASCII "SCREC" + 3 zero bytes
    // to identify a recording file from the plugin
    private static final long MAGIC =
            0x5343524543000000L;

    // currently binary format version
    public static final int VERSION = 1;

    // base header size in bytes
    public static final int SIZE = 96;

    public ScrecHeader {

        // require a valid clip ID
        if (clipId == null
                || !clipId.matches("CLIP-[0-9A-F]{12}")) {
                
            throw new IllegalArgumentException(
                    "Invalid clip ID"
            );
        }

        // require an observer and world
        if (observerId == null
                || worldId == null) {

            throw new IllegalArgumentException(
                    "Missing observer or world"
            );
        }

        // reject invalid timestamps and durations
        if (exportedAtMillis < 0
                || durationNanos <= 0) {

            throw new IllegalArgumentException(
                    "Invalid time or duration"
            );
        }

        // reject negative recording statistics
        if (eventCount < 0
                || sampleCount < 0
                || pendingChunks < 0
                || sessionMissed < 0) {

            throw new IllegalArgumentException(
                    "Negative recording count"
            );
        }
    }

    // write the header in binary format
    // caller owns the stream so additional recording sections can be written immediately afterwards
    public void write(DataOutput out) throws IOException {

        // file identification
        out.writeLong(MAGIC);

        // format version
        out.writeShort(VERSION);

        // header length
        out.writeShort(SIZE);

        // reserved flags
        out.writeInt(0);

        // store only the twelve-character clip token
        // 'CLIP-' reconstructed when reading
        out.writeBytes(
                clipId.substring(5)
        );

        // recording identity
        writeId(out, observerId);

        writeId(out, worldId);

        // export time and recording duration
        out.writeLong(exportedAtMillis);

        out.writeLong(durationNanos);

        // recording statistics
        out.writeInt(eventCount);

        out.writeInt(sampleCount);

        // terrain diagnostics
        out.writeInt(pendingChunks);

        out.writeLong(sessionMissed);
    }

    // read and validate a binary recording header
    public static ScrecHeader read(
            DataInput in
    ) throws IOException {

        // ensure this is a StaffCore recording
        if (in.readLong() != MAGIC) {

            throw new IOException(
                    "Invalid SCREC signature"
            );
        }

        // check format compatibility
        int version = in.readUnsignedShort();

        if (version != VERSION) {

            throw new IOException(
                    "Unsupported SCREC version " + version
            );
        }

        // read the declared header length
        int size = in.readUnsignedShort();

        if (size < SIZE) {

            throw new IOException(
                    "Short SCREC header"
            );
        }

        // version 1 currently supports no flags
        if (in.readInt() != 0) {

            throw new IOException(
                    "Unsupported SCREC flags"
            );
        }

        // read the twelve-byte clip ID token
        byte[] token = new byte[12];

        in.readFully(token);

        String id = "CLIP-" + new String(
                token,
                StandardCharsets.US_ASCII
        );

        try {

            // reconstruct the complete header
            var header = new ScrecHeader(

                    id,

                    readId(in),

                    readId(in),

                    in.readLong(),

                    in.readLong(),

                    in.readInt(),

                    in.readInt(),

                    in.readInt(),

                    in.readLong()
            );

            // future v1 files may contain additional optional header fields
            // consume them ebfore reading the recording body
            if (size > SIZE) {

                in.readFully(
                        new byte[size - SIZE]
                );
            }

            return header;

        } catch (IllegalArgumentException ex) {

            throw new IOException(
                    "Invalid SCREC header: "
                            + ex.getMessage(),
                    ex
            );
        }
    }

    // store a uuid using exactly sixteen bytes
    private static void writeId(
            DataOutput out,
            UUID id
    ) throws IOException {

        out.writeLong(
                id.getMostSignificantBits()
        );

        out.writeLong(
                id.getLeastSignificantBits()
        );
    }

    // reconstruct a uuid from sixteen bytes
    private static UUID readId(
            DataInput in
    ) throws IOException {

        return new UUID(
                in.readLong(),
                in.readLong()
        );
    }
}