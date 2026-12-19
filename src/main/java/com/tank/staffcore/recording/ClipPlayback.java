package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Velocity;

public final class ClipPlayback {

    private record Tracks(

            EntityTrack movement,

            RotationTrack rotation

    ) {}

    private final ClipCursor cursor;

    private final CameraTrack camera;

    private final Map<Integer, Tracks> tracks =
            new HashMap<>();

    private final Map<Integer, PlaybackFrame.Entity> fixed;

    private final Set<Integer> changing =
            new HashSet<>();

    public ClipPlayback(
            RecordingClip clip,
            int... entityIds
    ) {

        cursor = new ClipCursor(clip);

        camera = new CameraTrack(clip);

        var baseline = clip.baseline();

        boolean all = entityIds.length == 0;

        var ids = new HashSet<Integer>();

        // Discover entities present at the beginning.
        if (all) {

            ids.addAll(
                    baseline.entityIds()
            );
        }

        // Support manually selected entities.
        for (int id : entityIds) {

            ids.add(id);
        }

        // Group movement events by entity ID.
        var index =
                new HashMap<Integer, List<RecordedEntry<RecordingEvent>>>();

        var animated = new HashSet<Integer>();

        for (var entry : clip.events()) {

            var event = entry.data();

            // Discover newly spawned entities.
            if (all && event instanceof Spawn spawn) {

                ids.add(
                        spawn.entityId()
                );
            }

            // Riders may change vehicle relationships.
            if (event instanceof Passengers passengers) {

                changing.addAll(
                        passengers.riders()
                );

                continue;
            }

            // Identify events capable of modifying an entity.
            Integer id = switch (event) {

                case Spawn e ->
                        e.entityId();

                case Remove e ->
                        e.entityId();

                case Move e ->
                        e.entityId();

                case MoveAndTurn e ->
                        e.entityId();

                case Turn e ->
                        e.entityId();

                case HeadTurn e ->
                        e.entityId();

                case Teleport e ->
                        e.entityId();

                case PositionSync e ->
                        e.entityId();

                case Velocity e ->
                        e.entityId();

                case EquipmentChange e ->
                        e.entityId();

                case MetadataChange e ->
                        e.entityId();

                default -> null;
            };

            if (id == null || !ids.contains(id)) {

                continue;
            }

            changing.add(id);

            // These events are handled by the clip cursor.
            if (event instanceof Velocity
                    || event instanceof EquipmentChange
                    || event instanceof MetadataChange) {

                continue;
            }

            // Store movement and rotation events.
            index.computeIfAbsent(
                    id,
                    key -> new ArrayList<>()
            ).add(entry);

            if (event instanceof Move
                    || event instanceof MoveAndTurn
                    || event instanceof Turn
                    || event instanceof HeadTurn) {

                animated.add(id);
            }
        }

        // Restrict changing entities to selected IDs.
        changing.retainAll(ids);

        var reusable =
                new HashMap<Integer, PlaybackFrame.Entity>();

        // Prepare reusable entity representations.
        for (int id : ids) {

            var state = baseline.get(id);

            if (state == null || state.vehicleId() != null) {

                changing.add(id);

            } else if (!changing.contains(id)) {

                reusable.put(
                        id,
                        fromState(state)
                );
            }
        }

        fixed = Map.copyOf(reusable);

        // Each movement track only needs its own entity events.
        for (int id : animated) {

            var single = new RecordingClip(
                    clip.observerId(),
                    clip.startNanos(),
                    clip.duration(),
                    baseline.forTrack(id),
                    clip.camera(),
                    index.get(id)
            );

            tracks.put(
                    id,
                    new Tracks(
                            new EntityTrack(
                                    single,
                                    id
                            ),
                            new RotationTrack(
                                    single,
                                    id
                            )
                    )
            );
        }
    }

    // Convert a recorded entity into a playback entity.
    private static PlaybackFrame.Entity fromState(
            EntityBaseline.State state
    ) {

        float head = state.headYaw() == null
                ? state.yaw()
                : state.headYaw();

        var rotation = new RotationTrack.Rotation(
                state.yaw(),
                state.pitch(),
                head
        );

        return new PlaybackFrame.Entity(
                state,
                state.position(),
                rotation
        );
    }

    // Used for diagnostics and performance testing.
    int trackCount() {

        return tracks.size();
    }

    // Jump directly to a timestamp without playing old effects.
    public PlaybackFrame seek(Duration time) {

        cursor.seek(time);

        return frame(
                time,
                List.of()
        );
    }

    // Advance playback and collect one-time effects.
    public PlaybackFrame advanceTo(Duration time) {

        return frame(
                time,
                cursor.advanceTo(time)
        );
    }

    // Construct the complete playback frame.
    private PlaybackFrame frame(
            Duration time,
            List<RecordedEntry<RecordingEvent>> effects
    ) {

        var current =
                new HashMap<Integer, PlaybackFrame.Entity>();

        // Only rebuild entities capable of changing.
        for (int id : changing) {

            var state = cursor.entity(id);

            if (state == null) {

                continue;
            }

            var track = tracks.get(id);

            if (track == null) {

                // Equipment, metadata and other state changes.
                current.put(
                        id,
                        fromState(state)
                );

            } else {

                // Movement and rotation interpolation.
                current.put(
                        id,
                        new PlaybackFrame.Entity(
                                state,
                                track.movement().at(time),
                                track.rotation().at(time)
                        )
                );
            }
        }

        // The cursor has already applied terrain events
        // through the requested timestamp.
        return new PlaybackFrame(

                time,

                camera.at(time),

                PlaybackFrame.combine(
                        fixed,
                        current
                ),

                effects,

                cursor.terrain()
        );
    }
}