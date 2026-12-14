/*
 * Copyright (c) 2019-2022 GeyserMC. http://geysermc.org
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

import org.geysermc.geyser.session.shared.SessionSharedCaches;
import org.geysermc.geyser.session.shared.SharedChunkSections;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

public class ChunkCacheTest {
    private static final SharedChunkSections SHARED = SessionSharedCaches.CHUNK_SECTIONS;
    private static final int GLOBAL_PALETTE_SIZE = 30000;
    private static final int STONE = 1;
    private static final int DIRT = 10;

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final ChunkCache a = new ChunkCache(true, first);
    private final ChunkCache b = new ChunkCache(true, second);

    @AfterEach
    void releaseAll() {
        SessionSharedCaches.releaseAll(first);
        SessionSharedCaches.releaseAll(second);
        assertEquals(0, SHARED.size());
    }

    /**
     * A new chunk each call, like a chunk packet: a stone section above a section with one dirt block.
     */
    private static DataPalette[] chunk() {
        DataPalette bottom = DataPalette.createForBlockState(STONE, GLOBAL_PALETTE_SIZE);
        bottom.set(1, 2, 3, DIRT);
        return new DataPalette[] {bottom, DataPalette.createForBlockState(STONE, GLOBAL_PALETTE_SIZE)};
    }

    @Test
    void sameChunkSharesSections() {
        a.addToCache(0, 0, chunk());
        b.addToCache(0, 0, chunk());
        assertSame(a.getSection(0, 0, 0), b.getSection(0, 0, 0));
        assertSame(a.getSection(0, 1, 0), b.getSection(0, 1, 0));
        assertEquals(2, SHARED.size());
    }

    @Test
    void identicalSectionsOfOneSessionShareOneEntry() {
        a.addToCache(0, 0, chunk());
        a.addToCache(1, 0, chunk());
        assertSame(a.getSection(0, 1, 0), a.getSection(1, 1, 0));
        assertEquals(2, SHARED.size());
        // The session still holds the sections of the other chunk
        a.removeChunk(0, 0);
        assertEquals(2, SHARED.size());
        a.removeChunk(1, 0);
        assertEquals(0, SHARED.size());
    }

    @Test
    void updateDoesNotLeakToOtherSession() {
        a.addToCache(0, 0, chunk());
        b.addToCache(0, 0, chunk());
        a.updateBlock(0, 16, 0, DIRT);
        a.tick();
        assertEquals(DIRT, a.getBlockAt(0, 16, 0));
        assertEquals(STONE, b.getBlockAt(0, 16, 0));
        assertNotSame(a.getSection(0, 1, 0), b.getSection(0, 1, 0));
        assertEquals(3, SHARED.size());
    }

    @Test
    void sameUpdateConvergesAfterTick() {
        a.addToCache(0, 0, chunk());
        b.addToCache(0, 0, chunk());
        a.updateBlock(0, 16, 0, DIRT);
        b.updateBlock(0, 16, 0, DIRT);
        assertNotSame(a.getSection(0, 1, 0), b.getSection(0, 1, 0));
        a.tick();
        b.tick();
        assertSame(a.getSection(0, 1, 0), b.getSection(0, 1, 0));
        // The stone section nobody holds anymore is gone
        assertEquals(2, SHARED.size());
    }

    @Test
    void updatesCopyASectionOnce() {
        a.addToCache(0, 0, chunk());
        b.addToCache(0, 0, chunk());
        DataPalette shared = a.getSection(0, 1, 0);
        a.updateBlock(0, 16, 0, DIRT);
        DataPalette copy = a.getSection(0, 1, 0);
        assertNotSame(shared, copy);
        a.updateBlock(1, 16, 0, DIRT);
        a.updateBlock(2, 17, 0, DIRT);
        assertSame(copy, a.getSection(0, 1, 0));
        assertEquals(STONE, shared.get(0, 0, 0));
    }

    @Test
    void unchangedBlockDoesNotCopy() {
        a.addToCache(0, 0, chunk());
        DataPalette shared = a.getSection(0, 1, 0);
        a.updateBlock(0, 16, 0, STONE);
        assertSame(shared, a.getSection(0, 1, 0));
    }

    @Test
    void forgetReplaceClearAndDisconnectRelease() {
        a.addToCache(0, 0, chunk());
        b.addToCache(0, 0, chunk());
        a.removeChunk(0, 0);
        assertEquals(2, SHARED.size());
        // Replacing a chunk releases the old one
        b.addToCache(0, 0, new DataPalette[] {DataPalette.createForBlockState(DIRT, GLOBAL_PALETTE_SIZE)});
        assertEquals(1, SHARED.size());
        // Clearing, as on a dimension change or erosion handshake
        b.clear();
        assertEquals(0, SHARED.size());

        a.addToCache(0, 0, chunk());
        a.updateBlock(0, 16, 0, DIRT);
        SessionSharedCaches.releaseAll(first);
        assertEquals(0, SHARED.size());
    }

    @Test
    void changedChunkForgottenBeforeTickIsNotShared() {
        a.addToCache(0, 0, chunk());
        a.updateBlock(0, 16, 0, DIRT);
        a.removeChunk(0, 0);
        a.tick();
        assertEquals(0, SHARED.size());
    }

    @Test
    void disabledCacheSharesNothing() {
        ChunkCache disabled = new ChunkCache(false, first);
        disabled.addToCache(0, 0, chunk());
        disabled.updateBlock(0, 16, 0, DIRT);
        disabled.tick();
        assertEquals(0, disabled.getBlockAt(0, 16, 0));
        assertEquals(0, SHARED.size());
    }

    @Test
    void sameKeyWithOtherContentIsNotShared() {
        DataPalette stone = DataPalette.createForBlockState(STONE, GLOBAL_PALETTE_SIZE);
        DataPalette dirt = DataPalette.createForBlockState(DIRT, GLOBAL_PALETTE_SIZE);
        assertSame(stone, SHARED.acquire(first, 42, stone));
        assertNull(SHARED.acquire(second, 42, dirt));
        SHARED.release(first, 42);
        assertEquals(0, SHARED.size());
    }
}
