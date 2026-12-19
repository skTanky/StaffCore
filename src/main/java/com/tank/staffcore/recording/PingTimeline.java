package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class PingTimeline {

    // Minimum increase required for a sudden ping spike.
    private static final int JUMP = 80;

    // Ping considered high.
    private static final int HIGH = 150;

    // Minimum sustained high ping duration.
    private static final long SUSTAINED =
            2_000_000_000L;

    // Maximum permitted gap between measurements.
    private static final long MAX_GAP =
            1_500_000_000L;

    private PingTimeline() {}

    // Different types of network timeline entries.
    public enum Kind {

        SPIKE,

        HIGH_PING,

        RECOVERY
    }

    public record Note(

            UUID player,

            long time,

            Kind kind,

            String message

    ) {

        // Format a clip-relative timestamp.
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

    // Construct a ping timeline for one particular player.
    public static List<Note> build(
            RecordingClip clip,
            UUID player
    ) {

        var notes = new ArrayList<Note>();

        String role = player.equals(clip.observerId())
                ? "Observer"
                : "Target";

        long previousTime = -1;

        int previous = -1;

        HighRun high = null;

        // Process recorded events in chronological order.
        for (var entry : clip.events()) {

            if (!(entry.data() instanceof PingSample sample)) {

                continue;
            }

            long time = entry.timestampNanos();

            int ping = sample.ping(player).orElse(-1);

            // Break continuity when tracking is lost
            // or measurements are too far apart.
            if (ping < 0
                    || (previous >= 0
                    && time - previousTime > MAX_GAP)) {

                if (high != null) {

                    high.finish(
                            notes,
                            player,
                            role
                    );
                }

                high = null;

                previous = -1;
            }

            // Skip unavailable measurements.
            if (ping < 0) {

                continue;
            }

            // Detect sudden increases in latency.
            if (previous >= 0
                    && ping - previous >= JUMP) {

                notes.add(
                        new Note(
                                player,

                                time,

                                Kind.SPIKE,

                                role
                                        + " ping jumped from "
                                        + previous
                                        + "ms to "
                                        + ping
                                        + "ms"
                        )
                );
            }

            // Detect sustained high ping.
            if (ping >= HIGH) {

                if (high == null) {

                    high = new HighRun(time);
                }

                high.add(
                        time,
                        ping
                );

            } else if (high != null) {

                // A confirmed high ping period has ended.
                if (high.finish(
                        notes,
                        player,
                        role
                )) {

                    notes.add(
                            new Note(
                                    player,

                                    time,

                                    Kind.RECOVERY,

                                    role
                                            + " ping fell below "
                                            + HIGH
                                            + "ms ("
                                            + ping
                                            + "ms)"
                            )
                    );
                }

                high = null;
            }

            previous = ping;

            previousTime = time;
        }

        // Handle a clip ending during sustained high ping.
        if (high != null) {

            high.finish(
                    notes,
                    player,
                    role
            );
        }

        // Sustained periods are discovered after they begin,
        // so restore chronological ordering.
        notes.sort(
                Comparator.comparingLong(
                        Note::time
                )
        );

        return List.copyOf(notes);
    }

    // Track an uninterrupted sequence of high readings.
    private static final class HighRun {

        private final long start;

        private long last;

        private int peak;

        HighRun(long start) {

            this.start = start;
        }

        // Include another high ping measurement.
        void add(
                long time,
                int ping
        ) {

            last = time;

            peak = Math.max(
                    peak,
                    ping
            );
        }

        // Convert a completed period into a timeline entry.
        boolean finish(
                List<Note> notes,
                UUID player,
                String role
        ) {

            long span = last - start;

            // Ignore periods that are too short.
            if (span < SUSTAINED) {

                return false;
            }

            notes.add(
                    new Note(
                            player,

                            start,

                            Kind.HIGH_PING,

                            String.format(
                                    Locale.ROOT,

                                    "%s high ping for %.2fs (peak %dms)",

                                    role,

                                    span / 1e9,

                                    peak
                            )
                    )
            );

            return true;
        }
    }
}