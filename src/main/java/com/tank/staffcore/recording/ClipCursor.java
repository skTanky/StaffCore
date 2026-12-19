package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ClipCursor {

    private final RecordingClip clip;

    private EntityBaseline entities;

    private CameraFrame camera;

    private TerrainBaseline terrain;

    private ChunkView.Snapshot cachedTerrain;

    private int nextEvent;

    private int nextPlaybackEvent;

    private long offsetNanos;

    public ClipCursor(RecordingClip clip) {

        this.clip = Objects.requireNonNull(clip);

        resetState();

        applyThrough(0);

        // An effect at time zero belongs to the first playback batch.
        nextPlaybackEvent = 0;
    }

    // Jump to a particular timestamp.
    public void seek(Duration offset) {

        long target = checkedTime(offset);

        // Rebuild from the beginning when rewinding.
        if (target < offsetNanos) {

            resetState();
        }

        applyThrough(target);

        // Scrubbing consumes effects up to and including
        // the destination.
        nextPlaybackEvent = nextEvent;
    }

    // Advance playback and collect newly occurring effects.
    public List<RecordedEntry<RecordingEvent>> advanceTo(
            Duration offset
    ) {

        long target = checkedTime(offset);

        if (target < offsetNanos) {

            throw new IllegalArgumentException(
                    "Use seek to rewind."
            );
        }

        applyThrough(target);

        var effects =
                new ArrayList<RecordedEntry<RecordingEvent>>();

        while (nextPlaybackEvent < nextEvent) {

            var entry = clip.events().get(
                    nextPlaybackEvent++
            );

            if (isEffect(entry.data())) {

                effects.add(entry);
            }
        }

        return List.copyOf(effects);
    }

    // Identify events that should only play once.
    private static boolean isEffect(
            RecordingEvent event
    ) {

        return event instanceof MovementCapture.Animation
                || event instanceof MovementCapture.Swing
                || event instanceof MovementCapture.Hurt
                || event instanceof MovementCapture.Damage
                || event instanceof EffectsCapture.WorldSound
                || event instanceof EffectsCapture.EntitySound
                || event instanceof EffectsCapture.Particles;
    }

    // Prevent playback outside the clip duration.
    private long checkedTime(Duration offset) {

        if (offset.isNegative()
                || offset.compareTo(clip.duration()) > 0) {

            throw new IllegalArgumentException(
                    "Time outside clip: " + offset
            );
        }

        return offset.toNanos();
    }

    // Apply all outstanding events through the requested time.
    private void applyThrough(long target) {

        var events = clip.events();

        while (nextEvent < events.size()) {

            var entry = events.get(nextEvent);

            if (entry.timestampNanos() > target) {

                break;
            }

            // Update the observer's camera.
            if (entry.data() instanceof CameraFrame frame) {

                camera = frame;

            // Update recorded terrain.
            } else if (entry.data() instanceof TerrainBaseline.Load
                    || entry.data() instanceof TerrainBaseline.Unload
                    || entry.data() instanceof ChunkView.Change
                    || entry.data() instanceof BlockBatch) {

                // Create mutable terrain only when needed.
                if (terrain == null) {

                    terrain = new TerrainBaseline(
                            clip.terrain()
                    );
                }

                terrain.apply(
                        entry.data()
                );

                // The previous snapshot is now outdated.
                cachedTerrain = null;

            } else {

                // Apply entity movement, equipment,
                // metadata and lifecycle changes.
                entities.apply(
                        entry.data()
                );
            }

            nextEvent++;
        }

        offsetNanos = target;
    }

    // Restore the original clip state.
    private void resetState() {

        entities = clip.baseline();

        camera = clip.camera();

        terrain = null;

        cachedTerrain = clip.terrain();

        nextEvent = 0;

        offsetNanos = 0;
    }

    // Retrieve the terrain at the current playback position.
    public ChunkView.Snapshot terrain() {

        if (cachedTerrain == null) {

            cachedTerrain = terrain.snapshot();
        }

        return cachedTerrain;
    }

    // Retrieve an entity at the current playback position.
    public EntityBaseline.State entity(int entityId) {

        return entities.get(entityId);
    }

    // Retrieve the current observer camera.
    public CameraFrame camera() {

        return camera;
    }
}