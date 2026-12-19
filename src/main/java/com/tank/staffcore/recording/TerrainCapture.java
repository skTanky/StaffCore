package com.tank.staffcore.recording;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.*;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.wrapper.play.server.*;

import com.tank.staffcore.recording.RecordingSession.ChunkTicket;

public final class TerrainCapture extends PacketListenerAbstract {

    private static final long BUDGET = 64L * 1024 * 1024;

    private static final int PER_TICK = 4;

    private static final long COPY_NS = 750_000L;

    private final RecordingSession session;
    private final Player player;
    private final Logger log;
    private final String name;

    private final UUID world;

    private final int minY, maxY, count;

    private final Set<ChunkView.Key> known = new HashSet<>();

    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(31),
            Thread.ofPlatform()
                    .daemon()
                    .name("StaffCore-Terrain")
                    .factory()
    );

    private InitialTerrainPlan plan;

    private ClientVersion version;

    private BukkitTask task;

    private volatile boolean closed, paused;

    private long bytes, loads, packed, unloads;
    private long singles, batches, edits, rejected;

    private int initial, pending, skipped, superseded, failed;

    private long started, maxCopyUs;

    private long elapsedMs = -1;

    public TerrainCapture(
            RecordingSession session,
            Player player,
            Logger log
    ) {

        super(PacketListenerPriority.MONITOR);

        this.session = session;
        this.player = player;
        this.log = log;

        name = player.getName();

        var w = player.getWorld();

        world = w.getUID();

        minY = w.getMinHeight();

        maxY = w.getMaxHeight();

        count = (maxY - minY) >> 4;
    }

    public void register() {

        var plugin = JavaPlugin.getProvidingPlugin(
                TerrainCapture.class
        );

        version = PacketEvents.getAPI()
                .getServerManager()
                .getVersion()
                .toClientVersion();

        started = System.nanoTime();

        plan = InitialTerrainPlan.capture(player);

        PacketEvents.getAPI()
                .getEventManager()
                .registerListener(this);

        task = Bukkit.getScheduler().runTaskTimer(
                plugin,
                this::tick,
                1L,
                1L
        );
    }

    // Process initial terrain on the server thread.
    private void tick() {

        if (closed || paused || !session.isActive()) {
            task.cancel();
            return;
        }

        try {

            if (!player.isOnline()
                    || !player.getWorld().getUID().equals(world)) {

                pause("observer left the recording world");

                task.cancel();

                return;
            }

            long start = System.nanoTime();

            for (int i = 0; i < PER_TICK; i++) {

                // Leave worker capacity available for live packets.
                if (worker.getQueue().size() >= 4) {
                    break;
                }

                var key = plan.peek();

                if (key == null || paused || closed) {
                    break;
                }

                copyInitial(key);

                // Stop copying when this tick's budget is reached.
                if (System.nanoTime() - start >= COPY_NS) {
                    break;
                }
            }

            synchronized (this) {

                if (plan.remaining() == 0
                        && pending == 0
                        && !paused) {

                    elapsedMs =
                            (System.nanoTime() - started) / 1_000_000;

                    task.cancel();
                }
            }

        } catch (RuntimeException e) {

            task.cancel();

            pause("initial terrain scan failed");

            log.log(
                    Level.WARNING,
                    "[Terrain] Scan failed",
                    e
            );
        }
    }

    // Copy a chunk that was already visible when recording started.
    private void copyInitial(ChunkView.Key key) {

        int x = key.x();
        int z = key.z();

        var w = player.getWorld();

        boolean visible =
                player.isChunkSent(Chunk.getChunkKey(x, z))
                        && w.isChunkLoaded(x, z);

        ChunkTicket ticket;

        synchronized (this) {

            if (closed
                    || paused
                    || worker.getQueue().size() >= 4) {
                return;
            }

            if (!plan.claim(world, key)) {
                return;
            }

            if (!visible) {
                skipped++;
                return;
            }

            // Reserve the original event position before copying.
            ticket = session.reserveChunk(world, x, z);

            if (ticket == null) {
                failed++;
                return;
            }

            known.add(key);

            pending++;
        }

        try {

            long start = System.nanoTime();

            var snapshot = w.getChunkAt(x, z)
                    .getChunkSnapshot(
                            false,
                            false,
                            false
                    );

            long us = (System.nanoTime() - start) / 1000;

            synchronized (this) {
                maxCopyUs = Math.max(maxCopyUs, us);
            }

            // Only the independent snapshot is encoded asynchronously.
            submit(
                    ticket,
                    true,
                    () -> InitialTerrainEncoder.encode(
                            world,
                            snapshot,
                            minY,
                            maxY,
                            version
                    ).chunk()
            );

        } catch (RuntimeException e) {

            fail(ticket, true, e);
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {

        var type = event.getPacketType();

        if (closed
                || paused
                || event.isCancelled()
                || (type != Server.CHUNK_DATA
                && type != Server.UNLOAD_CHUNK
                && type != Server.BLOCK_CHANGE
                && type != Server.MULTI_BLOCK_CHANGE
                && type != Server.RESPAWN)
                || !session.getObserverId().equals(
                        event.getUser().getUUID()
                )) {

            return;
        }

        synchronized (this) {

            if (closed || paused || !session.isActive()) {
                return;
            }

            if (type == Server.RESPAWN) {

                pause("respawn or dimension change");

                return;
            }

            try {

                var copy = event.clone();

                try {

                    if (type == Server.CHUNK_DATA) {

                        load(copy);

                    } else if (type == Server.UNLOAD_CHUNK) {

                        var p = new WrapperPlayServerUnloadChunk(copy);

                        int x = p.getChunkX();
                        int z = p.getChunkZ();

                        if (plan.supersede(world, x, z)) {
                            superseded++;
                        }

                        known.remove(
                                new ChunkView.Key(x, z)
                        );

                        session.record(
                                new TerrainBaseline.Unload(
                                        world,
                                        x,
                                        z
                                )
                        );

                        unloads++;

                    } else if (type == Server.BLOCK_CHANGE) {

                        var p = new WrapperPlayServerBlockChange(copy);

                        var pos = p.getBlockPosition();

                        var block = new ChunkView.Block(
                                pos.getX(),
                                pos.getY(),
                                pos.getZ()
                        );

                        session.record(
                                new ChunkView.Change(
                                        world,
                                        block,
                                        p.getBlockId()
                                )
                        );

                        singles++;

                    } else {

                        var p = new WrapperPlayServerMultiBlockChange(copy);

                        var pos = p.getChunkPosition();

                        var key = new SectionKey(
                                world,
                                pos.getX(),
                                pos.getY(),
                                pos.getZ()
                        );

                        var batch = BlockBatch.decode(
                                key,
                                p.getBlocks()
                        );

                        session.record(batch);

                        batches++;

                        edits += batch.changes().size();
                    }

                } finally {

                    copy.cleanUp();
                }

            } catch (RuntimeException e) {

                pause("packet error");

                log.log(
                        Level.WARNING,
                        "[Terrain] Decode failed",
                        e
                );
            }
        }
    }

    // Capture a newly received full chunk packet.
    private void load(PacketSendEvent copy) {

        var column = new WrapperPlayServerChunkData(copy)
                .getColumn();

        int x = column.getX();
        int z = column.getZ();

        var sections = column.getChunks();

        if (sections.length != count) {

            throw new IllegalStateException(
                    "Unexpected section count " + sections.length
            );
        }

        loads++;

        // A live chunk packet replaces outstanding initial work.
        if (plan.supersede(world, x, z)) {
            superseded++;
        }

        var ticket = session.reserveChunk(
                world,
                x,
                z
        );

        if (ticket == null) {
            rejected++;
            return;
        }

        try {

            known.add(
                    new ChunkView.Key(x, z)
            );

            int[][] data = new int[count][];

            for (int i = 0; i < count; i++) {

                var section = sections[i];

                if (section == null) {
                    continue;
                }

                int[] ids = new int[BlockSection.VOLUME];

                for (int n = 0; n < ids.length; n++) {

                    ids[n] = section.getBlockId(
                            n & 15,
                            n >> 8,
                            (n >> 4) & 15
                    );
                }

                data[i] = ids;
            }

            submit(ticket, false, () -> {

                var result = new HashMap<Integer, BlockSection>();

                for (int i = 0; i < data.length; i++) {

                    if (data[i] != null) {

                        result.put(
                                (minY >> 4) + i,
                                new BlockSection(data[i])
                        );
                    }
                }

                return new RecordedChunk(
                        world,
                        x,
                        z,
                        result
                );
            });

        } catch (RuntimeException e) {

            session.cancelChunk(ticket);

            throw e;
        }
    }

    // Submit either initial or live terrain to the same worker.
    private void submit(
            ChunkTicket ticket,
            boolean seed,
            Supplier<RecordedChunk> job
    ) {

        try {

            worker.execute(() -> {

                if (closed) {
                    return;
                }

                try {

                    finish(
                            ticket,
                            seed,
                            job.get()
                    );

                } catch (RuntimeException e) {

                    fail(ticket, seed, e);
                }
            });

        } catch (RejectedExecutionException e) {

            fail(ticket, seed, e);
        }
    }

    // Commit a compressed chunk into its reserved recording position.
    private synchronized void finish(
            ChunkTicket ticket,
            boolean seed,
            RecordedChunk chunk
    ) {

        if (closed) {
            return;
        }

        long size = chunk.payloadBytes();

        if (bytes + size > BUDGET) {

            fail(ticket, seed, null);

            pause("64 MiB cumulative chunk limit");

            return;
        }

        if (!session.finishChunk(ticket, chunk)) {

            fail(ticket, seed, null);

            return;
        }

        bytes += size;

        if (seed) {

            initial++;

            pending--;

        } else {

            packed++;
        }
    }

    // Release failed reservations and track failures separately.
    private synchronized void fail(
            ChunkTicket ticket,
            boolean seed,
            RuntimeException e
    ) {

        if (closed) {
            return;
        }

        session.cancelChunk(ticket);

        if (seed) {

            failed++;

            pending--;

        } else {

            rejected++;
        }

        // Prevent repeated failures from flooding the console.
        if (e != null && (seed ? failed : rejected) == 1) {

            log.log(
                    Level.WARNING,
                    "[Terrain] " + name + " chunk failed",
                    e
            );
        }
    }

    // Stop accepting terrain and invalidate known chunks.
    private synchronized void pause(String reason) {

        if (paused || closed) {
            return;
        }

        paused = true;

        plan.clear();

        for (var key : known) {

            session.record(
                    new TerrainBaseline.Unload(
                            world,
                            key.x(),
                            key.z()
                    )
            );
        }

        known.clear();

        log.warning(
                "[Terrain] "
                        + name
                        + " paused until next session: "
                        + reason
        );
    }

    public synchronized String report() {

        long ms = elapsedMs < 0
                ? (System.nanoTime() - started) / 1_000_000
                : elapsedMs;

        return "[Terrain] " + name
                + " loads=" + loads
                + " packed=" + packed
                + " unloads=" + unloads
                + " singles=" + singles
                + " batches=" + batches
                + " batchBlocks=" + edits
                + " queued=" + worker.getQueue().size()
                + " rejected=" + rejected
                + " payloadKiB=" + bytes / 1024
                + " paused=" + paused

                + " | [InitialTerrain]"
                + " total=" + plan.total()
                + " packed=" + initial
                + " superseded=" + superseded
                + " skipped=" + skipped
                + " failed=" + failed
                + " remaining=" + plan.remaining()
                + " pending=" + pending
                + " elapsedMs=" + ms
                + " maxCopyUs=" + maxCopyUs
                + " done=" + (elapsedMs >= 0);
    }

    public void close() {

        synchronized (this) {

            if (closed) {
                return;
            }

            closed = true;

            if (task != null) {
                task.cancel();
            }

            if (plan != null) {
                plan.clear();
            }

            known.clear();
        }

        worker.shutdownNow();

        PacketEvents.getAPI()
                .getEventManager()
                .unregisterListener(this);
    }
}