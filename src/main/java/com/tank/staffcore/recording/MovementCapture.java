package com.tank.staffcore.recording;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDamageEvent;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityHeadLook;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityVelocity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerHurtAnimation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSwingAnimation;
import com.tank.staffcore.managers.RecordingManager;

public final class MovementCapture extends PacketListenerAbstract {

    private static final EnumSet<Server> TRACKED = EnumSet.of(
            Server.ENTITY_RELATIVE_MOVE,
            Server.ENTITY_RELATIVE_MOVE_AND_ROTATION,
            Server.ENTITY_ROTATION,
            Server.ENTITY_HEAD_LOOK,
            Server.SPAWN_ENTITY,
            Server.DESTROY_ENTITIES,
            Server.ENTITY_TELEPORT,
            Server.ENTITY_POSITION_SYNC,
            Server.ENTITY_VELOCITY,
            Server.ENTITY_ANIMATION,
            Server.SWING_ANIMATION,
            Server.HURT_ANIMATION,
            Server.DAMAGE_EVENT,
            Server.ENTITY_EQUIPMENT,
            Server.ENTITY_METADATA,
            Server.SOUND_EFFECT,
            Server.ENTITY_SOUND_EFFECT,
            Server.PARTICLE
    );

    private final RecordingManager recordings;

    private final EnumMap<Server, AtomicInteger> counts =
            new EnumMap<>(Server.class);

    private final ArrayBlockingQueue<RecordingEvent> samples =
            new ArrayBlockingQueue<>(24);

    private volatile Integer debugEntityId;

    private MovementCapture(
            RecordingManager recordings,
            boolean debug
    ) {
        super(PacketListenerPriority.MONITOR);

        this.recordings = recordings;

        if (debug) {
            for (Server type : TRACKED) {
                counts.put(type, new AtomicInteger());
            }
        }
    }

    public static Runnable register(RecordingManager recordings) {

        var plugin = JavaPlugin.getProvidingPlugin(MovementCapture.class);

        var events = PacketEvents.getAPI().getEventManager();

        boolean debug = plugin.getConfig().getBoolean(
                "recording.debug", false
        );

        String name = plugin.getConfig().getString(
                "recording.debug-player", ""
        ).trim();

        var listener = new MovementCapture(recordings, debug);

        BukkitTask task = debug
                ? plugin.getServer().getScheduler().runTaskTimer(
                        plugin,
                        () -> listener.logCounts(plugin, name),
                        1L,
                        100L
                )
                : null;

        events.registerListener(listener);

        return () -> {

            events.unregisterListener(listener);

            if (task != null) {
                task.cancel();
            }
        };
    }

    private void logCounts(
            JavaPlugin plugin,
            String name
    ) {

        var target = name.isEmpty()
                ? null
                : plugin.getServer().getPlayerExact(name);

        debugEntityId = target == null
                ? null
                : target.getEntityId();

        for (int i = 0; i < 24; i++) {

            var sample = samples.poll();

            if (sample == null) {
                break;
            }

            plugin.getLogger().info(
                    "[Recording] " + name + " | " + sample
            );
        }

        var line = new StringJoiner(" | ");

        counts.forEach((type, counter) -> {

            int total = counter.getAndSet(0);

            if (total > 0) {
                line.add(type.name() + "=" + total);
            }
        });

        if (line.length() > 0) {

            plugin.getLogger().info(
                    "[Recording] Last 100 ticks, all observers | " + line
            );
        }
    }

    private void sample(
            int entityId,
            RecordingEvent change
    ) {

        Integer target = debugEntityId;

        if (target != null && entityId == target) {
            samples.offer(change);
        }
    }

    public record Move(
            int entityId,
            double dx,
            double dy,
            double dz,
            boolean onGround
    ) implements RecordingEvent {}

    public record MoveAndTurn(
            int entityId,
            double dx,
            double dy,
            double dz,
            float yaw,
            float pitch,
            boolean onGround
    ) implements RecordingEvent {}

    public record Turn(
            int entityId,
            float yaw,
            float pitch,
            boolean onGround
    ) implements RecordingEvent {}

    public record HeadTurn(
            int entityId,
            float headYaw
    ) implements RecordingEvent {}

    public record Vec(
            double x,
            double y,
            double z
    ) {
        static Vec copy(Vector3d v) {

            return new Vec(
                    v.getX(),
                    v.getY(),
                    v.getZ()
            );
        }
    }

    public record Spawn(
            int entityId,
            UUID uuid,
            String type,
            Vec position,
            float yaw,
            float pitch,
            float headYaw,
            int data,
            Vec velocity
    ) implements RecordingEvent {}

    public record Remove(
            int entityId
    ) implements RecordingEvent {}

    public record Teleport(
            int entityId,
            Vec position,
            Vec velocity,
            float yaw,
            float pitch,
            int relativeMask,
            boolean onGround
    ) implements RecordingEvent {}

    public record PositionSync(
            int entityId,
            Vec position,
            Vec velocity,
            float yaw,
            float pitch,
            boolean onGround
    ) implements RecordingEvent {}

    public record Velocity(
            int entityId,
            Vec velocity
    ) implements RecordingEvent {}

    public record Animation(
            int entityId,
            String type
    ) implements RecordingEvent {}

    public record Swing(
            int entityId,
            String hand,
            String type,
            int durationTicks
    ) implements RecordingEvent {}

    public record Hurt(
            int entityId,
            float yaw
    ) implements RecordingEvent {}

    public record Damage(
            int entityId,
            String damageType,
            int rawCauseId,
            int rawDirectId,
            Vec sourcePosition
    ) implements RecordingEvent {}

    @Override
    public void onPacketSend(PacketSendEvent event) {

        if (event.isCancelled()
                || !(event.getPacketType() instanceof Server type)
                || !TRACKED.contains(type)) {

            return;
        }

        UUID observer = event.getUser().getUUID();

        if (observer == null) {
            return;
        }

        RecordingSession session = recordings
                .getSession(observer)
                .orElse(null);

        if (session == null) {
            return;
        }

        switch (type) {

            case ENTITY_EQUIPMENT -> {

                var change = AppearanceCapture.equipment(event);

                session.record(change);

                sample(change.entityId(), change);
            }

            case ENTITY_METADATA -> {

                var change = AppearanceCapture.metadata(event);

                if (change == null) {
                    return;
                }

                session.record(change);

                sample(change.entityId(), change);
            }

            case SOUND_EFFECT -> {

                session.record(
                        EffectsCapture.worldSound(event)
                );
            }

            case ENTITY_SOUND_EFFECT -> {

                session.record(
                        EffectsCapture.entitySound(event)
                );
            }

            case PARTICLE -> {

                session.record(
                        EffectsCapture.particles(event)
                );
            }

            case ENTITY_RELATIVE_MOVE -> {

                var p = new WrapperPlayServerEntityRelativeMove(event);

                session.record(new Move(
                        p.getEntityId(),
                        p.getDeltaX(),
                        p.getDeltaY(),
                        p.getDeltaZ(),
                        p.isOnGround()
                ));
            }

            case ENTITY_RELATIVE_MOVE_AND_ROTATION -> {

                var p =
                        new WrapperPlayServerEntityRelativeMoveAndRotation(event);

                session.record(new MoveAndTurn(
                        p.getEntityId(),
                        p.getDeltaX(),
                        p.getDeltaY(),
                        p.getDeltaZ(),
                        p.getYaw(),
                        p.getPitch(),
                        p.isOnGround()
                ));
            }

            case ENTITY_ROTATION -> {

                var p = new WrapperPlayServerEntityRotation(event);

                session.record(new Turn(
                        p.getEntityId(),
                        p.getYaw(),
                        p.getPitch(),
                        p.isOnGround()
                ));
            }

            case ENTITY_HEAD_LOOK -> {

                var p = new WrapperPlayServerEntityHeadLook(event);

                session.record(new HeadTurn(
                        p.getEntityId(),
                        p.getHeadYaw()
                ));
            }

            case SPAWN_ENTITY -> {

                var p = new WrapperPlayServerSpawnEntity(event);

                session.record(new Spawn(
                        p.getEntityId(),
                        p.getUUID().orElse(null),
                        p.getEntityType().getName().toString(),
                        Vec.copy(p.getPosition()),
                        p.getYaw(),
                        p.getPitch(),
                        p.getHeadYaw(),
                        p.getData(),
                        p.getVelocity().map(Vec::copy).orElse(null)
                ));
            }

            case DESTROY_ENTITIES -> {

                var p = new WrapperPlayServerDestroyEntities(event);

                for (int id : p.getEntityIds()) {

                    session.record(new Remove(id));
                }
            }

            case ENTITY_TELEPORT -> {

                var p = new WrapperPlayServerEntityTeleport(event);

                var flags = p.getRelativeFlags();

                session.record(new Teleport(
                        p.getEntityId(),
                        Vec.copy(p.getPosition()),
                        Vec.copy(p.getDeltaMovement()),
                        p.getYaw(),
                        p.getPitch(),
                        flags == null ? 0 : flags.getFullMask(),
                        p.isOnGround()
                ));
            }

            case ENTITY_POSITION_SYNC -> {

                var p = new WrapperPlayServerEntityPositionSync(event);

                var values = p.getValues();

                session.record(new PositionSync(
                        p.getId(),
                        Vec.copy(values.getPosition()),
                        Vec.copy(values.getDeltaMovement()),
                        values.getYaw(),
                        values.getPitch(),
                        p.isOnGround()
                ));
            }

            case ENTITY_VELOCITY -> {

                var p = new WrapperPlayServerEntityVelocity(event);

                session.record(new Velocity(
                        p.getEntityId(),
                        Vec.copy(p.getVelocity())
                ));
            }

            case ENTITY_ANIMATION -> {

                var p = new WrapperPlayServerEntityAnimation(event);

                var animation = p.getType();

                session.record(new Animation(
                        p.getEntityId(),
                        animation == null
                                ? "UNKNOWN"
                                : animation.name()
                ));
            }

            case SWING_ANIMATION -> {

                var p = new WrapperPlayServerSwingAnimation(event);

                var animation = p.getAnimation();

                session.record(new Swing(
                        p.getEntityId(),
                        p.getHand().name(),
                        animation.getType().name(),
                        animation.getDuration()
                ));
            }

            case HURT_ANIMATION -> {

                var p = new WrapperPlayServerHurtAnimation(event);

                session.record(new Hurt(
                        p.getEntityId(),
                        p.getYaw()
                ));
            }

            case DAMAGE_EVENT -> {

                var p = new WrapperPlayServerDamageEvent(event);

                var source = p.getSourcePosition();

                var damage = p.getSourceType();

                session.record(new Damage(
                        p.getEntityId(),
                        damage == null
                                ? "unknown"
                                : damage.getName().toString(),
                        p.getSourceCauseId(),
                        p.getSourceDirectId(),
                        source == null ? null : Vec.copy(source)
                ));
            }
        }

        var counter = counts.get(type);

        if (counter != null) {
            counter.incrementAndGet();
        }
    }
}