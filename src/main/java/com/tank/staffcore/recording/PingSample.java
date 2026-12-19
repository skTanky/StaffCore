package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

import org.bukkit.entity.Player;

public record PingSample(

        Reading observer,

        List<Reading> targets

) implements RecordingEvent {

    // One player's latency at the time of capture.
    public record Reading(

            UUID id,

            String name,

            int ms

    ) {

        static Reading read(Player player) {

            return new Reading(
                    player.getUniqueId(),
                    player.getName(),
                    player.getPing()
            );
        }

        // Format the reading for debug output.
        String label() {

            return name
                    + "="
                    + (ms < 0
                            ? "unknown"
                            : ms + "ms");
        }
    }

    // Prevent later modifications to the target list.
    public PingSample {

        targets = List.copyOf(targets);
    }

    // Called only on the server thread.
    public static PingSample capture(Player observer) {

        var targets = new ArrayList<Reading>();

        // Find players currently tracked by this observer.
        for (Player target : observer.getWorld().getPlayers()) {

            if (target.equals(observer)
                    || !observer.canSee(target)
                    || !target.getTrackedBy().contains(observer)) {

                continue;
            }

            targets.add(
                    Reading.read(target)
            );
        }

        return new PingSample(
                Reading.read(observer),
                targets
        );
    }

    // Retrieve a particular player's recorded ping.
    public OptionalInt ping(UUID id) {

        if (observer.id().equals(id)) {

            return valid(observer.ms());
        }

        for (var target : targets) {

            if (target.id().equals(id)) {

                return valid(target.ms());
            }
        }

        // Player was not observed during this measurement.
        return OptionalInt.empty();
    }

    // Preserve legitimate zero-ping readings.
    // Negative values represent unavailable measurements.
    private static OptionalInt valid(int ms) {

        return ms < 0
                ? OptionalInt.empty()
                : OptionalInt.of(ms);
    }

    // Generate a concise debug report.
    public String report() {

        return "[Ping] observer="
                + observer.label()

                + " tracked="
                + targets.size()

                + " targets="
                + targets.stream()
                        .limit(5)
                        .map(Reading::label)
                        .toList();
    }
}