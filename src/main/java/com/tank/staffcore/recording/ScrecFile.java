package com.tank.staffcore.recording;

import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Animation;
import com.tank.staffcore.recording.MovementCapture.Damage;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Velocity;

public final class ScrecFile {
    
    private ScrecFile() {}

    public record Replay(

            ScrecHeader header,

            EvidenceClip evidence,

            int protocol,

            Map<Integer, String> states
    ) {

        public Replay {

            states = Map.copyOf(states);
        }
    }

    // allows terrain serialization to be tested indep. from a running server
    @FunctionalInterface
    interface TerrainWriter {

        void write(
                DataOutput out,
                ScrecHeader h,
                RecordingClip clip
        ) throws IOException;
    }

    // export complete recording using live server mappings. caller owns the stream and should discord incomplete if serialization fails
    public static void write(
            OutputStream output,
            ClipManager.Saved saved,
            Instant exportedAt
    ) throws IOException {

        write(
                output,
                saved,
                exportedAt,
                ServerTerrainWriter::write
        );
    }

    // internal serialization method supporting test mappings
    static void write(
            OutputStream output,
            ClipManager.Saved saved,
            Instant exportedAt,
            TerrainWriter terrain
    ) throws IOException {

        var evidence = saved.evidence();

        var clip = evidence.clip();

        // generate shared recording header
        var h = ScrecExport.header(
                saved,
                exportedAt
        );

        limits(h);

        long previous = 0;

        int index = 0;

        // verify every event can be serialized n prevent silently losing recording information
        for (var entry : clip.events()) {

            var event = entry.data();

            if (!supported(event)) {

                throw new IOException(
                        "Unsupported event "
                                + index
                                + ": "
                                + (event == null
                                ? "null"
                                : event.getClass().getName())
                );
            }

            long time = entry.timestampNanos();

            check(
                    time >= previous
                            && time <= h.durationNanos(),
                    "Invalid time at " + index
            );

            previous = time;

            index++;
        }

        var out = new DataOutputStream(output);

        // 1. recording header
        h.write(out);

        // 2. observer camera and movement inputs
        ScrecCamera.write(
                out,
                h,
                ScrecCamera.extract(clip)
        );

        // 3. entity reconstruction data
        ScrecEntities.write(
                out,
                h,
                clip
        );

        // 4. terrain and block-state dictionary
        terrain.write(
                out,
                h,
                clip
        );

        // 5. TPS and ping measurements
        ScrecContext.write(
                out,
                h,
                evidence
        );

        // 6. animations, sounds n particles
        ScrecEffects.write(
                out,
                h,
                ScrecEffects.extract(clip)
        );

        // flush the completed recording
        out.flush();
    }

    // read exactly one complete uncompressed recording
    public static Replay read(
            InputStream input
    ) throws IOException {

        var in = new DataInputStream(input);

        // read shared recording header
        var h = ScrecHeader.read(in);

        limits(h);

        // restore each recording component
        var camera = ScrecCamera.read(
                in,
                h
        );

        var entities = ScrecEntities.read(
                in,
                h
        );

        var mapped = ScrecMappedTerrain.read(
                in,
                h
        );

        var context = ScrecContext.read(
                in,
                h
        );

        var effects = ScrecEffects.read(
                in,
                h
        );

        // reject unexpected data after the recording
        check(
                in.read() == -1,
                "Trailing recording data"
        );

        // reserve every original event pos
        var events = new ArrayList<RecordedEntry<RecordingEvent>>(
                Collections.nCopies(
                        h.eventCount(),
                        null
                )
        );

        // restore camera events
        for (var e : camera.items()) {

            put(
                    events,
                    e.index(),
                    e.nanos(),
                    e.data()
            );
        }

        // restore entity events
        for (var e : entities.items()) {

            put(
                    events,
                    e.index(),
                    e.nanos(),
                    e.data()
            );
        }

        // restore terrain events
        for (var e : mapped.terrain().items()) {

            put(
                    events,
                    e.index(),
                    e.nanos(),
                    e.data()
            );
        }

        // restore ping measurements
        for (var e : context.items()) {

            put(
                    events,
                    e.index(),
                    e.nanos(),
                    e.data()
            );
        }

        // restore playback effects
        for (var e : effects) {

            put(
                    events,
                    e.index(),
                    e.nanos(),
                    e.data()
            );
        }

        long previous = 0;

        // verify the complete reconstructed timeline
        for (int i = 0; i < events.size(); i++) {

            var entry = events.get(i);

            if (entry == null) {

                throw new IOException(
                        "Missing event " + i
                );
            }

            long time = entry.timestampNanos();

            if (time < previous
                    || time > h.durationNanos()) {

                throw new IOException(
                        "Invalid time at " + i
                );
            }

            previous = time;
        }

        // all timestamps now use a relative origin of zero
        var clip = new RecordingClip(

                h.observerId(),

                0L,

                Duration.ofNanos(
                        h.durationNanos()
                ),

                entities.baseline(),

                camera.start(),

                events,

                mapped.terrain().start(),

                h.pendingChunks(),

                h.sessionMissed()
        );

        // Reconstruct the complete evidence recording.
        return new Replay(

                h,

                new EvidenceClip(
                        clip,
                        context.samples()
                ),

                mapped.protocol(),

                mapped.states()
        );
    }

    // Place an event into its original recording position.
    private static void put(
            List<RecordedEntry<RecordingEvent>> events,
            int index,
            long nanos,
            RecordingEvent data
    ) throws IOException {

        if (index < 0
                || index >= events.size()
                || events.get(index) != null) {

            throw new IOException(
                    "Invalid or duplicate event " + index
            );
        }

        events.set(
                index,
                new RecordedEntry<>(
                        nanos,
                        data
                )
        );
    }

    // Every supported recording event must have
    // a corresponding binary serializer.
    private static boolean supported(
            RecordingEvent e
    ) {

        return e instanceof CameraFrame

                || e instanceof CameraInputCapture.Input
                || e instanceof CameraInputCapture.Correction
                || e instanceof CameraInputCapture.Confirmation
                || e instanceof CameraInputCapture.Rotation

                || e instanceof Move
                || e instanceof MoveAndTurn
                || e instanceof Turn
                || e instanceof HeadTurn
                || e instanceof Velocity
                || e instanceof Teleport
                || e instanceof PositionSync

                || e instanceof Spawn
                || e instanceof Remove
                || e instanceof Passengers

                || e instanceof AppearanceCapture.EquipmentChange
                || e instanceof AppearanceCapture.MetadataChange

                || e instanceof TerrainBaseline.Load
                || e instanceof TerrainBaseline.Unload
                || e instanceof ChunkView.Change
                || e instanceof BlockBatch

                || e instanceof PingSample

                || e instanceof Animation
                || e instanceof Swing
                || e instanceof Hurt
                || e instanceof Damage

                || e instanceof EffectsCapture.WorldSound
                || e instanceof EffectsCapture.EntitySound
                || e instanceof EffectsCapture.Particles;
    }

    // Prevent excessive recording allocations.
    private static void limits(
            ScrecHeader h
    ) throws IOException {

        check(
                h.eventCount() <= 120_000
                        && h.sampleCount() <= 120_000,
                "Recording too large"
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