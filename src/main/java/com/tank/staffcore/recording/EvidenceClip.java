package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.managers.RecordingManager;

public record EvidenceClip(

        RecordingClip clip,

        List<TpsTimeline.Sample> samples

) {

    public EvidenceClip {

        long start = clip.startNanos();

        long end = Math.addExact(
                start,
                clip.duration().toNanos()
        );

        // Preserve only measurements overlapping this clip.
        // Retain the original measurement duration
        // so the calculated TPS remains accurate.
        samples = samples.stream()

                .filter(
                        sample ->
                                sample.end() > start
                                        && sample.start() < end
                )

                .toList();
    }

    // Capture evidence from an active recording session.
    // Call this on the server thread.
    public static EvidenceClip capture(
            RecordingManager manager,
            UUID observer,
            Duration length
    ) {

        var session = manager.getSession(observer)

                .orElseThrow(
                        () -> new IllegalStateException(
                                "Observer is not recording"
                        )
                );

        return from(
                session.window(),
                length,
                manager.tickSamples()
        );
    }

    // Construct evidence from an independent recording window.
    public static EvidenceClip from(
            RecordingSession.Window window,
            Duration length,
            List<TpsTimeline.Sample> samples
    ) {

        return new EvidenceClip(

                RecordingClip.from(
                        window,
                        length
                ),

                samples
        );
    }

    // Generate a general context report.
    public ContextTimeline.Report context() {

        return ContextTimeline.build(
                clip,
                samples
        );
    }

    // Generate a context report for a selected suspect.
    public ContextTimeline.Report context(
            UUID target
    ) {

        return ContextTimeline.build(
                clip,
                samples,
                target
        );
    }
}