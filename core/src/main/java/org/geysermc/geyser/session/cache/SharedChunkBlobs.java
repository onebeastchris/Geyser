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
import io.netty.buffer.Unpooled;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunk cache blobs by id, shared by all sessions so that players near each other keep one copy of each blob.
 */
public final class SharedChunkBlobs {
    public static final SharedChunkBlobs INSTANCE = new SharedChunkBlobs();

    private final ConcurrentHashMap<Long, Shared> blobs = new ConcurrentHashMap<>();

    /**
     * @param blob the bytes of the blob; copied if no other user holds this id
     * @return the shared blob, valid until {@link #release(long)} is called once for this call
     */
    public ByteBuf acquire(long id, ByteBuf blob) {
        return blobs.compute(id, (key, shared) -> {
            if (shared == null) {
                shared = new Shared(Unpooled.copiedBuffer(blob));
            }
            shared.users++;
            return shared;
        }).blob;
    }

    public void release(long id) {
        blobs.computeIfPresent(id, (key, shared) -> {
            if (--shared.users > 0) {
                return shared;
            }
            shared.blob.release();
            return null;
        });
    }

    int size() {
        return blobs.size();
    }

    private static final class Shared {
        private final ByteBuf blob;
        private int users;

        private Shared(ByteBuf blob) {
            this.blob = blob;
        }
    }
}
