package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.CameraInputCapture.Confirmation;
import com.tank.staffcore.recording.CameraInputCapture.Correction;
import com.tank.staffcore.recording.CameraInputCapture.Rotation;

public final class RecordingTimeline {

    // Minimum interval between camera frames
    // required to flag a recording gap.
    private static final long GAP =
            250_000_000L;

    private RecordingTimeline() {}

    // Different recording context events.
    public enum Kind {

        CAMERA_GAP,

        CORRECTION,

        ROTATION
    }

    // One timestamped recording note.
    public record Note(

            long time,

            Kind kind,

            String message

    ) {

        public String text() {

            long cs = Math.round(
                    time / 10_000_000.0
            );

            return String.format(
                    Locale.ROOT,

                    "%02d:%02d.%02d | %s",

                    cs / 6000,

                    cs / 100 % 60,

                    cs % 100,

                    message
            );
        }
    }

    // Recording notes and terrain quality information.
    public record Report(

            List<Note> notes,

            int pendingChunks,

            long missedChunks

    ) {

        public Report {

            notes = List.copyOf(notes);
        }
    }

    // Construct the recording context timeline.
    public static Report build(
            RecordingClip clip
    ) {

        var notes = new ArrayList<Note>();

        // Associate teleport IDs with their original notes.
        var pending = new HashMap<Integer, Integer>();

        long lastCamera = 0;

        for (var entry : clip.events()) {

            long time = entry.timestampNanos();

            var event = entry.data();

            // Check the interval between camera frames.
            if (event instanceof CameraFrame) {

                gap(
                        notes,
                        lastCamera,
                        time
                );

                lastCamera = time;

            // Record a server position/look correction.
            } else if (event instanceof Correction change) {

                int id = change.teleportId();

                pending.put(
                        id,
                        notes.size()
                );

                notes.add(
                        correction(
                                time,
                                id,
                                "no matching confirmation in clip"
                        )
                );

            // Match a confirmation with its original correction.
            } else if (event instanceof Confirmation reply) {

                int id = reply.teleportId();

                Integer index = pending.remove(id);

                // The correction may have occurred
                // before the beginning of this clip.
                if (index == null) {

                    continue;
                }

                long sent = notes.get(index).time();

                String status = String.format(
                        Locale.ROOT,

                        "confirmation recorded %.1fms later",

                        (time - sent) / 1e6
                );

                // Update the original note while preserving
                // the correction's timestamp.
                notes.set(
                        index,
                        correction(
                                sent,
                                id,
                                status
                        )
                );

            // Record server-controlled camera rotations.
            } else if (event instanceof Rotation) {

                notes.add(
                        new Note(
                                time,

                                Kind.ROTATION,

                                "Server adjusted observer rotation"
                        )
                );
            }
        }

        // Check for missing camera frames at the clip's end.
        gap(
                notes,
                lastCamera,
                clip.duration().toNanos()
        );

        // Restore chronological order.
        notes.sort(
                Comparator.comparingLong(
                        Note::time
                )
        );

        return new Report(
                notes,

                clip.pendingChunks(),

                clip.missedChunks()
        );
    }

    // Construct a position correction note.
    private static Note correction(
            long time,
            int id,
            String status
    ) {

        return new Note(
                time,

                Kind.CORRECTION,

                "Observer position/look update #"
                        + id
                        + " ("
                        + status
                        + ")"
        );
    }

    // Detect intervals without camera updates.
    private static void gap(
            List<Note> notes,
            long from,
            long to
    ) {

        if (to - from < GAP) {

            return;
        }

        notes.add(
                new Note(
                        from,

                        Kind.CAMERA_GAP,

                        String.format(
                                Locale.ROOT,

                                "No new camera frame for %.2fs",

                                (to - from) / 1e9
                        )
                )
        );
    }
}