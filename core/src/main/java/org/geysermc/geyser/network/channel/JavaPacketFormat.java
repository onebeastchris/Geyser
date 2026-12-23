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
import org.geysermc.geyser.api.network.JavaState;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.packet.PacketRegistry;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;

/**
 * Java packets, whose IDs depend on the protocol state of the connection.
 */
@RequiredArgsConstructor
final class JavaPacketFormat implements PacketFormat<Packet>, JavaState {
    private final GeyserSession session;

    private static PacketRegistry registry(ProtocolState state) {
        return MinecraftCodec.CODEC.getCodec(org.geysermc.mcprotocollib.protocol.data.ProtocolState.valueOf(state.name()));
    }

    @Override
    public ProtocolState inbound() {
        return state(MessageDirection.CLIENTBOUND);
    }

    @Override
    public ProtocolState outbound() {
        return state(MessageDirection.SERVERBOUND);
    }

    private ProtocolState state(MessageDirection direction) {
        if (session.getDownstream() == null) {
            return ProtocolState.HANDSHAKE;
        }
        MinecraftProtocol protocol = session.getDownstream().getSession().getPacketProtocol();
        return ProtocolState.valueOf((direction == MessageDirection.CLIENTBOUND ? protocol.getInboundState() : protocol.getOutboundState()).name());
    }

    @Override
    public Class<Packet> packetClass() {
        return Packet.class;
    }

    @Override
    public PacketType typeOf(Packet packet, MessageDirection direction) {
        ProtocolState state = state(direction);
        return new PacketType(direction, packet.getClass(), state, idOf(packet, state, direction));
    }

    private static int idOf(Packet packet, ProtocolState state, MessageDirection direction) {
        try {
            PacketRegistry registry = registry(state);
            return direction == MessageDirection.CLIENTBOUND ? registry.getClientboundId(packet) : registry.getServerboundId(packet);
        } catch (IllegalArgumentException e) {
            return PacketType.NO_ID; // Sent by an extension in a state that doesn't have the packet
        }
    }

    @Override
    public byte[] encode(Packet packet) {
        ByteBuf buffer = Unpooled.buffer();
        ((MinecraftPacket) packet).serialize(buffer);
        return ByteBufUtil.getBytes(buffer);
    }

    @Override
    public void fill(Packet packet, byte[] body) {
        // Java packets can't change, so the message factory has already read it
    }

    @Override
    public Packet decode(GeyserRawPacketChannel channel, byte[] body, MessageDirection direction) {
        if (session.getDownstream() == null || session.getDownstream().isClosed()) {
            throw new NetworkDispatchException(channel.extensionId(), "Can't send on channel '" + channel.identifier() + "' without a Java connection");
        }
        if (channel.state() != state(direction)) {
            throw new NetworkDispatchException(channel.extensionId(), "Can't send on channel '" + channel.identifier() + "' in the " + state(direction) + " state");
        }

        try {
            return decodeFully(channel, body, direction);
        } catch (RuntimeException e) {
            throw new NetworkDispatchException(channel.extensionId(), "Geyser can't read the packet sent on channel '" + channel.identifier() + "'", e);
        }
    }

    private static Packet decodeFully(GeyserRawPacketChannel channel, byte[] body, MessageDirection direction) {
        PacketRegistry registry = registry(channel.state());
        ByteBuf buffer = Unpooled.wrappedBuffer(body);
        Packet packet = direction == MessageDirection.CLIENTBOUND
            ? registry.createClientboundPacket(channel.packetId(), buffer)
            : registry.createServerboundPacket(channel.packetId(), buffer);
        if (buffer.isReadable()) {
            throw new IllegalArgumentException(buffer.readableBytes() + " bytes left after reading " + packet.getClass().getSimpleName());
        }
        return packet;
    }
}
