package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.*;

public class StepEndpointTest {

    public static void main(String[] args) {
        var world = UUID.randomUUID();

        var player = new PlayerSnapshot.State(
                7, UUID.randomUUID(), "Pringles_2004",
                10.00010, 64.00010, -20.00010,
                0, 0, "STANDING",
                false, false, false, false, false, false,
                List.of()
        );

        var initial = new EntityBaseline(
                new PlayerSnapshot(world, List.of(player)),
                new EntitySnapshot(world, List.of())
        );

        // X moves out and back. Y stays still. Z moves half a block.
        var path = new Path(List.of(
                new Step(1, (short) 2048, (short) 0, (short) 0),
                new Step(2, (short) -2048, (short) 0, (short) 2048)
        ), false);

        var expected = new Vec(10.0, 64.00010, -19.5);

        var moving = initial.copy();
        moving.apply(new Move(7, 0, 0, 0.5, true, path));

        check(
                moving.get(7).position().equals(expected),
                "Stepped move endpoint"
        );

        var turning = initial.copy();
        turning.apply(new MoveAndTurn(7, 0, 0, 0.5, 90, 15, false, path));

        var result = turning.get(7);
        check(
                result.position().equals(expected)
                        && result.yaw() == 90
                        && result.pitch() == 15,
                "Stepped move-and-turn endpoint and rotation"
        );

        var linear = initial.copy();
        linear.apply(new Move(7, 0, 0, 0.5, true));

        check(
                linear.get(7).position().equals(new Vec(10.00010, 64.00010, -19.5)),
                "Linear move preserves untouched axes"
        );
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}