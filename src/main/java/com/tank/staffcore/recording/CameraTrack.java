package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

public final class CameraTrack {
    
    private final NavigableMap<Long, Key> frames =
            new TreeMap<>();

    private final Duration duration;

    private record Key(
            CameraFrame frame,
            boolean cut
    ) {}

    public CameraTrack(RecordingClip clip) {

        duration = clip.duration();

        frames.put(
                0L,
                new Key(clip.camera(), true)
        );

        boolean cut = true;

        for (var entry : clip.events()) {

            var event = entry.data();

            if (event instanceof CameraInputCapture.Correction
                    || event instanceof CameraInputCapture.Confirmation
                    || event instanceof CameraInputCapture.Rotation) {

                cut = true;

            } else if (event instanceof CameraFrame frame) {

                long time = entry.timestampNanos();

                var existing = frames.get(time);

                frames.put(
                        time,
                        new Key(
                                frame,
                                cut || (existing != null && existing.cut())
                        )
                );

                cut = false;
            }
        }
    }

    public CameraFrame at(Duration offset) {

        if (offset.isNegative()
                || offset.compareTo(duration) > 0) {
            
            throw new IllegalArgumentException(
                    "Time outside clip: " + offset
            );
        }

        long time = offset.toNanos();

        var left = frames.floorEntry(time);

        var a = left.getValue().frame();

        if (time == left.getKey()) {

            return a;
        }

        var right = frames.higherEntry(time);

        if (right == null || right.getValue().cut()) {

            return a;
        }

        var b = right.getValue().frame();

        if (!a.worldId().equals(b.worldId())
                || !Objects.equals(
                        a.spectatorTarget(),
                        b.spectatorTarget()
                )) {

            return a;
        }

        double t = (double) (time - left.getKey())
                / (right.getKey() - left.getKey());
        
        double turn = ((double) b.yaw() - a.yaw()) % 360.0;

        if (turn > 180) {

            turn -= 360;
        }

        if (turn < -180) {

            turn += 360;
        }

        return new CameraFrame(

                a.worldId(),

                a.x() + (b.x() - a.x()) * t,

                a.y() + (b.y() - a.y()) * t,

                a.z() + (b.z() - a.z()) * t,

                (float) (a.yaw() + turn * t),

                (float) (a.pitch() + (b.pitch() - a.pitch()) * t),

                a.pose(),

                a.flying(),

                a.spectatorTarget()
        );
    }
}
