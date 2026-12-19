package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record RecordingClip(

        UUID observerId,

        long startNanos,

        Duration duration,

        EntityBaseline baseline,

        CameraFrame camera,

        List<RecordedEntry<RecordingEvent>> events,

        ChunkView.Snapshot terrain,

        int pendingChunks,

        long missedChunks

) {

    public RecordingClip {

        if (!baseline.worldId().equals(terrain.worldId())) {

            throw new IllegalArgumentException(
                    "Terrain world mismatch"
            );
        }

        baseline = baseline.copy();

        events = List.copyOf(events);
    }

    // Maintain compatibility with existing movement tracks
    // and tests that create entity-only clips.
    public RecordingClip(
            UUID observerId,
            long startNanos,
            Duration duration,
            EntityBaseline baseline,
            CameraFrame camera,
            List<RecordedEntry<RecordingEvent>> events
    ) {

        this(
                observerId,
                startNanos,
                duration,
                baseline,
                camera,
                events,

                new ChunkView.Snapshot(
                        baseline.worldId(),
                        Map.of()
                ),

                0,
                0
        );
    }

    // Prevent external modifications to the entity baseline.
    @Override
    public EntityBaseline baseline() {

        return baseline.copy();
    }

    // Reconstruct terrain at a requested clip timestamp.
    public ChunkView.Snapshot terrainAt(Duration offset) {

        if (offset.isNegative()
                || offset.compareTo(duration) > 0) {

            throw new IllegalArgumentException(
                    "Time outside clip: " + offset
            );
        }

        return TerrainBaseline.at(
                terrain,
                events,
                offset.toNanos()
        );
    }

    // Extract a clip from a recording window.
    public static RecordingClip from(
            RecordingSession.Window window,
            Duration length
    ) {

        if (length.isZero() || length.isNegative()) {

            throw new IllegalArgumentException(
                    "Clip length must be positive."
            );
        }

        if (length.compareTo(window.available()) > 0) {

            throw new IllegalArgumentException(
                    "Available history: " + window.available()
            );
        }

        long start = window.endNanos() - length.toNanos();

        // Begin with the state preceding the recording window.
        var state = window.baseline().copy();

        var terrain = new TerrainBaseline(
                window.terrain()
        );

        var camera = window.previousCamera();

        var events =
                new ArrayList<RecordedEntry<RecordingEvent>>();

        for (var entry : window.events()) {

            var event = entry.data();

            // Initial snapshots are already represented
            // by the entity baseline.
            if (event instanceof PlayerSnapshot
                    || event instanceof EntitySnapshot) {

                continue;
            }

            long offset = entry.timestampNanos() - start;

            // Reconstruct everything that happened before
            // the requested clip began.
            if (offset < 0) {

                if (event instanceof CameraFrame frame) {

                    camera = frame;

                } else if (event instanceof TerrainBaseline.Load
                        || event instanceof TerrainBaseline.Unload
                        || event instanceof ChunkView.Change
                        || event instanceof BlockBatch) {

                    terrain.apply(event);

                } else {

                    state.apply(event);
                }

                continue;
            }

            // Use a camera frame at time zero if no earlier
            // camera frame is available.
            if (offset == 0
                    && camera == null
                    && event instanceof CameraFrame frame) {

                camera = frame;

                continue;
            }

            // Preserve events inside the clip using
            // timestamps relative to its beginning.
            events.add(
                    new RecordedEntry<>(
                            offset,
                            event
                    )
            );
        }

        if (camera == null
                || !camera.worldId().equals(state.worldId())) {

            throw new IllegalStateException(
                    "No matching camera at clip start."
            );
        }

        // Produce an independent recording clip.
        return new RecordingClip(
                window.observerId(),
                start,
                length,
                state,
                camera,
                events,
                terrain.snapshot(),
                window.pendingChunks(),
                window.missedChunks()
        );
    }
}