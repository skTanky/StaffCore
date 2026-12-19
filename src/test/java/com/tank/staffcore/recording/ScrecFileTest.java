package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.PingSample.Reading;

public class ScrecFileTest {

    private static final UUID W = UUID.randomUUID();

    private static final UUID STAFF = UUID.randomUUID();

    private static final UUID TARGET = UUID.randomUUID();

    private static final Instant WHEN =
            Instant.ofEpochMilli(123456);

    private static final long S =
            1_000_000_000L;

    private static final CameraFrame CAM = new CameraFrame(
            W,
            0, 65, 0,
            0, 0,
            "STANDING",
            false,
            null
    );

    // Simulated Minecraft block-state dictionary.
    private static final Map<Integer, String> STATES = Map.of(
            0, "minecraft:air",
            1, "minecraft:stone"
    );

    public static void main(
            String[] args
    ) throws IOException {

        var pos = new Vec(
                1,
                64,
                2
        );

        var zero = new Vec(
                0,
                0,
                0
        );

        var turn = new CameraFrame(
                W,
                1, 65, 2,
                90, 0,
                "STANDING",
                false,
                null
        );

        var block = new ChunkView.Block(
                -1,
                -1,
                -1
        );

        // Simulate a complete recording timeline.
        var events = List.of(

                // Player appears at the beginning.
                at(0, new Spawn(
                        7,
                        TARGET,
                        "minecraft:player",
                        pos,
                        0, 0, 0,
                        0,
                        zero
                )),

                // Initial latency measurements.
                at(0, ping(10, 35)),

                // Multiple event types sharing one timestamp.
                at(S, turn),

                at(S, new Move(
                        7,
                        1, 0, 0,
                        true
                )),

                at(S, new ChunkView.Change(
                        W,
                        block,
                        1
                )),

                at(S, ping(120, 220)),

                at(S, new Swing(
                        7,
                        "MAIN_HAND",
                        "SWING",
                        6
                )),

                at(S, new Hurt(
                        7,
                        90
                )),

                // Events at the recording endpoint.
                at(2 * S, new TerrainBaseline.Unload(
                        W,
                        -1,
                        -1
                )),

                at(2 * S, new Remove(7))
        );

        // Construct and export a saved recording.
        var saved = save(events);

        byte[] data = encode(saved);

        // Load the complete recording.
        var file = decode(data);

        var evidence = file.evidence();

        var clip = evidence.clip();

        // Verify the recording header.
        check(
                file.header().equals(
                        ScrecExport.header(saved, WHEN)
                ),
                "Header"
        );

        // Verify protocol and block-state mappings.
        check(
                file.protocol() == 777
                        && file.states().equals(STATES),
                "Block dictionary"
        );

        check(
                clip.startNanos() == 0,
                "Relative clock"
        );

        check(
                clip.camera().equals(CAM),
                "Initial camera"
        );

        // Every recording event must match exactly.
        check(
                clip.events().equals(events),
                "All five event streams merged exactly"
        );

        // General evidence timeline.
        check(
                evidence.context().equals(
                        saved.evidence().context()
                ),
                "General timeline"
        );

        // Suspect-specific evidence timeline.
        check(
                evidence.context(TARGET).equals(
                        saved.evidence().context(TARGET)
                ),
                "Target timeline"
        );

        check(
                evidence.samples().getFirst().start()
                        == -S / 2,
                "TPS overlap"
        );

        check(
                clip.terrain().stateAt(
                        -1,
                        -1,
                        -1
                ).orElseThrow() == 0,
                "Initial terrain"
        );

        // Begin actual playback using the restored clip.
        var cursor = new ClipCursor(clip);

        check(
                cursor.entity(7).position().equals(pos),
                "Opening spawn"
        );

        // Advance playback by one second.
        var effects = cursor.advanceTo(
                Duration.ofSeconds(1)
        );

        check(
                effects.equals(
                        events.subList(6, 8)
                ),
                "Tied effects in order"
        );

        check(
                cursor.camera().equals(turn),
                "Camera updated"
        );

        check(
                cursor.entity(7).position().equals(
                        new Vec(2, 64, 2)
                ),
                "Player moved"
        );

        check(
                cursor.terrain().stateAt(
                        -1,
                        -1,
                        -1
                ).orElseThrow() == 1,
                "Block placed"
        );

        // Advance to the end of the recording.
        check(
                cursor.advanceTo(
                        clip.duration()
                ).isEmpty(),
                "No repeated effects"
        );

        check(
                cursor.entity(7) == null,
                "Final removal"
        );

        check(
                cursor.terrain().chunks().isEmpty(),
                "Final unload"
        );

        // Rewind the reconstructed recording.
        cursor.seek(Duration.ZERO);

        check(
                cursor.entity(7).position().equals(pos),
                "Rewind restores player"
        );

        check(
                cursor.advanceTo(
                        Duration.ofSeconds(1)
                ).equals(effects),
                "Replay after rewind"
        );

        // Re-export the decoded recording.
        var again = new ClipManager.Saved(
                saved.id(),
                evidence,
                saved.estimatedBytes()
        );

        // The same recording and export timestamp
        // should produce identical binary data.
        check(
                Arrays.equals(
                        data,
                        encode(again)
                ),
                "Stable re-export"
        );

        // Recordings containing no events must be supported.
        check(
                decode(
                        encode(
                                save(List.of())
                        )
                ).evidence()
                        .clip()
                        .events()
                        .isEmpty(),
                "No events"
        );

        // Locate the final effect section independently
        // of the preceding terrain section size.
        var bytes = new ByteArrayOutputStream();

        ScrecEffects.write(
                new DataOutputStream(bytes),
                file.header(),
                ScrecEffects.extract(clip)
        );

        int effect =
                data.length - bytes.size() + 12;

        // Force an effect to occupy an existing ping index.
        reject(
                () -> decode(
                        put(data, effect, 5)
                ),
                "Effect collides with ping"
        );

        // Force time to move backwards across sections.
        reject(
                () -> decode(
                        ByteBuffer.wrap(data.clone())
                                .putLong(
                                        effect + 4,
                                        S - 1
                                )
                                .array()
                ),
                "Time reversed across sections"
        );

        // Declare an event that does not exist.
        reject(
                () -> decode(
                        put(
                                data,
                                76,
                                events.size() + 1
                        )
                ),
                "Missing event"
        );

        // Excessive recording event count.
        reject(
                () -> decode(
                        put(data, 76, 120001)
                ),
                "Excessive count"
        );

        // Invalid SCREC signature.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad signature"
        );

        // Incomplete recording file.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated file"
        );

        // Unexpected data after the recording.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length + 1
                        )
                ),
                "Trailing byte"
        );

        // Unsupported event types must never disappear silently.
        reject(
                () -> encode(
                        save(
                                List.of(
                                        at(
                                                0,
                                                new RecordingEvent() {}
                                        )
                                )
                        )
                ),
                "Unsupported event"
        );

        // Reject incorrectly ordered source recordings.
        reject(
                () -> encode(
                        save(
                                List.of(
                                        at(S, CAM),
                                        at(0, ping(1, 2))
                                )
                        )
                ),
                "Reversed input"
        );
    }

    // Construct a saved recording with simulated data.
    private static ClipManager.Saved save(
            List<RecordedEntry<RecordingEvent>> events
    ) {

        var entities = new EntityBaseline(
                new PlayerSnapshot(W, List.of()),
                new EntitySnapshot(W, List.of())
        );

        var terrain = new TerrainBaseline(W);

        // Create an initial chunk containing air.
        terrain.apply(
                new TerrainBaseline.Load(
                        new RecordedChunk(
                                W,
                                -1,
                                -1,
                                Map.of(
                                        -1,
                                        new BlockSection(
                                                new int[4096]
                                        )
                                )
                        )
                )
        );

        var clip = new RecordingClip(

                STAFF,

                10 * S,

                Duration.ofSeconds(2),

                entities,

                CAM,

                events,

                terrain.snapshot(),

                2,

                3
        );

        // Simulate healthy and reduced server TPS.
        var evidence = new EvidenceClip(

                clip,

                List.of(

                        new TpsTimeline.Sample(
                                10 * S - S / 2,
                                10 * S + S / 2,
                                20
                        ),

                        new TpsTimeline.Sample(
                                10 * S + S / 2,
                                11 * S + S / 2,
                                15
                        )
                )
        );

        return new ClipManager.Saved(
                "CLIP-012345ABCDEF",
                evidence,
                1024
        );
    }

    // Create simulated observer and suspect latency readings.
    private static PingSample ping(
            int staff,
            int target
    ) {

        return new PingSample(

                new Reading(
                        STAFF,
                        "skTank",
                        staff
                ),

                List.of(
                        new Reading(
                                TARGET,
                                "Pringles_2004",
                                target
                        )
                )
        );
    }

    // Create a timestamped recording event.
    private static RecordedEntry<RecordingEvent> at(
            long time,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                time,
                event
        );
    }

    // Serialize a complete recording with simulated mappings.
    private static byte[] encode(
            ClipManager.Saved saved
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecFile.write(

                bytes,

                saved,

                WHEN,

                (out, h, clip) ->
                        ScrecMappedTerrain.write(
                                out,
                                h,
                                clip,
                                777,
                                STATES::get
                        )
        );

        return bytes.toByteArray();
    }

    // Deserialize a complete recording.
    private static ScrecFile.Replay decode(
            byte[] data
    ) throws IOException {

        return ScrecFile.read(
                new ByteArrayInputStream(data)
        );
    }

    // Replace a four-byte integer.
    private static byte[] put(
            byte[] data,
            int offset,
            int value
    ) {

        return ByteBuffer.wrap(
                data.clone()
        ).putInt(
                offset,
                value
        ).array();
    }

    private interface Action {

        void run() throws IOException;
    }

    // Verify malformed recordings are rejected.
    private static void reject(
            Action action,
            String label
    ) {

        try {

            action.run();

            throw new AssertionError(label);

        } catch (IOException expected) {

            check(true, label);
        }
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}