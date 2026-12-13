package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Teleport;
import com.tank.staffcore.recording.MovementCapture.Turn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.MovementCapture.Velocity;

public class MotionTest {

    public static void main(String[] args) {

        var world = UUID.randomUUID();

        var player = new PlayerSnapshot.State(

                7,

                UUID.randomUUID(),

                "Pringles_2004",

                10,
                64,
                20,

                90,
                0,

                "STANDING",

                false,
                false,
                false,
                false,
                false,
                false,

                List.of(
                        new PlayerSnapshot.Item(
                                "OFF_HAND",
                                "minecraft:shield",
                                1
                        )
                )
        );

        var original = new EntityBaseline(

                new PlayerSnapshot(
                        world,
                        List.of(player)
                ),

                new EntitySnapshot(
                        world,
                        List.of()
                )
        );

        var b = original.copy();

        var zero = new Vec(0, 0, 0);

        // Test 1 - Relative movement.
        b.apply(new Move(
                7,
                1,
                0,
                -2,
                true
        ));

        check(
                b.get(7).position().equals(
                        new Vec(11, 64, 18)
                ),

                "Move"
        );

        // Test 2 - Movement and rotation.
        b.apply(new MoveAndTurn(
                7,
                2,
                1,
                0,
                45,
                10,
                false
        ));

        var s = b.get(7);

        check(
                s.position().equals(new Vec(13, 65, 18))
                        && s.yaw() == 45
                        && s.pitch() == 10
                        && !s.onGround(),

                "Move and turn"
        );

        // Test 3 - Independent head rotation.
        b.apply(new Turn(
                7,
                90,
                20,
                true
        ));

        b.apply(new HeadTurn(
                7,
                -30
        ));

        check(
                b.get(7).yaw() == 90
                        && b.get(7).headYaw() == -30,

                "Independent head"
        );

        // Test 4 - Velocity must not change position.
        b.apply(new Velocity(
                7,
                new Vec(1, 0, 0)
        ));

        check(
                b.get(7).position().equals(
                        s.position()
                ),

                "Velocity does not move position"
        );

        // Test 5 - Mixed relative and absolute teleport.
        b.apply(new Teleport(
                7,

                new Vec(5, 70, -3),

                new Vec(2, 1, 0),

                15,
                0,

                1 | 4 | 8 | 32,

                true
        ));

        s = b.get(7);

        check(
                s.position().equals(new Vec(18, 70, 15))
                        && s.yaw() == 105
                        && s.velocity().equals(new Vec(3, 1, 0)),

                "Mixed teleport"
        );

        // Test 6 - Absolute teleport.
        b.apply(new Teleport(
                7,
                zero,
                zero,
                0,
                0,
                0,
                true
        ));

        check(
                b.get(7).position().equals(zero),

                "Absolute teleport"
        );

        // Test 7 - Rotating existing velocity.
        b.apply(new Velocity(
                7,
                new Vec(1, 0, 0)
        ));

        b.apply(new Teleport(
                7,
                zero,
                zero,
                90,
                0,
                256 | 224,
                true
        ));

        check(
                Math.abs(
                        b.get(7).velocity().z() - 1
                ) < 1e-6,

                "Rotated velocity"
        );

        // Test 8 - Absolute position synchronisation.
        var sync = new Vec(
                10.0001,
                64.0001,
                -5
        );

        b.apply(new PositionSync(
                7,
                sync,
                zero,
                30,
                5,
                true
        ));

        check(
                b.get(7).position().equals(sync),

                "Absolute sync"
        );

        // Test 9 - Minecraft movement precision.
        b.apply(new Move(
                7,
                1.0 / 4096,
                0,
                0,
                true
        ));

        check(
                b.get(7).position().equals(
                        new Vec(
                                10 + 1.0 / 4096,
                                64.0001,
                                -5
                        )
                ),

                "Movement precision"
        );

        // Test 10 - Preserve original equipment.
        check(
                b.get(7)
                        .equipment()
                        .get("OFF_HAND")
                        .item()
                        .equals("minecraft:shield"),

                "Equipment preserved"
        );

        // Test 11 - Entity removal.
        check(
                b.apply(new Remove(7))
                        && !b.apply(new Move(
                                7,
                                1,
                                0,
                                0,
                                true
                        )),

                "No movement after removal"
        );

        // Test 12 - Original baseline remains unchanged.
        check(
                original.get(7).position().x() == 10,

                "Original unchanged"
        );
    }

    private static void check(
            boolean ok,
            String label
    ) {

        if (!ok) {

            throw new AssertionError(label);
        }

        System.out.println(
                "PASS " + label
        );
    }
}