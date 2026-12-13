package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.Map;

public record PlaybackFrame(

        Duration time,
        
        CameraFrame camera,

        Map<Integer, Entity> entities,

        List<RecordedEntry<RecordingEvent>> effects
) {

    public PlaybackFrame {

        entities = Map.copyOf(entities);

        effects = List.copyOf(effects);
    }

    public record Entity(

            EntityBaseline.State recorded,

            MovementCapture.Vec position,

            RotationTrack.Rotation rotation
    ) {}
}
