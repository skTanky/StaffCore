package com.tank.staffcore.recording;

import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Client;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerRotation;
import com.tank.staffcore.managers.RecordingManager;
import com.tank.staffcore.recording.MovementCapture.Vec;

public final class CameraInputCapture extends PacketListenerAbstract {

    public record Feet(
            double x,
            double y,
            double z
    ) {}

    public record Look(
            float yaw,
            float pitch
    ) {}

    public record Input(
            Feet feet,
            Look look,
            boolean onGround
    ) implements RecordingEvent {}

    public record Correction(
            int teleportId,
            Vec position,
            Vec velocity,
            Look look,
            int relativeMask
    ) implements RecordingEvent {}

    public record Confirmation(
            int teleportId,
            Feet feet,
            Look look
    ) implements RecordingEvent {}

    public record Rotation(
            Look look,
            boolean relativeYaw,
            boolean relativePitch
    ) implements RecordingEvent {}

    private record Trace(
            UUID observer,
            RecordingEvent change
    ) {}

    private final ArrayBlockingQueue<Trace> traces =
            new ArrayBlockingQueue<>(8);

    private final RecordingManager recordings;
    private final boolean debug;

    private final AtomicInteger moves = new AtomicInteger();
    private final AtomicInteger turns = new AtomicInteger();
    private final AtomicInteger both = new AtomicInteger();

    private final AtomicReference<Input> last =
            new AtomicReference<>();

    public CameraInputCapture(
            RecordingManager recordings,
            boolean debug
    ) {
        super(PacketListenerPriority.MONITOR);

        this.recordings = recordings;
        this.debug = debug;
    }

    public void register() {

        PacketEvents.getAPI()
                .getEventManager()
                .registerListener(this);
    }

    public void unregister() {

        PacketEvents.getAPI()
                .getEventManager()
                .unregisterListener(this);
    }

    private void save(
            RecordingSession session,
            RecordingEvent change
    ) {

        session.record(change);

        if (debug) {

            traces.offer(new Trace(
                    session.getObserverId(),
                    change
            ));
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {

        var type = event.getPacketType();

        if (event.isCancelled()
                || (type != Server.PLAYER_POSITION_AND_LOOK
                && type != Server.PLAYER_ROTATION)) {

            return;
        }

        var id = event.getUser().getUUID();

        if (id == null) {
            return;
        }

        var session = recordings
                .getSession(id)
                .orElse(null);

        if (session == null) {
            return;
        }

        if (type == Server.PLAYER_ROTATION) {

            var p = new WrapperPlayServerPlayerRotation(event);

            save(session, new Rotation(
                    new Look(
                            p.getYaw(),
                            p.getPitch()
                    ),
                    p.isRelativeYaw(),
                    p.isRelativePitch()
            ));

            return;
        }

        var p = new WrapperPlayServerPlayerPositionAndLook(event);

        save(session, new Correction(
                p.getTeleportId(),
                Vec.copy(p.getPosition()),
                Vec.copy(p.getDeltaMovement()),
                new Look(
                        p.getYaw(),
                        p.getPitch()
                ),
                p.getRelativeFlags().getFullMask()
        ));
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {

        var type = event.getPacketType();

        if (event.isCancelled()
                || (type != Client.TELEPORT_CONFIRM
                && !WrapperPlayClientPlayerFlying.isFlying(type))) {

            return;
        }

        var id = event.getUser().getUUID();

        if (id == null) {
            return;
        }

        var session = recordings
                .getSession(id)
                .orElse(null);

        if (session == null) {
            return;
        }

        if (type == Client.TELEPORT_CONFIRM) {

            var p = new WrapperPlayClientTeleportConfirm(event);

            Feet feet = null;
            Look look = null;

            if (p.getServerVersion().isNewerThanOrEquals(
                    ServerVersion.V_26_3
            )) {

                if (Double.isFinite(p.getX())
                        && Double.isFinite(p.getY())
                        && Double.isFinite(p.getZ())) {

                    feet = new Feet(
                            p.getX(),
                            p.getY(),
                            p.getZ()
                    );
                }

                if (Float.isFinite(p.getYaw())
                        && Float.isFinite(p.getPitch())) {

                    look = new Look(
                            p.getYaw(),
                            p.getPitch()
                    );
                }
            }

            save(session, new Confirmation(
                    p.getTeleportId(),
                    feet,
                    look
            ));

            return;
        }

        var packet = new WrapperPlayClientPlayerFlying(event);

        boolean moved = packet.hasPositionChanged();
        boolean turned = packet.hasRotationChanged();

        if (!moved && !turned) {
            return;
        }

        var location = packet.getLocation();

        Feet feet = null;
        Look look = null;

        if (moved) {

            var p = location.getPosition();

            if (!Double.isFinite(p.getX())
                    || !Double.isFinite(p.getY())
                    || !Double.isFinite(p.getZ())) {

                return;
            }

            feet = new Feet(
                    p.getX(),
                    p.getY(),
                    p.getZ()
            );
        }

        if (turned) {

            float yaw = location.getYaw();
            float pitch = location.getPitch();

            if (!Float.isFinite(yaw)
                    || !Float.isFinite(pitch)) {

                return;
            }

            look = new Look(
                    yaw,
                    pitch
            );
        }

        var input = new Input(
                feet,
                look,
                packet.isOnGround()
        );

        session.record(input);

        if (debug) {

            if (moved && turned) {

                both.incrementAndGet();

            } else if (moved) {

                moves.incrementAndGet();

            } else {

                turns.incrementAndGet();
            }

            last.set(input);
        }
    }

    public String report() {

        var changes = new StringBuilder();

        for (int i = 0; i < 8; i++) {

            var trace = traces.poll();

            if (trace == null) {
                break;
            }

            changes.append(" | ")
                    .append(trace.observer())
                    .append(" ")
                    .append(trace.change());
        }

        return "[CameraInput] All observers"
                + " | position=" + moves.getAndSet(0)
                + " | rotation=" + turns.getAndSet(0)
                + " | both=" + both.getAndSet(0)
                + " | last=" + last.getAndSet(null)
                + changes;
    }
}