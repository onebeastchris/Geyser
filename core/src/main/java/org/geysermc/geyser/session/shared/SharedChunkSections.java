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

package org.geysermc.geyser.session.shared;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.GlobalPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.Palette;

import java.util.UUID;

/**
 * Java chunk sections shared by every session that holds the same section, keyed by a hash of their content.
 * Shared sections must never be modified; copy one first.
 */
public final class SharedChunkSections extends SessionSharedCache<Long, DataPalette> {
    /**
     * Never returned by {@link #key(DataPalette)}, so it can mark a section that isn't shared.
     */
    public static final long NOT_SHARED = 0;

    SharedChunkSections() {
    }

    /**
     * @return the shared section with the same content, or null if another section has the same key
     */
    public @Nullable DataPalette acquire(UUID session, long key, DataPalette section) {
        DataPalette shared = getOrCompute(session, Long.valueOf(key), () -> section);
        // Compared outside the lock; shared sections don't change
        if (shared != section && !shared.equals(section)) {
            release(session, key);
            return null;
        }
        return shared;
    }

    public void release(UUID session, long key) {
        release(session, Long.valueOf(key));
    }

    public static long key(DataPalette section) {
        Palette palette = section.getPalette();
        long hash = mix(palette.getClass().hashCode(), palette.size());
        if (!(palette instanceof GlobalPalette)) {
            for (int i = 0; i < palette.size(); i++) {
                hash = mix(hash, palette.idToState(i));
            }
        }
        BitStorage storage = section.getStorage();
        if (storage != null) {
            hash = mix(hash, storage.getBitsPerEntry());
            for (long value : storage.getData()) {
                hash = mix(hash, value);
            }
        }
        return hash == NOT_SHARED ? 1 : hash;
    }

    private static long mix(long hash, long value) {
        return Long.rotateLeft((hash ^ value) * 0x9E3779B97F4A7C15L, 29);
    }
}
