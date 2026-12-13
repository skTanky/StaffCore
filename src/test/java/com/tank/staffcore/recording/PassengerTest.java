package com.tank.staffcore.recording;

import java.util.List;
import java.util.UUID;

import com.tank.staffcore.recording.MovementCapture.Passengers;
import com.tank.staffcore.recording.MovementCapture.Remove;

public class PassengerTest {

    public static void main(String[] args) {
        var world = UUID.randomUUID();

        var original = new EntityBaseline(
                new PlayerSnapshot(world, List.of(player(7, 42), player(8, null))),
                new EntitySnapshot(world, List.of())
        );

        var state = original.copy();

        check(
                state.get(7).vehicleId() == 42,
                "Already mounted at recording start"
        );

        state.apply(new Passengers(42, List.of(7, 8)));
        check(
                state.get(8).vehicleId() == 42,
                "Second rider boards"
        );

        state.apply(new Passengers(43, List.of(7)));
        state.apply(new Passengers(42, List.of(8)));
        check(
                state.get(7).vehicleId() == 43,
                "Old vehicle update preserves transfer"
        );

        state.apply(new Passengers(42, List.of()));
        check(
                state.get(8).vehicleId() == null,
                "Empty list dismounts remaining rider"
        );

        state.apply(new Remove(43));
        check(
                state.get(7).vehicleId() == null,
                "Vehicle removal detaches rider"
        );

        check(
                original.get(7).vehicleId() == 42
                        && original.get(8).vehicleId() == null,
                "Original baseline independent"
        );
    }

    private static PlayerSnapshot.State player(int id, Integer vehicle) {
        return new PlayerSnapshot.State(
                id, UUID.randomUUID(), "player" + id,
                0, 64, 0, 0, 0, "STANDING",
                false, false, false, false, false, false,
                List.of(), vehicle
        );
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }
        System.out.println("PASS " + label);
    }
}