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

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.geyser.session.GeyserSession;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Tracks chunks the Bedrock client may still be loading, and holds block changes for them.
 * <p>
 * A block, block entity or container packet for a chunk the client is still loading pauses all packet handling
 * until that chunk, and every chunk sent before it, is loaded. During a join the server sends such updates right after
 * the chunks, so the client spends most of the time before its loading screen ends paused.
 * Holding them until the client has handled the chunk, plus a margin for its loading backlog, avoids those pauses.
 * <p>
 * The client answers a latency packet when it handles it, in order with the packets before it, so its answer means
 * every chunk sent before it has been received and queued for loading.
 */
public class ChunkLoadingTracker {
    /**
     * shortcut: fixed margin for the loading backlog, from pause lengths at join on desktop (at most 0.7 s);
     * make it adaptive if live runs on slower clients still show pauses after a release.
     */
    static final long LOAD_MARGIN_NANOS = TimeUnit.MILLISECONDS.toNanos(1000);
    /**
     * Held packets go out after this even without an answer, so none is ever lost.
     */
    static final long MAX_HOLD_NANOS = TimeUnit.SECONDS.toNanos(5);
    /**
     * A Java chunk batch is acknowledged after this even without an answer: a Java server sends nothing more until it is.
     */
    static final long ACK_TIMEOUT_MILLIS = 2000;

    private final GeyserSession session;
    private final LongSupplier nanoTime;
    private final Long2ObjectMap<LoadingChunk> loading = new Long2ObjectOpenHashMap<>();
    /**
     * Chunks sent since the last latency packet.
     */
    private final List<LoadingChunk> unconfirmed = new ObjectArrayList<>();
    private LoadingChunk holdingFor;

    public ChunkLoadingTracker(GeyserSession session) {
        this(session, System::nanoTime);
    }

    ChunkLoadingTracker(GeyserSession session, LongSupplier nanoTime) {
        this.session = session;
        this.nanoTime = nanoTime;
    }

    /**
     * A chunk was sent to the client. Packets held for an older copy are dropped: the new chunk data already contains them.
     */
    public void onChunkSent(int chunkX, int chunkZ) {
        LoadingChunk chunk = new LoadingChunk(nanoTime.getAsLong());
        loading.put(key(chunkX, chunkZ), chunk);
        unconfirmed.add(chunk);
    }

    /**
     * Runs a translation, holding the packets it sends if the client may still be loading the chunk.
     */
    public void holdFor(int chunkX, int chunkZ, Runnable translation) {
        LoadingChunk chunk = loading.get(key(chunkX, chunkZ));
        if (chunk == null) {
            translation.run();
            return;
        }
        holdingFor = chunk;
        try {
            translation.run();
        } finally {
            holdingFor = null;
        }
    }

    /**
     * @return true if the packet was held, and must not be sent now
     */
    public boolean hold(BedrockPacket packet) {
        if (holdingFor == null) {
            return false;
        }
        holdingFor.held.add(packet);
        return true;
    }

    /**
     * Runs the action once the client has handled everything sent so far, or after a timeout.
     * Used to acknowledge Java chunk batches at the pace the client takes them in, as the Java client does.
     */
    public void runWhenHandled(Runnable action) {
        Runnable once = new Runnable() {
            private boolean done;

            @Override
            public void run() {
                if (!done) {
                    done = true;
                    action.run();
                }
            }
        };
        sendLatencyPacket(once);
        session.scheduleInEventLoop(once, ACK_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
    }

    /**
     * Called every tick: asks the client to confirm new chunks, and sends packets whose chunk is loaded by now.
     */
    public void tick() {
        if (!unconfirmed.isEmpty()) {
            sendLatencyPacket(null);
        }
        if (loading.isEmpty()) {
            return;
        }
        long now = nanoTime.getAsLong();
        ObjectIterator<LoadingChunk> it = loading.values().iterator();
        while (it.hasNext()) {
            LoadingChunk chunk = it.next();
            boolean loaded = chunk.handledAt != -1 && now - chunk.handledAt >= LOAD_MARGIN_NANOS;
            if (loaded || now - chunk.sentAt >= MAX_HOLD_NANOS) {
                it.remove();
                chunk.release();
            }
        }
    }

    /**
     * Java unloaded the chunk: send what was held now, as no newer chunk data will replace it.
     */
    public void onChunkForgotten(int chunkX, int chunkZ) {
        LoadingChunk chunk = loading.remove(key(chunkX, chunkZ));
        if (chunk != null) {
            chunk.release();
        }
    }

    /**
     * The client dropped every chunk (dimension change); held packets belong to the old dimension.
     */
    public void clear() {
        loading.clear();
        unconfirmed.clear();
    }

    private void sendLatencyPacket(Runnable afterHandled) {
        List<LoadingChunk> chunks = new ObjectArrayList<>(unconfirmed);
        unconfirmed.clear();
        session.sendNetworkLatencyStackPacket(System.currentTimeMillis(), true, () -> {
            long now = nanoTime.getAsLong();
            for (LoadingChunk chunk : chunks) {
                chunk.handledAt = now;
            }
            if (afterHandled != null) {
                afterHandled.run();
            }
        });
    }

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkZ << 32) | (chunkX & 0xFFFFFFFFL);
    }

    private final class LoadingChunk {
        private final long sentAt;
        private long handledAt = -1;
        private final List<BedrockPacket> held = new ObjectArrayList<>();

        private LoadingChunk(long sentAt) {
            this.sentAt = sentAt;
        }

        private void release() {
            for (BedrockPacket packet : held) {
                session.sendUpstreamPacket(packet);
            }
            held.clear();
        }
    }
}
