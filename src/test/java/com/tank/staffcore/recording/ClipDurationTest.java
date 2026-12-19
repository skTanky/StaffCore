package com.tank.staffcore.recording;

import java.time.Duration;

import static com.tank.staffcore.recording.ClipDuration.Reason.FORMAT;
import static com.tank.staffcore.recording.ClipDuration.Reason.INSUFFICIENT_HISTORY;
import static com.tank.staffcore.recording.ClipDuration.Reason.TOO_LONG;
import static com.tank.staffcore.recording.ClipDuration.Reason.ZERO;

public class ClipDurationTest {

    private static final Duration MAX =
            Duration.ofSeconds(120);

    public static void main(String[] args) {

        // Test 1 - Basic seconds.
        accept(
                "30s",
                30
        );

        // Test 2 - Sixty seconds.
        accept(
                "60s",
                60
        );

        // Test 3 - Basic minutes.
        accept(
                "1m",
                60
        );

        // Test 4 - Combined duration.
        accept(
                "1m30s",
                90
        );

        // Test 5 - Maximum configured minutes.
        accept(
                "2m",
                120
        );

        // Test 6 - Maximum configured seconds.
        accept(
                "120s",
                120
        );

        // Test 7 - Uppercase and surrounding whitespace.
        accept(
                " 1M05S ",
                65
        );

        // Test 8 - Explicit zero seconds.
        accept(
                "1m0s",
                60
        );

        // Test 9 - Missing input.
        reject(
                null,
                MAX,
                FORMAT
        );

        // Test 10 - Blank input.
        reject(
                " ",
                MAX,
                FORMAT
        );

        // Test 11 - Missing unit.
        reject(
                "30",
                MAX,
                FORMAT
        );

        // Test 12 - Decimal duration.
        reject(
                "1.5m",
                MAX,
                FORMAT
        );

        // Test 13 - Negative duration.
        reject(
                "-5s",
                MAX,
                FORMAT
        );

        // Test 14 - Internal whitespace.
        reject(
                "1m 30s",
                MAX,
                FORMAT
        );

        // Test 15 - Incorrect unit order.
        reject(
                "30s1m",
                MAX,
                FORMAT
        );

        // Test 16 - Invalid combined seconds.
        reject(
                "1m60s",
                MAX,
                FORMAT
        );

        // Test 17 - Zero duration.
        reject(
                "0m0s",
                MAX,
                ZERO
        );

        // Test 18 - Exceeds configured maximum.
        reject(
                "121s",
                MAX,
                TOO_LONG
        );

        // Test 19 - Numeric overflow.
        reject(
                "999999999999999999999s",
                MAX,
                TOO_LONG
        );

        // Test 20 - Duration multiplication overflow.
        reject(
                "9223372036854775807m",
                MAX,
                TOO_LONG
        );

        // Test 21 - No recording history.
        reject(
                "1s",
                Duration.ZERO,
                INSUFFICIENT_HISTORY
        );

        // Test 22 - One nanosecond short.
        reject(
                "30s",

                Duration.ofSeconds(30)
                        .minusNanos(1),

                INSUFFICIENT_HISTORY
        );

        // Test 23 - Custom configured retention.
        var longer = Duration.ofMinutes(3);

        check(
                ClipDuration.parse(
                        "3m",
                        longer,
                        longer
                ).equals(longer),

                "Custom retention"
        );

        // Test 24 - Exact available recording duration.
        var exact = Duration.ofSeconds(30);

        check(
                ClipDuration.parse(
                        "30s",
                        MAX,
                        exact
                ).equals(exact),

                "Exact history boundary"
        );
    }

    // Verify that a valid duration parses correctly.
    private static void accept(
            String text,
            long seconds
    ) {

        check(
                ClipDuration.parse(
                        text,
                        MAX,
                        MAX
                ).equals(
                        Duration.ofSeconds(seconds)
                ),

                text
        );
    }

    // Verify that an invalid duration produces
    // the correct rejection reason.
    private static void reject(
            String text,
            Duration available,
            ClipDuration.Reason expected
    ) {

        try {

            ClipDuration.parse(
                    text,
                    MAX,
                    available
            );

            throw new AssertionError(
                    "Accepted " + text
            );

        } catch (ClipDuration.Invalid ex) {

            check(
                    ex.reason == expected,

                    expected + " for [" + text + "]"
            );
        }
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}