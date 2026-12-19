package com.tank.staffcore.recording;

import java.io.DataOutput;
import java.io.IOException;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;

public final class ServerTerrainWriter {
    
    private ServerTerrainWriter() {}

    public static void write(
            DataOutput out,
            ScrecHeader h,
            RecordingClip clip
    ) throws IOException {

        // match the version used by terraincapture
        var version = PacketEvents.getAPI()
                .getServerManager()
                .getVersion()
                .toClientVersion();

        ScrecMappedTerrain.write(

                out,

                h,

                clip,

                version.getProtocolVersion(),

                id -> {

                    // resolve the original global block state ID
                    var state = WrappedBlockState.getByGlobalId(
                            version,
                            id,
                            false
                    );

                    if (state.getGlobalId() != id) {

                        throw new IOException(
                                "Unknown block state ID " + id
                        );
                    }

                    // preserve the complete state description
                    String name = state.toString();

                    if (name == null || name.isBlank()) {

                        throw new IOException(
                                "Missing block name for " + id
                        );
                    }

                    // ensure every state has a namespace
                    return name.contains(":")
                            ? name
                            : "minecraft:" + name;
                }
        );
    }
}
