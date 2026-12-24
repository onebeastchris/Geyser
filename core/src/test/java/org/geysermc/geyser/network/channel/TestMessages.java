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

package org.geysermc.geyser.network.channel;

import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.mcprotocollib.network.packet.PacketRegistry;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;

/** Messages and packets for the tests. */
final class TestMessages {
    /** To look up the IDs of Java packets. */
    static final PacketRegistry JAVA_GAME_PACKETS = MinecraftCodec.CODEC.getCodec(ProtocolState.GAME);

    static TextPacket text(String message) {
        TextPacket text = new TextPacket();
        text.setType(TextPacket.Type.RAW);
        text.setMessage(message);
        text.setSourceName("");
        text.setXuid("");
        return text;
    }

    /** The body of any packet. */
    record RawBody(byte[] bytes) implements Message.Packet {
        RawBody(MessageBuffer buffer) {
            this(buffer.serialize());
        }

        @Override
        public void encode(MessageBuffer buffer) {
            for (byte value : bytes) {
                buffer.write(DataType.BYTE, value);
            }
        }
    }

    /** A plugin message that can be changed. */
    static class Note implements Message.Simple {
        String text;

        Note(String text) {
            this.text = text;
        }

        Note(MessageBuffer buffer) {
            this(buffer.read(DataType.STRING));
        }

        @Override
        public void encode(MessageBuffer buffer) {
            buffer.write(DataType.STRING, text);
        }
    }

    private TestMessages() {
    }
}
