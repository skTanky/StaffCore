package com.tank.staffcore.managers;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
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
import com.tank.staffcore.recording.PingSample;
import com.tank.staffcore.recording.PlayerSnapshot;
import com.tank.staffcore.recording.RecordingEvent;
import com.tank.staffcore.recording.RecordingSession;
import com.tank.staffcore.recording.TerrainCapture;
import com.tank.staffcore.recording.TickMonitor;
import com.tank.staffcore.recording.TpsTimeline;

public class RecordingManager {

    private final Map<UUID, RecordingSession> sessions =
            new ConcurrentHashMap<>();

    private final Map<UUID, TerrainCapture> terrain =
            new HashMap<>();

    private final Duration retention;

    private final TickMonitor monitor;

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

        monitor = new TickMonitor(retention);
    }

    // Retrieve the shared server performance history.
    public List<TpsTimeline.Sample> tickSamples() {

        return monitor.snapshot();
    }

    // Start recording an observer.
    public RecordingSession startRecording(
            UUID observerId
    ) {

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

        // Capture initial observer and target latency.
        session.record(
                PingSample.capture(player)
        );

        // Start shared camera and tick monitoring.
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

        // Start terrain capture for this observer.
        var capture = new TerrainCapture(
                session,
                player,
                plugin.getLogger()
        );

        terrain.put(
                observerId,
                capture
        );

        try {

            capture.register();

        } catch (RuntimeException e) {

            stopRecording(observerId);

            throw e;
        }

        if (debug) {

            var log = plugin.getLogger();

            log.info(
                    "[Terrain] Started "
                            + player.getName()
            );

            log.info(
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

            log.info(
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

                    log.info(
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

        // Measure server performance once per tick.
        monitor.tick(System.nanoTime());

        ticks++;

        boolean report = debug && ticks % 100 == 0;

        if (report) {

            // Shared TPS monitoring statistics.
            plugin.getLogger().info(
                    monitor.report(
                            sessions.size()
                    )
            );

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

        // Capture each individual observer.
        sessions.forEach((id, session) -> {

            Player player = Bukkit.getPlayer(id);

            if (player == null) {

                return;
            }

            // Capture the camera every tick.
            var frame = CameraFrame.capture(player);

            session.record(frame);

            // Capture network latency every ten ticks.
            if (ticks % 10 == 0) {

                var ping = PingSample.capture(player);

                session.record(ping);

                // Print ping statistics every 100 ticks.
                if (report) {

                    plugin.getLogger().info(
                            ping.report()
                    );
                }
            }

            if (report) {

                // Report terrain capture statistics.
                var capture = terrain.get(id);

                if (capture != null) {

                    plugin.getLogger().info(
                            capture.report()
                    );
                }

                if (ticks % 200 == 0) {

                    plugin.getLogger().info(
                            session.report(
                                    player.getName()
                            )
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

        // Clear shared server performance measurements.
        monitor.reset();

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

        // Release terrain capture resources.
        var capture = terrain.remove(observerId);

        if (capture != null) {

            capture.close();
        }

        // Keep shared monitoring active for remaining observers.
        if (sessions.isEmpty()) {

            stopCameraTask();
        }
    }

    public boolean isRecording(UUID observerId) {

        var session = sessions.get(observerId);

        return session != null && session.isActive();
    }

    public Optional<RecordingSession> getSession(
            UUID observerId
    ) {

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

        sessions.values().forEach(
                RecordingSession::stop
        );

        sessions.clear();

        terrain.values().forEach(
                TerrainCapture::close
        );

        terrain.clear();
    }
}