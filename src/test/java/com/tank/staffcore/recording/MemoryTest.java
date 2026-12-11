package com.tank.staffcore.recording;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.function.IntFunction;

import com.sun.management.ThreadMXBean;
import com.tank.staffcore.recording.CameraInputCapture.*;
import com.tank.staffcore.recording.CameraInputCapture.Feet;
import com.tank.staffcore.recording.CameraInputCapture.Input;
import com.tank.staffcore.recording.CameraInputCapture.Look;
import com.tank.staffcore.recording.MovementCapture.*;
import com.tank.staffcore.recording.MovementCapture.HeadTurn;
import com.tank.staffcore.recording.MovementCapture.Move;
import com.tank.staffcore.recording.MovementCapture.MoveAndTurn;
import com.tank.staffcore.recording.MovementCapture.PositionSync;
import com.tank.staffcore.recording.MovementCapture.Remove;
import com.tank.staffcore.recording.MovementCapture.Spawn;
import com.tank.staffcore.recording.MovementCapture.Vec;
import com.tank.staffcore.recording.MovementCapture.Velocity;

public final class MemoryTest {

    private static final int N = 80_000;

    private static final int COPIES = 4;

    private static final double MIB = 1024.0 * 1024;

    private static final UUID WORLD = new UUID(1, 2);

    private static volatile Object keepAlive;

    private static ThreadMXBean bean;

    public static void main(String[] args)
            throws InterruptedException {

        if (!(ManagementFactory.getThreadMXBean()
                instanceof ThreadMXBean mx)
                || !mx.isThreadAllocatedMemorySupported()) {

            throw new IllegalStateException(
                    "Run with a HotSpot JDK."
            );
        }

        bean = mx;

        if (!bean.isThreadAllocatedMemoryEnabled()) {

            bean.setThreadAllocatedMemoryEnabled(true);
        }

        System.out.println(
                "Java " + Runtime.version()
        );

        measure(
                "RecordedEntry",
                i -> new RecordedEntry<>(i, WORLD)
        );

        measure(
                "Move",
                i -> new Move(
                        i,
                        1,
                        2,
                        3,
                        true
                )
        );

        measure(
                "MoveAndTurn",
                i -> new MoveAndTurn(
                        i,
                        1,
                        2,
                        3,
                        45,
                        5,
                        true
                )
        );

        measure(
                "HeadTurn",
                i -> new HeadTurn(i, 90)
        );

        measure(
                "Velocity",
                i -> new Velocity(i, vec(i))
        );

        measure(
                "Spawn",
                MemoryTest::spawn
        );

        measure(
                "CameraFrame",
                i -> camera(i)
        );

        measure(
                "Input (both)",
                i -> input(i)
        );

        measure(
                "Mixed + timestamp",
                i -> new RecordedEntry<>(
                        i,
                        mixed(i)
                )
        );

        // Warm up the buffer implementation.
        keepAlive = fill(N);

        double[] samples = new double[3];

        for (int run = 0; run < samples.length; run++) {

            keepAlive = null;

            long before = usedHeap();

            keepAlive = fill(N);

            long after = usedHeap();

            samples[run] = (after - before)
                    / MIB
                    / COPIES;
        }

        Arrays.sort(samples);

        System.out.printf(
                Locale.ROOT,

                "Estimated live MiB per %,d-entry buffer: "
                        + "%.2f (range %.2f to %.2f)%n",

                N,
                samples[1],
                samples[0],
                samples[2]
        );
    }

    private static void measure(
            String name,
            IntFunction<?> factory
    ) {

        Object[] objects = new Object[N];

        // Warm up the JVM.
        for (int i = 0; i < N; i++) {

            objects[i] = factory.apply(i);
        }

        keepAlive = objects;

        long before =
                bean.getCurrentThreadAllocatedBytes();

        for (int i = 0; i < N; i++) {

            objects[i] = factory.apply(i);
        }

        long bytes =
                bean.getCurrentThreadAllocatedBytes()
                        - before;

        keepAlive = objects;

        System.out.printf(
                Locale.ROOT,

                "%-20s %6.1f bytes/sample%n",

                name,
                bytes / (double) N
        );
    }

    private static Vec vec(int i) {

        return new Vec(
                i,
                64,
                -i
        );
    }

    private static Spawn spawn(int i) {

        return new Spawn(
                i,
                new UUID(0, i),
                "minecraft:cow",
                vec(i),
                90,
                0,
                90,
                0,
                new Vec(0, 0, 0)
        );
    }

    private static CameraFrame camera(int i) {

        return new CameraFrame(
                WORLD,
                i,
                65.62,
                0,
                45,
                0,
                "STANDING",
                false,
                null
        );
    }

    private static Input input(int i) {

        return new Input(
                new Feet(i, 64, 0),
                new Look(45, 0),
                true
        );
    }

    private static RecordingEvent mixed(int i) {

        int r = i % 100;

        if (r < 25) {

            return new HeadTurn(
                    i,
                    90
            );
        }

        if (r < 46) {

            return new MoveAndTurn(
                    i,
                    1,
                    2,
                    3,
                    45,
                    5,
                    true
            );
        }

        if (r < 66) {

            return new Velocity(
                    i,
                    vec(i)
            );
        }

        if (r < 85) {

            return new Move(
                    i,
                    1,
                    2,
                    3,
                    true
            );
        }

        if (r < 89) {

            return spawn(i);
        }

        if (r < 93) {

            return new Remove(i);
        }

        if (r < 96) {

            return camera(i);
        }

        if (r < 99) {

            return input(i);
        }

        return new PositionSync(
                i,
                vec(i),
                vec(i),
                45,
                0,
                true
        );
    }

    private static Object fill(int size) {

        var buffers =
                new ArrayList<RollingBuffer<RecordingEvent>>();

        for (int b = 0; b < COPIES; b++) {

            var buffer = new RollingBuffer<RecordingEvent>(
                    Duration.ofSeconds(120),
                    size
            );

            for (int i = 0; i < size; i++) {

                buffer.add(mixed(i));
            }

            if (buffer.size() != size) {

                throw new IllegalStateException(
                        "Buffer did not fill."
                );
            }

            buffers.add(buffer);
        }

        return buffers;
    }

    private static long usedHeap()
            throws InterruptedException {

        System.gc();

        Thread.sleep(150);

        var runtime = Runtime.getRuntime();

        return runtime.totalMemory()
                - runtime.freeMemory();
    }
}