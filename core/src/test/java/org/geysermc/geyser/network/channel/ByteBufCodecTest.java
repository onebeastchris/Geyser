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

import io.netty.buffer.ByteBuf;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.geysermc.geyser.network.channel.TestConnection.joined;
import static org.geysermc.geyser.network.channel.TestConnection.receivedBytes;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ByteBufCodecTest {
    @Test
    void valuesComeBackAsWritten() {
        for (ByteBufCodec codec : List.of(ByteBufCodec.BIG_ENDIAN, ByteBufCodec.LITTLE_ENDIAN)) {
            assertComesBack(codec, DataType.BOOLEAN, true);
            assertComesBack(codec, DataType.BYTE, (byte) -5);
            assertComesBack(codec, DataType.SHORT, (short) -12345);
            assertComesBack(codec, DataType.INT, Integer.MIN_VALUE + 7);
            assertComesBack(codec, DataType.FLOAT, 1.5f);
            assertComesBack(codec, DataType.DOUBLE, -2.25);
            assertComesBack(codec, DataType.LONG, Long.MAX_VALUE - 7);
            assertComesBack(codec, DataType.VAR_INT, -300);
            assertComesBack(codec, DataType.UNSIGNED_VAR_INT, -1);
            assertComesBack(codec, DataType.VAR_LONG, Long.MIN_VALUE);
            assertComesBack(codec, DataType.UNSIGNED_VAR_LONG, -1L);
            assertComesBack(codec, DataType.STRING, "gr\u00fc\u00df \ud83d\ude00");
            assertComesBack(codec, DataType.UUID, new UUID(1, -2));
        }
    }

    private static <T> void assertComesBack(ByteBufCodec codec, DataType<T> type, T value) {
        MessageBuffer.Wrapped<ByteBuf> buffer = codec.createBuffer();
        buffer.write(type, value);
        assertEquals(buffer.length(), buffer.serialize().length);
        MessageBuffer copy = codec.createBuffer(buffer.serialize());
        assertEquals(value, copy.read(type));
        assertEquals(0, copy.length());
    }

    @Test
    void theByteOrderDiffers() {
        assertArrayEquals(new byte[] {0, 0, 0, 1}, bytes(ByteBufCodec.BIG_ENDIAN, DataType.INT, 1));
        assertArrayEquals(new byte[] {1, 0, 0, 0}, bytes(ByteBufCodec.LITTLE_ENDIAN, DataType.INT, 1));
        // The length comes first, in bytes
        assertArrayEquals(new byte[] {2, (byte) 0xc3, (byte) 0xbc}, bytes(ByteBufCodec.BIG_ENDIAN, DataType.STRING, "\u00fc"));
    }

    private static <T> byte[] bytes(ByteBufCodec codec, DataType<T> type, T value) {
        MessageBuffer buffer = codec.createBuffer();
        buffer.write(type, value);
        return buffer.serialize();
    }

    @Test
    void stringsHaveLimits() {
        byte[] hello = bytes(ByteBufCodec.BIG_ENDIAN, DataType.STRING, "hello");
        ByteBufCodec codec = ByteBufCodec.BIG_ENDIAN;
        assertEquals("hello", codec.readString(codec.createBuffer(hello), 5));
        assertThrows(RuntimeException.class, () -> codec.readString(codec.createBuffer(hello), 4));
        assertThrows(RuntimeException.class, () -> codec.readString(codec.createBuffer(new byte[] {3, 'a', 'b'})));
        assertThrows(RuntimeException.class, () -> codec.readString(codec.createBuffer(new byte[] {-1, -1, -1, -1, 15, 'a'})));
        // Characters, not bytes
        assertEquals("\u00fc", codec.readString(codec.createBuffer(bytes(codec, DataType.STRING, "\u00fc")), 1));
    }

    /** The first count would take 2 GB, the second one is negative. */
    @Test
    void listsDontTrustTheirSize() {
        assertThrows(IndexOutOfBoundsException.class, () -> ByteBufCodec.BIG_ENDIAN.createBuffer(new byte[] {-128, -128, -128, -128, 2}).read(DataType.list(DataType.INT)));
        assertThrows(IllegalArgumentException.class, () -> ByteBufCodec.BIG_ENDIAN.createBuffer(new byte[] {-1, -1, -1, -1, 15}).read(DataType.list(DataType.INT)));
    }

    @Test
    void theDefaultFitsTheEdition() {
        try (FakeConnection connection = joined(event ->
            event.define(NetworkChannel.of("test", "number", Number.class), Number::new).register()
        )) {
            connection.session().network().send(NetworkChannel.of("test", "number", Number.class), new Number(1), MessageDirection.SERVERBOUND);
            connection.session().network().send(RawPacketChannel.bedrock(extension("a"), 1000, RawNumber.class), new RawNumber(1), MessageDirection.CLIENTBOUND);
            connection.settle();
            assertArrayEquals(new byte[] {0, 0, 0, 1}, connection.serverReceived(ServerboundCustomPayloadPacket.class).getFirst().getData());
            assertArrayEquals(new byte[] {1, 0, 0, 0}, receivedBytes(connection, UnknownPacket.class));
        }
    }

    @Test
    void theApiProvidesBothByteOrders() {
        try (FakeConnection ignored = new FakeConnection()) {
            assertEquals(ByteBufCodec.BIG_ENDIAN, MessageCodec.provided(ByteBuf.class));
            assertEquals(ByteBufCodec.LITTLE_ENDIAN, MessageCodec.provided(ByteBuf.class, MessageCodec.EncoderOptions.LITTLE_ENDIAN));
            assertThrows(IllegalArgumentException.class, () -> MessageCodec.provided(String.class));
        }
    }

    private record Number(int value) implements Message.Simple {
        private Number(MessageBuffer buffer) {
            this(buffer.read(DataType.INT));
        }

        @Override
        public void encode(MessageBuffer buffer) {
            buffer.write(DataType.INT, value);
        }
    }

    private record RawNumber(int value) implements Message.Packet {
        @Override
        public void encode(MessageBuffer buffer) {
            buffer.write(DataType.INT, value);
        }
    }
}
