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
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongMaps;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector2i;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.geysermc.floodgate.util.DeviceOs;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityInfo;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundLevelChunkWithLightPacket;

/**
 * Tracks chunks the Bedrock client still holds, so that they are neither blanked when Java unloads them
 * nor sent again when Java re-sends them unchanged.
 * <p>
 * Java unloads a chunk as soon as it leaves the view distance and sends it in full when it comes back.
 * Geyser assumes the Bedrock client keeps every chunk that is inside both a circle and a square around the player (see
 * {@link ChunkUtils#isKept}), and holds chunks only a chunk inside it. That area is larger than Java's view, so some of
 * those re-sends would be of chunks the client still has.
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
    /**
     * For chunks Java has loaded, the Y just above their highest section that has blocks.
     */
    private final Long2IntMap terrainTops = new Long2IntOpenHashMap();
    /**
     * Chunks Java has loaded that the client may have dropped on a radius request. Java only sends a chunk again after it
     * forgot it, so GeyserSession lowers the view distance until Java has forgotten these.
     */
    private final LongSet droppedLoaded = new LongOpenHashSet();

    private int prunedChunkX;
    private int prunedChunkZ;
    private int prunedRadius = -1;
    private @Nullable Vector3i publisherPosition;
    /**
     * The radius of the last publisher update, in chunks.
     */
    private int publisherRadius;
    /**
     * The largest radius the client requested, or -1. Geyser assumes the client caps the publisher radius at it, and never
     * lowers it.
     */
    private int maxRequestedRadius = -1;

    public HeldChunkCache(GeyserSession session) {
        this.session = session;
        sent.defaultReturnValue(UNKNOWN);
        held.defaultReturnValue(UNKNOWN);
        terrainTops.defaultReturnValue(Integer.MIN_VALUE);
    }

    public void setTerrainTop(int chunkX, int chunkZ, int blockY) {
        terrainTops.put(key(chunkX, chunkZ), blockY);
    }

    /**
     * @return the Y just above the highest section with blocks in a chunk Java has loaded, or
     * {@link Integer#MIN_VALUE} if not known
     */
    public int terrainTop(int chunkX, int chunkZ) {
        return terrainTops.get(key(chunkX, chunkZ));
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
     * @return true if Java loaded this chunk since the last dimension change and the client may still hold it
     */
    public boolean wasSent(int chunkX, int chunkZ) {
        long key = key(chunkX, chunkZ);
        return sent.containsKey(key) || held.containsKey(key);
    }

    /**
     * Called when Java unloads a chunk.
     *
     * @return true if the client must be told to clear the chunk
     */
    public boolean clearOnForget(int chunkX, int chunkZ) {
        prune();
        long key = key(chunkX, chunkZ);
        terrainTops.remove(key);
        droppedLoaded.remove(key);
        long hash = sent.remove(key);
        if (hash == UNKNOWN) {
            // Nothing was sent there since the last dimension change, e.g. Paper forgets the old world's chunks after a respawn
            return false;
        }
        int radius = keepRadius();
        if (radius < 0) {
            return true;
        }
        if (clientKeepsItsRadius() && isKept(chunkX, chunkZ, radius)) {
            held.put(key, hash);
            return false;
        }
        // Over a chunk outside the area Geyser assumes the client keeps, assume it dropped the chunk already, e.g. one Java
        // unloads late behind fast flight
        return isKept(chunkX, chunkZ, radius + 2);
    }

    public boolean isHeld(int chunkX, int chunkZ) {
        return held.containsKey(key(chunkX, chunkZ));
    }

    /**
     * Forgets the chunks the client dropped because the player moved away or the radius shrank.
     */
    public void prune() {
        int radius = keepRadius();
        Vector2i centre = centre();
        int chunkX = centre.getX();
        int chunkZ = centre.getY();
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
            if (radius < 0 || !ChunkUtils.isKept(x - chunkX, z - chunkZ, radius)) {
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
     * @return the smallest chunk radius around the given chunk that keeps every chunk Java has loaded within its view
     * reach, leaving out chunks of an area the player left, e.g. by a teleport, that Java has not unloaded yet
     */
    public int radiusToKeepLoadedChunks(int chunkX, int chunkZ) {
        int radius = 0;
        for (long key : sent.keySet()) {
            int dx = (int) key - chunkX;
            int dz = (int) (key >> 32) - chunkZ;
            if (Math.max(Math.abs(dx), Math.abs(dz)) <= ChunkUtils.MAX_JAVA_VIEW_REACH) {
                radius = Math.max(radius, ChunkUtils.radiusToKeep(dx, dz));
            }
        }
        return radius;
    }

    /**
     * Called when Geyser sends a NetworkChunkPublisherUpdatePacket.
     *
     * @param radius the radius in chunks
     */
    public void onPublisherUpdate(Vector3i position, int radius) {
        publisherPosition = position;
        publisherRadius = radius;
    }

    /**
     * Called when the client requests a chunk radius. Until Geyser answers, the client may keep only the chunks inside the
     * requested radius or inside the area of the last publisher update, so held chunks outside both are forgotten.
     * Otherwise they would stay missing when the player comes back to them.
     */
    public void onRadiusRequest(int radius) {
        maxRequestedRadius = Math.max(maxRequestedRadius, radius);
        // While spectating, the client's own area is around the Bedrock player, away from Java's view
        boolean spectating = session.spectateViewCentre() != null;
        Vector2i centre = centre();
        int chunkX = centre.getX();
        int chunkZ = centre.getY();

        ObjectIterator<Long2LongMap.Entry> iterator = Long2LongMaps.fastIterator(held);
        while (iterator.hasNext()) {
            long key = iterator.next().getLongKey();
            int x = (int) key;
            int z = (int) (key >> 32);
            // Like the chunk radius, a chunk less than Geyser assumes the client keeps
            if ((spectating || !ChunkUtils.isKept(x - chunkX, z - chunkZ, radius - 1)) && !isInPublisherArea(x, z, -1)) {
                iterator.remove();
                session.getSkullCache().removeSkullsInChunk(x, z);
            }
        }
        for (Long2LongMap.Entry entry : Long2LongMaps.fastIterable(sent)) {
            long key = entry.getLongKey();
            int x = (int) key;
            int z = (int) (key >> 32);
            // Java still has these loaded, so those outside what the client may keep are marked as not sent
            if ((spectating || !ChunkUtils.isKept(x - chunkX, z - chunkZ, radius)) && !isInPublisherArea(x, z, 0)) {
                entry.setValue(UNKNOWN);
                droppedLoaded.add(key);
            }
        }
    }

    /**
     * @return true while Java still has chunks loaded that the client may have dropped on a radius request
     */
    public boolean hasDroppedLoadedChunks() {
        return !droppedLoaded.isEmpty();
    }

    /**
     * Stops waiting for Java to forget the chunks the client dropped, e.g. after a timeout.
     */
    public void clearDroppedLoadedChunks() {
        droppedLoaded.clear();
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
        terrainTops.clear();
        droppedLoaded.clear();
        prunedRadius = -1;
        // The next publisher update of the new dimension sets it again
        publisherPosition = null;
    }

    /**
     * Geyser assumes the client also keeps the same area (see {@link ChunkUtils#isKept}) around the publisher position,
     * with min(publisher radius, largest requested radius) in place of the chunk radius + 1.
     *
     * @param margin -1 for a chunk well inside the area, 0 for one anywhere in it
     */
    private boolean isInPublisherArea(int chunkX, int chunkZ, int margin) {
        if (publisherPosition == null) {
            return false;
        }
        int radius = Math.min(publisherRadius, maxRequestedRadius);
        return radius >= 0 && ChunkUtils.isKept(chunkX - (publisherPosition.getX() >> 4), chunkZ - (publisherPosition.getZ() >> 4), radius + margin);
    }

    private boolean isInClientView(int chunkX, int chunkZ) {
        int radius = keepRadius();
        return radius >= 0 && isKept(chunkX, chunkZ, radius);
    }

    /**
     * {@link ChunkUtils#isKept} from {@link #centre()}
     */
    private boolean isKept(int chunkX, int chunkZ, int radius) {
        Vector2i centre = centre();
        return ChunkUtils.isKept(chunkX - centre.getX(), chunkZ - centre.getY(), radius);
    }

    /**
     * The chunk the client keeps Java's chunks around: the player's, where it measures its chunk radius from, or while
     * spectating the publisher's, which follows Java's view centre.
     */
    private Vector2i centre() {
        Vector2i spectated = session.spectateViewCentre();
        if (spectated != null) {
            return spectated;
        }
        Vector3f position = session.getPlayerEntity().position();
        return Vector2i.from((int) Math.floor(position.getX()) >> 4, (int) Math.floor(position.getZ()) >> 4);
    }

    /**
     * The chunk radius the client keeps around {@link #centre()}. The publisher area is capped at the client's largest
     * request, and a publisher radius keeps a chunk less than the same chunk radius.
     */
    private int keepRadius() {
        int radius = session.getBedrockChunkRadius();
        if (radius < 0 || session.spectateViewCentre() == null) {
            return radius;
        }
        return Math.min(radius, Math.min(publisherRadius, maxRequestedRadius) - 1);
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
