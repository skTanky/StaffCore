package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

public final class ClipManager {

    // One saved evidence clip.
    public record Saved(
            String id,
            EvidenceClip evidence,
            long estimatedBytes
    ) {

        public UUID owner() {
            return evidence.clip().observerId();
        }
    }

    // A saved clip with its remaining lifetime.
    public record View(
            Saved saved,
            Duration remaining
    ) {

        // Format the remaining lifetime for chat.
        public String expiresIn() {

            long seconds = remaining.toSeconds();

            // Round remaining fractions up.
            if (remaining.getNano() > 0) {
                seconds++;
            }

            if (seconds < 60) {
                return seconds + "s";
            }

            return seconds / 60
                    + "m "
                    + seconds % 60
                    + "s";
        }
    }

    // Reasons a new clip might be rejected.
    public enum Limit {
        PER_OWNER,
        TOTAL,
        BUDGET
    }

    public static final class Full extends IllegalStateException {

        public final Limit limit;

        private Full(Limit limit) {

            super("Clip limit reached: " + limit);

            this.limit = limit;
        }
    }

    // Internal storage entry.
    private record Slot(
            Saved saved,
            long created
    ) {}

    // Preserve the order in which clips were saved.
    private final Map<String, Slot> clips =
            new LinkedHashMap<>();

    private final long lifetime;
    private final int perOwner;
    private final int total;
    private final long budget;

    private final LongSupplier clock;

    private long used;

    // Default storage settings.
    public ClipManager() {

        this(
                Duration.ofMinutes(15),
                3,
                12,
                256L * 1024 * 1024
        );
    }

    // Custom storage settings.
    public ClipManager(
            Duration lifetime,
            int perOwner,
            int total,
            long budget
    ) {

        this(
                lifetime,
                perOwner,
                total,
                budget,
                System::nanoTime
        );
    }

    // Custom clock for deterministic testing.
    ClipManager(
            Duration lifetime,
            int perOwner,
            int total,
            long budget,
            LongSupplier clock
    ) {

        if (lifetime.isNegative()
                || lifetime.isZero()
                || perOwner < 1
                || total < 1
                || budget < 1) {

            throw new IllegalArgumentException(
                    "Clip limits must be positive"
            );
        }

        this.lifetime = lifetime.toNanos();
        this.perOwner = perOwner;
        this.total = total;
        this.budget = budget;
        this.clock = Objects.requireNonNull(clock);
    }

    // Retrieve the individual staff member's clip limit.
    public int ownerLimit() {
        return perOwner;
    }

    // Save an evidence clip.
    public Saved save(EvidenceClip evidence) {

        UUID owner = Objects.requireNonNull(
                evidence.clip().observerId()
        );

        long cost = estimate(evidence);

        synchronized (this) {

            long now = clock.getAsLong();

            expire(now);

            // Enforce the global clip limit.
            if (clips.size() >= total) {
                throw new Full(Limit.TOTAL);
            }

            // Count clips belonging to this observer.
            long count = clips.values()
                    .stream()
                    .filter(
                            slot -> owner.equals(
                                    slot.saved().owner()
                            )
                    )
                    .count();

            if (count >= perOwner) {
                throw new Full(Limit.PER_OWNER);
            }

            // Enforce the estimated memory budget.
            if (cost > budget - used) {
                throw new Full(Limit.BUDGET);
            }

            String id;

            // Generate a unique clip ID.
            do {

                String token = UUID.randomUUID()
                        .toString()
                        .replace("-", "");

                id = "CLIP-"
                        + token.substring(0, 12)
                                .toUpperCase(Locale.ROOT);

            } while (clips.containsKey(id));

            var saved = new Saved(
                    id,
                    evidence,
                    cost
            );

            clips.put(
                    id,
                    new Slot(saved, now)
            );

            used += cost;

            return saved;
        }
    }

    // Calculate the remaining lifetime of a clip.
    private View view(Slot slot, long now) {

        long left = lifetime - (now - slot.created());

        return new View(
                slot.saved(),
                Duration.ofNanos(left)
        );
    }

    // Retrieve an observer's clips, newest first.
    public synchronized List<View> list(UUID owner) {

        long now = clock.getAsLong();

        expire(now);

        var result = new ArrayList<View>();

        for (var slot : clips.values()) {

            if (slot.saved().owner().equals(owner)) {

                result.add(
                        view(slot, now)
                );
            }
        }

        Collections.reverse(result);

        return List.copyOf(result);
    }

    // Retrieve information about a specific owned clip.
    public synchronized Optional<View> info(
            UUID owner,
            String id
    ) {

        long now = clock.getAsLong();

        expire(now);

        var slot = clips.get(
                id.strip().toUpperCase(Locale.ROOT)
        );

        // Prevent access to other observers' clips.
        if (slot == null
                || !slot.saved().owner().equals(owner)) {

            return Optional.empty();
        }

        return Optional.of(
                view(slot, now)
        );
    }

    // Retrieve the original saved evidence.
    public Optional<Saved> find(
            UUID owner,
            String id
    ) {

        return info(owner, id)
                .map(View::saved);
    }

    // Delete an owned clip.
    public synchronized boolean remove(
            UUID owner,
            String id
    ) {

        var saved = find(owner, id).orElse(null);

        if (saved == null) {
            return false;
        }

        clips.remove(saved.id());

        used -= saved.estimatedBytes();

        return true;
    }

    // Remove expired clips.
    public synchronized int purgeExpired() {

        return expire(
                clock.getAsLong()
        );
    }

    private int expire(long now) {

        int before = clips.size();

        var iterator = clips.values().iterator();

        while (iterator.hasNext()) {

            var slot = iterator.next();

            if (now - slot.created() >= lifetime) {

                used -= slot.saved().estimatedBytes();

                iterator.remove();
            }
        }

        return before - clips.size();
    }

    // Retrieve the total number of stored clips.
    public synchronized int size() {

        purgeExpired();

        return clips.size();
    }

    // Retrieve estimated memory consumption.
    public synchronized long estimatedBytes() {

        purgeExpired();

        return used;
    }

    // Release all stored clips.
    public synchronized void clear() {

        clips.clear();

        used = 0;
    }

    // Estimate the memory cost of an evidence clip.
    static long estimate(EvidenceClip evidence) {

        var clip = evidence.clip();

        long bytes = 1024L
                + 512L * clip.baseline().size()
                + 64L * evidence.samples().size()
                + 160L * clip.events().size();

        // Include the starting terrain.
        for (var column : clip.terrain().chunks().values()) {

            bytes += chunkCost(column.base())
                    + 96L * column.changes().size();
        }

        // Include variable-sized recording events.
        for (var entry : clip.events()) {

            bytes += switch (entry.data()) {

                case TerrainBaseline.Load load ->
                        chunkCost(load.chunk());

                case BlockBatch batch ->
                        96L * batch.changes().size();

                case PingSample ping ->
                        128L * (1L + ping.targets().size());

                case AppearanceCapture.EquipmentChange e ->
                        96L * e.slots().size();

                case MovementCapture.Passengers p ->
                        24L * p.riders().size();

                case MovementCapture.Move move ->
                        pathCost(move.path());

                case MovementCapture.MoveAndTurn move ->
                        pathCost(move.path());

                default -> 0L;
            };
        }

        return bytes;
    }

    private static long chunkCost(RecordedChunk chunk) {

        return 256L
                + chunk.payloadBytes()
                + 128L * chunk.sections().size();
    }

    private static long pathCost(MovementCapture.Path path) {

        return path == null
                ? 0L
                : 32L * path.steps().size();
    }
}