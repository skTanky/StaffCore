package com.tank.staffcore.recording;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

public class PlaybackEventTest {

    public static void main(String[] args) {
        var world = UUID.randomUUID();

        var baseline = new EntityBaseline(
                new PlayerSnapshot(world, List.of()),
                new EntitySnapshot(world, List.of())
        );

        var camera = new CameraFrame(
                world, 0, 65, 0, 0, 0, "STANDING", false, null
        );

        var second = Duration.ofSeconds(1);
        var end = Duration.ofSeconds(2);

        var swing = new MovementCapture.Swing(
                7, "MAIN_HAND", "SWING", 6
        );

        var hurt = new MovementCapture.Hurt(7, 90);

        var sound = new EffectsCapture.WorldSound(
                new MovementCapture.Vec(1, 64, 2),
                new EffectsCapture.SoundInfo(
                        "minecraft:entity.player.hurt",
                        "PLAYERS",
                        1, 1, 0, null
                )
        );

        var opening = entry(0, swing);
        var hit = entry(second.toNanos(), hurt);
        var noise = entry(second.toNanos(), sound);
        var closing = entry(end.toNanos(), swing);

        var clip = new RecordingClip(
                UUID.randomUUID(),
                0,
                end,
                baseline,
                camera,
                List.of(
                        opening,
                        entry(second.toNanos(), camera),
                        hit,
                        noise,
                        closing
                )
        );

        var cursor = new ClipCursor(clip);

        check(
                cursor.advanceTo(Duration.ZERO).equals(List.of(opening)),
                "Opening swing"
        );

        check(
                cursor.advanceTo(Duration.ZERO).isEmpty(),
                "Paused frame stays quiet"
        );

        check(
                cursor.advanceTo(second).equals(List.of(hit, noise)),
                "Equal-time effects in order"
        );

        check(
                cursor.advanceTo(end).equals(List.of(closing)),
                "Final boundary included"
        );

        cursor.seek(Duration.ZERO);

        check(
                cursor.advanceTo(Duration.ZERO).isEmpty(),
                "Seek is silent at destination"
        );

        check(
                cursor.advanceTo(second).equals(List.of(hit, noise)),
                "Replay after rewind"
        );

        cursor.seek(end);

        check(
                cursor.advanceTo(end).isEmpty(),
                "Forward seek skips crossed effects"
        );

        var fresh = new ClipCursor(clip);

        check(
                fresh.advanceTo(end).equals(List.of(opening, hit, noise, closing)),
                "One large playback step preserves all effects"
        );
    }

    private static RecordedEntry<RecordingEvent> entry(
            long nanos,
            RecordingEvent event
    ) {
        return new RecordedEntry<>(nanos, event);
    }

    private static void check(boolean ok, String label) {
        if (!ok) {
            throw new AssertionError(label);
        }

        System.out.println("PASS " + label);
    }
}