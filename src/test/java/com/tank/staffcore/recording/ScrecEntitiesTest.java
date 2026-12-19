package com.tank.staffcore.recording;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.AppearanceCapture.*;
import com.tank.staffcore.recording.AppearanceCapture.EquipmentChange;
import com.tank.staffcore.recording.AppearanceCapture.MetadataChange;
import com.tank.staffcore.recording.AppearanceCapture.SlotChange;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Vec;

public class ScrecEntitiesTest {

    public static void main(
            String[] args
    ) throws IOException {

        UUID world = UUID.randomUUID();

        UUID returning = UUID.randomUUID();

        var base = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of(
                                player(7, UUID.randomUUID(), 42),
                                player(8, returning, null)
                        )
                ),

                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        // Player 8 left view before the clip began.
        base.remove(8);

        var cam = new CameraFrame(
                world,
                0, 65, 0,
                0, 0,
                "STANDING",
                false,
                null
        );

        var pos = new Vec(-10, 64, -30);

        var zero = new Vec(0, 0, 0);

        // Simulate multiple event types sharing timestamps.
        var events = List.of(

                at(0, new Remove(42)),

                at(1, cam),

                at(2, new Spawn(
                        8,
                        returning,
                        "minecraft:player",
                        pos,
                        0, 0, 0,
                        0,
                        zero
                )),

                at(2, new Move(
                        8, 1, 0, 0, true
                )),

                at(2, new EquipmentChange(
                        8,
                        List.of(
                                new SlotChange(
                                        "OFF_HAND",
                                        "minecraft:shield",
                                        1
                                )
                        )
                )),

                at(2, new MetadataChange(
                        8,
                        null,
                        "CROUCHING",
                        3
                )),

                at(3, new Passengers(
                        8,
                        List.of(7)
                )),

                at(4, new Teleport(
                        8,
                        pos,
                        zero,
                        0, 0,
                        0,
                        true
                )),

                at(4, new Move(
                        8, 0, 0, 1, true
                )),

                at(5, new PositionSync(
                        8,
                        pos,
                        zero,
                        0, 0,
                        true
                )),

                at(6, new Remove(8)),

                // Reuse the entity ID at the clip endpoint.
                at(1_000_000_000L, new Spawn(
                        8,
                        UUID.randomUUID(),
                        "minecraft:cow",
                        pos,
                        0, 0, 0,
                        0,
                        zero
                ))
        );

        var clip = new RecordingClip(
                UUID.randomUUID(),
                123,
                Duration.ofSeconds(1),
                base,
                cam,
                events
        );

        var h = new ScrecHeader(
                "CLIP-012345ABCDEF",
                clip.observerId(),
                world,
                100,
                clip.duration().toNanos(),
                events.size(),
                0,
                0,
                0
        );

        // Serialize the recording.
        var bytes = new ByteArrayOutputStream();

        var out = new DataOutputStream(bytes);

        h.write(out);

        ScrecEntities.write(out, h, clip);

        byte[] data = bytes.toByteArray();

        // Deserialize the recording.
        var in = new DataInputStream(
                new ByteArrayInputStream(data)
        );

        var replay = ScrecEntities.read(
                in,
                ScrecHeader.read(in)
        );

        check(
                in.read() == -1,
                "All bytes consumed"
        );

        check(
                replay.items().size() == events.size() - 1,
                "Camera excluded"
        );

        var expected = clip.baseline();

        var actual = replay.baseline();

        check(
                same(expected, actual),
                "Decoded starting state"
        );

        int next = 0;

        // Compare original and decoded states after every event.
        for (int i = 0; i < events.size(); i++) {

            var source = events.get(i);

            if (source.data() instanceof CameraFrame) {
                continue;
            }

            var item = replay.items().get(next++);

            check(
                    item.index() == i
                            && item.nanos() == source.timestampNanos()
                            && item.data().equals(source.data()),
                    "Event " + i
            );

            expected.apply(source.data());

            actual.apply(item.data());

            check(
                    same(expected, actual),
                    "State after " + i
            );

            if (i == 0) {

                check(
                        actual.get(7).vehicleId() == null,
                        "Initial rider detached"
                );
            }

            if (i == 2) {

                check(
                        "player8".equals(actual.get(8).playerName()),
                        "Returning name"
                );
            }

            if (i == 5) {

                check(
                        "OFF_HAND".equals(actual.get(8).activeHand()),
                        "Shield active"
                );
            }
        }

        check(
                actual.get(8).playerName() == null,
                "Reused ID has no stale name"
        );

        check(
                same(base, replay.baseline()),
                "Fresh playback unchanged"
        );

        // Remove the final byte to simulate a damaged file.
        try {

            var shortInput = new DataInputStream(
                    new ByteArrayInputStream(
                            data,
                            0,
                            data.length - 1
                    )
            );

            ScrecEntities.read(
                    shortInput,
                    ScrecHeader.read(shortInput)
            );

            throw new AssertionError(
                    "Accepted truncated name"
            );

        } catch (EOFException expectedFailure) {

            check(
                    true,
                    "Truncated name rejected"
            );
        }
    }

    private static PlayerSnapshot.State player(
            int id,
            UUID uuid,
            Integer vehicle
    ) {

        return new PlayerSnapshot.State(
                id,
                uuid,
                "player" + id,
                0, 64, 0,
                0, 0,
                "STANDING",
                false,
                false,
                false,
                false,
                false,
                false,
                List.of(),
                vehicle
        );
    }

    private static RecordedEntry<RecordingEvent> at(
            long nanos,
            RecordingEvent event
    ) {

        return new RecordedEntry<>(
                nanos,
                event
        );
    }

    private static boolean same(
            EntityBaseline a,
            EntityBaseline b
    ) {

        return ScrecBaseline.extract(a)
                .equals(ScrecBaseline.extract(b));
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