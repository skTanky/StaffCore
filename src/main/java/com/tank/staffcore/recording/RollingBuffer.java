package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public class RollingBuffer<T> {

    private final ArrayDeque<RecordedEntry<T>> entries =
            new ArrayDeque<>();

    private final long retentionNanos;

    private final int maxEntries;

    private final LongSupplier clock;

    private final Consumer<T> onEvict;

    private long capacityDrops;

    private long lastDroppedNanos;

    public RollingBuffer(Duration retention) {

        this(retention, 80_000);
    }

    public RollingBuffer(
            Duration retention,
            int maxEntries
    ) {

        this(
                retention,
                maxEntries,
                System::nanoTime,
                event -> {}
        );
    }

    RollingBuffer(
            Duration retention,
            int maxEntries,
            LongSupplier clock,
            Consumer<T> onEvict
    ) {

        if (maxEntries < 1
                || retention.isZero()
                || retention.isNegative()) {

            throw new IllegalArgumentException(
                    "Capacity and retention must be positive."
            );
        }

        this.maxEntries = maxEntries;

        this.retentionNanos = retention.toNanos();

        this.clock = clock;

        this.onEvict = onEvict;
    }

    public synchronized void add(T data) {

        long now = clock.getAsLong();

        removeExpired(now);

        if (entries.size() == maxEntries) {

            lastDroppedNanos = evictFirst();

            capacityDrops++;
        }

        entries.addLast(
                new RecordedEntry<>(now, data)
        );
    }

    private long evictFirst() {

        var oldest = entries.getFirst();

        onEvict.accept(oldest.data());

        entries.removeFirst();

        return oldest.timestampNanos();
    }

    private void removeExpired(long now) {

        while (!entries.isEmpty()
                && now - entries.getFirst().timestampNanos()
                > retentionNanos) {

            evictFirst();
        }
    }

    public synchronized List<RecordedEntry<T>> getLast(
            Duration duration
    ) {

        long length = duration.toNanos();

        if (length <= 0 || length > retentionNanos) {

            throw new IllegalArgumentException(
                    "Duration outside buffer retention."
            );
        }

        long now = clock.getAsLong();

        removeExpired(now);

        if (length == retentionNanos) {

            return List.copyOf(entries);
        }

        var result = new ArrayList<RecordedEntry<T>>();

        for (var entry : entries) {

            if (now - entry.timestampNanos() <= length) {

                result.add(entry);
            }
        }

        return List.copyOf(result);
    }

    public synchronized int size() {

        removeExpired(clock.getAsLong());

        return entries.size();
    }

    public synchronized boolean isEmpty() {

        return size() == 0;
    }

    public synchronized long getCapacityDrops() {

        return capacityDrops;
    }

    public synchronized Duration availableSince(
            long startedNanos
    ) {

        long now = clock.getAsLong();

        removeExpired(now);

        return availableAt(startedNanos, now);
    }

    record Snapshot<T>(
            long endNanos,
            Duration available,
            List<RecordedEntry<T>> events
    ) {}

    synchronized Snapshot<T> snapshot(
            long startedNanos
    ) {

        long now = clock.getAsLong();

        removeExpired(now);

        return new Snapshot<>(
                now,
                availableAt(startedNanos, now),
                List.copyOf(entries)
        );
    }

    private Duration availableAt(
            long startedNanos,
            long now
    ) {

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