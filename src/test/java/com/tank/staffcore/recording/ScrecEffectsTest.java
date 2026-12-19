package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.EffectsCapture.*;
import com.tank.staffcore.recording.EffectsCapture.EntitySound;
import com.tank.staffcore.recording.EffectsCapture.Particles;
import com.tank.staffcore.recording.EffectsCapture.SoundInfo;
import com.tank.staffcore.recording.EffectsCapture.WorldSound;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Animation;
import com.tank.staffcore.recording.MovementCapture.Damage;
import com.tank.staffcore.recording.MovementCapture.Hurt;
import com.tank.staffcore.recording.MovementCapture.Swing;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.ScrecEffects.Item;

public class ScrecEffectsTest {

    private static final UUID W = UUID.randomUUID();

    private static final ScrecHeader H = new ScrecHeader(

            "CLIP-012345ABCDEF",

            UUID.randomUUID(),

            W,

            100,

            2_000_000_000L,

            11,

            0,

            0,

            0
    );

    private static final CameraFrame CAM = new CameraFrame(
            W,
            0, 65, 0,
            0, 0,
            "STANDING",
            false,
            null
    );

    public static void main(
            String[] args
    ) throws IOException {

        var pos = new Vec(
                -160.125,
                64.5,
                -512.75
        );

        var offset = new Vec(
                0.5,
                0.25,
                0.125
        );

        var speed = new Vec(
                -0.1,
                0.2,
                0.3
        );

        // Simulate a positional sound.
        var sound = new SoundInfo(

                "minecraft:entity.player.hurt",

                "PLAYERS",

                0.75f,

                1.2f,

                Long.MIN_VALUE,

                24f
        );

        var swing = new Swing(
                7,
                "OFF_HAND",
                "SWING",
                6
        );

        // Create a mixed recording timeline.
        var events = List.of(

                at(0, swing),

                at(1, CAM),

                at(2, new Animation(
                        7,
                        "CRITICAL_HIT"
                )),

                at(2, new Hurt(
                        7,
                        -89.5f
                )),

                at(2, new Damage(
                        7,
                        "minecraft:arrow",
                        9,
                        13,
                        pos
                )),

                at(2, new WorldSound(
                        pos,
                        sound
                )),

                at(2, new EntitySound(
                        7,
                        new SoundInfo(
                                null,
                                null,
                                1,
                                1,
                                42,
                                null
                        )
                )),

                // Damage without a known source position.
                at(3, new Damage(
                        7,
                        "unknown",
                        0,
                        0,
                        null
                )),

                // Item particles.
                at(4, new Particles(
                        "minecraft:item",
                        pos,
                        offset,
                        speed,
                        7,
                        true,
                        false,
                        "GAUSSIAN",
                        "minecraft:golden_apple"
                )),

                // Standard particles with a zero count.
                at(5, new Particles(
                        "minecraft:crit",
                        pos,
                        offset,
                        speed,
                        0,
                        false,
                        true,
                        "UNIFORM",
                        null
                )),

                // Final swing exactly at the clip endpoint.
                at(H.durationNanos(), new Swing(
                        7,
                        "MAIN_HAND",
                        "SWING",
                        4
                ))
        );

        // Extract and serialize all effects.
        var items = ScrecEffects.extract(
                clip(events)
        );

        byte[] data = encode(items);

        var copy = decode(data);

        check(
                copy.size() == 10,
                "Camera excluded"
        );

        check(
                copy.get(1).index() == 2,
                "Original gap"
        );

        // Compare every field of every recorded effect.
        check(
                copy.equals(items),
                "All fields and timestamps"
        );

        check(
                Arrays.equals(
                        data,
                        encode(copy)
                ),
                "Stable bytes"
        );

        check(
                decode(encode(List.of())).isEmpty(),
                "Empty section"
        );

        // Restore serialized effects into their original timeline.
        var restored = new ArrayList<>(events);

        for (var item : copy) {

            var entry = at(
                    item.nanos(),
                    item.data()
            );

            check(
                    entry.equals(
                            events.get(item.index())
                    ),
                    "Event " + item.index()
            );

            restored.set(
                    item.index(),
                    entry
            );
        }

        // Verify playback behaviour using the existing cursor.
        var cursor = new ClipCursor(
                clip(restored)
        );

        var hit = Duration.ofNanos(2);

        check(
                cursor.advanceTo(
                        Duration.ZERO
                ).equals(
                        List.of(events.get(0))
                ),
                "Opening swing"
        );

        // Five effects sharing a timestamp must retain order.
        check(
                cursor.advanceTo(hit).equals(
                        events.subList(2, 7)
                ),
                "Equal-time order"
        );

        // Pausing must not replay sounds or animations.
        check(
                cursor.advanceTo(hit).isEmpty(),
                "Pause stays quiet"
        );

        check(
                cursor.advanceTo(
                        Duration.ofSeconds(2)
                ).equals(
                        events.subList(7, 11)
                ),
                "Endpoint"
        );

        // Rewind the recording.
        cursor.seek(Duration.ZERO);

        check(
                cursor.advanceTo(
                        Duration.ZERO
                ).isEmpty(),
                "Silent seek"
        );

        check(
                cursor.advanceTo(hit).equals(
                        events.subList(2, 7)
                ),
                "Replay after rewind"
        );

        // Reject unrelated recording events.
        reject(
                () -> encode(
                        List.of(
                                new Item(0, 0, CAM)
                        )
                ),
                "Wrong event type"
        );

        // Reject invalid hurt directions.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Hurt(7, Float.NaN)
                                )
                        )
                ),
                "NaN yaw"
        );

        // Reject negative swing durations.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Swing(
                                                7,
                                                "MAIN_HAND",
                                                "SWING",
                                                -1
                                        )
                                )
                        )
                ),
                "Negative duration"
        );

        // Reject invalid sound positions.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new WorldSound(
                                                new Vec(
                                                        Double.POSITIVE_INFINITY,
                                                        0,
                                                        0
                                                ),
                                                sound
                                        )
                                )
                        )
                ),
                "Invalid position"
        );

        // Reject missing animation types.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        0,
                                        new Animation(1, "")
                                )
                        )
                ),
                "Empty type"
        );

        // Duplicate original event indexes.
        reject(
                () -> encode(
                        List.of(
                                new Item(1, 0, swing),
                                new Item(1, 1, swing)
                        )
                ),
                "Duplicate index"
        );

        // Reversed timestamps.
        reject(
                () -> encode(
                        List.of(
                                new Item(1, 2, swing),
                                new Item(2, 1, swing)
                        )
                ),
                "Reversed time"
        );

        // Timestamp outside recording duration.
        reject(
                () -> encode(
                        List.of(
                                new Item(
                                        0,
                                        H.durationNanos() + 1,
                                        swing
                                )
                        )
                ),
                "Past endpoint"
        );

        // Corrupt section identifier.
        reject(
                () -> decode(
                        put(data, 0, 0)
                ),
                "Bad marker"
        );

        // Excessive declared section length.
        reject(
                () -> decode(
                        put(data, 4, Integer.MAX_VALUE)
                ),
                "Excess length"
        );

        // Too many effects.
        reject(
                () -> decode(
                        put(data, 8, 12)
                ),
                "Excess count"
        );

        // Negative event index.
        reject(
                () -> decode(
                        put(data, 12, -1)
                ),
                "Negative index"
        );

        // Negative timestamp.
        reject(
                () -> decode(
                        put(data, 16, -1)
                ),
                "Negative time"
        );

        // Unknown binary effect identifier.
        byte[] bad = data.clone();

        bad[24] = 99;

        reject(
                () -> decode(bad),
                "Unknown tag"
        );

        // Declare zero effects while retaining their data.
        reject(
                () -> decode(
                        put(data, 8, 0)
                ),
                "Unused bytes"
        );

        // Remove the final byte.
        reject(
                () -> decode(
                        Arrays.copyOf(
                                data,
                                data.length - 1
                        )
                ),
                "Truncated section"
        );

        // Generate damage with an absent source position.
        byte[] damage = encode(
                List.of(
                        new Item(
                                0,
                                0,
                                new Damage(
                                        1,
                                        "unknown",
                                        0,
                                        0,
                                        null
                                )
                        )
                )
        );

        // Corrupt the optional position flag.
        damage[damage.length - 1] = 2;

        reject(
                () -> decode(damage),
                "Invalid optional flag"
        );
    }

    // Construct a recording from supplied events.
    private static RecordingClip clip(
            List<RecordedEntry<RecordingEvent>> events
    ) {

        var base = new EntityBaseline(
                new PlayerSnapshot(W, List.of()),
                new EntitySnapshot(W, List.of())
        );

        return new RecordingClip(
                H.observerId(),
                100,
                Duration.ofNanos(H.durationNanos()),
                base,
                CAM,
                events
        );
    }

    // Create a timestamped recording event.
    private static RecordedEntry<RecordingEvent> at(
            long nanos,
            RecordingEvent e
    ) {

        return new RecordedEntry<>(nanos, e);
    }

    // Serialize playback effects.
    private static byte[] encode(
            List<Item> items
    ) throws IOException {

        var bytes = new ByteArrayOutputStream();

        ScrecEffects.write(
                new DataOutputStream(bytes),
                H,
                items
        );

        return bytes.toByteArray();
    }

    // Deserialize playback effects.
    private static List<Item> decode(
            byte[] data
    ) throws IOException {

        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var items = ScrecEffects.read(
                in,
                H
        );

        if (in.read() != -1) {

            throw new AssertionError(
                    "Unread bytes"
            );
        }

        return items;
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

    // Verify malformed binary data is rejected.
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