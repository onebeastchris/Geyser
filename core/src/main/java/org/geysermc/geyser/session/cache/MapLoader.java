/*
 * Copyright (c) 2026 GeyserMC. http://geysermc.org
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * @author GeyserMC
 * @link https://github.com/GeyserMC/Geyser
 */

package org.geysermc.geyser.session.cache;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.geysermc.geyser.entity.type.ItemFrameDisplayEntity;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.ChunkUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Gets the client to load the pictures of maps, so that the entity of an item frame can show them. The client only does
 * that when it draws a map in its own item frame block. So this puts one in the space of the frame, and gives back the
 * real block once the client has drawn the map.
 * <p>
 * The client tells when it draws the block: it requests a map that it doesn't know when it first draws it, and once more
 * when the block ticks. The block also ticks out of view, so only two requests mean that it was drawn. This shows such an
 * unknown map before and after the real one, as the player can look away in between.
 */
@RequiredArgsConstructor
public final class MapLoader {
    /**
     * How many maps the integrated pack has a texture for. Later ones keep the block.
     */
    static final int TEXTURES = 1024;
    private static final int LOADS_AT_ONCE = 16;
    /**
     * How far away the client still draws and ticks the block.
     */
    private static final int MAX_DISTANCE = 64;
    /**
     * The step of a block that stays for now, because it draws every change of its map by itself.
     */
    private static final int STAYS = -1;
    private static final int PLACE_AGAIN = 200;

    private final GeyserSession session;
    private final Int2ObjectMap<Picture> pictures = new Int2ObjectOpenHashMap<>();
    private final ReferenceLinkedOpenHashSet<ItemFrameDisplayEntity> waiting = new ReferenceLinkedOpenHashSet<>();
    private final List<Load> loads = new ArrayList<>();
    private long lastUnknownMap = 1L << 32; // The ids of pictures are ints
    private int nextStart;

    /**
     * The pack has textures for Bedrock's map ids from 0 on, so these can't be Java's.
     */
    public Picture picture(int javaId) {
        return pictures.computeIfAbsent(javaId, id -> new Picture(pictures.size()));
    }

    public void addFrame(ItemFrameDisplayEntity frame) {
        frame.getPicture().frames.add(frame);
        if (frame.getPicture().outdated) {
            waiting.add(frame);
        }
    }

    public void removeFrame(ItemFrameDisplayEntity frame) {
        loads.stream().filter(load -> load.frame == frame).toList().forEach(this::end);
        frame.getPicture().frames.remove(frame);
        waiting.remove(frame);
    }

    /**
     * Called after the client got new pixels of a map.
     */
    public void onPixels(Picture picture) {
        picture.outdated = true;
        Load load = picture.load;
        if (load == null) {
            waiting.addAll(picture.frames);
        } else if (load.step == STAYS || load.step > 1) { // The client may have drawn the old pixels already
            if (load.shownMap != picture.id || session.getTicks() > load.placed + PLACE_AGAIN) {
                keep(load);
            }
            load.step = STAYS;
            load.deadline = session.getTicks() + 20;
        }
    }

    public void onRequest(long map) {
        for (Load load : loads) {
            if (load.shownMap != map || load.step == STAYS) {
                continue;
            }
            switch (load.step++) {
                // If the client drew the block, the request of its tick follows
                case 0, 3 -> load.deadline = session.getTicks() + 10;
                case 1 -> {
                    nextStart = 0;
                    load.picture.outdated = false;
                    show(load, load.picture.id);
                    load.picture.loaded = true;
                    load.picture.frames.forEach(ItemFrameDisplayEntity::updateBedrockMetadata);
                }
                case 2 -> show(load, ++lastUnknownMap);
                default -> end(load);
            }
            return;
        }
    }

    public void tick() {
        int free = LOADS_AT_ONCE;
        for (Load load : List.copyOf(loads)) {
            if (session.getTicks() < load.deadline) {
                free -= load.step == STAYS ? 0 : 1;
            } else if (load.step != STAYS) {
                load.picture.outdated = true;
                load.picture.loaded &= load.step < 2; // The client may not have drawn the real map
                end(load);
            } else if (load.picture.id < TEXTURES) {
                check(load);
            } else {
                keep(load);
            }
        }
        if (session.getTicks() < nextStart) {
            return;
        }
        for (int i = waiting.size(); i > 0 && free > 0; i--) {
            ItemFrameDisplayEntity frame = waiting.removeFirst();
            if (!frame.getPicture().outdated) {
                continue;
            }
            if (canStart(frame)) {
                nextStart = session.getTicks() + 20; // Unless the client draws the block of one
                start(frame);
                free--;
            } else {
                waiting.add(frame);
            }
        }
    }

    private boolean canStart(ItemFrameDisplayEntity frame) {
        return frame.getPicture().load == null && !session.getItemFrameCache().containsKey(frame.getBlockPosition())
            && frame.bedrockPosition().distanceSquared(session.getPlayerEntity().position()) < MAX_DISTANCE * MAX_DISTANCE;
    }

    private void start(ItemFrameDisplayEntity frame) {
        Picture picture = frame.getPicture();
        session.getGeyser().getWorldManager().getBlockAtAsync(session, frame.getBlockPosition()).thenAccept(block -> session.ensureInEventLoop(() -> {
            if (!picture.frames.contains(frame)) {
                return;
            }
            // Geyser doesn't keep the data of block entities, so it couldn't give them back
            if (BlockState.of(block).block().hasBlockEntity() || !canStart(frame)) {
                waiting.add(frame);
                return;
            }
            Load load = new Load(frame, picture, frame.getBlockPosition());
            loads.add(load);
            session.getItemFrameCache().put(load.position, frame);
            frame.updateBedrockMetadata();
            if (picture.id < TEXTURES) {
                picture.load = load;
                place(load);
                check(load);
            } else {
                nextStart = 0;
                keep(load);
            }
        }));
    }

    private void end(Load load) {
        loads.remove(load);
        load.picture.load = null;
        if (load.picture.outdated) {
            waiting.addAll(load.picture.frames);
        }
        session.getGeyser().getWorldManager().getBlockAtAsync(session, load.position).thenAccept(block -> session.ensureInEventLoop(() -> {
            session.getItemFrameCache().remove(load.position, load.frame);
            ChunkUtils.updateBlockClientSide(session, BlockState.of(block), load.position);
            load.picture.frames.forEach(ItemFrameDisplayEntity::updateBedrockMetadata);
        }));
    }

    /**
     * Shows the real map for now. The block is placed again from time to time, as the server or the client may have
     * replaced it.
     */
    private void keep(Load load) {
        load.step = STAYS;
        place(load);
        show(load, load.picture.id);
        load.deadline = load.placed + PLACE_AGAIN;
    }

    private void place(Load load) {
        load.placed = session.getTicks();
        UpdateBlockPacket packet = new UpdateBlockPacket();
        packet.setBlockPosition(load.position);
        packet.setDefinition(session.getBlockMappings().getItemFrame(NbtMap.builder()
            .putString("name", load.frame.isGlowing() ? "minecraft:glow_frame" : "minecraft:frame")
            .putCompound("states", NbtMap.builder()
                .putInt("facing_direction", load.frame.getDirection().ordinal())
                .putByte("item_frame_map_bit", (byte) 1)
                .putByte("item_frame_photo_bit", (byte) 0)
                .build())
            .build()));
        packet.getFlags().addAll(UpdateBlockPacket.FLAG_ALL_PRIORITY);
        session.sendUpstreamPacket(packet);
    }

    /**
     * Shows an unknown map, to find out whether the client draws the block.
     */
    private void check(Load load) {
        load.step = 0;
        show(load, ++lastUnknownMap);
    }

    private void show(Load load, long map) {
        load.shownMap = map;
        load.deadline = session.getTicks() + 60; // In case the answer never comes
        BlockEntityDataPacket packet = new BlockEntityDataPacket();
        packet.setBlockPosition(load.position);
        packet.setData(NbtMap.builder()
            .putString("id", load.frame.isGlowing() ? "GlowItemFrame" : "ItemFrame")
            .putInt("x", load.position.getX())
            .putInt("y", load.position.getY())
            .putInt("z", load.position.getZ())
            .putByte("isMovable", (byte) 1)
            .putFloat("ItemRotation", load.frame.getRotation() % 4 * 90)
            .putCompound("Item", NbtMap.builder()
                .putString("Name", "minecraft:filled_map")
                .putByte("Count", (byte) 1)
                .putCompound("tag", NbtMap.builder().putLong("map_uuid", map).build())
                .build())
            .build());
        session.sendUpstreamPacket(packet);
    }

    @RequiredArgsConstructor
    public static final class Picture {
        @Getter
        private final int id;
        private final List<ItemFrameDisplayEntity> frames = new ArrayList<>(1);
        private boolean outdated;
        @Getter
        private boolean loaded;
        private @Nullable Load load;
    }

    @RequiredArgsConstructor
    private static final class Load {
        private final ItemFrameDisplayEntity frame;
        private final Picture picture;
        private final Vector3i position;
        /**
         * How many of the expected requests came: twice for an unknown map, once for the real one, and twice for another
         * unknown one.
         */
        private int step;
        private long shownMap;
        private int placed;
        private int deadline;
    }
}
