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

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import it.unimi.dsi.fastutil.objects.ReferenceSet;
import lombok.Getter;
import lombok.Setter;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.chunk.GeyserChunk;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.shared.SessionSharedCaches;
import org.geysermc.geyser.session.shared.SharedChunkSections;
import org.geysermc.geyser.util.MathUtils;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.jetbrains.annotations.VisibleForTesting;

import java.util.UUID;

/**
 * Sections are shared with other sessions holding the same section ({@link SharedChunkSections}).
 * A changed section is copied first, and shared again on the next tick.
 */
public class ChunkCache {
    private static final SharedChunkSections SHARED = SessionSharedCaches.CHUNK_SECTIONS;

    @Getter
    private final boolean cache;
    private final UUID owner;
    private final Long2ObjectMap<GeyserChunk> chunks;
    /**
     * Chunks with sections changed since the last tick.
     */
    private final ReferenceSet<GeyserChunk> changed;

    @Setter
    private int minY;
    @Setter
    private int heightY;

    public ChunkCache(GeyserSession session) {
        this(!session.getGeyser().getWorldManager().hasOwnChunkCache(), session.sharedCacheUuid()); // To prevent Spigot from initializing
    }

    ChunkCache(boolean cache, UUID owner) {
        this.cache = cache;
        this.owner = owner;
        this.chunks = cache ? new Long2ObjectOpenHashMap<>() : null;
        this.changed = cache ? new ReferenceOpenHashSet<>() : null;
    }

    public void addToCache(int x, int z, DataPalette[] sections) {
        if (!cache) {
            return;
        }

        GeyserChunk chunk = new GeyserChunk(sections, new long[sections.length]);
        for (int i = 0; i < sections.length; i++) {
            share(chunk, i);
        }
        GeyserChunk previous = this.chunks.put(MathUtils.chunkPositionToLong(x, z), chunk);
        if (previous != null) {
            release(previous);
        }
    }

    /**
     * Shares the section if it isn't shared yet.
     */
    private void share(GeyserChunk chunk, int index) {
        DataPalette section = chunk.sections()[index];
        if (section == null || chunk.keys()[index] != SharedChunkSections.NOT_SHARED) {
            return;
        }
        long key = SharedChunkSections.key(section);
        DataPalette shared = SHARED.acquire(owner, key, section);
        if (shared != null) {
            chunk.sections()[index] = shared;
            chunk.keys()[index] = key;
        }
    }

    private void release(GeyserChunk chunk) {
        changed.remove(chunk);
        for (long key : chunk.keys()) {
            if (key != SharedChunkSections.NOT_SHARED) {
                SHARED.release(owner, key);
            }
        }
    }

    /**
     * Shares the sections changed since the last tick again, so sessions that got the same change hold one section again.
     */
    public void tick() {
        if (!cache || changed.isEmpty()) {
            return;
        }
        for (GeyserChunk chunk : changed) {
            for (int i = 0; i < chunk.sections().length; i++) {
                share(chunk, i);
            }
        }
        changed.clear();
    }

    /**
     * Doesn't check for cache enabled, so don't use this without checking that first!
     */
    private @Nullable GeyserChunk getChunk(int chunkX, int chunkZ) {
        long chunkPosition = MathUtils.chunkPositionToLong(chunkX, chunkZ);
        return chunks.getOrDefault(chunkPosition, null);
    }

    /**
     * @return the index of the section in the chunk, or -1 if out of bounds
     */
    private int sectionIndex(GeyserChunk chunk, int chunkY) {
        int index = chunkY - getChunkMinY();
        return index < 0 || index >= chunk.sections().length ? -1 : index;
    }

    /**
     * @return whether the section is in a cached chunk; always false if the cache is disabled
     */
    public boolean isSectionLoaded(int chunkX, int chunkY, int chunkZ) {
        if (!cache) {
            return false;
        }
        GeyserChunk chunk = getChunk(chunkX, chunkZ);
        return chunk != null && sectionIndex(chunk, chunkY) != -1;
    }

    @VisibleForTesting
    @Nullable DataPalette getSection(int chunkX, int chunkY, int chunkZ) {
        GeyserChunk chunk = getChunk(chunkX, chunkZ);
        return chunk == null ? null : chunk.sections()[sectionIndex(chunk, chunkY)];
    }

    public void updateBlock(int x, int y, int z, int block) {
        if (!cache) {
            return;
        }

        GeyserChunk chunk = getChunk(x >> 4, z >> 4);
        if (chunk == null) {
            return;
        }
        int index = sectionIndex(chunk, y >> 4);
        if (index == -1) {
            return;
        }

        DataPalette palette = chunk.sections()[index];
        if (palette == null) {
            palette = DataPalette.createForBlockState(Block.JAVA_AIR_ID, BlockRegistries.BLOCK_STATES.get().size());
            chunk.sections()[index] = palette;
        } else if (chunk.keys()[index] != SharedChunkSections.NOT_SHARED) {
            if (palette.get(x & 0xF, y & 0xF, z & 0xF) == block) {
                return;
            }
            // Never modify a shared section
            palette = new DataPalette(palette);
            chunk.sections()[index] = palette;
            SHARED.release(owner, chunk.keys()[index]);
            chunk.keys()[index] = SharedChunkSections.NOT_SHARED;
        }

        palette.set(x & 0xF, y & 0xF, z & 0xF, block);
        changed.add(chunk);
    }

    public int getBlockAt(int x, int y, int z) {
        if (!cache) {
            return Block.JAVA_AIR_ID;
        }

        GeyserChunk chunk = getChunk(x >> 4, z >> 4);
        if (chunk == null) {
            return Block.JAVA_AIR_ID;
        }
        int index = sectionIndex(chunk, y >> 4);
        if (index == -1 || chunk.sections()[index] == null) {
            return Block.JAVA_AIR_ID;
        }

        return chunk.sections()[index].get(x & 0xF, y & 0xF, z & 0xF);
    }

    public void removeChunk(int chunkX, int chunkZ) {
        if (!cache) {
            return;
        }

        GeyserChunk chunk = chunks.remove(MathUtils.chunkPositionToLong(chunkX, chunkZ));
        if (chunk != null) {
            release(chunk);
        }
    }

    /**
     * Manually clears all entries in the chunk cache.
     * The server is responsible for clearing chunk entries if out of render distance (for example) or switching dimensions,
     * but it is the client that must clear sections in the event of proxy switches.
     */
    public void clear() {
        if (!cache) {
            return;
        }

        for (GeyserChunk chunk : chunks.values()) {
            release(chunk);
        }
        chunks.clear();
    }

    public int getChunkMinY() {
        return minY >> 4;
    }

    public int getChunkHeightY() {
        return heightY >> 4;
    }
}
