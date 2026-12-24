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
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;

final class PacketInTransit<P> extends InTransit<P> {
    private final PacketFormat<P> format;
    private final P packet;
    private final @Nullable ByteBuf body;

    PacketInTransit(PacketFormat<P> format, P packet, MessageDirection direction) {
        this(format, packet, direction, null);
    }

    PacketInTransit(PacketFormat<P> format, P packet, MessageDirection direction, @Nullable ByteBuf body) {
        super(direction);
        this.format = format;
        this.packet = packet;
        this.body = body;
    }

    @Override
    P content() {
        return packet;
    }

    @Override
    PacketType type() {
        return format.typeOf(packet, direction());
    }

    @Override
    List<ChannelRegistration<?>> handlers(Registrations registrations) {
        return registrations.handlers(type());
    }

    @Override
    protected byte[] encode() {
        // Encoding it again would lose what Geyser skipped when reading it
        return body == null ? format.encode(packet) : ByteBufUtil.getBytes(body);
    }

    @Override
    Message<?> messageFor(ChannelRegistration<?> handler) {
        if (!handler.readsBytes()) {
            return new PacketMessage<>(packet);
        }

        Message<?> message = super.messageFor(handler);
        if (message instanceof PacketMessage<?, ?> packetMessage) {
            format.fill(format.packetClass().cast(packetMessage.packet()), bytes());
        }
        return message;
    }

    @Override
    InTransit<P> modified(ChannelRegistration<?> handler, Message<?> message) {
        if (!handler.readsBytes()) {
            return new PacketInTransit<>(format, packet, direction());
        }
        if (message instanceof Message.PacketWrapped<?, ?> wrapped) {
            return replaced(handler, wrapped);
        }
        P changed = format.decode((GeyserRawPacketChannel) handler.channel(), handler.format().encode(message), direction());
        return new PacketInTransit<>(format, changed, direction());
    }

    @Override
    InTransit<P> replaced(ChannelRegistration<?> handler, Message<?> replacement) {
        Object newPacket = ((Message.PacketWrapped<?, ?>) replacement).packet();
        if (!handler.readsBytes()) {
            handler.channel().messageType().cast(newPacket);
        }
        PacketInTransit<P> replaced = new PacketInTransit<>(format, format.packetClass().cast(newPacket), direction());
        if (direction() == MessageDirection.CLIENTBOUND && newPacket instanceof BedrockPacket && replaced.type().id() == PacketType.NO_ID) {
            throw new IllegalArgumentException("The version of the client has no " + newPacket.getClass().getSimpleName());
        }
        return replaced;
    }
}
