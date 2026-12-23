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

import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;

/**
 * A plugin message passing the handlers of its channel.
 */
final class PluginMessageInTransit extends InTransit<byte[]> {
    private final PluginChannel channel;
    private final byte[] data;

    PluginMessageInTransit(PluginChannel channel, byte[] data, MessageDirection direction) {
        super(direction);
        this.channel = channel;
        this.data = data;
    }

    @Override
    byte[] content() {
        return data;
    }

    @Override
    List<ChannelRegistration<?>> handlers(Pipelines pipelines) {
        return pipelines.pipeline(channel).handlers(direction());
    }

    @Override
    protected byte[] encode() {
        return data;
    }

    /**
     * Handlers with another message type have to see the change as well, so it goes back to bytes.
     */
    @Override
    InTransit<byte[]> modified(ChannelRegistration<?> handler, Message<?> message) {
        PluginMessageInTransit modified = new PluginMessageInTransit(channel, handler.format().encode(message), direction());
        modified.decoded.put(handler.channel().messageType(), message);
        return modified;
    }

    @Override
    InTransit<byte[]> replaced(ChannelRegistration<?> handler, Message<?> replacement) {
        throw new UnsupportedOperationException("Can't replace a plugin message, modify it or cancel it and send a new one instead");
    }
}
