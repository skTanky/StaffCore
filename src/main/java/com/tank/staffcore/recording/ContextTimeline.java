package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class ContextTimeline {

    private ContextTimeline() {}

    // Identify which system generated a timeline entry.
    public enum Source {

        TPS,

        OBSERVER_PING,

        TARGET_PING,

        RECORDING
    }

    // One combined timeline entry.
    // Keep the exact timestamp for sorting and playback.
    public record Entry(

            long time,

            Source source,

            String text

    ) {}

    // Complete context report for a recording clip.
    public record Report(

            UUID observer,

            Optional<UUID> target,

            List<Entry> entries,

            long tpsCoveredNanos,

            int observerReadings,

            int targetReadings,

            int pendingChunks,

            long missedChunks

    ) {

        public Report {

            entries = List.copyOf(entries);
        }
    }

    // Build a timeline before a suspect has been selected.
    public static Report build(
            RecordingClip clip,
            List<TpsTimeline.Sample> samples
    ) {

        return build(
                clip,
                samples,
                Optional.empty()
        );
    }

    // Build a timeline for a particular suspect.
    public static Report build(
            RecordingClip clip,
            List<TpsTimeline.Sample> samples,
            UUID target
    ) {

        return build(
                clip,
                samples,
                Optional.of(target)
        );
    }

    // Combine all available context information.
    private static Report build(
            RecordingClip clip,
            List<TpsTimeline.Sample> samples,
            Optional<UUID> target
    ) {

        UUID observer = clip.observerId();

        // Prevent the observer from being selected as the suspect.
        if (target.filter(observer::equals).isPresent()) {

            throw new IllegalArgumentException(
                    "Observer cannot be the target"
            );
        }

        long start = clip.startNanos();

        long end = Math.addExact(
                start,
                clip.duration().toNanos()
        );

        var entries = new ArrayList<Entry>();

        // Convert server performance measurements
        // into clip-relative timeline entries.
        for (var note : TpsTimeline.build(
                start,
                end,
                samples
        )) {

            entries.add(
                    new Entry(
                            note.from(),
                            Source.TPS,
                            note.text()
                    )
            );
        }

        // Calculate how much of the clip has TPS measurements.
        long covered = 0;

        for (var sample : samples) {

            long from = Math.max(
                    start,
                    sample.start()
            );

            long to = Math.min(
                    end,
                    sample.end()
            );

            if (to > from) {

                covered += to - from;
            }
        }

        // Generate observer latency notes.
        for (var note : PingTimeline.build(
                clip,
                observer
        )) {

            entries.add(
                    new Entry(
                            note.time(),
                            Source.OBSERVER_PING,
                            note.text()
                    )
            );
        }

        // Generate suspect latency notes when selected.
        if (target.isPresent()) {

            for (var note : PingTimeline.build(
                    clip,
                    target.get()
            )) {

                entries.add(
                        new Entry(
                                note.time(),
                                Source.TARGET_PING,
                                note.text()
                        )
                );
            }
        }

        int observerReadings = 0;

        int targetReadings = 0;

        // Count available latency measurements.
        for (var event : clip.events()) {

            if (!(event.data() instanceof PingSample ping)) {

                continue;
            }

            if (ping.ping(observer).isPresent()) {

                observerReadings++;
            }

            if (target.isPresent()
                    && ping.ping(target.get()).isPresent()) {

                targetReadings++;
            }
        }

        // Generate recording gaps, corrections and rotations.
        var recording = RecordingTimeline.build(clip);

        for (var note : recording.notes()) {

            entries.add(
                    new Entry(
                            note.time(),
                            Source.RECORDING,
                            note.text()
                    )
            );
        }

        // Sort chronologically.
        // Preserve insertion order for simultaneous notes.
        entries.sort(
                Comparator.comparingLong(
                        Entry::time
                )
        );

        // Produce an independent context report.
        return new Report(

                observer,

                target,

                entries,

                covered,

                observerReadings,

                targetReadings,

                recording.pendingChunks(),

                recording.missedChunks()
        );
    }
}