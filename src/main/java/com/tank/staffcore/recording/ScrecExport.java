package com.tank.staffcore.recording;

import java.time.Instant;

public final class ScrecExport {

    private ScrecExport() {}

    // construct a recording header from saved evidence
    public static ScrecHeader header(
            ClipManager.Saved saved,
            Instant exportedAt
    ) {

        // retrieve the saved evidence
        var evidence = saved.evidence();

        var clip = evidence.clip();

        // retrieve the recorded world
        var world = clip.terrain().worldId();

        // ensure the starting camera belongs to
        // the same world as the recorded terrain
        if (clip.camera() == null
                || !world.equals(clip.camera().worldId())) {

            throw new IllegalArgumentException(
                    "Missing or mismatched starting camera"
            );
        }

        // construct the binary recording header
        return new ScrecHeader(

                // Unique clip ID
                saved.id(),

                // Recording staff member
                saved.owner(),

                // Recording world
                world,

                // Export timestamp
                exportedAt.toEpochMilli(),

                // Recording duration
                clip.duration().toNanos(),

                // Total recording events
                clip.events().size(),

                // Server performance measurements
                evidence.samples().size(),

                // Pending terrain chunks
                clip.pendingChunks(),

                // Missed terrain chunks
                clip.missedChunks()
        );
    }
}