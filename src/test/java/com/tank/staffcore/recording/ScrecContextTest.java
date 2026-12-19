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
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.CameraInputCapture.Confirmation;
import com.tank.staffcore.recording.CameraInputCapture.Correction;
import com.tank.staffcore.recording.CameraInputCapture.Feet;
import com.tank.staffcore.recording.CameraInputCapture.Look;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.PingSample.Reading;
import com.tank.staffcore.recording.TpsTimeline.Sample;

public class ScrecContextTest {

    private static final UUID W = UUID.randomUUID();

    private static final UUID STAFF = UUID.randomUUID();

    private static final UUID TARGET = UUID.randomUUID();

    private static final long MS = 1_000_000L;

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            STAFF,

            W,

            100,

            2000 * MS,

            7,

            3,

            2,

            3
    );

    public static void main(
            String[] args
    ) throws IOException {

        var cam = new CameraFrame(
                W,
                0, 65, 0,
                0, 0,
                "STANDING",
                false,
                null
        );

        var look = new Look(
                90,
                0
        );

        // Simulate a recording with latency spikes,
        // camera gaps and a teleport correction.
        var events = List.of(

                at(0, ping(0, 40)),

                at(500, cam),

                at(500, ping(115, 220)),

                at(600, new Correction(
                        7,
                        new Vec(1, 64, 2),
                        new Vec(0, 0, 0),
                        look,
                        0
                )),

                at(608, new Confirmation(
                        7,
                        new Feet(1, 64, 2),
                        look
                )),

                // Target ping temporarily unavailable.
                at(1000, ping(10, -1)),

                // Target leaves the observer's view.
                at(2000, new PingSample(
                        new Reading(
                                STAFF,
                                "skTank",
                                12
                        ),
                        List.of()
                ))
        );

        // Simulate three TPS measurements.
        var samples = List.of(

                // Partially overlaps recording start.
                new Sample(
                        9500 * MS,
                        10500 * MS,
                        20
                ),

                // One second at 15 TPS.
                new Sample(
                        10500 * MS,
                        11500 * MS,
                        15
                ),

                // Partially overlaps recording end.
                new Sample(
                        11500 * MS,
                        12500 * MS,
                        20
                )
        );

        var original = evidence(
                10000 * MS,
                cam,
                events,
                samples
        );

        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        // Write recording header.
        H.write(out);

        // Camera corrections are already serialized here.
        ScrecCamera.write(
                out,
                H,
                ScrecCamera.extract(
                        original.clip()
                )
        );

        // Remember where the context section begins.
        int offset = bytes.size();

        // Write TPS and ping information.
        ScrecContext.write(
                out,
                H,
                original
        );

        // Simulate another section following context.
        out.writeInt(123456);

        // Deserialize the entire test recording.
        var in = input(
                bytes.toByteArray()
        );

        var h = ScrecHeader.read(in);

        var camera = ScrecCamera.read(
                in,
                h
        );

        var track = ScrecContext.read(
                in,
                h
        );

        check(
                in.readInt() == 123456
                        && in.read() == -1,
                "Next section untouched"
        );

        check(
                track.samples().size() == 3,
                "TPS count"
        );

        // Preserve measurement overlap at the beginning.
        check(
                track.samples().getFirst().start()
                        == -500 * MS,
                "Start overlap"
        );

        // Preserve measurement overlap at the end.
        check(
                track.samples().getLast().end()
                        == 2500 * MS,
                "End overlap"
        );

        // Verify that partial overlap did not distort TPS.
        check(
                track.samples().getFirst().tps() == 20,
                "Full measurement duration"
        );

        check(
                track.items().size() == 4,
                "Ping count"
        );

        check(
                track.items().get(1).index() == 2,
                "Original event gap"
        );

        // Local connections can legitimately report zero ping.
        check(
                track.items().getFirst()
                        .data()
                        .ping(STAFF)
                        .orElseThrow() == 0,
                "Zero ping"
        );

        // Unknown ping must remain unavailable.
        check(
                track.items().get(2)
                        .data()
                        .ping(TARGET)
                        .isEmpty(),
                "Unknown ping"
        );

        check(
                track.items().getLast()
                        .data()
                        .targets()
                        .isEmpty(),
                "Target left view"
        );

        // Merge the independently decoded event sections.
        var merged = new ArrayList<RecordedEntry<RecordingEvent>>(
                Collections.nCopies(
                        h.eventCount(),
                        null
                )
        );

        for (var e : camera.items()) {

            merged.set(
                    e.index(),
                    new RecordedEntry<>(
                            e.nanos(),
                            e.data()
                    )
            );
        }

        for (var e : track.items()) {

            merged.set(
                    e.index(),
                    new RecordedEntry<>(
                            e.nanos(),
                            e.data()
                    )
            );
        }

        check(
                merged.equals(events),
                "Exact camera and ping order"
        );

        // Reconstruct evidence using relative time zero.
        var restored = evidence(
                0,
                camera.start(),
                merged,
                track.samples()
        );

        // General timeline must match the original.
        check(
                restored.context().equals(
                        original.context()
                ),
                "General report"
        );

        var report = restored.context(TARGET);

        // Suspect-specific timeline must also match.
        check(
                report.equals(
                        original.context(TARGET)
                ),
                "Suspect report"
        );

        check(
                report.tpsCoveredNanos()
                        == H.durationNanos(),
                "Clipped TPS coverage"
        );

        check(
                report.observerReadings() == 4
                        && report.targetReadings() == 2,
                "Reading totals"
        );

        check(
                report.pendingChunks() == 2
                        && report.missedChunks() == 3,
                "Terrain diagnostics"
        );

        // Verify the correction confirmation delay.
        check(
                report.entries().stream().anyMatch(
                        e -> e.text().contains("8.0ms")
                ),
                "Confirmation"
        );

        // Multiple context notes can share a timestamp.
        check(
                report.entries().stream()
                        .filter(
                                e -> e.time() == 500 * MS
                        )
                        .count() >= 3,
                "Simultaneous TPS and ping notes"
        );

        // Untracked players must not receive invented readings.
        check(
                restored.context(
                        UUID.randomUUID()
                ).targetReadings() == 0,
                "Untracked suspect"
        );

        // Extract only the serialized context section.
        byte[] data = Arrays.copyOfRange(
                bytes.toByteArray(),
                offset,
                bytes.size() - 4
        );

        // Corrupt the section identifier.
        reject(
                put(data, 0, 0),
                "Bad marker"
        );

        // Incorrect number of TPS measurements.
        reject(
                put(data, 4, 2),
                "Wrong TPS count"
        );

        // Excessive ping event count.
        reject(
                put(data, 8, 8),
                "Excess ping count"
        );

        // TPS measurements require positive tick counts.
        reject(
                put(data, 28, 0),
                "Zero ticks"
        );

        // Force two TPS measurements to overlap.
        reject(
                ByteBuffer.wrap(data.clone())
                        .putLong(32, 0)
                        .array(),
                "Overlapping TPS"
        );

        // The first ping follows a 12-byte section header
        // and three 20-byte TPS measurements.
        reject(
                put(data, 72, -1),
                "Negative index"
        );

        reject(
                put(data, 76, -1),
                "Negative timestamp"
        );

        reject(
                ByteBuffer.wrap(data.clone())
                        .putShort(84, (short) 4097)
                        .array(),
                "Excess targets"
        );

        // Corrupt the observer UUID.
        byte[] wrong = data.clone();

        wrong[86] ^= 1;

        reject(
                wrong,
                "Wrong observer"
        );

        // Give the target the observer's UUID.
        byte[] duplicate = data.clone();

        System.arraycopy(
                data,
                86,
                duplicate,
                113,
                16
        );

        reject(
                duplicate,
                "Duplicate player"
        );

        // Remove the final byte.
        reject(
                Arrays.copyOf(
                        data,
                        data.length - 1
                ),
                "Truncated context"
        );
    }

    // Construct a complete evidence clip.
    private static EvidenceClip evidence(
            long start,
            CameraFrame cam,
            List<RecordedEntry<RecordingEvent>> events,
            List<Sample> samples
    ) {

        var base = new EntityBaseline(
                new PlayerSnapshot(W, List.of()),
                new EntitySnapshot(W, List.of())
        );

        var clip = new RecordingClip(

                STAFF,

                start,

                Duration.ofSeconds(2),

                base,

                cam,

                events,

                new ChunkView.Snapshot(
                        W,
                        Map.of()
                ),

                2,

                3
        );

        return new EvidenceClip(
                clip,
                samples
        );
    }

    // Generate a simulated ping measurement.
    private static PingSample ping(
            int staff,
            int target
    ) {

        return new PingSample(

                new Reading(
                        STAFF,
                        "skTank",
                        staff
                ),

                List.of(
                        new Reading(
                                TARGET,
                                "Pringles_2004",
                                target
                        )
                )
        );
    }

    // Generate a timestamped recording event.
    private static RecordedEntry<RecordingEvent> at(
            long ms,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                ms * MS,
                event
        );
    }

    // Create a binary input stream.
    private static DataInputStream input(
            byte[] data
    ) {

        return new DataInputStream(
                new ByteArrayInputStream(data)
        );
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

    // Verify malformed context data is rejected.
    private static void reject(
            byte[] data,
            String label
    ) {

        try {

            ScrecContext.read(
                    input(data),
                    H
            );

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