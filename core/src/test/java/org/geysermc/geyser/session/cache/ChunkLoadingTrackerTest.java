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

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.OpenSignPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.java.level.JavaOpenSignEditorTranslator;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundOpenSignEditorPacket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class ChunkLoadingTrackerTest {
    private static final long MS = TimeUnit.MILLISECONDS.toNanos(1);

    private long now;
    /**
     * Packets that reached the client, in order.
     */
    private final List<BedrockPacket> sent = new ArrayList<>();
    /**
     * Callbacks of latency packets the client has not answered yet, in order.
     */
    private final Queue<Runnable> unanswered = new ArrayDeque<>();
    private final List<Runnable> timeouts = new ArrayList<>();
    private ChunkLoadingTracker tracker;

    @BeforeEach
    void setUp() {
        GeyserSession session = mock(GeyserSession.class);
        doAnswer(invocation -> sent.add(invocation.getArgument(0))).when(session).sendUpstreamPacket(any());
        doAnswer(invocation -> unanswered.add(invocation.getArgument(2)))
            .when(session).sendNetworkLatencyStackPacket(anyLong(), anyBoolean(), any());
        doAnswer(invocation -> {
            timeouts.add(invocation.getArgument(0));
            return null;
        }).when(session).scheduleInEventLoop(any(), eq(ChunkLoadingTracker.ACK_TIMEOUT_MILLIS), eq(TimeUnit.MILLISECONDS));
        tracker = new ChunkLoadingTracker(session, () -> now);
    }

    /**
     * What GeyserSession#sendUpstreamPacket does.
     */
    private void send(BedrockPacket packet) {
        if (!tracker.hold(packet)) {
            sent.add(packet);
        }
    }

    private UpdateBlockPacket blockChange(int chunkX, int chunkZ) {
        UpdateBlockPacket packet = new UpdateBlockPacket();
        packet.setBlockPosition(Vector3i.from(chunkX * 16, 64, chunkZ * 16));
        return packet;
    }

    private UpdateBlockPacket translateBlockChange(int chunkX, int chunkZ) {
        UpdateBlockPacket packet = blockChange(chunkX, chunkZ);
        tracker.holdFor(chunkX, chunkZ, () -> send(packet));
        return packet;
    }

    private void answerAll() {
        while (!unanswered.isEmpty()) {
            unanswered.poll().run();
        }
    }

    private void advance(long millis) {
        now += millis * MS;
        tracker.tick();
    }

    @Test
    void changeForChunkNotLoadingIsSentNow() {
        UpdateBlockPacket packet = translateBlockChange(3, 4);
        assertEquals(List.of(packet), sent);
    }

    @Test
    void changeIsHeldUntilTheClientHandledTheChunkPlusMargin() {
        tracker.onChunkSent(0, 0);
        UpdateBlockPacket packet = translateBlockChange(0, 0);
        tracker.tick();
        assertEquals(1, unanswered.size(), "one latency packet for the new chunk");
        assertTrue(sent.isEmpty());

        advance(200);
        answerAll();
        advance(ChunkLoadingTracker.LOAD_MARGIN_NANOS / MS - 1);
        assertTrue(sent.isEmpty(), "held during the loading margin");

        advance(1);
        assertEquals(List.of(packet), sent);
    }

    @Test
    void heldChangesKeepTheirOrder() {
        tracker.onChunkSent(0, 0);
        UpdateBlockPacket first = translateBlockChange(0, 0);
        UpdateBlockPacket second = translateBlockChange(0, 0);
        tracker.tick();
        answerAll();
        advance(ChunkLoadingTracker.LOAD_MARGIN_NANOS / MS);
        assertEquals(List.of(first, second), sent);
    }

    @Test
    void signEditorWaitsForTheHeldSignBlock() {
        GeyserSession session = mock(GeyserSession.class, RETURNS_MOCKS);
        when(session.getChunkLoadingTracker()).thenReturn(tracker);
        doAnswer(invocation -> {
            send(invocation.getArgument(0));
            return null;
        }).when(session).sendUpstreamPacket(any());

        tracker.onChunkSent(0, 0);
        UpdateBlockPacket sign = translateBlockChange(0, 0);
        new JavaOpenSignEditorTranslator().translate(session, new ClientboundOpenSignEditorPacket(Vector3i.from(1, 64, 1), true));
        assertTrue(sent.isEmpty());

        tracker.tick();
        answerAll();
        advance(ChunkLoadingTracker.LOAD_MARGIN_NANOS / MS);
        assertEquals(2, sent.size());
        assertSame(sign, sent.get(0));
        assertInstanceOf(OpenSignPacket.class, sent.get(1));
    }

    @Test
    void changeIsSentAfterMaxHoldWithoutAnAnswer() {
        tracker.onChunkSent(0, 0);
        UpdateBlockPacket packet = translateBlockChange(0, 0);
        advance(ChunkLoadingTracker.MAX_HOLD_NANOS / MS - 1);
        assertTrue(sent.isEmpty());
        advance(1);
        assertEquals(List.of(packet), sent);
    }

    @Test
    void newerChunkDataReplacesHeldChanges() {
        tracker.onChunkSent(0, 0);
        translateBlockChange(0, 0);
        tracker.onChunkSent(0, 0);
        tracker.tick();
        answerAll();
        advance(ChunkLoadingTracker.MAX_HOLD_NANOS / MS);
        assertTrue(sent.isEmpty(), "the re-sent chunk already contains the change");
    }

    @Test
    void answerForAnOlderCopyDoesNotReleaseTheNewerOne() {
        tracker.onChunkSent(0, 0);
        tracker.tick(); // latency packet covers the first copy
        tracker.onChunkSent(0, 0);
        translateBlockChange(0, 0);
        unanswered.poll().run(); // only the first copy was handled
        advance(ChunkLoadingTracker.LOAD_MARGIN_NANOS / MS);
        assertTrue(sent.isEmpty());

        answerAll();
        advance(ChunkLoadingTracker.LOAD_MARGIN_NANOS / MS);
        assertEquals(1, sent.size());
    }

    @Test
    void forgottenChunkReleasesHeldChangesAtOnce() {
        tracker.onChunkSent(0, 0);
        UpdateBlockPacket packet = translateBlockChange(0, 0);
        tracker.onChunkForgotten(0, 0);
        assertEquals(List.of(packet), sent);
        assertEquals(List.of(translateBlockChange(0, 0)), sent.subList(1, 2), "no longer loading");
    }

    @Test
    void dimensionChangeDropsHeldChanges() {
        tracker.onChunkSent(0, 0);
        translateBlockChange(0, 0);
        tracker.clear();
        advance(ChunkLoadingTracker.MAX_HOLD_NANOS / MS);
        assertTrue(sent.isEmpty(), "changes of the old dimension must not reach chunks of the new one");
    }

    @Test
    void batchAckRunsOnceWhenTheClientAnswers() {
        int[] acks = new int[1];
        tracker.runWhenHandled(() -> acks[0]++);
        assertEquals(0, acks[0]);
        answerAll();
        assertEquals(1, acks[0]);
        timeouts.forEach(Runnable::run);
        assertEquals(1, acks[0]);
    }

    @Test
    void batchAckRunsOnTimeoutWithoutAnAnswer() {
        int[] acks = new int[1];
        tracker.runWhenHandled(() -> acks[0]++);
        timeouts.forEach(Runnable::run);
        assertEquals(1, acks[0], "a Java server sends nothing more until the batch is acknowledged");
        answerAll();
        assertEquals(1, acks[0]);
    }

    /**
     * A join against a simulated client: it handles packets in order as they arrive, answers latency packets when it
     * handles them, loads chunks in order taking {@code loadMillis} each, and pauses all handling when a block change
     * arrives for a chunk it has not loaded yet. The server sends a chunk and a block change for it every 5 ms.
     */
    @Test
    void simulatedJoinHasNoPausesAndLosesNoChanges() {
        assertEquals(0, simulateJoin(true, 4), "no pause with held changes");
        assertEquals(200, sent.size(), "every change arrives");
        assertTrue(simulateJoin(false, 4) > 0, "the simulated client pauses without holding");
    }

    private long simulateJoin(boolean hold, int loadMillis) {
        sent.clear();
        unanswered.clear();
        tracker.clear();
        int chunks = 200;
        List<Object> stream = new ArrayList<>(); // what reaches the client: chunk positions, block changes, latency packets
        long[] loadedAt = new long[chunks];
        long clientBusyUntil = 0;
        long loadQueueFreeAt = 0;
        long paused = 0;
        int handled = 0;
        int forwarded = 0;
        for (long t = 0; t < 10_000; t++) {
            now = t * MS;
            if (t % 5 == 0 && t / 5 < chunks) {
                int x = (int) (t / 5);
                stream.add(x);
                UpdateBlockPacket change = blockChange(x, 0);
                if (hold) {
                    tracker.onChunkSent(x, 0);
                    tracker.holdFor(x, 0, () -> send(change));
                } else {
                    sent.add(change);
                }
            }
            if (hold && t % 50 == 0) {
                tracker.tick();
            }
            stream.addAll(sent.subList(forwarded, sent.size()));
            forwarded = sent.size();
            while (!unanswered.isEmpty()) {
                stream.add(unanswered.poll());
            }
            while (handled < stream.size() && clientBusyUntil <= t) {
                Object next = stream.get(handled++);
                if (next instanceof Integer x) {
                    loadQueueFreeAt = Math.max(loadQueueFreeAt, t) + loadMillis;
                    loadedAt[x] = loadQueueFreeAt;
                } else if (next instanceof UpdateBlockPacket change) {
                    long loaded = loadedAt[change.getBlockPosition().getX() >> 4];
                    if (loaded > t) {
                        paused += loaded - t;
                        clientBusyUntil = loaded;
                    }
                } else if (next instanceof Runnable answer) {
                    answer.run();
                }
            }
        }
        return paused;
    }
}
