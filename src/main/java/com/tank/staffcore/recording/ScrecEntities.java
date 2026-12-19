package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.Spawn;

public final class ScrecEntities {
    private ScrecEntities() {}

    private static final int NAM1 = 0x4E414D31;
    private static final int MAX_NAMES = 4096;

    public record Item(int index, long nanos, RecordingEvent data) {}

    public record Replay(EntityBaseline baseline, List<Item> items) {
        public Replay {
            baseline = baseline.copy();
            items = List.copyOf(items);
        }

        @Override
        public EntityBaseline baseline() {
            return baseline.copy();
        }
    }

    public static void write(DataOutput out, ScrecHeader h, RecordingClip clip)
            throws IOException {
        var base = clip.baseline();
        check(h.observerId().equals(clip.observerId())
                && h.worldId().equals(base.worldId())
                && h.durationNanos() == clip.duration().toNanos()
                && h.eventCount() == clip.events().size()
                && h.eventCount() <= 120_000, "Clip/header mismatch");

        long previous = 0;
        var names = new TreeMap<UUID, String>();
        for (var entry : clip.events()) {
            long time = entry.timestampNanos();
            check(time >= previous && time <= h.durationNanos(), "Bad clip time");
            previous = time;
            if (entry.data() instanceof Spawn s && "minecraft:player".equals(s.type())) {
                String name = base.knownName(s.uuid());
                if (name != null) names.put(s.uuid(), name);
            }
        }

        check(names.size() <= MAX_NAMES, "Too many names");
        ScrecBaseline.write(out, h, ScrecBaseline.extract(base));
        ScrecMovement.write(out, h, ScrecMovement.extract(clip));
        ScrecSync.write(out, h, ScrecSync.extract(clip));
        ScrecLifecycle.write(out, h, ScrecLifecycle.extract(clip));
        ScrecAppearance.write(out, h, ScrecAppearance.extract(clip));
        ScrecPassengers.write(out, h, ScrecPassengers.extract(clip));

        out.writeInt(NAM1);
        out.writeInt(names.size());
        for (var entry : names.entrySet()) {
            UUID id = entry.getKey();
            checkName(entry.getValue());
            out.writeLong(id.getMostSignificantBits());
            out.writeLong(id.getLeastSignificantBits());
            out.writeUTF(entry.getValue());
        }
    }

    public static Replay read(DataInput in, ScrecHeader h) throws IOException {
        check(h.eventCount() <= 120_000, "Too many events");
        var start = ScrecBaseline.read(in, h);
        var slots = new Item[h.eventCount()];
        for (var e : ScrecMovement.read(in, h)) put(slots, e.index(), e.nanos(), e.data());
        for (var e : ScrecSync.read(in, h)) put(slots, e.index(), e.nanos(), e.data());
        for (var e : ScrecLifecycle.read(in, h)) put(slots, e.index(), e.nanos(), e.data());
        for (var e : ScrecAppearance.read(in, h)) put(slots, e.index(), e.nanos(), e.data());
        for (var e : ScrecPassengers.read(in, h)) put(slots, e.index(), e.nanos(), e.data());

        var items = new ArrayList<Item>();
        var players = new HashSet<UUID>();
        long previous = 0;
        for (var item : slots) {
            if (item == null) continue; // Other sections own these indices.
            check(item.nanos() >= previous, "Entity time went backwards");
            previous = item.nanos();
            items.add(item);
            if (item.data() instanceof Spawn s && "minecraft:player".equals(s.type())) {
                players.add(s.uuid());
            }
        }

        check(in.readInt() == NAM1, "Missing NAM1");
        int count = in.readInt();
        check(count >= 0 && count <= MAX_NAMES && count <= players.size(), "Bad name count");
        var names = new HashMap<UUID, String>();
        for (int i = 0; i < count; i++) {
            var id = new UUID(in.readLong(), in.readLong());
            check(players.remove(id), "Duplicate or unrelated name");
            String name = in.readUTF();
            checkName(name);
            names.put(id, name);
        }
        for (var s : start.states().values()) {
            String name = names.get(s.uuid());
            check(name == null || s.playerName() == null || name.equals(s.playerName()),
                    "Conflicting player name");
        }
        return new Replay(EntityBaseline.restore(start, names), items);
    }

    private static void put(Item[] slots, int index, long time, RecordingEvent event)
            throws IOException {
        check(index >= 0 && index < slots.length && slots[index] == null,
                "Invalid or duplicate entity index");
        slots[index] = new Item(index, time, event);
    }

    private static void checkName(String name) throws IOException {
        check(!name.isBlank() && name.length() <= 64, "Invalid player name");
    }

    private static void check(boolean ok, String message) throws IOException {
        if (!ok) throw new IOException(message);
    }
}
