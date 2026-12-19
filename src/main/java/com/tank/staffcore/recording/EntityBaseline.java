package com.tank.staffcore.recording;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.*;

public final class EntityBaseline {

    public record Flags(
            Boolean invisible,
            Boolean glowing,
            Boolean sneaking,
            Boolean sprinting,
            Boolean swimming,
            Boolean gliding
    ) {}

    public record State(
            int entityId,
            UUID uuid,
            String type,
            String playerName,
            Vec position,
            Vec velocity,
            float yaw,
            float pitch,
            Float headYaw,
            String pose,
            Boolean onGround,
            Flags flags,
            Integer vehicleId,
            Map<String, SlotChange> equipment,
            SlotChange droppedItem,
            Integer byteAt8,
            Integer spawnData
    ) {

        public State {
            equipment = Map.copyOf(equipment);
        }

        private State withVehicle(Integer nextVehicle) {
            return new State(
                    entityId, uuid, type, playerName,
                    position, velocity, yaw, pitch, headYaw,
                    pose, onGround, flags, nextVehicle,
                    equipment, droppedItem, byteAt8, spawnData
            );
        }

        public String activeHand() {
            if (!"minecraft:player".equals(type)
                    || byteAt8 == null
                    || (byteAt8 & 1) == 0) {
                return null;
            }

            return (byteAt8 & 2) == 0
                    ? "MAIN_HAND"
                    : "OFF_HAND";
        }

        public SlotChange activeItem() {
            String hand = activeHand();

            if (hand == null) {
                return null;
            }

            var item = equipment.get(hand);

            return item == null
                    || item.amount() <= 0
                    || "minecraft:air".equals(item.item())
                    ? null
                    : item;
        }
    }

    private final UUID worldId;

    private final Map<Integer, State> states =
            new HashMap<>();

    private final Map<UUID, String> names =
            new HashMap<>();

    private final Map<Integer, Set<Integer>> ridersByVehicle =
            new HashMap<>();

    public EntityBaseline(
            PlayerSnapshot players,
            EntitySnapshot entities
    ) {

        worldId = Objects.requireNonNull(players.worldId());

        if (!worldId.equals(entities.worldId())) {
            throw new IllegalArgumentException(
                    "Snapshots belong to different worlds."
            );
        }

        // Load initial players.
        for (var p : players.players()) {

            names.put(p.uuid(), p.name());

            var gear = new HashMap<String, SlotChange>();

            for (var item : p.equipment()) {

                gear.put(
                        item.slot(),

                        new SlotChange(
                                item.slot(),
                                item.type(),
                                item.amount()
                        )
                );
            }

            add(new State(
                    p.entityId(),
                    p.uuid(),
                    "minecraft:player",
                    p.name(),

                    new Vec(
                            p.x(),
                            p.y(),
                            p.z()
                    ),

                    null,

                    p.yaw(),
                    p.pitch(),
                    null,

                    p.pose(),
                    null,

                    new Flags(
                            p.invisible(),
                            p.glowing(),
                            p.sneaking(),
                            p.sprinting(),
                            p.swimming(),
                            p.gliding()
                    ),

                    p.vehicleId(),

                    gear,

                    null,
                    null,
                    null
            ));
        }

        // Load initial non-player entities.
        for (var e : entities.entities()) {

            var gear = new HashMap<String, SlotChange>();

            for (var item : e.equipment()) {
                gear.put(item.slot(), item);
            }

            add(new State(
                    e.entityId(),
                    e.uuid(),
                    e.type(),
                    null,

                    e.position(),
                    e.velocity(),

                    e.yaw(),
                    e.pitch(),
                    null,

                    e.pose(),
                    e.onGround(),

                    new Flags(
                            e.invisible(),
                            e.glowing(),
                            null,
                            null,
                            null,
                            null
                    ),

                    e.vehicleId(),

                    gear,

                    e.droppedItem(),

                    null,
                    null
            ));
        }
    }

    // Restore decoded states and rebuild the vehicle lookup through add().
    static EntityBaseline restore(ScrecBaseline.Snapshot snapshot, Map<UUID, String> known) {
        var result = new EntityBaseline(snapshot.worldId());
        result.names.putAll(known);
        for (var s : snapshot.states().values()) {
            result.add(s);
            if (s.uuid() != null && s.playerName() != null) {
                result.names.put(s.uuid(), s.playerName());
            }
        }
        return result;
    }

    String knownName(UUID id) {
        return names.get(id);
    }

    private void add(State state) {

        if (states.putIfAbsent(
                state.entityId(),
                state
        ) != null) {

            throw new IllegalArgumentException(
                    "Duplicate entity ID " + state.entityId()
            );
        }

        if (state.vehicleId() != null) {

            ridersByVehicle.computeIfAbsent(
                    state.vehicleId(),
                    key -> new HashSet<>()
            ).add(state.entityId());
        }
    }

    public UUID worldId() {
        return worldId;
    }

    public State get(int entityId) {
        return states.get(entityId);
    }

    // Return an independent collection of entity IDs.
    Set<Integer> entityIds() {

        return Set.copyOf(
                states.keySet()
        );
    }

    // Create an empty baseline for an individual track.
    private EntityBaseline(UUID worldId) {

        this.worldId = worldId;
    }

    // Copy only the entity needed for interpolation.
    EntityBaseline forTrack(int id) {

        var result = new EntityBaseline(worldId);

        var state = states.get(id);

        if (state != null) {

            result.add(state);
        }

        return result;
    }

    public int size() {
        return states.size();
    }

    public EntityBaseline copy() {
        return new EntityBaseline(this);
    }

    private EntityBaseline(EntityBaseline source) {

        worldId = source.worldId;

        states.putAll(source.states);

        names.putAll(source.names);

        source.ridersByVehicle.forEach((id, riders) ->
                ridersByVehicle.put(
                        id,
                        new HashSet<>(riders)
                )
        );
    }

    private void setVehicle(
            int riderId,
            Integer nextVehicle
    ) {

        var rider = states.get(riderId);

        if (rider == null
                || Objects.equals(rider.vehicleId(), nextVehicle)) {
            return;
        }

        if (rider.vehicleId() != null) {

            var old = ridersByVehicle.get(
                    rider.vehicleId()
            );

            old.remove(riderId);

            if (old.isEmpty()) {

                ridersByVehicle.remove(
                        rider.vehicleId()
                );
            }
        }

        states.put(
                riderId,
                rider.withVehicle(nextVehicle)
        );

        if (nextVehicle != null) {

            ridersByVehicle.computeIfAbsent(
                    nextVehicle,
                    key -> new HashSet<>()
            ).add(riderId);
        }
    }

    private boolean passengers(Passengers event) {

        int vehicle = event.vehicleId();

        var previous = Set.copyOf(
                ridersByVehicle.getOrDefault(
                        vehicle,
                        Set.of()
                )
        );

        var next = new HashSet<>(
                event.riders()
        );

        for (int id : previous) {

            if (!next.contains(id)) {

                setVehicle(id, null);
            }
        }

        boolean known = states.containsKey(vehicle)
                || !previous.isEmpty();

        for (int id : next) {

            if (id != vehicle && states.containsKey(id)) {

                setVehicle(id, vehicle);

                known = true;
            }
        }

        return known;
    }

    public void remove(int entityId) {

        setVehicle(entityId, null);

        for (int rider : Set.copyOf(
                ridersByVehicle.getOrDefault(
                        entityId,
                        Set.of()
                )
        )) {

            setVehicle(rider, null);
        }

        states.remove(entityId);
    }

    private void spawn(Spawn m) {

        int id = m.entityId();

        if (states.containsKey(id)) {

            remove(id);
        }

        String name = "minecraft:player".equals(m.type())
                ? names.get(m.uuid())
                : null;

        states.put(
                id,

                new State(
                        id,
                        m.uuid(),
                        m.type(),
                        name,

                        m.position(),
                        m.velocity(),

                        m.yaw(),
                        m.pitch(),
                        m.headYaw(),

                        null,
                        null,

                        new Flags(
                                null,
                                null,
                                null,
                                null,
                                null,
                                null
                        ),

                        null,

                        Map.of(),

                        null,
                        null,

                        m.data()
                )
        );
    }

    public boolean apply(RecordingEvent event) {

        if (event instanceof Passengers update) {

            return passengers(update);
        }

        int id;

        switch (event) {

            case Spawn m -> {

                spawn(m);

                return true;
            }

            case EquipmentChange m -> id = m.entityId();

            case MetadataChange m -> id = m.entityId();

            case Move m -> id = m.entityId();

            case MoveAndTurn m -> id = m.entityId();

            case Turn m -> id = m.entityId();

            case HeadTurn m -> id = m.entityId();

            case Velocity m -> id = m.entityId();

            case PositionSync m -> id = m.entityId();

            case Teleport m -> id = m.entityId();

            case Remove m -> {

                boolean known =
                        states.containsKey(m.entityId())
                                || ridersByVehicle.containsKey(
                                        m.entityId()
                                );

                remove(m.entityId());

                return known;
            }

            default -> {

                return false;
            }
        }

        State s = states.get(id);

        if (s == null) {

            return false;
        }

        Vec pos = s.position();

        Vec vel = s.velocity();

        float yaw = s.yaw();

        float pitch = s.pitch();

        Float head = s.headYaw();

        Boolean ground = s.onGround();

        var gear = s.equipment();

        String pose = s.pose();

        Flags flags = s.flags();

        Integer byteAt8 = s.byteAt8();

        switch (event) {

            case EquipmentChange m -> {

                gear = new HashMap<>(gear);

                for (var slot : m.slots()) {

                    gear.put(
                            slot.slot(),
                            slot
                    );
                }
            }

            case MetadataChange m -> {

                if (m.pose() != null) {

                    pose = m.pose();
                }

                if (m.byteAt8() != null) {

                    byteAt8 = m.byteAt8();
                }

                var f = m.flags();

                if (f != null) {

                    flags = new Flags(
                            f.invisible(),
                            f.glowing(),
                            f.sneaking(),
                            f.sprinting(),
                            f.swimming(),
                            f.gliding()
                    );
                }
            }

            case Move m -> {

                pos = move(
                        pos,
                        m.dx(),
                        m.dy(),
                        m.dz(),
                        m.path()
                );

                ground = m.onGround();
            }

            case MoveAndTurn m -> {

                pos = move(
                        pos,
                        m.dx(),
                        m.dy(),
                        m.dz(),
                        m.path()
                );

                yaw = m.yaw();

                pitch = m.pitch();

                ground = m.onGround();
            }

            case Turn m -> {

                yaw = m.yaw();

                pitch = m.pitch();

                ground = m.onGround();
            }

            case HeadTurn m ->
                    head = m.headYaw();

            case Velocity m ->
                    vel = m.velocity();

            case PositionSync m -> {

                pos = m.position();

                vel = m.velocity();

                yaw = m.yaw();

                pitch = m.pitch();

                ground = m.onGround();
            }

            case Teleport m -> {

                int mask = m.relativeMask();

                pos = resolve(
                        pos,
                        m.position(),
                        mask
                );

                yaw = m.yaw()
                        + ((mask & 8) != 0 ? yaw : 0);

                pitch = m.pitch()
                        + ((mask & 16) != 0 ? pitch : 0);

                pitch = Math.clamp(
                        pitch,
                        -90f,
                        90f
                );

                if (vel != null && (mask & 256) != 0) {

                    vel = rotate(
                            vel,
                            s.pitch() - pitch,
                            s.yaw() - yaw
                    );
                }

                vel = resolve(
                        vel,
                        m.velocity(),
                        (mask >>> 5) & 7
                );

                ground = m.onGround();
            }

            default -> {

                return false;
            }
        }

        states.put(
                id,

                new State(
                        id,
                        s.uuid(),
                        s.type(),
                        s.playerName(),

                        pos,
                        vel,

                        yaw,
                        pitch,
                        head,

                        pose,
                        ground,
                        flags,

                        s.vehicleId(),

                        gear,

                        s.droppedItem(),

                        byteAt8,

                        s.spawnData()
                )
        );

        return true;
    }

    private static Vec move(
            Vec start,
            double dx,
            double dy,
            double dz,
            Path path
    ) {

        if (path == null) {

            return move(
                    start,
                    dx,
                    dy,
                    dz
            );
        }

        Vec position = start;

        for (var step : path.steps()) {

            position = move(
                    position,
                    step.dxRaw() / 4096.0,
                    step.dyRaw() / 4096.0,
                    step.dzRaw() / 4096.0
            );
        }

        return position;
    }

    private static Vec move(
            Vec p,
            double x,
            double y,
            double z
    ) {

        return new Vec(
                axis(p.x(), x),
                axis(p.y(), y),
                axis(p.z(), z)
        );
    }

    private static double axis(
            double base,
            double delta
    ) {

        if (delta == 0) {

            return base;
        }

        return (
                Math.round(base * 4096)
                        + Math.round(delta * 4096)
        ) / 4096.0;
    }

    private static Vec resolve(
            Vec old,
            Vec value,
            int mask
    ) {

        if (mask == 0) {

            return value;
        }

        if (old == null || value == null) {

            return null;
        }

        return new Vec(

                value.x()
                        + ((mask & 1) != 0 ? old.x() : 0),

                value.y()
                        + ((mask & 2) != 0 ? old.y() : 0),

                value.z()
                        + ((mask & 4) != 0 ? old.z() : 0)
        );
    }

    private static Vec rotate(
            Vec v,
            float pitch,
            float yaw
    ) {

        double a = Math.toRadians(pitch);

        double b = Math.toRadians(yaw);

        double y = v.y() * Math.cos(a)
                + v.z() * Math.sin(a);

        double z = v.z() * Math.cos(a)
                - v.y() * Math.sin(a);

        return new Vec(

                v.x() * Math.cos(b)
                        + z * Math.sin(b),

                y,

                z * Math.cos(b)
                        - v.x() * Math.sin(b)
        );
    }
}
