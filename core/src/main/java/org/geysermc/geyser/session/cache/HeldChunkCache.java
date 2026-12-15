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

import com.google.common.hash.Hashing;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongMaps;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.floodgate.util.DeviceOs;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityInfo;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundLevelChunkWithLightPacket;

/**
 * Tracks chunks the Bedrock client still holds, so that they are neither blanked when Java unloads them
 * nor sent again when Java re-sends them unchanged.
 * <p>
 * Java unloads a chunk as soon as it leaves the view distance and sends it in full when it comes back.
 * Geyser assumes the Bedrock client keeps every chunk inside a circle around the player of radius
 * ChunkRadiusUpdated + 1, and holds chunks only well inside it. That circle is wider than Java's view, so most of those
 * re-sends would be of chunks the client still has.
 */
public class HeldChunkCache {
    /**
     * Stands for a chunk the client holds no known copy of. Never returned by {@link #hash}, and the maps' default value.
     */
    private static final long UNKNOWN = 0;
    /**
     * Stands for a chunk whose blocks changed since it was sent, so that no chunk data matches what the client holds.
     */
    private static final long CHANGED = 1;
    /**
     * {@link #hash} returns none of the values below this, so they can stand for a state instead of a hash.
     */
    private static final long RESERVED = 2;

    private final GeyserSession session;
    /**
     * Chunks Java has loaded, with the hash of the data last sent for them.
     */
    private final Long2LongMap sent = new Long2LongOpenHashMap();
    /**
     * Chunks Java has unloaded that the Bedrock client still holds, with the hash of the data last sent for them.
     */
    private final Long2LongMap held = new Long2LongOpenHashMap();

    private int prunedChunkX;
    private int prunedChunkZ;
    private int prunedRadius = -1;

    public HeldChunkCache(GeyserSession session) {
        this.session = session;
        sent.defaultReturnValue(UNKNOWN);
        held.defaultReturnValue(UNKNOWN);
    }

    /**
     * @return false if the client already holds a chunk with this data
     */
    public boolean shouldSend(int chunkX, int chunkZ, long hash) {
        prune();
        long key = key(chunkX, chunkZ);
        long previous = held.remove(key);
        if (previous == UNKNOWN) {
            previous = sent.get(key);
        }
        sent.put(key, hash);
        return previous != hash || !isInClientView(chunkX, chunkZ);
    }

    /**
     * Called when Java changes blocks or block entities in a chunk: the client's copy no longer matches the hash sent.
     */
    public void onBlockChange(int chunkX, int chunkZ) {
        long key = key(chunkX, chunkZ);
        if (sent.get(key) != UNKNOWN) {
            sent.put(key, CHANGED);
        }
    }

    /**
     * Called when Java unloads a chunk.
     *
     * @return true if the client must be told to clear the chunk
     */
    public boolean clearOnForget(int chunkX, int chunkZ) {
        prune();
        long key = key(chunkX, chunkZ);
        long hash = sent.remove(key);
        if (hash == UNKNOWN) {
            // Nothing was sent there since the last dimension change, e.g. Paper forgets the old world's chunks after a respawn
            return false;
        }
        if (clientKeepsItsRadius() && isInClientView(chunkX, chunkZ)) {
            held.put(key, hash);
            return false;
        }
        return true;
    }

    public boolean isHeld(int chunkX, int chunkZ) {
        return held.containsKey(key(chunkX, chunkZ));
    }

    /**
     * Forgets the chunks the client dropped because the player moved away or the radius shrank.
     */
    public void prune() {
        int radius = clientViewRadius();
        Vector3f position = session.getPlayerEntity().position();
        int chunkX = (int) Math.floor(position.getX()) >> 4;
        int chunkZ = (int) Math.floor(position.getZ()) >> 4;
        if (chunkX == prunedChunkX && chunkZ == prunedChunkZ && radius == prunedRadius) {
            return;
        }
        prunedChunkX = chunkX;
        prunedChunkZ = chunkZ;
        prunedRadius = radius;

        ObjectIterator<Long2LongMap.Entry> iterator = Long2LongMaps.fastIterator(held);
        while (iterator.hasNext()) {
            long key = iterator.next().getLongKey();
            int x = (int) key;
            int z = (int) (key >> 32);
            if (!isInCircle(x - chunkX, z - chunkZ, radius)) {
                iterator.remove();
                session.getSkullCache().removeSkullsInChunk(x, z);
            }
        }
    }

    /**
     * Only desktop clients are trusted to keep their whole radius, as mobile and console clients may shrink it on their
     * own when low on memory, without telling the server.
     */
    private boolean clientKeepsItsRadius() {
        DeviceOs device = session.getClientData().getDeviceOs();
        return device == DeviceOs.UWP || device == DeviceOs.WIN32 || device == DeviceOs.OSX || device == DeviceOs.LINUX;
    }

    /**
     * Forgets every chunk, on a dimension change or a respawn.
     */
    public void clear() {
        for (long key : held.keySet()) {
            session.getSkullCache().removeSkullsInChunk((int) key, (int) (key >> 32));
        }
        sent.clear();
        held.clear();
        prunedRadius = -1;
    }

    private boolean isInClientView(int chunkX, int chunkZ) {
        Vector3f position = session.getPlayerEntity().position();
        return isInCircle(chunkX - ((int) Math.floor(position.getX()) >> 4), chunkZ - ((int) Math.floor(position.getZ()) >> 4), clientViewRadius());
    }

    /**
     * The radius Geyser assumes the client keeps chunks in: ChunkRadiusUpdated + 1. Geyser answers every radius request
     * (see GeyserSession#setClientRenderDistance), so the last radius it sent is the one to use.
     */
    private int clientViewRadius() {
        int radius = session.getBedrockChunkRadius();
        return radius < 0 ? 0 : radius + 1;
    }

    /**
     * Geyser's model of the client keeps a chunk while {@code dx² + dz² < (radius + 0.5 + √3)²}, measured from the
     * player's position. This uses radius - 1 instead, leaving more than three chunks for movement Geyser has not received yet
     * and for the rounding of the player position to a chunk.
     */
    static boolean isInCircle(int dx, int dz, int radius) {
        int limit = radius - 1;
        return limit > 0 && dx * dx + dz * dz < limit * limit;
    }

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    /**
     * A hash of everything in the Java chunk packet that the Bedrock chunk is made from.
     */
    public static long hash(ClientboundLevelChunkWithLightPacket packet) {
        long hash = Hashing.farmHashFingerprint64().hashBytes(packet.getChunkData()).asLong();
        for (BlockEntityInfo blockEntity : packet.getBlockEntities()) {
            hash = mix(hash, blockEntity.getX());
            hash = mix(hash, blockEntity.getY());
            hash = mix(hash, blockEntity.getZ());
            hash = mix(hash, blockEntity.getType() == null ? -1 : blockEntity.getType().ordinal());
            hash = mix(hash, blockEntity.getNbt() == null ? 0 : blockEntity.getNbt().hashCode());
        }
        return hash >= 0 && hash < RESERVED ? hash + RESERVED : hash;
    }

    private static long mix(long hash, int value) {
        return (hash ^ value) * 0x9E3779B97F4A7C15L;
    }
}
