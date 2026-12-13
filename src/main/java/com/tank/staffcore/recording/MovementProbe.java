package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;

import com.tank.staffcore.managers.RecordingManager;

public final class MovementProbe {

    private static final int SAMPLES = 100;

    private final Set<UUID> running = new HashSet<>();

    private record Sample(
            UUID run,
            int entityId,
            UUID target,
            double x,
            double y,
            double z
    ) implements RecordingEvent {}

    public void start(
            Plugin plugin,
            RecordingManager manager,
            Player observer,
            String name
    ) {
        var target = Bukkit.getPlayerExact(name);
        var session = manager.getSession(observer.getUniqueId()).orElse(null);

        if (session == null
                || target == null
                || observer.equals(target)
                || !target.getTrackedBy().contains(observer)
                || !observer.canSee(target)) {

            observer.sendMessage(
                    "Enter staff mode and choose another visible, tracked player."
            );
            return;
        }

        UUID observerId = observer.getUniqueId();

        if (!running.add(observerId)) {
            observer.sendMessage("A movement check is already sampling.");
            return;
        }

        UUID run = UUID.randomUUID();
        var world = observer.getWorld();
        String label = observer.getName() + " -> " + target.getName();

        observer.sendMessage(
                "Sampling " + target.getName() + " for 100 ticks."
        );

        new BukkitRunnable() {

            int count;

            @Override
            public void run() {
                if (!session.isActive()
                        || !observer.isOnline()
                        || !target.isOnline()
                        || target.getWorld() != world
                        || observer.getWorld() != world
                        || !target.getTrackedBy().contains(observer)
                        || !observer.canSee(target)) {

                    cancel();
                    running.remove(observerId);
                    plugin.getLogger().info(
                            "[MovementProbe] " + label + " interrupted"
                    );
                    return;
                }

                var feet = target.getLocation();

                session.record(new Sample(
                        run,
                        target.getEntityId(),
                        target.getUniqueId(),
                        feet.getX(),
                        feet.getY(),
                        feet.getZ()
                ));

                if (++count < SAMPLES) {
                    return;
                }

                cancel();
                running.remove(observerId);

                try {
                    var window = session.window();

                    Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
                        try {
                            plugin.getLogger().info(
                                    "[MovementProbe] " + label + " | "
                                            + measure(window, run)
                            );
                        } catch (IllegalArgumentException | IllegalStateException ex) {
                            plugin.getLogger().warning(
                                    "[MovementProbe] " + label + " | "
                                            + ex.getMessage()
                            );
                        }
                    });
                } catch (IllegalStateException ex) {
                    plugin.getLogger().warning(
                            "[MovementProbe] " + label + " | " + ex.getMessage()
                    );
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private record Row(int tick, double error, String update, double ageMs) {}

    private static boolean updatesPosition(RecordingEvent event, int id) {
        return switch (event) {
            case MovementCapture.Move e -> e.entityId() == id;
            case MovementCapture.MoveAndTurn e -> e.entityId() == id;
            case MovementCapture.Teleport e -> e.entityId() == id;
            case MovementCapture.PositionSync e -> e.entityId() == id;
            case MovementCapture.Spawn e -> e.entityId() == id;
            default -> false;
        };
    }

    private static String measure(
            RecordingSession.Window window,
            UUID run
    ) {
        var first = window.events().stream()
                .filter(entry -> entry.data() instanceof Sample sample
                        && sample.run().equals(run))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No samples retained."));

        int id = ((Sample) first.data()).entityId();

        var clip = RecordingClip.from(
                window,
                Duration.ofNanos(window.endNanos() - first.timestampNanos())
        );

        var state = clip.baseline();
        var history = new Sample[SAMPLES];

        // The third sample is the first one with two earlier references.
        int comparable = SAMPLES - 2;
        var errors = new double[3][comparable];

        var rows = new ArrayList<Row>();
        String update = "unknown";
        long last = -1;
        int seen = 0;
        int matched = 0;
        int compared = 0;

        for (var entry : clip.events()) {
            if (!(entry.data() instanceof Sample sample)) {
                var event = entry.data();
                boolean applied = state.apply(event);

                if (applied && updatesPosition(event, id)) {
                    last = entry.timestampNanos();
                    update = event.getClass().getSimpleName();
                } else if (event instanceof MovementCapture.Remove remove
                        && remove.entityId() == id) {
                    last = -1;
                    update = "unknown";
                }
                continue;
            }

            if (!sample.run().equals(run)) {
                continue;
            }

            int tick = seen++;
            history[tick] = sample;

            var entity = state.get(sample.entityId());

            if (entity == null || !sample.target().equals(entity.uuid())) {
                continue;
            }

            matched++;

            if (tick < 2) {
                continue;
            }

            var pos = entity.position();

            for (int lag = 0; lag <= 2; lag++) {
                var reference = history[tick - lag];

                double horizontal = Math.hypot(
                        pos.x() - reference.x(),
                        pos.z() - reference.z()
                );

                errors[lag][compared] = Math.hypot(
                        horizontal,
                        pos.y() - reference.y()
                );
            }

            double age = last < 0
                    ? -1
                    : (entry.timestampNanos() - last) / 1_000_000.0;

            rows.add(new Row(tick + 1, errors[1][compared], update, age));
            compared++;
        }

        String counts = "matched=" + matched + "/" + SAMPLES
                + " | compared=" + compared + "/" + comparable;

        if (seen != SAMPLES || matched != SAMPLES) {
            return "incomplete | retained=" + seen + "/" + SAMPLES
                    + " | " + counts;
        }

        rows.sort(Comparator.comparingDouble(Row::error).reversed());
        var details = new StringBuilder();

        // Every comparable sample belongs to exactly one age group.
        details.append(ageSummary(rows, "under50ms", 0, 50));
        details.append(ageSummary(rows, "50toUnder100ms", 50, 100));
        details.append(ageSummary(rows, "100msPlus", 100, Double.POSITIVE_INFINITY));
        details.append(ageSummary(rows, "unknown", Double.NEGATIVE_INFINITY, 0));

        for (var row : rows.subList(0, 5)) {
            String age = row.ageMs() < 0
                    ? "unknown"
                    : String.format(Locale.ROOT, "%.1fms", row.ageMs());

            details.append(String.format(
                    Locale.ROOT,
                    "%n[MovementProbe] tick=%d earlier1=%.5f update=%s age=%s",
                    row.tick(), row.error(), row.update(), age
            ));
        }

        return counts + " | median/p95/max in blocks"
                + " | same=" + summary(errors[0])
                + " | earlier1=" + summary(errors[1])
                + " | earlier2=" + summary(errors[2]) + details;
    }

    private static String ageSummary(
            List<Row> rows,
            String label,
            double from,
            double until
    ) {
        double[] errors = rows.stream()
                .filter(row -> row.ageMs() >= from && row.ageMs() < until)
                .mapToDouble(Row::error)
                .toArray();

        String prefix = "\n[MovementProbe] age=" + label + " | n=" + errors.length;

        if (errors.length == 0) {
            return prefix + " | earlier1 median/p95/max=n/a";
        }

        return prefix + " | earlier1 median/p95/max=" + summary(errors);
    }

    private static String summary(double[] errors) {
        Arrays.sort(errors);

        int n = errors.length;
        double median = (errors[(n - 1) / 2] + errors[n / 2]) / 2;
        double p95 = errors[(int) Math.ceil(0.95 * n) - 1];

        return String.format(
                Locale.ROOT,
                "%.5f/%.5f/%.5f",
                median,
                p95,
                errors[n - 1]
        );
    }
}