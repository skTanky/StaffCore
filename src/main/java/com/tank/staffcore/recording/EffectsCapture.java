package com.tank.staffcore.recording;

import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.particle.data.ParticleItemStackData;
import com.github.retrooper.packetevents.protocol.sound.Sound;
import com.github.retrooper.packetevents.protocol.sound.SoundCategory;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;

import com.tank.staffcore.recording.MovementCapture.Vec;

final class EffectsCapture {

    private EffectsCapture() {}

    record SoundInfo(
            String key,
            String category,
            float volume,
            float pitch,
            long seed,
            Float range
    ) {}

    record WorldSound(
            Vec position,
            SoundInfo sound
    ) implements RecordingEvent {}

    record EntitySound(
            int entityId,
            SoundInfo sound
    ) implements RecordingEvent {}

    record Particles(
            String type,
            Vec position,
            Vec offset,
            Vec maxSpeed,
            int count,
            boolean longDistance,
            boolean alwaysShow,
            String randomization,
            String itemType
    ) implements RecordingEvent {}

    private static SoundInfo info(
            Sound sound,
            SoundCategory category,
            float volume,
            float pitch,
            long seed
    ) {
        return new SoundInfo(
                sound == null
                        ? null
                        : sound.getSoundId().toString(),

                category == null
                        ? null
                        : category.name(),

                volume,
                pitch,
                seed,

                sound == null
                        ? null
                        : sound.getRange()
        );
    }

    static WorldSound worldSound(PacketSendEvent event) {

        var p = new WrapperPlayServerSoundEffect(event);

        return new WorldSound(
                Vec.copy(p.getPosition()),

                info(
                        p.getSound(),
                        p.getSoundCategory(),
                        p.getVolume(),
                        p.getPitch(),
                        p.getSeed()
                )
        );
    }

    static EntitySound entitySound(PacketSendEvent event) {

        var p = new WrapperPlayServerEntitySoundEffect(event);

        return new EntitySound(
                p.getEntityId(),

                info(
                        p.getSound(),
                        p.getSoundCategory(),
                        p.getVolume(),
                        p.getPitch(),
                        p.getSeed()
                )
        );
    }

    private static Vec copy(Vector3f v) {

        return new Vec(
                v.getX(),
                v.getY(),
                v.getZ()
        );
    }

    static Particles particles(PacketSendEvent event) {

        var p = new WrapperPlayServerParticle(event);

        var particle = p.getParticle();

        String itemType = null;

        if (particle.getData() instanceof ParticleItemStackData data) {

            var item = data.getItemStack();

            if (item != null && !item.isEmpty()) {

                itemType = item.getType()
                        .getName()
                        .toString();
            }
        }

        return new Particles(
                particle.getType().getName().toString(),
                Vec.copy(p.getPosition()),
                copy(p.getOffset()),
                copy(p.getMaxSpeedVec()),
                p.getParticleCount(),
                p.isLongDistance(),
                p.isAlwaysShow(),
                p.getRandomizationType().name(),
                itemType
        );
    }
}