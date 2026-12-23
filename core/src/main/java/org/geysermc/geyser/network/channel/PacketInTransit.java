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
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;

/**
 * A packet passing the handlers of all channels it matches.
 */
final class PacketInTransit<P> extends InTransit<P> {
    private final PacketFormat<P> format;
    private final P packet;
    /**
     * What the packet was read from, or null if it only exists as an object.
     */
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
    List<ChannelRegistration<?>> handlers(Pipelines pipelines) {
        return pipelines.handlers(format.typeOf(packet, direction()));
    }

    @Override
    protected byte[] encode() {
        // Not every packet can be written again, for example if Geyser skipped a part of it
        return body == null ? format.encode(packet) : ByteBufUtil.getBytes(body);
    }

    @Override
    Message<?> messageFor(ChannelRegistration<?> handler) {
        return handler.readsBytes() ? super.messageFor(handler) : new PacketMessage<>(packet);
    }

    @Override
    protected Message<?> decode(MessageFormat<?> messageFormat) {
        Message<?> message = super.decode(messageFormat);
        if (message instanceof PacketMessage<?, ?> packetMessage) {
            format.fill(format.packetClass().cast(packetMessage.packet()), bytes());
        }
        return message;
    }

    @Override
    InTransit<P> modified(ChannelRegistration<?> handler, Message<?> message) {
        if (handler.readsBytes()) {
            decoded.clear(); // Handlers with the same message type would see the change otherwise
            throw new UnsupportedOperationException("Can't modify a message that is only a copy of the packet, cancel it and send a new one instead");
        }
        return new PacketInTransit<>(format, packet, direction());
    }

    @Override
    InTransit<P> replaced(ChannelRegistration<?> handler, Message<?> replacement) {
        if (handler.readsBytes()) {
            throw new UnsupportedOperationException("Can't replace the packet of a raw packet channel, cancel it and send a new one instead");
        }

        Object newPacket = ((Message.PacketWrapped<?, ?>) replacement).packet();
        handler.channel().messageType().cast(newPacket); // Throws if this is another kind of packet
        return new PacketInTransit<>(format, format.packetClass().cast(newPacket), direction());
    }
}
