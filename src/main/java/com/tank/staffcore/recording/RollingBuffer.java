package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class RollingBuffer<T> {

    private final Deque<RecordedEntry<T>> entries =
            new ArrayDeque<>();

    private final long retentionNanos;

    private final int maxEntries;

    private long capacityDrops;

    private long lastDroppedNanos;

    public RollingBuffer(Duration retention) {

        this(retention, 80_000);
    }

    public RollingBuffer(
            Duration retention,
            int maxEntries
    ) {

        if (maxEntries < 1) {

            throw new IllegalArgumentException(
                    "Capacity must be positive."
            );
        }

        this.maxEntries = maxEntries;

        if (retention.isZero() || retention.isNegative()) {

            throw new IllegalArgumentException(
                    "Retention must be greater than zero."
            );
        }

        this.retentionNanos = retention.toNanos();
    }

    public synchronized void add(T data) {

        long now = System.nanoTime();

        removeExpired(now);

        if (entries.size() == maxEntries) {

            lastDroppedNanos = entries
                    .removeFirst()
                    .timestampNanos();

            capacityDrops++;
        }

        entries.addLast(
                new RecordedEntry<>(now, data)
        );
    }

    public synchronized List<RecordedEntry<T>> getLast(
            Duration duration
    ) {

        if (duration.isZero() || duration.isNegative()) {

            throw new IllegalArgumentException(
                    "Duration must be greater than zero."
            );
        }

        long requestedNanos = duration.toNanos();

        if (requestedNanos > retentionNanos) {

            throw new IllegalArgumentException(
                    "Duration exceeds buffer retention."
            );
        }

        long now = System.nanoTime();

        removeExpired(now);

        List<RecordedEntry<T>> result =
                new ArrayList<>();

        for (RecordedEntry<T> entry : entries) {

            if (now - entry.timestampNanos() <= requestedNanos) {

                result.add(entry);
            }
        }

        return List.copyOf(result);
    }

    private void removeExpired(long now) {

        while (!entries.isEmpty()
                && now - entries.peekFirst().timestampNanos()
                > retentionNanos) {

            entries.removeFirst();
        }
    }

    public synchronized int size() {

        removeExpired(System.nanoTime());

        return entries.size();
    }

    public synchronized boolean isEmpty() {

        removeExpired(System.nanoTime());

        return entries.isEmpty();
    }

    public synchronized long getCapacityDrops() {

        return capacityDrops;
    }

    public synchronized Duration availableSince(
            long startedNanos
    ) {

        long now = System.nanoTime();

        long available = Math.min(
                now - startedNanos,
                retentionNanos
        );

        if (capacityDrops > 0) {

            available = Math.min(
                    available,
                    now - lastDroppedNanos - 1
            );
        }

        return Duration.ofNanos(
                Math.max(0, available)
        );
    }

    public synchronized void clear() {

        entries.clear();

        capacityDrops = 0;

        lastDroppedNanos = 0;
    }
}