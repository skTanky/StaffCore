package com.tank.staffcore.recording;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

public class RecordingSession {

    private final UUID observerId;

    private final Instant startedAt = Instant.now();

    private final long startedNanos = System.nanoTime();

    private final Duration retention;

    private final RollingBuffer<RecordingEvent> buffer;

    private final boolean debug;

    private final Map<Class<?>, Integer> counts =
            new HashMap<>();

    private long previous = startedNanos;

    private long previousDrops;

    private long writes;

    private long writeNanos;

    private boolean active = true;

    public RecordingSession(
            UUID observerId,
            Duration retention
    ) {
        this(observerId, retention, false);
    }

    public RecordingSession(
            UUID observerId,
            Duration retention,
            boolean debug
    ) {
        this.observerId = observerId;
        this.retention = retention;
        this.debug = debug;

        this.buffer = new RollingBuffer<>(retention);
    }

    public synchronized void record(RecordingEvent event) {

        if (!active) {
            return;
        }

        if (!debug) {

            buffer.add(event);

            return;
        }

        long start = System.nanoTime();

        buffer.add(event);

        writeNanos += System.nanoTime() - start;

        writes++;

        counts.merge(
                event.getClass(),
                1,
                Integer::sum
        );
    }

    public String report(String name) {

        long elapsed;
        long total;
        long cost;
        long drops;
        long delta;

        int size;

        Duration available;

        Map<Class<?>, Integer> snapshot;

        synchronized (this) {

            long now = System.nanoTime();

            elapsed = Math.max(
                    1L,
                    now - previous
            );

            previous = now;

            total = writes;

            cost = writeNanos;

            size = buffer.size();

            available = getAvailableDuration();

            drops = buffer.getCapacityDrops();

            delta = drops - previousDrops;

            previousDrops = drops;

            snapshot = Map.copyOf(counts);

            counts.clear();

            writes = 0;

            writeNanos = 0;
        }

        String top = snapshot.entrySet()
                .stream()
                .sorted(
                        Map.Entry
                                .<Class<?>, Integer>comparingByValue()
                                .reversed()
                )
                .limit(3)
                .map(e ->
                        e.getKey().getSimpleName()
                                + "="
                                + e.getValue()
                )
                .collect(Collectors.joining(", "));

        return String.format(
                Locale.ROOT,

                "[Buffer] %s | %.1f events/s | entries=%d"
                        + " | available=%.2f/%.2fs"
                        + " | drops=+%d (%d total)"
                        + " | add=%.2f us/event"
                        + " | top=%s",

                name,

                total * 1e9 / elapsed,

                size,

                available.toNanos() / 1e9,

                retention.toNanos() / 1e9,

                delta,

                drops,

                total == 0
                        ? 0.0
                        : cost / 1000.0 / total,

                top
        );
    }

    public synchronized List<RecordedEntry<RecordingEvent>> getLast(
            Duration duration
    ) {

        if (!active) {

            throw new IllegalStateException(
                    "Recording session is no longer active."
            );
        }

        return buffer.getLast(duration);
    }

    public synchronized Duration getAvailableDuration() {

        return active
                ? buffer.availableSince(startedNanos)
                : Duration.ZERO;
    }

    public long getCapacityDrops() {

        return buffer.getCapacityDrops();
    }

    public synchronized void stop() {

        active = false;

        buffer.clear();

        counts.clear();
    }

    public synchronized boolean isActive() {

        return active;
    }

    public UUID getObserverId() {

        return observerId;
    }

    public Instant getStartedAt() {

        return startedAt;
    }

    public Duration getRetention() {

        return retention;
    }

    public int getEntryCount() {

        return buffer.size();
    }
}