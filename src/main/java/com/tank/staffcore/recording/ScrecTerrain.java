package com.tank.staffcore.recording;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public final class ScrecTerrain {

    private ScrecTerrain() {}

    // One terrain event in its original recording position.
    public record Item(
            int index,
            long nanos,
            RecordingEvent data
    ) {}

    // Complete independently reconstructed terrain recording.
    public record Replay(

            ScrecHeader header,

            ChunkView.Snapshot start,

            List<Item> items

    ) {

        public Replay {

            items = List.copyOf(items);
        }

        // Reconstruct terrain at a requested timestamp.
        public ChunkView.Snapshot at(
                Duration offset
        ) {

            if (offset.isNegative()
                    || offset.compareTo(
                            Duration.ofNanos(
                                    header.durationNanos()
                            )
                    ) > 0) {

                throw new IllegalArgumentException(
                        "Outside clip"
                );
            }

            long target = offset.toNanos();

            // Begin with an independent starting snapshot.
            var terrain = new TerrainBaseline(start);

            // Apply events up to and including the target.
            for (var item : items) {

                if (item.nanos() > target) {

                    break;
                }

                terrain.apply(item.data());
            }

            return terrain.snapshot();
        }
    }

    // Serialize all terrain recording sections.
    // The caller writes the shared recording header once.
    public static void write(
            DataOutput out,
            ScrecHeader h,
            RecordingClip clip
    ) throws IOException {

        // Verify the recording matches its header.
        check(
                h.eventCount() <= 120_000
                        && h.eventCount() == clip.events().size()
                        && h.observerId().equals(clip.observerId())
                        && h.worldId().equals(clip.terrain().worldId())
                        && Duration.ofNanos(
                                h.durationNanos()
                        ).equals(clip.duration())
                        && h.pendingChunks() == clip.pendingChunks()
                        && h.sessionMissed() == clip.missedChunks(),
                "Clip/header mismatch"
        );

        long previous = 0;

        // Validate the original recording timeline.
        for (var entry : clip.events()) {

            long time = entry.timestampNanos();

            check(
                    time >= previous
                            && time <= h.durationNanos(),
                    "Invalid clip time"
            );

            previous = time;
        }

        // Starting terrain snapshot.
        ScrecTerrainSnapshot.write(
                out,
                h.worldId(),
                clip.terrain()
        );

        // Individual and multi-block changes.
        ScrecBlocks.write(
                out,
                h,
                ScrecBlocks.extract(clip)
        );

        // Chunk loading and unloading events.
        ScrecChunkEvents.write(
                out,
                h,
                ScrecChunkEvents.extract(clip)
        );
    }

    // Deserialize and combine all terrain sections.
    public static Replay read(
            DataInput in,
            ScrecHeader h
    ) throws IOException {

        check(
                h.eventCount() <= 120_000,
                "Too many events"
        );

        // Restore the starting environment.
        var start = ScrecTerrainSnapshot.read(
                in,
                h.worldId()
        );

        // Reserve each original recording event position.
        var slots = new Item[h.eventCount()];

        // Restore individual and multi-block changes.
        for (var e : ScrecBlocks.read(in, h)) {

            put(
                    slots,
                    new Item(
                            e.index(),
                            e.nanos(),
                            e.data()
                    )
            );
        }

        // Restore chunk loads and unloads.
        for (var e : ScrecChunkEvents.read(in, h)) {

            put(
                    slots,
                    new Item(
                            e.index(),
                            e.nanos(),
                            e.data()
                    )
            );
        }

        var items = new ArrayList<Item>();

        long previous = 0;

        // Reconstruct the original event order.
        for (var item : slots) {

            // Other recording sections own these indices.
            if (item == null) {

                continue;
            }

            check(
                    item.nanos() >= previous,
                    "Terrain time went backwards"
            );

            items.add(item);

            previous = item.nanos();
        }

        return new Replay(
                h,
                start,
                items
        );
    }

    // Restore an event to its original recording index.
    private static void put(
            Item[] slots,
            Item item
    ) throws IOException {

        int i = item.index();

        check(
                i >= 0
                        && i < slots.length
                        && slots[i] == null,
                "Invalid or duplicate terrain index"
        );

        slots[i] = item;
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