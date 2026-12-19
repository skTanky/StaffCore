package com.tank.staffcore.recording;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class TerrainBaseline {
    
    // complete chunk entering the observer's view
    public record Load(
            RecordedChunk chunk
    ) implements RecordingEvent {

        public Load {

            Objects.requireNonNull(chunk);
        }
    }

    // chunk leaving view
    public record Unload(
            UUID worldId,
            int chunkX,
            int chunkZ
    ) implements RecordingEvent {

        public Unload {

            Objects.requireNonNull(worldId);
        }
    }

    private final UUID worldId;

    private final ChunkView view;

    // create an empty terrain baseline
    public TerrainBaseline(UUID worldId) {

        this.worldId = Objects.requireNonNull(worldId);

        view = new ChunkView(worldId);
    }

    // reconstruct baseline from an existing snapshot
    public TerrainBaseline(ChunkView.Snapshot initial) {

        this(initial.worldId());

        for (var column : initial.chunks().values()) {

            apply(
                    new Load(column.base())
            );

            column.changes().forEach((block, id) ->

                    view.apply(
                            new ChunkView.Change(
                                    worldId,
                                    block,
                                    id
                            )
                    )
            );
        }
    }

    // apply events in recording order as they leave the buffer
    public synchronized void apply(
            RecordingEvent event
    ) {

        if (event instanceof Load load) {

            var chunk = load.chunk();

            if (!worldId.equals(chunk.worldId())) {

                return;
            }

            var token = view.beginLoad(
                    chunk.chunkX(),
                    chunk.chunkZ()
            );

            view.finishLoad(token, chunk);

        } else if (event instanceof Unload unload) {

            if (worldId.equals(unload.worldId())) {

                view.unload(
                        unload.chunkX(),
                        unload.chunkZ()
                );
            }

        } else if (event instanceof ChunkView.Change change) {

            view.apply(change);

        } else if (event instanceof BlockBatch batch) {

            batch.applyTo(view);
        }
    }

    // create an immutable terrain snapshot
    public synchronized ChunkView.Snapshot snapshot() {

        return view.snapshot();
    }

    // reconstruct terrain at a particular timestamp
    public static ChunkView.Snapshot at(
            ChunkView.Snapshot start,
            List<RecordedEntry<RecordingEvent>> events,
            long targetNanos
    ) {

        var playback = new TerrainBaseline(start);

        for (var entry : events) {

            if (entry.timestampNanos() > targetNanos) {

                break;
            }

            playback.apply(entry.data());
        }

        return playback.snapshot();
    }
}
