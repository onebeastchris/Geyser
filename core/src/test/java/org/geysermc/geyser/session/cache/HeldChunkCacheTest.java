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
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.floodgate.util.DeviceOs;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
        when(session.getBedrockChunkRadius()).thenReturn(15); // squareToCircle(9), a view distance of 10 with Java's ring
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
    void chunkOutsideTheClientViewIsBlanked() {
        // Client keeps (R + 0.5 + √3) = 18.2 chunks; the mirror stops at R - 1 = 15
        cache.shouldSend(15, 0, 42);
        assertTrue(cache.clearOnForget(15, 0));
        assertTrue(cache.shouldSend(15, 0, 42));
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
    void chunkThatWasNeverSentIsNotCleared() {
        assertFalse(cache.clearOnForget(3, 3));
        cache.shouldSend(3, 3, 42);
        cache.clear();
        assertFalse(cache.clearOnForget(3, 3));
    }

    @Test
    void negativeCoordinatesAreDistinct() {
        cache.shouldSend(-1, 1, 42);
        cache.clearOnForget(-1, 1);
        assertTrue(cache.shouldSend(1, -1, 42));
        assertFalse(cache.shouldSend(-1, 1, 42));
    }
}
