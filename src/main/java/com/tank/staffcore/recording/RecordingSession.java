package com.tank.staffcore.recording;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

public class RecordingSession {

    public static final int DEFAULT_LIMIT = 120_000;

    private static final int MAX_PENDING = 32;

    private final int limit;

    private final UUID observerId;

    private final Instant startedAt = Instant.now();

    private final LongSupplier clock;

    private final Duration retention;

    private final RollingBuffer<RecordingEvent> buffer;

    private final boolean debug;

    private final Map<Class<?>, Integer> counts =
            new HashMap<>();

    private long readyNanos;

    private PlayerSnapshot pendingPlayers;

    private EntityBaseline baseline;

    private TerrainBaseline terrain;

    private CameraFrame previousCamera;

    private boolean worldChanged;

    private boolean active = true;

    private long previous;

    private long previousDrops;

    private long writes;

    private long writeNanos;

    // Unique identifier for an individual chunk reservation.
    public static final class ChunkTicket {

        private ChunkTicket() {}
    }

    // Internal placeholder stored in the recording buffer.
    private static final class Slot implements RecordingEvent {

        final ChunkTicket ticket = new ChunkTicket();

        final TerrainBaseline.Unload fallback;

        TerrainBaseline.Load completed;

        Slot(UUID world, int x, int z) {

            fallback = new TerrainBaseline.Unload(
                    world,
                    x,
                    z
            );
        }

        RecordingEvent value() {

            return completed == null
                    ? fallback
                    : completed;
        }
    }

    private final Map<ChunkTicket, Slot> pending =
            new HashMap<>();

    private long missed;

    public record Window(

            UUID observerId,

            long endNanos,

            Duration available,

            EntityBaseline baseline,

            ChunkView.Snapshot terrain,

            CameraFrame previousCamera,

            List<RecordedEntry<RecordingEvent>> events,

            int pendingChunks,

            long missedChunks

    ) {}

    public RecordingSession(
            UUID observerId,
            Duration retention
    ) {

        this(
                observerId,
                retention,
                false
        );
    }

    public RecordingSession(
            UUID observerId,
            Duration retention,
            boolean debug
    ) {

        this(
                observerId,
                retention,
                debug,
                DEFAULT_LIMIT
        );
    }

    public RecordingSession(
            UUID observerId,
            Duration retention,
            boolean debug,
            int limit
    ) {

        this(
                observerId,
                retention,
                debug,
                limit,
                System::nanoTime
        );
    }

    RecordingSession(
            UUID observerId,
            Duration retention,
            boolean debug,
            int limit,
            LongSupplier clock
    ) {

        this.clock = clock;

        previous = clock.getAsLong();

        this.limit = limit;

        this.observerId = observerId;

        this.retention = retention;

        this.debug = debug;

        buffer = new RollingBuffer<>(
                retention,
                limit,
                clock,
                this::advance
        );
    }

    // Reserve a position in the timeline before compression.
    // A null ticket means no worker should be started.
    public synchronized ChunkTicket reserveChunk(
            UUID world,
            int x,
            int z
    ) {

        if (!active
                || worldChanged
                || baseline == null
                || !baseline.worldId().equals(world)) {

            return null;
        }

        // Expire old reservations before checking the limit.
        buffer.size();

        if (pending.size() >= MAX_PENDING) {

            missed++;

            record(
                    new TerrainBaseline.Unload(
                            world,
                            x,
                            z
                    )
            );

            return null;
        }

        var slot = new Slot(
                world,
                x,
                z
        );

        record(slot);

        pending.put(
                slot.ticket,
                slot
        );

        return slot.ticket;
    }

    // Complete a previously reserved chunk.
    public synchronized boolean finishChunk(
            ChunkTicket ticket,
            RecordedChunk chunk
    ) {

        // Reject jobs that have expired.
        buffer.size();

        var slot = pending.get(ticket);

        if (slot == null
                || !active
                || worldChanged) {

            return false;
        }

        var expected = slot.fallback;

        if (!expected.worldId().equals(chunk.worldId())
                || expected.chunkX() != chunk.chunkX()
                || expected.chunkZ() != chunk.chunkZ()) {

            throw new IllegalArgumentException(
                    "Chunk does not match ticket"
            );
        }

        slot.completed = new TerrainBaseline.Load(chunk);

        pending.remove(ticket);

        return true;
    }

    // Cancel failed or interrupted compression.
    public synchronized boolean cancelChunk(
            ChunkTicket ticket
    ) {

        if (pending.remove(ticket) == null) {

            return false;
        }

        missed++;

        return true;
    }

    private static UUID terrainWorld(
            RecordingEvent event
    ) {

        return switch (event) {

            case TerrainBaseline.Load load ->
                    load.chunk().worldId();

            case TerrainBaseline.Unload unload ->
                    unload.worldId();

            case ChunkView.Change change ->
                    change.worldId();

            case BlockBatch batch ->
                    batch.section().worldId();

            default -> null;
        };
    }

    public synchronized void record(
            RecordingEvent event
    ) {

        if (!active) {

            return;
        }

        if (event instanceof PlayerSnapshot players
                && baseline == null) {

            pendingPlayers = players;

        } else if (event instanceof EntitySnapshot entities
                && pendingPlayers != null) {

            baseline = new EntityBaseline(
                    pendingPlayers,
                    entities
            );

            terrain = new TerrainBaseline(
                    baseline.worldId()
            );

            pendingPlayers = null;

            readyNanos = clock.getAsLong();

        } else if (event instanceof CameraFrame camera
                && baseline != null
                && !baseline.worldId().equals(
                        camera.worldId()
                )) {

            worldChanged = true;

            pending.clear();
        }

        UUID world = terrainWorld(event);

        if (world != null) {

            if (worldChanged) {

                return;
            }

            if (baseline == null) {

                throw new IllegalStateException(
                        "Initialize entity snapshots before terrain"
                );
            }

            if (!baseline.worldId().equals(world)) {

                return;
            }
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

    // Advance the rolling reconstruction baseline.
    private void advance(RecordingEvent event) {

        if (event instanceof Slot slot) {

            cancelChunk(slot.ticket);

            event = slot.value();
        }

        if (event instanceof CameraFrame camera) {

            previousCamera = camera;

        } else if (baseline != null && !worldChanged) {

            if (terrainWorld(event) != null) {

                terrain.apply(event);

            } else {

                baseline.apply(event);
            }
        }
    }

    // Resolve mutable reservations into immutable events.
    // Previously saved windows must remain unchanged.
    private List<RecordedEntry<RecordingEvent>> freeze(
            List<RecordedEntry<RecordingEvent>> entries
    ) {

        ArrayList<RecordedEntry<RecordingEvent>> copy = null;

        for (int i = 0; i < entries.size(); i++) {

            var entry = entries.get(i);

            if (entry.data() instanceof Slot slot) {

                if (copy == null) {

                    copy = new ArrayList<>(entries);
                }

                copy.set(
                        i,
                        new RecordedEntry<>(
                                entry.timestampNanos(),
                                slot.value()
                        )
                );
            }
        }

        return copy == null
                ? entries
                : List.copyOf(copy);
    }

    public synchronized Window window() {

        if (!active
                || baseline == null
                || worldChanged) {

            throw new IllegalStateException(
                    "No active single-world baseline."
            );
        }

        var snap = buffer.snapshot(readyNanos);

        return new Window(
                observerId,
                snap.endNanos(),
                snap.available(),
                baseline.copy(),
                terrain.snapshot(),
                previousCamera,
                freeze(snap.events()),
                pending.size(),
                missed
        );
    }

    public String report(String name) {

        long elapsed;

        long total;

        long cost;

        long drops;

        long delta;

        long gaps;

        int size;

        int queued;

        Duration available;

        Map<Class<?>, Integer> snapshot;

        synchronized (this) {

            long now = clock.getAsLong();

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

            queued = pending.size();

            gaps = missed;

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

                "[Buffer] %s | %.1f events/s | entries=%d/%d"
                        + " | available=%.2f/%.2fs"
                        + " | drops=+%d (%d total)"
                        + " | add=%.2f us/event"
                        + " | pendingChunks=%d"
                        + " | missedChunks=%d"
                        + " | top=%s",

                name,

                total * 1e9 / elapsed,

                size,

                limit,

                available.toNanos() / 1e9,

                retention.toNanos() / 1e9,

                delta,

                drops,

                total == 0
                        ? 0.0
                        : cost / 1000.0 / total,

                queued,

                gaps,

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

        return freeze(
                buffer.getLast(duration)
        );
    }

    public synchronized Duration getAvailableDuration() {

        return active && baseline != null && !worldChanged
                ? buffer.availableSince(readyNanos)
                : Duration.ZERO;
    }

    public long getCapacityDrops() {

        return buffer.getCapacityDrops();
    }

    public synchronized void stop() {

        active = false;

        buffer.clear();

        pending.clear();

        baseline = null;

        terrain = null;

        pendingPlayers = null;

        previousCamera = null;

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

    public synchronized int getEntryCount() {

        return buffer.size();
    }
}