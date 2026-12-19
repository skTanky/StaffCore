package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.regex.Pattern;

public final class ClipDuration {

    // Accept minutes, seconds or a combination of both.
    private static final Pattern FORMAT = Pattern.compile(

            "(?:([0-9]+)m)?(?:([0-9]+)s)?",

            Pattern.CASE_INSENSITIVE
    );

    private ClipDuration() {}

    // Different reasons a duration might be rejected.
    public enum Reason {

        FORMAT,

        ZERO,

        TOO_LONG,

        INSUFFICIENT_HISTORY
    }

    // Preserve the rejection reason for command handling.
    public static final class Invalid
            extends IllegalArgumentException {

        public final Reason reason;

        private Invalid(
                Reason reason,
                String message
        ) {

            super(message);

            this.reason = reason;
        }
    }

    // Parse a duration using an actual recording session.
    public static Duration parse(
            String input,
            RecordingSession session
    ) {

        return parse(

                input,

                session.getRetention(),

                session.getAvailableDuration()
        );
    }

    // Parse a duration using explicit recording limits.
    public static Duration parse(
            String input,
            Duration maximum,
            Duration available
    ) {

        // Validate the supplied recording limits.
        if (maximum.isNegative()
                || maximum.isZero()
                || available.isNegative()) {

            throw new IllegalArgumentException(
                    "Invalid recording limits"
            );
        }

        // Remove surrounding whitespace.
        var match = FORMAT.matcher(
                input == null
                        ? ""
                        : input.strip()
        );

        // Reject unsupported formats and empty inputs.
        if (!match.matches()
                || match.group().isEmpty()) {

            throw new Invalid(

                    Reason.FORMAT,

                    "Use a duration like 30s, 1m or 1m30s."
            );
        }

        Duration length;

        try {

            // Extract the minutes component.
            long minutes = match.group(1) == null

                    ? 0

                    : Long.parseLong(
                            match.group(1)
                    );

            // Extract the seconds component.
            long seconds = match.group(2) == null

                    ? 0

                    : Long.parseLong(
                            match.group(2)
                    );

            // When minutes are provided, the seconds
            // component must be between 0 and 59.
            if (match.group(1) != null
                    && seconds >= 60) {

                throw new Invalid(

                        Reason.FORMAT,

                        "Use 0-59 seconds after minutes."
                );
            }

            // Convert both components into a Duration.
            length = Duration.ofMinutes(minutes)
                    .plusSeconds(seconds);

        } catch (NumberFormatException | ArithmeticException ex) {

            // Prevent excessively large numbers
            // from overflowing the duration calculation.
            throw tooLong(maximum);
        }

        // Reject zero-length clips.
        if (length.isZero()) {

            throw new Invalid(

                    Reason.ZERO,

                    "Clip duration must be positive."
            );
        }

        // Enforce the configured recording limit.
        if (length.compareTo(maximum) > 0) {

            throw tooLong(maximum);
        }

        // Ensure enough recording history exists.
        if (length.compareTo(available) > 0) {

            throw new Invalid(

                    Reason.INSUFFICIENT_HISTORY,

                    "Only "
                            + available.toSeconds()
                            + " full seconds of recording available."
            );
        }

        return length;
    }

    // Generate a consistent maximum-duration error.
    private static Invalid tooLong(
            Duration maximum
    ) {

        return new Invalid(

                Reason.TOO_LONG,

                "Maximum clip duration is "
                        + maximum.toSeconds()
                        + "s."
        );
    }
}