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
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongList;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheMissResponsePacket;
import org.geysermc.geyser.util.XXHash64;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ChunkBlobCacheTest {
    private final SharedChunkBlobs shared = new SharedChunkBlobs();
    private long now;
    private final ChunkBlobCache cache = new ChunkBlobCache(true, shared, () -> now);

    /**
     * A chunk of two blobs: "sub-chunk" and "biomes".
     */
    private LongList sendChunk(ChunkBlobCache cache, String subChunk) {
        ByteBuf buf = Unpooled.copiedBuffer(subChunk + "biomes", StandardCharsets.US_ASCII);
        LongList ids = new LongArrayList();
        assertTrue(cache.add(buf, new int[]{subChunk.length(), buf.writerIndex()}, ids));
        buf.release();
        return ids;
    }

    @Test
    void xxHash64MatchesReferenceValues() {
        // Reference values from lz4-java's XXHash64 with seed 0
        assertEquals(0xEF46DB3751D8E999L, XXHash64.hash(Unpooled.EMPTY_BUFFER, 0, 0));
        assertEquals(0x44BC2CF5AD770999L, XXHash64.hash(Unpooled.copiedBuffer("abc", StandardCharsets.US_ASCII), 0, 3));
        byte[] bytes = new byte[111];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (i * 31);
        }
        assertEquals(0x56523C87784BEA32L, XXHash64.hash(Unpooled.wrappedBuffer(bytes), 0, bytes.length));
    }

    @Test
    void idsAreTheHashesOfTheBlobs() {
        LongList ids = sendChunk(cache, "stone");
        assertEquals(LongList.of(hash("stone"), hash("biomes")), ids);
    }

    @Test
    void missingBlobIsSentUntilAcknowledged() {
        long id = sendChunk(cache, "stone").getLong(0);

        ClientCacheMissResponsePacket response = cache.onBlobStatus(LongList.of(), LongList.of(id));
        assertNotNull(response);
        assertArrayEquals("stone".getBytes(StandardCharsets.US_ASCII), ByteBufUtil.getBytes(response.getBlobs().get(id)));
        response.release();

        // The client acknowledges the blob once the response arrived
        assertNull(cache.onBlobStatus(LongList.of(id), LongList.of()));
        assertNull(cache.onBlobStatus(LongList.of(), LongList.of(id)));
    }

    @Test
    void repeatedRequestsAreAnsweredOncePerChunk() {
        long id = sendChunk(cache, "stone").getLong(0);
        ClientCacheMissResponsePacket response = cache.onBlobStatus(LongList.of(), LongList.of(id));
        assertNotNull(response);
        response.release();
        assertNull(cache.onBlobStatus(LongList.of(), LongList.of(id)));

        // Sent again in another chunk, so it may be requested again
        sendChunk(cache, "stone");
        response = cache.onBlobStatus(LongList.of(), LongList.of(id));
        assertNotNull(response);
        response.release();
        assertNull(cache.onBlobStatus(LongList.of(), LongList.of(id)));
    }

    @Test
    void blobSharedByTwoChunksIsKeptUntilBothAreAcknowledged() {
        long biomes = sendChunk(cache, "stone").getLong(1);
        assertEquals(biomes, sendChunk(cache, "dirt").getLong(1));
        assertEquals(4, cache.blobsInFlight());

        cache.onBlobStatus(LongList.of(biomes), LongList.of());
        ClientCacheMissResponsePacket response = cache.onBlobStatus(LongList.of(), LongList.of(biomes));
        assertNotNull(response);
        response.release();

        cache.onBlobStatus(LongList.of(biomes), LongList.of());
        assertNull(cache.onBlobStatus(LongList.of(), LongList.of(biomes)));
        assertEquals(2, cache.blobsInFlight());
    }

    @Test
    void blobAskedForTwiceIsSentOnceWithoutLeaking() {
        long biomes = sendChunk(cache, "stone").getLong(1);
        sendChunk(cache, "dirt");
        ByteBuf blob = shared.acquire(biomes, Unpooled.EMPTY_BUFFER);
        shared.release(biomes);

        ClientCacheMissResponsePacket response = cache.onBlobStatus(LongList.of(), LongList.of(biomes, biomes));
        assertNotNull(response);
        assertEquals(1, response.getBlobs().size());
        response.release();

        cache.clear();
        assertEquals(0, blob.refCnt());
    }

    @Test
    void requestExtendsTheExpiry() {
        long id = sendChunk(cache, "stone").getLong(0);
        now += ChunkBlobCache.TTL_NANOS - 1;
        cache.onBlobStatus(LongList.of(), LongList.of(id)).release();
        now += TimeUnit.SECONDS.toNanos(30);
        cache.expire();
        // The biome blob the client didn't ask for expired; the requested one is still kept
        assertEquals(1, cache.blobsInFlight());
    }

    @Test
    void unknownIdsAreIgnored() {
        sendChunk(cache, "stone");
        assertNull(cache.onBlobStatus(LongList.of(1, 2), LongList.of(3)));
        assertEquals(2, cache.blobsInFlight());
    }

    @Test
    void blobsExpire() {
        long id = sendChunk(cache, "stone").getLong(0);
        now += ChunkBlobCache.TTL_NANOS - 1;
        cache.expire();
        assertEquals(2, cache.blobsInFlight());

        now += 1;
        cache.expire();
        assertEquals(0, cache.blobsInFlight());
        assertNull(cache.onBlobStatus(LongList.of(), LongList.of(id)));
        assertEquals(0, shared.size());
    }

    @Test
    void newReferenceExtendsTheExpiry() {
        sendChunk(cache, "stone");
        now += TimeUnit.SECONDS.toNanos(30);
        sendChunk(cache, "stone");
        now += TimeUnit.SECONDS.toNanos(30);
        cache.expire();
        assertEquals(4, cache.blobsInFlight());
    }

    @Test
    void chunksOverTheLimitAreNotCached() {
        for (int i = 0; i < ChunkBlobCache.MAX_BLOBS_IN_FLIGHT / 2; i++) {
            sendChunk(cache, "section" + i);
        }
        ByteBuf buf = Unpooled.copiedBuffer("one more", StandardCharsets.US_ASCII);
        LongList ids = new LongArrayList();
        assertFalse(cache.add(buf, new int[]{buf.writerIndex()}, ids));
        assertTrue(ids.isEmpty());
        assertEquals(ChunkBlobCache.MAX_BLOBS_IN_FLIGHT, cache.blobsInFlight());
    }

    @Test
    void sessionsShareBlobsAndReleaseThem() {
        ChunkBlobCache other = new ChunkBlobCache(true, shared, () -> now);
        long id = sendChunk(cache, "stone").getLong(0);
        sendChunk(other, "stone");
        assertEquals(2, shared.size());

        ByteBuf blob = shared.acquire(id, Unpooled.EMPTY_BUFFER);
        shared.release(id);
        ClientCacheMissResponsePacket response = other.onBlobStatus(LongList.of(), LongList.of(id));
        assertNotNull(response);
        assertSame(blob, unwrap(response.getBlobs().get(id)));
        response.release();
        assertEquals(1, blob.refCnt());

        cache.clear();
        assertEquals(1, blob.refCnt());
        other.clear();
        assertEquals(0, blob.refCnt());
        assertEquals(0, shared.size());
    }

    @Test
    void disabledWithoutConfigOrClientSupport() {
        ChunkBlobCache off = new ChunkBlobCache(false, shared, () -> now);
        off.setClientSupported(true);
        assertFalse(off.isEnabled());

        assertFalse(cache.isEnabled());
        cache.setClientSupported(true);
        assertTrue(cache.isEnabled());
        cache.setClientSupported(false);
        assertFalse(cache.isEnabled());
    }

    private static ByteBuf unwrap(ByteBuf buf) {
        return buf.unwrap() == null ? buf : buf.unwrap();
    }

    private static long hash(String blob) {
        return XXHash64.hash(Unpooled.copiedBuffer(blob, StandardCharsets.US_ASCII), 0, blob.length());
    }
}
