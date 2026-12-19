package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.tank.staffcore.recording.PingSample.Reading;
import com.tank.staffcore.recording.TpsTimeline.Sample;

public final class ScrecContext {

    private ScrecContext() {}

    // ASCII identifier for context version 1.
    private static final int CTX1 = 0x43545831;

    // Maximum combined observer and target readings.
    private static final int MAX_READINGS = 120_000;

    // One recorded ping measurement.
    public record Item(
            int index,
            long nanos,
            PingSample data
    ) {}

    // Complete context measurements.
    // TPS times are relative to a decoded clip starting at zero.
    public record Track(

            List<Sample> samples,

            List<Item> items

    ) {

        public Track {

            samples = List.copyOf(samples);

            items = List.copyOf(items);
        }
    }

    // Serialize TPS and ping measurements.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            EvidenceClip evidence
    ) throws IOException {

        var clip = evidence.clip();

        // Verify that the header belongs to this recording.
        check(
                h.observerId().equals(clip.observerId())
                        && h.worldId().equals(clip.terrain().worldId())
                        && Duration.ofNanos(
                                h.durationNanos()
                        ).equals(clip.duration())
                        && h.eventCount() == clip.events().size()
                        && h.sampleCount() == evidence.samples().size()
                        && h.pendingChunks() == clip.pendingChunks()
                        && h.sessionMissed() == clip.missedChunks(),
                "Clip/header mismatch"
        );

        // Extract all recorded ping measurements.
        var items = new ArrayList<Item>();

        int index = 0;

        for (var entry : clip.events()) {

            if (entry.data() instanceof PingSample ping) {

                items.add(
                        new Item(
                                index,
                                entry.timestampNanos(),
                                ping
                        )
                );
            }

            index++;
        }

        counts(
                h,
                h.sampleCount(),
                items.size()
        );

        // Write section identifier.
        out.writeInt(CTX1);

        // Number of TPS measurements.
        out.writeInt(h.sampleCount());

        // Number of ping measurement events.
        out.writeInt(items.size());

        long previousEnd = Long.MIN_VALUE;

        // Serialize server performance history.
        for (var sample : evidence.samples()) {

            long start = relative(
                    sample.start(),
                    clip.startNanos()
            );

            long end = relative(
                    sample.end(),
                    clip.startNanos()
            );

            validate(
                    h,
                    previousEnd,
                    start,
                    end,
                    sample.ticks()
            );

            // Preserve the complete measurement interval.
            out.writeLong(start);

            out.writeLong(end);

            out.writeInt(sample.ticks());

            previousEnd = end;
        }

        int left = MAX_READINGS;

        Item prev = null;

        // Serialize observer and target latency readings.
        for (var item : items) {

            var ping = item.data();

            int n = ping.targets().size();

            order(
                    h,
                    prev,
                    item.index(),
                    item.nanos(),
                    n,
                    left
            );

            left -= n + 1;

            // Original recording event index.
            out.writeInt(item.index());

            // Clip-relative timestamp.
            out.writeLong(item.nanos());

            // Number of tracked players.
            out.writeShort(n);

            var seen = new HashSet<UUID>();

            check(
                    ping.observer().id().equals(h.observerId()),
                    "Wrong observer"
            );

            // Observer reading.
            writeReading(
                    out,
                    ping.observer(),
                    seen
            );

            // Tracked player readings.
            for (var target : ping.targets()) {

                writeReading(
                        out,
                        target,
                        seen
                );
            }

            prev = item;
        }
    }

    // Deserialize the complete context section.
    public static Track read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                in.readInt() == CTX1,
                "Missing CTX1"
        );

        int count = in.readInt();

        int pings = in.readInt();

        counts(
                h,
                count,
                pings
        );

        var samples = new ArrayList<Sample>();

        long previousEnd = Long.MIN_VALUE;

        // Restore TPS measurements.
        for (int i = 0; i < count; i++) {

            long start = in.readLong();

            long end = in.readLong();

            int ticks = in.readInt();

            validate(
                    h,
                    previousEnd,
                    start,
                    end,
                    ticks
            );

            samples.add(
                    new Sample(
                            start,
                            end,
                            ticks
                    )
            );

            previousEnd = end;
        }

        var items = new ArrayList<Item>();

        int left = MAX_READINGS;

        Item prev = null;

        // Restore ping measurements.
        for (int i = 0; i < pings; i++) {

            int index = in.readInt();

            long nanos = in.readLong();

            int n = in.readUnsignedShort();

            order(
                    h,
                    prev,
                    index,
                    nanos,
                    n,
                    left
            );

            left -= n + 1;

            var seen = new HashSet<UUID>();

            // Restore the observer reading.
            var observer = readReading(
                    in,
                    seen
            );

            check(
                    observer.id().equals(h.observerId()),
                    "Wrong observer"
            );

            var targets = new ArrayList<Reading>(n);

            // Restore all tracked player readings.
            for (int j = 0; j < n; j++) {

                targets.add(
                        readReading(
                                in,
                                seen
                        )
                );
            }

            prev = new Item(

                    index,

                    nanos,

                    new PingSample(
                            observer,
                            targets
                    )
            );

            items.add(prev);
        }

        return new Track(
                samples,
                items
        );
    }

    // Serialize an individual player's latency measurement.
    private static void writeReading(
            DataOutput out,
            Reading r,
            Set<UUID> seen
    ) throws IOException {

        check(
                r.id() != null && seen.add(r.id()),
                "Invalid or duplicate player"
        );

        check(
                r.name() != null
                        && !r.name().isBlank()
                        && r.name().length() <= 128,
                "Invalid player name"
        );

        byte[] bytes = r.name().getBytes(
                StandardCharsets.UTF_8
        );

        check(
                bytes.length <= 128
                        && r.name().equals(
                                new String(
                                        bytes,
                                        StandardCharsets.UTF_8
                                )
                        ),
                "Invalid UTF-8 name"
        );

        // Player UUID.
        out.writeLong(
                r.id().getMostSignificantBits()
        );

        out.writeLong(
                r.id().getLeastSignificantBits()
        );

        // Preserve zero and unavailable ping values.
        out.writeInt(r.ms());

        // Player name.
        out.writeByte(bytes.length);

        out.write(bytes);
    }

    // Deserialize an individual player's latency measurement.
    private static Reading readReading(
            DataInput in,
            Set<UUID> seen
    ) throws IOException {

        var id = new UUID(
                in.readLong(),
                in.readLong()
        );

        check(
                seen.add(id),
                "Duplicate player"
        );

        int ms = in.readInt();

        int n = in.readUnsignedByte();

        check(
                n > 0 && n <= 128,
                "Invalid name length"
        );

        byte[] bytes = new byte[n];

        in.readFully(bytes);

        String name = new String(
                bytes,
                StandardCharsets.UTF_8
        );

        check(
                !name.isBlank()
                        && Arrays.equals(
                                bytes,
                                name.getBytes(
                                        StandardCharsets.UTF_8
                                )
                        ),
                "Invalid UTF-8 name"
        );

        return new Reading(
                id,
                name,
                ms
        );
    }

    // Convert absolute server timing into relative timing.
    private static long relative(
            long value,
            long origin
    ) throws IOException {

        try {

            return Math.subtractExact(
                    value,
                    origin
            );

        } catch (ArithmeticException ex) {

            throw new IOException(
                    "Time overflow",
                    ex
            );
        }
    }

    // Validate overlapping TPS measurements.
    private static void validate(
            ScrecHeader h,
            long previousEnd,
            long start,
            long end,
            int ticks
    ) throws IOException {

        check(
                start >= previousEnd
                        && end > 0
                        && start < h.durationNanos()
                        && relative(end, start) > 0
                        && ticks > 0,
                "Invalid TPS sample"
        );
    }

    // Validate section measurement counts.
    private static void counts(
            ScrecHeader h,
            int samples,
            int pings
    ) throws IOException {

        check(
                samples == h.sampleCount()
                        && samples <= 120_000,
                "Invalid TPS count"
        );

        check(
                pings >= 0
                        && pings <= h.eventCount()
                        && h.eventCount() <= 120_000,
                "Invalid ping count"
        );
    }

    // Validate event ordering and reading limits.
    private static void order(
            ScrecHeader h,
            Item prev,
            int index,
            long nanos,
            int n,
            int left
    ) throws IOException {

        check(
                index >= 0 && index < h.eventCount(),
                "Invalid ping index"
        );

        check(
                nanos >= 0 && nanos <= h.durationNanos(),
                "Invalid ping time"
        );

        check(
                prev == null
                        || (index > prev.index()
                        && nanos >= prev.nanos()),
                "Ping order"
        );

        check(
                n <= 4096 && n < left,
                "Too many readings"
        );
    }

    // Shared binary validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}