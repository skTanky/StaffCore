package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.HashMap;

public class ClipSettingsTest {

    public static void main(String[] args) {

        // Simulate a configuration file.
        var config = new HashMap<String, Object>();

        // Collect generated configuration warnings.
        var warnings = new ArrayList<String>();

        // Read an empty configuration.
        var defaults = ClipSettings.read(
                config::get,
                warnings::add
        );

        // Test 1 - Default settings.
        check(
                defaults.equals(
                        new ClipSettings(
                                900,
                                3,
                                12,
                                256,
                                30
                        )
                ),

                "Defaults"
        );

        // Test 2 - Existing configurations remain compatible.
        check(
                warnings.isEmpty(),

                "Old config accepted"
        );

        // Test 3 - Convert seconds into ticks.
        check(
                defaults.cleanupTicks() == 600,

                "Default cleanup period"
        );

        String prefix = "recording.clips.";

        // Create custom storage settings.
        config.put(
                prefix + "lifetime-seconds",
                60
        );

        config.put(
                prefix + "max-per-owner",
                2
        );

        config.put(
                prefix + "max-total",
                5
        );

        config.put(
                prefix + "memory-mib",
                4096
        );

        config.put(
                prefix + "cleanup-seconds",
                5
        );

        var custom = ClipSettings.read(
                config::get,
                warnings::add
        );

        // Test 4 - Custom values are preserved.
        check(
                custom.equals(
                        new ClipSettings(
                                60,
                                2,
                                5,
                                4096,
                                5
                        )
                ),

                "Custom settings"
        );

        // Test 5
        check(
                custom.cleanupTicks() == 100,

                "Custom cleanup period"
        );

        // Construct a manager with custom settings.
        var manager = custom.createManager();

        // Test 6
        check(
                manager.size() == 0

                        && manager.purgeExpired() == 0,

                "Empty cleanup"
        );

        // Supply invalid values.
        config.put(
                prefix + "max-total",
                0
        );

        config.put(
                prefix + "memory-mib",
                -1
        );

        config.put(
                prefix + "cleanup-seconds",
                "5"
        );

        config.put(
                prefix + "max-per-owner",
                2.5
        );

        var mixed = ClipSettings.read(
                config::get,
                warnings::add
        );

        // Test 7 - Preserve valid settings and replace invalid ones.
        check(
                mixed.equals(
                        new ClipSettings(
                                60,
                                3,
                                12,
                                256,
                                30
                        )
                ),

                "Independent fallbacks"
        );

        // Test 8
        check(
                warnings.size() == 4,

                "One warning per invalid setting"
        );

        // Test 9
        check(
                warnings.getFirst().contains(
                        "recording.clips.max-per-owner"
                ),

                "Warning names key"
        );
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