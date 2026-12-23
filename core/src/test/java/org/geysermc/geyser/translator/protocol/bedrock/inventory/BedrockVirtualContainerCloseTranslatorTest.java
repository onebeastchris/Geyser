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

package org.geysermc.geyser.translator.protocol.bedrock.inventory;

import org.cloudburstmc.protocol.bedrock.packet.VirtualContainerClosePacket;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BedrockVirtualContainerCloseTranslatorTest {
    private static VirtualContainerClosePacket close(long sessionId, VirtualContainerClosePacket.Kind kind) {
        VirtualContainerClosePacket packet = new VirtualContainerClosePacket();
        packet.setSessionId(sessionId);
        packet.setKind(kind);
        packet.setCause(VirtualContainerClosePacket.Cause.USER_CLOSED);
        return packet;
    }

    @Test
    void closeOfTheOpenSessionIsConfirmed() {
        mockContext(context -> {
            GeyserSession session = mock(GeyserSession.class, RETURNS_DEEP_STUBS);
            when(session.getOpenVirtualContainerSessionId()).thenReturn(5L);
            when(session.getInventoryHolder()).thenReturn(null);

            new BedrockVirtualContainerCloseTranslator().translate(session, close(5, VirtualContainerClosePacket.Kind.CLOSED));

            ArgumentCaptor<VirtualContainerClosePacket> sent = ArgumentCaptor.forClass(VirtualContainerClosePacket.class);
            verify(session).sendUpstreamPacket(sent.capture());
            assertEquals(5, sent.getValue().getSessionId());
            assertEquals(VirtualContainerClosePacket.Kind.CONFIRMED, sent.getValue().getKind());
            verify(session).setOpenVirtualContainerSessionId(0);
            verify(session).setClosingInventory(false);
            verify(session.getFormCache()).resendAfterContainerClose();
        });
    }

    @Test
    void staleSessionIsIgnored() {
        mockContext(context -> {
            GeyserSession session = mock(GeyserSession.class);
            when(session.getOpenVirtualContainerSessionId()).thenReturn(6L);

            new BedrockVirtualContainerCloseTranslator().translate(session, close(5, VirtualContainerClosePacket.Kind.CLOSED));

            verify(session, never()).sendUpstreamPacket(any());
            verify(session, never()).setClosingInventory(false);
        });
    }

    @Test
    void serverOnlyKindsFromTheClientAreIgnored() {
        mockContext(context -> {
            GeyserSession session = mock(GeyserSession.class);
            when(session.getOpenVirtualContainerSessionId()).thenReturn(5L);

            new BedrockVirtualContainerCloseTranslator().translate(session, close(5, VirtualContainerClosePacket.Kind.REQUEST));
            new BedrockVirtualContainerCloseTranslator().translate(session, close(5, VirtualContainerClosePacket.Kind.CONFIRMED));

            verify(session, never()).sendUpstreamPacket(any());
        });
    }
}
