package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ClipPlayback {
    
    private record Tracks(

            EntityTrack movement,

            RotationTrack rotation

    ) {}

    private final ClipCursor cursor;

    private final CameraTrack camera;

    private final Map<Integer, Tracks> tracks =
            new HashMap<>();

    public ClipPlayback(
        RecordingClip clip,
        int... entityIds
    ) {

        cursor = new ClipCursor(clip);

        camera = new CameraTrack(clip);

        // build movement and rotation tracks for each selected entity
        for (int id : entityIds) {

            tracks.computeIfAbsent(
                    id,

                    key -> new Tracks(
                            
                            new EntityTrack(
                                    clip,
                                    key
                            ),

                            new RotationTrack(
                                    clip,
                                    key
                            )
                    )
            );
        }
    }

    // jump directly to a timestamp
    public PlaybackFrame seek(Duration time) {

        cursor.seek(time);

        return frame(
                time,
                List.of()
        );
    }

    // advance playback and collect one-time effects
    public PlaybackFrame advanceTo(Duration time) {

        return frame(
                time,
                cursor.advanceTo(time)
        );
    }

    // combine all reconstruction systems
    private PlaybackFrame frame(
            Duration time,
            List<RecordedEntry<RecordingEvent>> effects
    ) {

        var entities =
                new HashMap<Integer, PlaybackFrame.Entity>();
        
        tracks.forEach((id, track) -> {

            // retrieve the recorded entity state
            var recorded = cursor.entity(id);

            if (recorded != null) {

                entities.put(

                        id,

                        new PlaybackFrame.Entity(

                                recorded,

                                track.movement().at(time),

                                track.rotation().at(time)
                        )
                );
            }
        });

        return new PlaybackFrame(
                
                time,

                camera.at(time),

                entities,

                effects
        );
    }
}
