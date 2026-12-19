package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.function.Consumer;
import java.util.function.Function;

public record ClipSettings(

        int lifetimeSeconds,

        int perOwner,

        int total,

        int memoryMiB,

        int cleanupSeconds

) {

    // Read and validate clip storage settings.
    public static ClipSettings read(
            Function<String, Object> get,
            Consumer<String> warn
    ) {

        return new ClipSettings(

                value(
                        get,
                        warn,
                        "lifetime-seconds",
                        900
                ),

                value(
                        get,
                        warn,
                        "max-per-owner",
                        3
                ),

                value(
                        get,
                        warn,
                        "max-total",
                        12
                ),

                value(
                        get,
                        warn,
                        "memory-mib",
                        256
                ),

                value(
                        get,
                        warn,
                        "cleanup-seconds",
                        30
                )
        );
    }

    // Retrieve a positive integer from the configuration.
    private static int value(
            Function<String, Object> get,
            Consumer<String> warn,
            String key,
            int fallback
    ) {

        String path = "recording.clips." + key;

        Object raw = get.apply(path);

        if (raw instanceof Integer n && n > 0) {

            return n;
        }

        // Missing settings silently use their default values.
        // Invalid settings generate a console warning.
        if (raw != null) {

            warn.accept(
                    "Invalid "
                            + path
                            + ". Using "
                            + fallback
            );
        }

        return fallback;
    }

    // Convert the cleanup interval into server ticks.
    public long cleanupTicks() {

        return cleanupSeconds * 20L;
    }

    // Construct a clip manager using the validated settings.
    public ClipManager createManager() {

        return new ClipManager(

                Duration.ofSeconds(
                        lifetimeSeconds
                ),

                perOwner,

                total,

                memoryMiB * 1024L * 1024L
        );
    }
}