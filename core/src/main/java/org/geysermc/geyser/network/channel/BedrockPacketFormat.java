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
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkDispatchException;

import java.util.Arrays;

/**
 * Bedrock packets in the version of the client.
 */
@RequiredArgsConstructor
final class BedrockPacketFormat implements PacketFormat<BedrockPacket> {
    /**
     * Knows the version of the client, which changes during the login.
     */
    private final BedrockPacketCodec codec;

    @Override
    public Class<BedrockPacket> packetClass() {
        return BedrockPacket.class;
    }

    @Override
    public PacketType typeOf(BedrockPacket packet, MessageDirection direction) {
        return new PacketType(direction, packet.getClass(), null, idOf(packet));
    }

    private int idOf(BedrockPacket packet) {
        if (packet instanceof UnknownPacket unknown) {
            return unknown.getPacketId();
        }
        BedrockPacketDefinition<?> definition = codec.getCodec().getPacketDefinition(packet.getClass());
        return definition == null ? PacketType.NO_ID : definition.getId();
    }

    @Override
    public byte[] encode(BedrockPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        codec.getCodec().tryEncode(codec.getHelper(), buffer, packet);
        return ByteBufUtil.getBytes(buffer);
    }

    @Override
    @SuppressWarnings("unchecked") // The definition is the one for the class of the packet
    public void fill(BedrockPacket packet, byte[] body) {
        BedrockPacketDefinition<BedrockPacket> definition = (BedrockPacketDefinition<BedrockPacket>) codec.getCodec().getPacketDefinition(packet.getClass());
        if (definition == null) {
            throw new IllegalArgumentException("The version of the client has no " + packet.getClass().getSimpleName());
        }
        definition.getSerializer().deserialize(Unpooled.wrappedBuffer(body), codec.getHelper(), packet);
    }

    /**
     * Clientbound bytes that Geyser can't read are sent as they are, as the client may know more packets than Geyser.
     */
    @Override
    public BedrockPacket decode(GeyserRawPacketChannel channel, byte[] body, MessageDirection direction) {
        try {
            BedrockPacket packet = decodeFully(channel.packetId(), body);
            // Things Geyser doesn't know, such as a block or entity data, can get lost without an error
            if (direction == MessageDirection.CLIENTBOUND && !Arrays.equals(encode(packet), body)) {
                throw new IllegalArgumentException("Geyser would send other bytes for " + packet.getClass().getSimpleName());
            }
            return packet;
        } catch (RuntimeException e) {
            if (direction == MessageDirection.SERVERBOUND) {
                throw new NetworkDispatchException(channel.extensionId(), "Geyser can't read the packet sent on channel '" + channel.identifier() + "'", e);
            }

            UnknownPacket packet = new UnknownPacket();
            packet.setPacketId(channel.packetId());
            packet.setPayload(Unpooled.wrappedBuffer(body));
            return packet;
        }
    }

    private BedrockPacket decodeFully(int packetId, byte[] body) {
        if (codec.getCodec().getPacketDefinition(packetId) == null) {
            throw new IllegalArgumentException("Unknown packet ID " + packetId);
        }

        ByteBuf buffer = Unpooled.wrappedBuffer(body);
        BedrockPacket packet = codec.getCodec().tryDecode(codec.getHelper(), buffer, packetId);
        if (buffer.isReadable()) {
            throw new IllegalArgumentException(buffer.readableBytes() + " bytes left after reading " + packet.getClass().getSimpleName());
        }
        return packet;
    }
}
