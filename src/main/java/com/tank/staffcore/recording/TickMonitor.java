package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

public final class TickMonitor {

    private static final int INTERVAL = 20;

    private final long retention;

    private final ArrayDeque<TpsTimeline.Sample> samples =
            new ArrayDeque<>();

    private boolean started;

    private long start;

    private int ticks;

    public TickMonitor(Duration retention) {

        this.retention = retention.toNanos();

        if (this.retention <= 0) {

            throw new IllegalArgumentException(
                    "Retention must be positive"
            );
        }
    }

    // Called once every server tick.
    public synchronized void tick(long now) {

        // Remove measurements outside the retention window.
        while (!samples.isEmpty()
                && now - samples.getFirst().end() >= retention) {

            samples.removeFirst();
        }

        // The first callback establishes a timestamp.
        if (!started) {

            started = true;

            start = now;

            return;
        }

        // Complete a measurement every 20 tick intervals.
        if (++ticks == INTERVAL) {

            samples.addLast(
                    new TpsTimeline.Sample(
                            start,
                            now,
                            ticks
                    )
            );

            start = now;

            ticks = 0;
        }
    }

    // Produce an independent measurement history.
    public synchronized List<TpsTimeline.Sample> snapshot() {

        return List.copyOf(samples);
    }

    // Generate debug information for the server console.
    public synchronized String report(int observers) {

        String prefix =
                "[TickMonitor] observers="
                        + observers
                        + " samples="
                        + samples.size();

        if (samples.isEmpty()) {

            return prefix + " warming up";
        }

        var last = samples.getLast();

        return prefix + String.format(
                Locale.ROOT,

                " ticks=%d elapsedMs=%.2f effectiveTPS=%.2f",

                last.ticks(),

                (last.end() - last.start()) / 1e6,

                last.tps()
        );
    }

    // Clear history when all recording sessions have stopped.
    public synchronized void reset() {

        samples.clear();

        started = false;

        ticks = 0;
    }
}