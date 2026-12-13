package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class ClipCursor {

    private final RecordingClip clip;

    private EntityBaseline entities;
    private CameraFrame camera;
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

    public void seek(Duration offset) {
        long target = checkedTime(offset);

        if (target < offsetNanos) {
            resetState();
        }

        applyThrough(target);

        // Scrubbing consumes effects up to and including the destination.
        nextPlaybackEvent = nextEvent;
    }

    public List<RecordedEntry<RecordingEvent>> advanceTo(Duration offset) {
        long target = checkedTime(offset);

        if (target < offsetNanos) {
            throw new IllegalArgumentException("Use seek to rewind.");
        }

        applyThrough(target);

        var effects = new ArrayList<RecordedEntry<RecordingEvent>>();

        while (nextPlaybackEvent < nextEvent) {
            var entry = clip.events().get(nextPlaybackEvent++);

            if (isEffect(entry.data())) {
                effects.add(entry);
            }
        }

        return List.copyOf(effects);
    }

    private static boolean isEffect(RecordingEvent event) {
        return event instanceof MovementCapture.Animation
                || event instanceof MovementCapture.Swing
                || event instanceof MovementCapture.Hurt
                || event instanceof MovementCapture.Damage
                || event instanceof EffectsCapture.WorldSound
                || event instanceof EffectsCapture.EntitySound
                || event instanceof EffectsCapture.Particles;
    }

    private long checkedTime(Duration offset) {
        if (offset.isNegative() || offset.compareTo(clip.duration()) > 0) {
            throw new IllegalArgumentException("Time outside clip: " + offset);
        }

        return offset.toNanos();
    }

    private void applyThrough(long target) {
        var events = clip.events();

        while (nextEvent < events.size()) {
            var entry = events.get(nextEvent);

            if (entry.timestampNanos() > target) {
                break;
            }

            if (entry.data() instanceof CameraFrame frame) {
                camera = frame;
            } else {
                entities.apply(entry.data());
            }

            nextEvent++;
        }

        offsetNanos = target;
    }

    private void resetState() {
        entities = clip.baseline();
        camera = clip.camera();
        nextEvent = 0;
        offsetNanos = 0;
    }

    public EntityBaseline.State entity(int entityId) {
        return entities.get(entityId);
    }

    public CameraFrame camera() {
        return camera;
    }
}