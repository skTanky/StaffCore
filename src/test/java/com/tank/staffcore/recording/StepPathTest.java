package com.tank.staffcore.recording;

import java.util.ArrayList;

import com.github.retrooper.packetevents.protocol.vector.vecdelta.LinearVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.SteppedVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.SteppedVecDelta.DeltaStep;

public class StepPathTest {

    public static void main(String[] args) {
        var source = new ArrayList<DeltaStep>();
        source.add(new DeltaStep(1, (short) 0, (short) 2048, (short) 0));
        source.add(new DeltaStep(2, (short) 0, (short) -2048, (short) 0));

        var path = MovementCapture.Path.capture(new SteppedVecDelta(source, false));
        source.clear();

        var move = new MovementCapture.MoveAndTurn(7, 0, 0, 0, 90, 0, true, path);
        var steps = move.path().steps();

        if (steps.size() != 2
                || steps.get(0).dyRaw() != 2048
                || steps.get(1).dyRaw() != -2048
                || steps.get(0).ticks() != 1
                || steps.get(1).ticks() != 2
                || move.dy() != 0
                || path.startImmediately()) {
            throw new AssertionError("Lost intermediate movement or timing");
        }

        if (MovementCapture.Path.capture(new LinearVecDelta(0.5, 0, 0)) != null) {
            throw new AssertionError("Unexpected path for linear movement");
        }

        System.out.println("PASS Stepped movement retained with a zero net displacement");
        System.out.println("PASS Linear movement uses no path");
    }
}