package com.tank.staffcore.managers;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import com.tank.staffcore.recording.CameraFrame;
import com.tank.staffcore.recording.CameraInputCapture;
import com.tank.staffcore.recording.EntitySnapshot;
import com.tank.staffcore.recording.PlayerSnapshot;
import com.tank.staffcore.recording.RecordingEvent;
import com.tank.staffcore.recording.RecordingSession;

public class RecordingManager {

    private final Map<UUID, RecordingSession> sessions =
            new ConcurrentHashMap<>();

    private final Duration retention;

    private BukkitTask cameraTask;

    private CameraInputCapture inputs;

    private int ticks;

    public RecordingManager(Duration retention) {

        if (retention.isZero() || retention.isNegative()) {

            throw new IllegalArgumentException(
                    "Recording retention must be greater than zero."
            );
        }

        this.retention = retention;
    }

    // Start and stop sessions on the server thread.
    public RecordingSession startRecording(UUID observerId) {

        var existing = sessions.get(observerId);

        if (existing != null) {

            return existing;
        }

        Player player = Bukkit.getPlayer(observerId);

        if (player == null) {

            throw new IllegalStateException(
                    "Observer must be online."
            );
        }

        var plugin = JavaPlugin.getProvidingPlugin(
                RecordingManager.class
        );

        boolean debug = plugin.getConfig().getBoolean(
                "recording.debug",
                false
        );

        String key =
                "recording.limits.max-entries-per-observer";

        Object configured = plugin.getConfig().get(key);

        int limit = RecordingSession.DEFAULT_LIMIT;

        if (configured instanceof Integer value && value > 0) {

            limit = value;

        } else if (configured != null) {

            plugin.getLogger().warning(
                    "Invalid " + key + ". Using " + limit
            );
        }

        var session = new RecordingSession(
                observerId,
                retention,
                debug,
                limit
        );

        // Capture the initial camera position.
        session.record(
                CameraFrame.capture(player)
        );

        // Capture existing players.
        var snapshot = PlayerSnapshot.capture(player);

        session.record(snapshot);

        // Capture existing non-player entities.
        long start = System.nanoTime();

        var entities = EntitySnapshot.capture(player);

        long micros = (System.nanoTime() - start) / 1000;

        session.record(entities);

        if (cameraTask == null) {

            inputs = new CameraInputCapture(
                    this,
                    debug
            );

            inputs.register();

            ticks = 0;

            cameraTask = Bukkit.getScheduler().runTaskTimer(
                    plugin,
                    () -> captureCameras(plugin, debug),
                    1L,
                    1L
            );
        }

        sessions.put(observerId, session);

        if (debug) {

            plugin.getLogger().info(
                    "[Snapshot] "
                            + player.getName()
                            + " | tracked players="
                            + snapshot.players().size()
            );

            var types = new TreeMap<String, Integer>();

            for (var entity : entities.entities()) {

                types.merge(
                        entity.type(),
                        1,
                        Integer::sum
                );
            }

            plugin.getLogger().info(
                    "[EntitySnapshot] "
                            + player.getName()
                            + " | tracked="
                            + entities.entities().size()
                            + " | captureUs="
                            + micros
                            + " | "
                            + types
            );

            String name = plugin.getConfig().getString(
                    "recording.debug-player",
                    ""
            );

            for (var state : snapshot.players()) {

                if (state.name().equalsIgnoreCase(name)) {

                    plugin.getLogger().info(
                            "[Snapshot] " + state
                    );
                }
            }
        }

        return session;
    }

    private void captureCameras(
            JavaPlugin plugin,
            boolean debug
    ) {

        ticks++;

        boolean report = debug && ticks % 100 == 0;

        if (report) {

            plugin.getLogger().info(
                    inputs.report()
            );

            if (ticks % 200 == 0) {

                var runtime = Runtime.getRuntime();

                long used = runtime.totalMemory()
                        - runtime.freeMemory();

                plugin.getLogger().info(
                        "[Heap] Entire JVM="
                                + used / 1048576L
                                + " MiB | observers="
                                + sessions.size()
                );
            }
        }

        sessions.forEach((id, session) -> {

            Player player = Bukkit.getPlayer(id);

            if (player == null) {

                return;
            }

            var frame = CameraFrame.capture(player);

            session.record(frame);

            if (report) {

                if (ticks % 200 == 0) {

                    plugin.getLogger().info(
                            session.report(player.getName())
                    );
                }

                plugin.getLogger().info(
                        "[Camera] "
                                + player.getName()
                                + " | "
                                + frame
                );
            }
        });
    }

    private void stopCameraTask() {

        if (cameraTask != null) {

            cameraTask.cancel();

            cameraTask = null;
        }

        if (inputs != null) {

            inputs.unregister();

            inputs = null;
        }
    }

    public void stopRecording(UUID observerId) {

        var session = sessions.remove(observerId);

        if (session != null) {

            session.stop();
        }

        if (sessions.isEmpty()) {

            stopCameraTask();
        }
    }

    public boolean isRecording(UUID observerId) {

        var session = sessions.get(observerId);

        return session != null && session.isActive();
    }

    public Optional<RecordingSession> getSession(UUID observerId) {

        return Optional.ofNullable(
                sessions.get(observerId)
        );
    }

    public void record(
            UUID observerId,
            RecordingEvent event
    ) {

        var session = sessions.get(observerId);

        if (session != null) {

            session.record(event);
        }
    }

    public int getActiveRecordingCount() {

        return sessions.size();
    }

    public void stopAll() {

        stopCameraTask();

        sessions.values().forEach(RecordingSession::stop);

        sessions.clear();
    }
}