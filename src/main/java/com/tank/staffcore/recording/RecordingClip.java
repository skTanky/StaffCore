package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public record RecordingClip(
        UUID observerId,
        long startNanos,
        Duration duration,
        EntityBaseline baseline,
        CameraFrame camera,
        List<RecordedEntry<RecordingEvent>> events
) {
    public RecordingClip {
        baseline = baseline.copy();
        events = List.copyOf(events);
    }

    @Override
    public EntityBaseline baseline() {
        return baseline.copy();
    }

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

        var state = window.baseline().copy();
        var camera = window.previousCamera();
        var events = new ArrayList<RecordedEntry<RecordingEvent>>();

        for (var entry : window.events()) {
            var event = entry.data();

            if (event instanceof PlayerSnapshot
                    || event instanceof EntitySnapshot) {
                continue;
            }

            long offset = entry.timestampNanos() - start;

            if (offset < 0) {
                if (event instanceof CameraFrame frame) {
                    camera = frame;
                } else {
                    state.apply(event);
                }
                continue;
            }

            if (offset == 0
                    && camera == null
                    && event instanceof CameraFrame frame) {
                camera = frame;
                continue; // This frame already supplies the starting camera.
            }

            events.add(new RecordedEntry<>(offset, event));
        }

        if (camera == null || !camera.worldId().equals(state.worldId())) {
            throw new IllegalStateException(
                    "No matching camera at clip start."
            );
        }

        return new RecordingClip(
                window.observerId(),
                start,
                length,
                state,
                camera,
                events
        );
    }
}