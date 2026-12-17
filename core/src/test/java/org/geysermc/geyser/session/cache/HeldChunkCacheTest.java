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

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.floodgate.util.DeviceOs;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class HeldChunkCacheTest {
    private GeyserSession session;
    private SessionPlayerEntity player;
    private SkullCache skullCache;
    private HeldChunkCache cache;

    @BeforeEach
    void setUp() {
        session = mock(GeyserSession.class);
        player = mock(SessionPlayerEntity.class);
        skullCache = mock(SkullCache.class);
        when(session.getPlayerEntity()).thenReturn(player);
        when(session.getSkullCache()).thenReturn(skullCache);
        BedrockClientData clientData = mock(BedrockClientData.class);
        when(clientData.getDeviceOs()).thenReturn(DeviceOs.UWP);
        when(session.getClientData()).thenReturn(clientData);
        when(session.getBedrockChunkRadius()).thenReturn(15);
        moveTo(0, 0);
        cache = new HeldChunkCache(session);
    }

    private void moveTo(int chunkX, int chunkZ) {
        when(player.position()).thenReturn(Vector3f.from(chunkX * 16 + 8, 64, chunkZ * 16 + 8));
    }

    @Test
    void unchangedChunkIsNotSentAgain() {
        assertTrue(cache.shouldSend(10, 0, 42));
        assertFalse(cache.clearOnForget(10, 0));
        assertFalse(cache.shouldSend(10, 0, 42));
    }

    @Test
    void changedChunkIsSentAgain() {
        cache.shouldSend(10, 0, 42);
        cache.clearOnForget(10, 0);
        assertTrue(cache.shouldSend(10, 0, 43));
    }

    @Test
    void chunkThatRevertsAfterBlockChangesIsSentAgain() {
        // Sent as A, changed by block updates to B, held, then sent as A again
        cache.shouldSend(10, 0, 42);
        cache.onBlockChange(10, 0);
        assertFalse(cache.clearOnForget(10, 0));
        assertTrue(cache.shouldSend(10, 0, 42));
    }

    @Test
    void blockChangeToAChunkNeverSentIsIgnored() {
        cache.onBlockChange(10, 0);
        assertFalse(cache.clearOnForget(10, 0));
    }

    @Test
    void chunkAtTheEdgeOfTheClientViewIsBlanked() {
        // Client keeps R + 1 = 16 chunks along an axis; held up to a chunk less
        cache.shouldSend(15, 0, 42);
        assertFalse(cache.clearOnForget(15, 0));
        cache.shouldSend(16, 0, 42);
        assertTrue(cache.clearOnForget(16, 0));
        assertTrue(cache.shouldSend(16, 0, 42));
    }

    /**
     * Client render distance 8: radius 9, so the client drops a chunk more than 10 away along an axis.
     */
    @Test
    void chunkPassedOnTheWayOutIsSentAgainAfterTurningBack() {
        when(session.getBedrockChunkRadius()).thenReturn(9);
        cache.shouldSend(9, 0, 42);
        assertFalse(cache.clearOnForget(9, 0));
        moveTo(-2, 0);
        cache.prune();
        moveTo(0, 0);
        assertTrue(cache.shouldSend(9, 0, 42));
    }

    @Test
    void chunkTheClientDroppedIsNotBlanked() {
        // Paper unloads chunks late behind fast flight
        cache.shouldSend(20, 0, 42);
        assertFalse(cache.clearOnForget(20, 0));
        assertTrue(cache.shouldSend(20, 0, 42));
        when(session.getClientData().getDeviceOs()).thenReturn(DeviceOs.GOOGLE);
        cache.shouldSend(30, 0, 42);
        assertFalse(cache.clearOnForget(30, 0));
    }

    /**
     * Java 1.20.2+ and Paper track chunks with max(0, |d| - 2)² summed below the view distance squared. With the chunk
     * of margin while moving fast, view + 2, every chunk Java unloads is held.
     */
    @Test
    void chunksJavaUnloadsWhileFlyingAreHeld() {
        for (int view = 2; view <= 32; view++) {
            for (int[] step : new int[][] {{1, 0}, {1, 1}, {0, -1}, {-1, 1}}) {
                checkUnloadsHeld(view, step, view + 2);
            }
        }
    }

    private void checkUnloadsHeld(int view, int[] step, int radius) {
        cache.clear();
        when(session.getBedrockChunkRadius()).thenReturn(radius);
        int reach = view + 3;
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                if (inJavaView(x, z, view)) {
                    cache.shouldSend(x, z, 1);
                }
            }
        }
        moveTo(step[0], step[1]);
        for (int x = -reach; x <= reach; x++) {
            for (int z = -reach; z <= reach; z++) {
                if (inJavaView(x, z, view) && !inJavaView(x - step[0], z - step[1], view)) {
                    assertFalse(cache.clearOnForget(x, z), "view " + view + ": chunk " + x + "," + z + " blanked");
                }
            }
        }
    }

    private static boolean inJavaView(int dx, int dz, int view) {
        int a = Math.max(0, Math.abs(dx) - 2);
        int b = Math.max(0, Math.abs(dz) - 2);
        return a * a + b * b < view * view;
    }

    @Test
    void chunkIsSentAgainAfterThePlayerLeftItsArea() {
        cache.shouldSend(10, 0, 42);
        cache.clearOnForget(10, 0);

        moveTo(40, 0);
        cache.prune();
        verify(skullCache).removeSkullsInChunk(10, 0);

        moveTo(0, 0);
        assertTrue(cache.shouldSend(10, 0, 42));
    }

    @Test
    void mobileClientsAreNotTrusted() {
        when(session.getClientData().getDeviceOs()).thenReturn(DeviceOs.GOOGLE);
        cache.shouldSend(10, 0, 42);
        assertTrue(cache.clearOnForget(10, 0));
        // The chunk was cleared, so it has to be sent again
        assertTrue(cache.shouldSend(10, 0, 42));
    }

    @Test
    void terrainTopIsForgottenWithTheChunk() {
        assertEquals(Integer.MIN_VALUE, cache.terrainTop(2, 3));
        cache.shouldSend(2, 3, 42);
        cache.setTerrainTop(2, 3, 64);
        assertEquals(64, cache.terrainTop(2, 3));
        cache.clearOnForget(2, 3);
        assertEquals(Integer.MIN_VALUE, cache.terrainTop(2, 3));
    }

    @Test
    void farthestChunkLeavesOutChunksBeyondJavasView() {
        cache.shouldSend(10, 10, 42);
        cache.shouldSend(200, 0, 42);
        // √200 - 0.5 - √3 ≈ 11.9
        assertEquals(12, cache.radiusToKeepLoadedChunks(0, 0));
    }

    @Test
    void nothingIsHeldBeforeARadiusWasSent() {
        when(session.getBedrockChunkRadius()).thenReturn(-1);
        cache.shouldSend(1, 0, 42);
        assertTrue(cache.clearOnForget(1, 0));
    }

    @Test
    void dimensionChangeForgetsEverything() {
        cache.shouldSend(10, 0, 42);
        cache.clearOnForget(10, 0);
        cache.clear();
        assertTrue(cache.shouldSend(10, 0, 42));
    }

    @Test
    void respawnInTheSameWorldForgetsEverything() {
        cache.shouldSend(10, 0, 42);
        cache.shouldSend(11, 0, 42);
        cache.clearOnForget(11, 0);
        // Died: Java forgets nothing, and sends the chunks again after the respawn
        cache.clear();
        verify(skullCache).removeSkullsInChunk(11, 0);
        assertTrue(cache.shouldSend(10, 0, 42));
        assertTrue(cache.shouldSend(11, 0, 42));
    }

    @Test
    void sentChunksAreKnownUntilTheDimensionChanges() {
        assertFalse(cache.wasSent(1, 0));
        cache.shouldSend(1, 0, 42);
        cache.shouldSend(2, 0, 42);
        cache.clearOnForget(2, 0);
        assertTrue(cache.wasSent(1, 0));
        assertTrue(cache.wasSent(2, 0)); // unloaded by Java, still held by the client
        cache.clear();
        assertFalse(cache.wasSent(1, 0));
    }

    @Test
    void chunkThatWasNeverSentIsNotCleared() {
        assertFalse(cache.clearOnForget(3, 3));
        cache.shouldSend(3, 3, 42);
        cache.clear();
        assertFalse(cache.clearOnForget(3, 3));
    }

    @Test
    void radiusRequestDropsWhatTheClientDropsUntilAnswered() {
        cache.onPublisherUpdate(Vector3i.from(8, 64, 8), 15);
        cache.shouldSend(11, 0, 42);
        cache.clearOnForget(11, 0);
        cache.shouldSend(14, 0, 42);
        cache.clearOnForget(14, 0);
        // Still loaded by Java
        cache.shouldSend(12, 0, 42);
        cache.shouldSend(13, 0, 42);

        // The publisher area is capped at the largest request, 12, so the client keeps 12 chunks along an axis
        cache.onRadiusRequest(12);
        assertTrue(cache.hasDroppedLoadedChunks());
        assertFalse(cache.shouldSend(11, 0, 42));
        assertTrue(cache.shouldSend(14, 0, 42));
        assertFalse(cache.shouldSend(12, 0, 42));
        // Dropped by the client: not blanked when Java unloads it, and sent again
        assertFalse(cache.clearOnForget(13, 0));
        assertFalse(cache.hasDroppedLoadedChunks());
        assertTrue(cache.shouldSend(13, 0, 42));
    }

    @Test
    void droppedLoadedChunksAreForgottenWithTheDimension() {
        cache.shouldSend(20, 0, 42);
        cache.onRadiusRequest(8);
        assertTrue(cache.hasDroppedLoadedChunks());
        cache.clear();
        assertFalse(cache.hasDroppedLoadedChunks());
    }

    @Test
    void radiusRequestKeepsThePublisherArea() {
        cache.onRadiusRequest(20);
        cache.onPublisherUpdate(Vector3i.from(8, 64, 8), 15);
        cache.shouldSend(14, 0, 42);
        cache.clearOnForget(14, 0);

        cache.onRadiusRequest(8);
        assertFalse(cache.shouldSend(14, 0, 42));
    }

    /**
     * The publisher area stays where the last publisher update put it, e.g. at chunk 0,0 while the player is at 6,0.
     * View distance 12: radius 13 in both ChunkRadiusUpdated and the publisher update.
     */
    private void publisherAtOriginPlayerAt6() {
        when(session.getBedrockChunkRadius()).thenReturn(13);
        cache.onRadiusRequest(16);
        cache.onPublisherUpdate(Vector3i.from(8, 64, 8), 13);
        moveTo(6, 0);
    }

    @Test
    void radiusRequestMeasuresThePublisherAreaFromItsPosition() {
        publisherAtOriginPlayerAt6();
        // 10 chunks from the player, 16 from the publisher position
        cache.shouldSend(16, 0, 42);
        assertFalse(cache.clearOnForget(16, 0));

        // The client now keeps 8 chunks around the player and the publisher area of min(13, 16) around chunk 0,0
        cache.onRadiusRequest(8);
        assertTrue(cache.shouldSend(16, 0, 42));
    }

    @Test
    void negativeCoordinatesAreDistinct() {
        cache.shouldSend(-1, 1, 42);
        cache.clearOnForget(-1, 1);
        assertTrue(cache.shouldSend(1, -1, 42));
        assertFalse(cache.shouldSend(-1, 1, 42));
    }
}
