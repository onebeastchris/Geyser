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

import io.netty.buffer.ByteBuf;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import lombok.Setter;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheMissResponsePacket;
import org.geysermc.geyser.util.XXHash64;

import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * The Bedrock chunk blob cache: chunks are sent as blob ids, and the client asks for the blobs it does not have.
 * <p>
 * Geyser sends a blob only when the client asks for it, and keeps it until the client has acknowledged every chunk that
 * uses it, so that every request can be answered. Only used on the session's event loop.
 * <p>
 * Not cleared on a dimension change, so requests for chunks of the old dimension can still be answered.
 */
public class ChunkBlobCache {
    /**
     * About 64 overworld chunks of 24 sub-chunks and a biome blob. Chunks over the limit are sent without the cache.
     */
    static final int MAX_BLOBS_IN_FLIGHT = 64 * 25;
    /**
     * How long a blob is kept after it was last sent in a chunk or requested, as a request can come well after the chunk
     * was sent. Memory is already bounded by {@link #MAX_BLOBS_IN_FLIGHT}.
     */
    static final long TTL_NANOS = TimeUnit.SECONDS.toNanos(120);

    private final boolean configured;
    private final SharedChunkBlobs shared;
    private final LongSupplier nanoTime;
    private final Long2ObjectMap<InFlight> inFlight = new Long2ObjectOpenHashMap<>();
    private int blobsInFlight;
    /**
     * Set by the ClientCacheStatusPacket the client sends after login.
     */
    @Setter
    private boolean clientSupported;

    public ChunkBlobCache(boolean configured) {
        this(configured, SharedChunkBlobs.INSTANCE, System::nanoTime);
    }

    ChunkBlobCache(boolean configured, SharedChunkBlobs shared, LongSupplier nanoTime) {
        this.configured = configured;
        this.shared = shared;
        this.nanoTime = nanoTime;
    }

    public boolean isEnabled() {
        return configured && clientSupported;
    }

    /**
     * Registers the blobs of one chunk and adds their ids to {@code ids}.
     *
     * @param ends the end of each blob in {@code buf}; the first starts at index 0, each other at the end of the one before
     * @return false, registering nothing, if too many blobs are in flight
     */
    public boolean add(ByteBuf buf, int[] ends, LongList ids) {
        if (blobsInFlight + ends.length > MAX_BLOBS_IN_FLIGHT) {
            return false;
        }
        long expiry = nanoTime.getAsLong() + TTL_NANOS;
        int start = 0;
        for (int end : ends) {
            long id = XXHash64.hash(buf, start, end - start);
            InFlight entry = inFlight.get(id);
            if (entry == null) {
                entry = new InFlight(shared.acquire(id, buf.slice(start, end - start)));
                inFlight.put(id, entry);
            }
            // Uniform sub-chunks and biomes repeat across chunks
            entry.refs++;
            entry.pending++;
            entry.expiry = expiry;
            blobsInFlight++;
            ids.add(id);
            start = end;
        }
        return true;
    }

    /**
     * Handles a ClientCacheBlobStatusPacket. The client acknowledges a blob of a chunk once it has it, including after
     * it asked for it, so only acknowledgements release blobs.
     *
     * @return the requested blobs that are still known and not answered yet for every chunk sent with them, or null if
     * there are none
     */
    public @Nullable ClientCacheMissResponsePacket onBlobStatus(LongList acks, LongList naks) {
        ClientCacheMissResponsePacket response = null;
        long expiry = nanoTime.getAsLong() + TTL_NANOS;
        for (int i = 0; i < naks.size(); i++) {
            long id = naks.getLong(i);
            InFlight entry = inFlight.get(id);
            // Only answered once per chunk sent with the blob, so that repeated requests can't make Geyser send it again and again
            if (entry == null || entry.pending == 0) {
                continue;
            }
            entry.pending--;
            // A request extends the blob's lifetime
            entry.expiry = Math.max(entry.expiry, expiry);
            if (response == null) {
                response = new ClientCacheMissResponsePacket();
            }
            // The client asks once per chunk that uses the blob; the packet releases its blobs once sent
            if (!response.getBlobs().containsKey(id)) {
                response.getBlobs().put(id, entry.blob.retainedDuplicate());
            }
        }
        for (int i = 0; i < acks.size(); i++) {
            long id = acks.getLong(i);
            InFlight entry = inFlight.get(id);
            if (entry == null) {
                continue;
            }
            entry.pending = Math.max(entry.pending - 1, 0);
            blobsInFlight--;
            if (--entry.refs == 0) {
                inFlight.remove(id);
                shared.release(id);
            }
        }
        return response;
    }

    /**
     * Forgets blobs the client has not acknowledged in time, as it gave up waiting for them.
     */
    public void expire() {
        if (inFlight.isEmpty()) {
            return;
        }
        long now = nanoTime.getAsLong();
        ObjectIterator<Long2ObjectMap.Entry<InFlight>> iterator = Long2ObjectMaps.fastIterator(inFlight);
        while (iterator.hasNext()) {
            Long2ObjectMap.Entry<InFlight> entry = iterator.next();
            if (now - entry.getValue().expiry >= 0) {
                blobsInFlight -= entry.getValue().refs;
                shared.release(entry.getLongKey());
                iterator.remove();
            }
        }
    }

    public void clear() {
        LongIterator ids = inFlight.keySet().iterator();
        while (ids.hasNext()) {
            shared.release(ids.nextLong());
        }
        inFlight.clear();
        blobsInFlight = 0;
    }

    int blobsInFlight() {
        return blobsInFlight;
    }

    private static final class InFlight {
        private final ByteBuf blob;
        private int refs;
        /**
         * Chunks sent with this blob that the client has neither acknowledged nor requested it for.
         */
        private int pending;
        private long expiry;

        private InFlight(ByteBuf blob) {
            this.blob = blob;
        }
    }
}
