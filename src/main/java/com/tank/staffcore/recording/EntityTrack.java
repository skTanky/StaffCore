package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.TreeMap;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.Path;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class EntityTrack {

     private static final long TICK = 50_000_000L;

    private final Duration duration;

    private final TreeMap<Long, Segment> segments =
            new TreeMap<>();

    private record Segment(
            Vec from,
            Vec to,
            long length
    ) {}

    public EntityTrack(
            RecordingClip clip,
            int id
    ) {

        duration = clip.duration();

        var state = clip.baseline();

        var initial = state.get(id);

        if (initial != null) {

            snap(0, initial.position());
        }

        for (var entry : clip.events()) {

            long time = entry.timestampNanos();

            var event = entry.data();

            // regular relative movement
            if (event instanceof Move m
                    && m.entityId() == id) {

                move(
                        state,
                        id,
                        time,
                        m,
                        m.path()
                );

            // movement containing rotation
            } else if (event instanceof MoveAndTurn m
                    && m.entityId() == id) {

                move(
                        state,
                        id,
                        time,
                        m,
                        m.path()
                );

            // entity disappears
            } else if (event instanceof Remove r
                    && r.entityId() == id) {

                state.apply(event);

                snap(time, null);

            // absolute pos changes
            } else if (
                    (event instanceof Spawn s
                            && s.entityId() == id)

                    || (event instanceof Teleport t
                            && t.entityId() == id)

                    || (event instanceof PositionSync p
                            && p.entityId() == id)
            ) {

                if (state.apply(event)) {

                    snap(
                            time,
                            state.get(id).position()
                    );
                }

            } else if (event instanceof Turn turn
                    && turn.entityId() == id) {

                state.apply(event);
            }
        }
    }

    private void snap(
            long time,
            Vec position
    ) {

        // cancel any movement segments
        segments.tailMap(time, true).clear();

        segments.put(
                time,
                new Segment(
                        position,
                        position,
                        0
                )
        );
    }

    private void move(
            EntityBaseline state,
            int id,
            long time,
            RecordingEvent event,
            Path path
    ) {

        var before = state.get(id);

        if (before == null) {

            return;
        }

        // find current visual pos
        Vec from = positionAt(time);

        // remove future segments interrupted by this update
        segments.tailMap(time, true).clear();

        // regular linear movement
        if (path == null || path.steps().isEmpty()) {

            state.apply(event);

            segments.put(
                    time,

                    new Segment(
                            from,
                            state.get(id).position(),
                            TICK
                    )
            );

            return;
        }

        // handle individual movement steps
        long start = time;

        for (var step : path.steps()) {

            state.apply(new Move(
                    id,

                    step.dxRaw() / 4096.0,
                    step.dyRaw() / 4096.0,
                    step.dzRaw() / 4096.0,

                    false
            ));

            Vec to = state.get(id).position();

            long length =
                    Math.max(0, step.ticks()) * TICK;

            segments.put(
                    start,

                    new Segment(
                            from,
                            to,
                            length
                    )
            );

            start += length;

            from = to;
        }

        if (event instanceof MoveAndTurn m) {

            state.apply(new Turn(
                    id,
                    m.yaw(),
                    m.pitch(),
                    m.onGround()
            ));
        }
    }

    public Vec at(Duration offset) {

        if (offset.isNegative()
                || offset.compareTo(duration) > 0) {

            throw new IllegalArgumentException(
                    "Time outside clip: " + offset
            );
        }

        return positionAt(
                offset.toNanos()
        );
    }

    private Vec positionAt(long time) {

        var entry = segments.floorEntry(time);

        if (entry == null) {

            return null;
        }

        var segment = entry.getValue();

        long elapsed = time - entry.getKey();

        if (elapsed >= segment.length()) {

            return segment.to();
        }

        // calc movement progress
        double t = (double) elapsed / segment.length();

        var a = segment.from();

        var b = segment.to();

        return new Vec(

                a.x() + (b.x() - a.x()) * t,

                a.y() + (b.y() - a.y()) * t,

                a.z() + (b.z() - a.z()) * t
        );
    }
}