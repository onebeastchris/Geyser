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

package org.geysermc.geyser.network;

import net.kyori.adventure.key.Key;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class NetworkChannelEqualityTest {
    private final Identifier identifier = new IdentifierImpl(Key.key("geyser_test", "channel"));

    @Test
    void packetChannelsOfDifferentEditionsDiffer() {
        assertNotEquals(new PacketChannelImpl<>(this.identifier, true, Object.class), new PacketChannelImpl<>(this.identifier, false, Object.class));
        assertEquals(new PacketChannelImpl<>(this.identifier, true, Object.class), new PacketChannelImpl<>(this.identifier, true, Object.class));
        assertEquals(new PacketChannelImpl<>(this.identifier, true, Object.class).hashCode(), new PacketChannelImpl<>(this.identifier, true, Object.class).hashCode());
    }

    @Test
    void rawPacketChannelsWithDifferentIdsDiffer() {
        assertNotEquals(new RawPacketChannelImpl<>(this.identifier, false, 1, Ping.class), new RawPacketChannelImpl<>(this.identifier, false, 2, Ping.class));
        assertEquals(new RawPacketChannelImpl<>(this.identifier, false, 1, Ping.class), new RawPacketChannelImpl<>(this.identifier, false, 1, Ping.class));
        assertEquals(new RawPacketChannelImpl<>(this.identifier, false, 1, Ping.class).hashCode(), new RawPacketChannelImpl<>(this.identifier, false, 1, Ping.class).hashCode());
    }

    private record Ping() implements Message.BedrockPacket {

        @Override
        public void encode(MessageBuffer buffer) {
        }
    }
}
