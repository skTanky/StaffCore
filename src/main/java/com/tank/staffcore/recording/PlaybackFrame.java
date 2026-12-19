package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record PlaybackFrame(

        Duration time,

        CameraFrame camera,

        Map<Integer, Entity> entities,

        List<RecordedEntry<RecordingEvent>> effects,

        ChunkView.Snapshot terrain

) {

    public PlaybackFrame {

        // Prevent terrain from another world being displayed.
        if (!camera.worldId().equals(terrain.worldId())) {

            throw new IllegalArgumentException(
                    "Camera and terrain worlds differ"
            );
        }

        // Ordinary maps require an immutable copy.
        if (!(entities instanceof SceneMap)) {

            entities = Map.copyOf(entities);
        }

        effects = List.copyOf(effects);
    }

    public record Entity(

            EntityBaseline.State recorded,

            MovementCapture.Vec position,

            RotationTrack.Rotation rotation

    ) {}

    // Combine reusable entities and current frame entities.
    static Map<Integer, Entity> combine(
            Map<Integer, Entity> fixed,
            Map<Integer, Entity> changing
    ) {

        return new SceneMap(
                fixed,
                changing
        );
    }

    private static final class SceneMap
            extends AbstractMap<Integer, Entity> {

        private final Map<Integer, Entity> fixed;

        private final Map<Integer, Entity> changing;

        SceneMap(
                Map<Integer, Entity> fixed,
                Map<Integer, Entity> changing
        ) {

            this.fixed = Map.copyOf(fixed);

            this.changing = Map.copyOf(changing);

            // Prevent duplicate entity IDs.
            for (Integer id : this.changing.keySet()) {

                if (this.fixed.containsKey(id)) {

                    throw new IllegalArgumentException(
                            "Duplicate entity " + id
                    );
                }
            }
        }

        @Override
        public Entity get(Object id) {

            Entity value = changing.get(id);

            return value != null
                    ? value
                    : fixed.get(id);
        }

        @Override
        public boolean containsKey(Object id) {

            return get(id) != null;
        }

        @Override
        public int size() {

            return fixed.size() + changing.size();
        }

        @Override
        public Set<Entry<Integer, Entity>> entrySet() {

            return new AbstractSet<>() {

                @Override
                public int size() {

                    return SceneMap.this.size();
                }

                @Override
                public Iterator<Entry<Integer, Entity>> iterator() {

                    var first = fixed.entrySet().iterator();

                    var second = changing.entrySet().iterator();

                    return new Iterator<>() {

                        @Override
                        public boolean hasNext() {

                            return first.hasNext()
                                    || second.hasNext();
                        }

                        @Override
                        public Entry<Integer, Entity> next() {

                            return first.hasNext()
                                    ? first.next()
                                    : second.next();
                        }
                    };
                }
            };
        }
    }
}