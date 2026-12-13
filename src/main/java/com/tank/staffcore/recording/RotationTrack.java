package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.TreeMap;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;

public final class RotationTrack {

    private static final long TICK = 50_000_000L;

    public record Rotation(
            float yaw,
            float pitch,
            float headYaw
    ) {}

    private record Angle(
            float from,
            float to,
            boolean smooth
    ) {

        float value(
                long elapsed,
                boolean wrap
        ) {

            if (!smooth || elapsed >= TICK) {

                return to;
            }

            double delta = (double) to - from;

            // find shortest horz. rotation
            if (wrap) {

                delta %= 360;

                if (delta > 180) {

                    delta -= 360;
                }

                if (delta < -180) {

                    delta += 360;
                }
            }

            return (float) (
                    from + delta * elapsed / TICK
            );
        }
    }

    private record Body(
            Angle yaw,
            Angle pitch
    ) {}

    private final Duration duration;

    private final TreeMap<Long, Body> bodies =
            new TreeMap<>();

    private final TreeMap<Long, Angle> heads =
            new TreeMap<>();

    public RotationTrack(
            RecordingClip clip,
            int id
    ) {

        duration = clip.duration();

        var state = clip.baseline();

        // load initial rotation
        snap(
                0,
                state.get(id)
        );

        for (var entry : clip.events()) {

            long time = entry.timestampNanos();

            var event = entry.data();

            // process only rotation-related events for this entity
            boolean relevant = switch (event) {

                case Turn e ->
                        e.entityId() == id;

                case MoveAndTurn e ->
                        e.entityId() == id;

                case HeadTurn e ->
                        e.entityId() == id;

                case Teleport e ->
                        e.entityId() == id;

                case PositionSync e ->
                        e.entityId() == id;

                case Spawn e ->
                        e.entityId() == id;

                case Remove e ->
                        e.entityId() == id;

                default -> false;
            };

            if (!relevant) {

                continue;
            }

            // current visual rotation
            var before = sample(time);

            // calc packet destination rotation
            if (!state.apply(event)) {

                continue;
            }

            var after = state.get(id);

            // spawn n removal instant
            if (event instanceof Spawn
                    || event instanceof Remove) {

                snap(
                        time,
                        after
                );

            // handle indep. head rotation
            } else if (event instanceof HeadTurn head) {

                heads.put(
                        time,

                        new Angle(
                                before.headYaw(),
                                head.headYaw(),
                                true
                        )
                );

            } else {

                boolean smooth =
                        event instanceof Turn
                                || event instanceof MoveAndTurn;

                bodies.put(
                        time,

                        new Body(

                                new Angle(
                                        before.yaw(),
                                        after.yaw(),
                                        smooth
                                ),

                                new Angle(
                                        before.pitch(),
                                        after.pitch(),
                                        smooth
                                )
                        )
                );
            }
        }
    }

    private void snap(
            long time,
            EntityBaseline.State state
    ) {

        // entity doesn't exist currently
        if (state == null) {

            bodies.put(time, null);

            heads.put(time, null);

            return;
        }

        bodies.put(
                time,

                new Body(

                        new Angle(
                                state.yaw(),
                                state.yaw(),
                                false
                        ),

                        new Angle(
                                state.pitch(),
                                state.pitch(),
                                false
                        )
                )
        );

        Float head = state.headYaw();

        heads.put(
                time,

                head == null
                        ? null
                        : new Angle(
                                head,
                                head,
                                false
                        )
        );
    }

    public Rotation at(Duration offset) {

        if (offset.isNegative()
                || offset.compareTo(duration) > 0) {

            throw new IllegalArgumentException(
                    "Time outside clip: " + offset
            );
        }

        return sample(
                offset.toNanos()
        );
    }

    private Rotation sample(long time) {

        var body = bodies.floorEntry(time);

        if (body.getValue() == null) {

            return null;
        }

        long elapsed = time - body.getKey();

        // interpolate horz. rotation
        float yaw = body.getValue()
                .yaw()
                .value(elapsed, true);

        // interpolate vert. rotation
        float pitch = body.getValue()
                .pitch()
                .value(elapsed, false);

        // interpolate indep. head rotation
        var head = heads.floorEntry(time);

        float headYaw = head.getValue() == null

                ? yaw

                : head.getValue().value(
                        time - head.getKey(),
                        true
                );

        return new Rotation(
                yaw,
                pitch,
                headYaw
        );
    }
}