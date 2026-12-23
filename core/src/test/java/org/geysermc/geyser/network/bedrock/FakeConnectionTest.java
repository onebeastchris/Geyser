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

package org.geysermc.geyser.network.bedrock;

import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shows how to use {@link FakeConnection}: all four kinds of packets, without any extension. */
class FakeConnectionTest {
    @Test
    void packetsPassInAllDirections() {
        TextPacket text = new TextPacket();
        text.setType(TextPacket.Type.RAW);
        text.setMessage("hello");
        text.setSourceName("");
        text.setXuid("");
        try (FakeConnection connection = new FakeConnection().translate(TextPacket.class, ClientboundSetHealthPacket.class).connect().join()) {
            connection.session().sendUpstreamPacket(text);
            connection.serverSends(new ClientboundSetHealthPacket(20, 20, 5));
            connection.session().sendDownstreamPacket(new ServerboundChatCommandPacket("help"));
            connection.clientSends(text);
            connection.settle();

            assertTrue(connection.clientReceived.contains(text));
            assertEquals(List.of(new ServerboundChatCommandPacket("help")), connection.serverReceived(ServerboundChatCommandPacket.class));
            assertTrue(connection.translated.contains(new ClientboundSetHealthPacket(20, 20, 5)));
            assertTrue(connection.translated.stream().anyMatch(packet -> packet instanceof TextPacket received && "hello".contentEquals(received.getMessage())));
        }
    }
}
