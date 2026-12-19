package com.tank.staffcore.recording;

import java.time.Duration;

public class BufferTest {

    public static void main(String[] args) throws InterruptedException {

        RollingBuffer<String> buffer =
                new RollingBuffer<>(Duration.ofSeconds(5));

        buffer.add("Player joined");

        Thread.sleep(2000);

        buffer.add("Player started moving");

        Thread.sleep(2000);

        buffer.add("Player jumped");

        Thread.sleep(2000);

        buffer.add("Player attacked");

        System.out.println("Buffer size: " + buffer.size());

        for (RecordedEntry<String> entry :
                buffer.getLast(Duration.ofSeconds(5))) {

            System.out.println(entry.data());
        }
    }
}