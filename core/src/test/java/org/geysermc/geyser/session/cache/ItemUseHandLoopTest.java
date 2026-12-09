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

import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ItemUseHandLoopTest {
    @Test
    void endedClickDropsLaterSteps() {
        GeyserSession session = mock(GeyserSession.class);
        when(session.getClientTicks()).thenReturn(10L);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        assertTrue(loop.next(HandSlot.MAINHAND));
        loop.end();
        assertFalse(loop.next(HandSlot.MAINHAND));
        assertFalse(loop.next(HandSlot.OFFHAND));

        // A new click starts on a later client tick
        when(session.getClientTicks()).thenReturn(11L);
        assertTrue(loop.next(HandSlot.MAINHAND));
        assertTrue(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void itemUseByBlockClickIsPerHandAndClick() {
        GeyserSession session = mock(GeyserSession.class);
        when(session.getClientTicks()).thenReturn(10L);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        loop.next(HandSlot.MAINHAND);
        loop.itemUsedByBlockClick(HandSlot.MAINHAND);
        assertTrue(loop.wasItemUsedByBlockClick(HandSlot.MAINHAND));
        assertFalse(loop.wasItemUsedByBlockClick(HandSlot.OFFHAND));

        when(session.getClientTicks()).thenReturn(11L);
        loop.next(HandSlot.MAINHAND);
        assertFalse(loop.wasItemUsedByBlockClick(HandSlot.MAINHAND));
    }
}
