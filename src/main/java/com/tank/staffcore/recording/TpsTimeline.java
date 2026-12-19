package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class TpsTimeline {
    
    private static final double LIMIT = 19.0;

    private static final long SECOND = 
            1_000_000_000L;

    private TpsTimeline() {}

    public record Sample(

            long start,

            long end,

            int ticks
    ) {

        public Sample {

            if (end <= start || ticks <= 0) {

                throw new IllegalArgumentException(
                        "Invalid tick sample"
                );
            }
        }

        // calc effective tps during sample
        public double tps() {

            return ticks * (double) SECOND
                    / (end - start);
        }
    }

    public record Note(

            long from,

            long to,

            double lowestTps
    ) {

        // covert measurement into readable timeline entry
        public String text() {

            long cs = Math.round(
                    from / 10_000_000.0
            );

            return String.format(
                    Locale.ROOT,

                    "%02d:%02d.%02d | Low TPS for %.2fs (lowest sample %.1f)",

                    cs / 6000,

                    cs / 100 % 60,

                    cs % 100,

                    (to - from) / (double) SECOND,

                    lowestTps
            );
        }
    }

    // construct timeline for requested clip interval
    public static List<Note> build(
            long clipStart,
            long clipEnd,
            List<Sample> samples
    ) {

        if (clipEnd <= clipStart) {

            throw new IllegalArgumentException(
                    "Invalid clip interval"
            );
        }

        var notes = new ArrayList<Note>();

        long previousEnd = Long.MIN_VALUE;

        for (var sample : samples) {

            // prevent overlapping or incorrectly ordered samples
            if (sample.start() < previousEnd) {

                throw new IllegalArgumentException(
                        "Overlapping or unordered samples"
                );
            }

            previousEnd = sample.end();

            // restrict measurement to the clip boundaries
            long start = Math.max(
                    sample.start(),
                    clipStart
            );

            long end = Math.min(
                    sample.end(),
                    clipEnd
            );

            // ignore healthy samples and measurements outside requested clip
            if (end <= start || sample.tps() >= LIMIT) {

                continue;
            }

            // covert recording timestamps into clip timestamps
            long from = start - clipStart;

            long to = end - clipStart;

            double low = sample.tps();

            // merge consecutive slow measurements
            if (!notes.isEmpty()
                    && notes.getLast().to() == from) {
                
                var last = notes.removeLast();

                from = last.from();

                low = Math.min(
                        low,
                        last.lowestTps()
                );
            }

            notes.add(
                    new Note(
                            from,
                            to,
                            low
                    )
            );
        }

        return List.copyOf(notes);
    }
}
