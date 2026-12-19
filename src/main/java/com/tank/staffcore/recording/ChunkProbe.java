package com.tank.staffcore.recording;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUnloadChunk;

public final class ChunkProbe
        extends PacketListenerAbstract implements Listener {

    private static final AtomicBoolean BUSY =
            new AtomicBoolean();

    private static final int LIMIT = 1024;

    private final Plugin plugin;

    private final RecordingSession session;

    private final UUID world;

    private final String name;

    private final int minSection;

    private final int count;

    private final ChunkView view;

    private final ThreadPoolExecutor worker =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0L,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(16),
                    Thread.ofPlatform()
                            .daemon()
                            .name("StaffCore-ChunkProbe")
                            .factory()
            );

    private volatile boolean closed;

    private volatile String stopReason;

    private volatile ChunkView.Block observer;

    // Chunk tracking
    private int loads;
    private int applied;
    private int stale;
    private int drops;
    private int unloads;
    private int removed;

    private long maxReadUs;
    private long maxBatchUs;

    // Detailed debug messages
    private final ArrayList<String> details =
            new ArrayList<>();

    private final ArrayList<String> batches =
            new ArrayList<>();

    // Individual block changes
    private int edits;
    private int direct;
    private int deferred;
    private int unknown;
    private int wrongWorld;
    private int omitted;

    // Multiple block changes
    private int packets;
    private int blocks;
    private int accepted;
    private int waiting;
    private int missing;
    private int foreign;
    private int skipped;

    public ChunkProbe(
            Plugin plugin,
            Player player,
            RecordingSession session
    ) {

        super(PacketListenerPriority.MONITOR);

        this.plugin = plugin;

        this.session = session;

        name = player.getName();

        var w = player.getWorld();

        world = w.getUID();

        minSection = w.getMinHeight() >> 4;

        count = (w.getMaxHeight() - w.getMinHeight()) >> 4;

        view = new ChunkView(world);

        updateObserver(player);
    }

    private void updateObserver(Player player) {

        var loc = player.getLocation();

        observer = new ChunkView.Block(
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ()
        );
    }

    public void start(Player player) {

        if (!BUSY.compareAndSet(false, true)) {

            player.sendMessage(
                    "A chunk probe is already running."
            );

            return;
        }

        try {

            Bukkit.getPluginManager().registerEvents(
                    this,
                    plugin
            );

            PacketEvents.getAPI()
                    .getEventManager()
                    .registerListener(this);

            new BukkitRunnable() {

                int ticks;

                @Override
                public void run() {

                    ticks++;

                    String reason = stopReason;

                    if (!player.isOnline()
                            || !session.isActive()) {

                        reason = "session ended";

                    } else if (!world.equals(
                            player.getWorld().getUID()
                    )) {

                        reason = "world changed";

                    } else if (reason == null
                            && ticks >= 1200) {

                        reason = "time limit";
                    }

                    if (reason != null || closed) {

                        cancel();

                        close(reason);

                        return;
                    }

                    updateObserver(player);

                    if (ticks % 100 == 0) {

                        report("running");
                    }
                }

            }.runTaskTimer(plugin, 1L, 1L);

            player.sendMessage(
                    "Tracking chunks, single changes and batches for up to 60s."
            );

        } catch (RuntimeException e) {

            close("startup failed");

            throw e;
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {

        var type = event.getPacketType();

        if (closed
                || stopReason != null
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

        if (type == Server.RESPAWN) {

            stopReason = "respawn";

            return;
        }

        long start = System.nanoTime();

        try {

            var copy = event.clone();

            try {

                if (type == Server.MULTI_BLOCK_CHANGE) {

                    batch(
                            new WrapperPlayServerMultiBlockChange(copy)
                    );

                } else if (type == Server.BLOCK_CHANGE) {

                    change(
                            new WrapperPlayServerBlockChange(copy)
                    );

                } else if (type == Server.UNLOAD_CHUNK) {

                    var packet =
                            new WrapperPlayServerUnloadChunk(copy);

                    unload(
                            packet.getChunkX(),
                            packet.getChunkZ()
                    );

                } else {

                    read(copy);
                }

            } finally {

                copy.cleanUp();
            }

        } catch (RuntimeException e) {

            fail(e);

        } finally {

            synchronized (this) {

                long us = (System.nanoTime() - start) / 1000;

                if (type == Server.CHUNK_DATA) {

                    maxReadUs = Math.max(
                            maxReadUs,
                            us
                    );
                }

                if (type == Server.MULTI_BLOCK_CHANGE) {

                    maxBatchUs = Math.max(
                            maxBatchUs,
                            us
                    );
                }
            }
        }
    }

    // Handle multiple block changes.
    private synchronized void batch(
            WrapperPlayServerMultiBlockChange packet
    ) {

        if (closed || stopReason != null) {

            return;
        }

        var pos = packet.getChunkPosition();

        var key = new SectionKey(
                world,
                pos.getX(),
                pos.getY(),
                pos.getZ()
        );

        var batch = BlockBatch.decode(
                key,
                packet.getBlocks()
        );

        var result = batch.applyTo(view);

        int size = batch.changes().size();

        packets++;

        blocks += size;

        accepted += result.applied();

        waiting += result.pending();

        missing += result.unknown();

        foreign += result.wrongWorld();

        // Limit detailed logging per reporting interval.
        if (batches.size() >= 32) {

            skipped++;

            return;
        }

        String state = "empty";

        if (size > 0) {

            int first = batch.changes()
                    .getFirst()
                    .stateId();

            state = Integer.toString(first);

            for (var change : batch.changes()) {

                if (change.stateId() != first) {

                    state = "mixed";

                    break;
                }
            }
        }

        batches.add(
                "[BatchWatch] "
                        + name
                        + " #"
                        + packets
                        + " section="
                        + key.x()
                        + ","
                        + key.y()
                        + ","
                        + key.z()
                        + " blocks="
                        + size
                        + " id="
                        + state
                        + " applied="
                        + result.applied()
                        + " deferred="
                        + result.pending()
                        + " unknown="
                        + result.unknown()
                        + " wrongWorld="
                        + result.wrongWorld()
        );
    }

    // Handle individual block changes.
    private synchronized void change(
            WrapperPlayServerBlockChange packet
    ) {

        if (closed || stopReason != null) {

            return;
        }

        var pos = packet.getBlockPosition();

        var block = new ChunkView.Block(
                pos.getX(),
                pos.getY(),
                pos.getZ()
        );

        int id = packet.getBlockId();

        var result = view.apply(
                new ChunkView.Change(
                        world,
                        block,
                        id
                )
        );

        edits++;

        switch (result) {

            case APPLIED -> direct++;

            case PENDING -> deferred++;

            case UNKNOWN_CHUNK -> unknown++;

            case WRONG_WORLD -> wrongWorld++;
        }

        var here = observer;

        if (Math.abs(block.x() - here.x()) > 16
                || Math.abs(block.y() - here.y()) > 16
                || Math.abs(block.z() - here.z()) > 16) {

            return;
        }

        if (details.size() >= 16) {

            omitted++;

            return;
        }

        details.add(
                "[BlockWatch] "
                        + name
                        + " #"
                        + edits
                        + " pos="
                        + block.x()
                        + ","
                        + block.y()
                        + ","
                        + block.z()
                        + " id="
                        + id
                        + " result="
                        + result
        );
    }

    // Read incoming chunk data.
    private void read(PacketSendEvent copy) {

        var column =
                new WrapperPlayServerChunkData(copy)
                        .getColumn();

        int x = column.getX();

        int z = column.getZ();

        var sections = column.getChunks();

        if (sections.length != count) {

            throw new IllegalStateException(
                    "Unexpected section count "
                            + sections.length
            );
        }

        ChunkView.Load load;

        synchronized (this) {

            if (closed || stopReason != null) {

                return;
            }

            if (loads >= LIMIT) {

                stopReason = "load limit";

                return;
            }

            loads++;

            load = view.beginLoad(x, z);

            if (worker.getQueue().remainingCapacity() == 0) {

                view.cancelLoad(load);

                drops++;

                return;
            }
        }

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

        try {

            worker.execute(
                    () -> pack(load, x, z, data)
            );

        } catch (RejectedExecutionException e) {

            synchronized (this) {

                if (!closed) {

                    view.cancelLoad(load);

                    drops++;
                }
            }
        }
    }

    // Compress chunk data asynchronously.
    private void pack(
            ChunkView.Load load,
            int x,
            int z,
            int[][] data
    ) {

        try {

            var sections =
                    new HashMap<Integer, BlockSection>();

            for (int i = 0; i < data.length; i++) {

                if (closed) {

                    return;
                }

                if (data[i] != null) {

                    sections.put(
                            minSection + i,
                            new BlockSection(data[i])
                    );
                }
            }

            var chunk = new RecordedChunk(
                    world,
                    x,
                    z,
                    sections
            );

            synchronized (this) {

                if (closed) {

                    return;
                }

                if (view.finishLoad(load, chunk)) {

                    applied++;

                } else {

                    stale++;
                }
            }

        } catch (RuntimeException e) {

            fail(e);
        }
    }

    private synchronized void unload(
            int x,
            int z
    ) {

        if (closed) {

            return;
        }

        unloads++;

        if (view.unload(x, z)) {

            removed++;
        }
    }

    private void fail(RuntimeException e) {

        stopReason = "error";

        plugin.getLogger().log(
                Level.WARNING,
                "[ChunkWatch] Capture failed",
                e
        );
    }

    private void report(String status) {

        ArrayList<String> lines;

        synchronized (this) {

            lines = new ArrayList<>(details);

            details.clear();

            lines.addAll(batches);

            batches.clear();

            lines.add(
                    "[ChunkWatch] "
                            + name
                            + " "
                            + status
                            + " loads="
                            + loads
                            + " applied="
                            + applied
                            + " unloads="
                            + unloads
                            + " removed="
                            + removed
                            + " tracked="
                            + view.snapshot().chunks().size()
                            + " pending="
                            + (loads - applied - stale - drops)
                            + " stale="
                            + stale
                            + " drops="
                            + drops
                            + " maxReadUs="
                            + maxReadUs
            );

            lines.add(
                    "[BlockWatch] "
                            + name
                            + " total="
                            + edits
                            + " applied="
                            + direct
                            + " deferred="
                            + deferred
                            + " unknown="
                            + unknown
                            + " wrongWorld="
                            + wrongWorld
                            + " omittedDetails="
                            + omitted
            );

            lines.add(
                    "[BatchWatch] "
                            + name
                            + " packets="
                            + packets
                            + " blocks="
                            + blocks
                            + " applied="
                            + accepted
                            + " deferred="
                            + waiting
                            + " unknown="
                            + missing
                            + " wrongWorld="
                            + foreign
                            + " omittedDetails="
                            + skipped
                            + " maxBatchUs="
                            + maxBatchUs
            );
        }

        lines.forEach(plugin.getLogger()::info);
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {

        if (event.getPlugin() == plugin) {

            close("disabled");
        }
    }

    private void close(String reason) {

        if (closed) {

            return;
        }

        closed = true;

        try {

            worker.shutdownNow();

            report("stopped (" + reason + ")");

            view.clear();

            HandlerList.unregisterAll(this);

            PacketEvents.getAPI()
                    .getEventManager()
                    .unregisterListener(this);

        } finally {

            BUSY.set(false);
        }
    }
}