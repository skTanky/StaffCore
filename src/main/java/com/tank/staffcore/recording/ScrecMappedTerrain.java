package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

public final class ScrecMappedTerrain {

    private ScrecMappedTerrain() {}

    // ASCII identifier for block state mappings version 1.
    private static final int MAP1 = 0x4D415031;

    // Defensive dictionary limits.
    private static final int MAX_IDS = 65_536;

    private static final int MAX_TEXT =
            8 * 1024 * 1024;

    // Validate namespaced block states and properties.
    private static final Pattern STATE = Pattern.compile(
            "[a-z0-9_.-]+:[a-z0-9_./-]+(\\[[a-z0-9_]+=[a-z0-9_.-]+"
                    + "(?:,[a-z0-9_]+=[a-z0-9_.-]+)*+\\])?"
    );

    // Converts a recorded block ID into its full state name.
    @FunctionalInterface
    public interface Resolver {

        String describe(int id) throws IOException;
    }

    // Complete terrain recording with its source mappings.
    public record Replay(

            ScrecTerrain.Replay terrain,

            int protocol,

            Map<Integer, String> states

    ) {

        public Replay {

            states = Map.copyOf(states);
        }

        // Resolve a recorded state ID.
        public String state(int id) {

            String name = states.get(id);

            if (name == null) {

                throw new IllegalArgumentException(
                        "Unknown state " + id
                );
            }

            return name;
        }
    }

    // Serialize terrain and its block-state dictionary.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            RecordingClip clip,
            int protocol,
            Resolver resolver
    ) throws IOException {

        check(
                protocol > 0,
                "Invalid protocol"
        );

        // Write all existing terrain sections.
        ScrecTerrain.write(
                out,
                h,
                clip
        );

        // Collect every block ID used throughout the clip.
        var ids = new Ids(
                clip.terrain()
        );

        for (var entry : clip.events()) {

            ids.event(entry.data());
        }

        // Write dictionary identifier.
        out.writeInt(MAP1);

        // Minecraft protocol used to resolve these IDs.
        out.writeInt(protocol);

        // Number of unique block states.
        out.writeInt(ids.used.size());

        int left = MAX_TEXT;

        // Sort IDs for consistent binary output.
        for (int id : new TreeSet<>(ids.used)) {

            String name = resolver.describe(id);

            validate(name);

            byte[] bytes = name.getBytes(
                    StandardCharsets.US_ASCII
            );

            left -= bytes.length;

            check(
                    left >= 0,
                    "State dictionary too large"
            );

            // Original global block state ID.
            out.writeInt(id);

            // Length of the state description.
            out.writeShort(bytes.length);

            // Complete block state description.
            out.write(bytes);
        }
    }

    // Deserialize the terrain and source mappings.
    public static Replay read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        // Restore the existing terrain recording.
        var terrain = ScrecTerrain.read(
                in,
                h
        );

        check(
                in.readInt() == MAP1,
                "Missing MAP1"
        );

        int protocol = in.readInt();

        check(
                protocol > 0,
                "Invalid protocol"
        );

        // Independently collect required block IDs.
        var ids = new Ids(
                terrain.start()
        );

        for (var item : terrain.items()) {

            ids.event(item.data());
        }

        int count = in.readInt();

        // Every recorded block state must have a mapping.
        check(
                count == ids.used.size(),
                "Wrong state count"
        );

        var states = new HashMap<Integer, String>();

        int left = MAX_TEXT;

        int previous = -1;

        for (int i = 0; i < count; i++) {

            int id = in.readInt();

            // Reject duplicate, unordered or unrelated IDs.
            check(
                    id > previous
                            && ids.used.contains(id),
                    "Unexpected state ID"
            );

            previous = id;

            int length = in.readUnsignedShort();

            check(
                    length > 0
                            && length <= 1024
                            && length <= left,
                    "Bad name length"
            );

            left -= length;

            byte[] bytes = new byte[length];

            in.readFully(bytes);

            String name = new String(
                    bytes,
                    StandardCharsets.US_ASCII
            );

            validate(name);

            states.put(id, name);
        }

        return new Replay(
                terrain,
                protocol,
                states
        );
    }

    // Validate block state syntax.
    private static void validate(
            String name
    ) throws IOException {

        check(
                name != null
                        && name.length() <= 1024
                        && STATE.matcher(name).matches(),
                "Invalid block state name"
        );
    }

    // Collect every unique block state referenced by a clip.
    private static final class Ids {

        private final Set<Integer> used = new HashSet<>();

        Ids(
                ChunkView.Snapshot start
        ) throws IOException {

            // Original starting terrain.
            for (var column : start.chunks().values()) {

                chunk(column.base());

                // Changes existing before the clip began.
                for (int id : column.changes().values()) {

                    add(id);
                }
            }
        }

        // Collect states from recorded terrain events.
        void event(
                RecordingEvent event
        ) throws IOException {

            if (event instanceof TerrainBaseline.Load load) {

                chunk(load.chunk());

            } else if (event instanceof ChunkView.Change c) {

                add(c.stateId());

            } else if (event instanceof BlockBatch batch) {

                for (var c : batch.changes()) {

                    add(c.stateId());
                }
            }
        }

        // Collect states from all recorded chunk sections.
        void chunk(
                RecordedChunk chunk
        ) throws IOException {

            for (var section : chunk.sections().values()) {

                // Uniform sections only require one lookup.
                int limit = section.payloadBytes() == 4
                        ? 1
                        : BlockSection.VOLUME;

                int previous = -1;

                for (int i = 0; i < limit; i++) {

                    int id = section.stateAt(
                            i & 15,
                            i >>> 8,
                            (i >>> 4) & 15
                    );

                    // Avoid repeatedly adding consecutive states.
                    if (id != previous) {

                        add(id);
                    }

                    previous = id;
                }
            }
        }

        // Register a unique block state.
        void add(
                int id
        ) throws IOException {

            used.add(id);

            check(
                    used.size() <= MAX_IDS,
                    "Too many block states"
            );
        }
    }

    // Shared binary validation helper.
    private static void check(
            boolean ok,
            String message
    ) throws IOException {

        if (!ok) {

            throw new IOException(message);
        }
    }
}