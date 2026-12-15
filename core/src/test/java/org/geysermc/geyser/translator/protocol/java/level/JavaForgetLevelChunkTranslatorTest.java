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

package org.geysermc.geyser.translator.protocol.java.level;

import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.HeldChunkCache;
import org.geysermc.geyser.session.cache.SkullCache;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundForgetLevelChunkPacket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.RETURNS_MOCKS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JavaForgetLevelChunkTranslatorTest {
    private GeyserSession session;
    private HeldChunkCache heldChunkCache;
    private SkullCache skullCache;

    @BeforeEach
    void setUp() {
        session = mock(GeyserSession.class, RETURNS_MOCKS);
        heldChunkCache = mock(HeldChunkCache.class);
        skullCache = mock(SkullCache.class);
        when(session.getHeldChunkCache()).thenReturn(heldChunkCache);
        when(session.getSkullCache()).thenReturn(skullCache);
    }

    @Test
    void skullsAreRemovedFromAChunkThatIsNotCleared() {
        when(heldChunkCache.clearOnForget(3, 4)).thenReturn(false);
        when(heldChunkCache.isHeld(3, 4)).thenReturn(false);
        new JavaForgetLevelChunkTranslator().translate(session, new ClientboundForgetLevelChunkPacket(3, 4));
        verify(skullCache).removeSkullsInChunk(3, 4);
    }

    @Test
    void skullsStayInAHeldChunk() {
        when(heldChunkCache.clearOnForget(3, 4)).thenReturn(false);
        when(heldChunkCache.isHeld(3, 4)).thenReturn(true);
        new JavaForgetLevelChunkTranslator().translate(session, new ClientboundForgetLevelChunkPacket(3, 4));
        verify(skullCache, never()).removeSkullsInChunk(3, 4);
    }
}
