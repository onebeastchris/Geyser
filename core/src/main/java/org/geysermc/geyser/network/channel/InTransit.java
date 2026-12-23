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

import it.unimi.dsi.fastutil.objects.Reference2ObjectArrayMap;
import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;
import java.util.Map;

/**
 * A packet or plugin message on its way through the handlers, and the messages they see of it. After a handler has
 * changed or replaced it, a new one goes on.
 *
 * @param <C> the type of the content, which is what Geyser itself handles
 */
abstract class InTransit<C> {
    /**
     * The messages decoded so far by their type, as handlers with the same message type share one.
     */
    protected final Map<Class<?>, Message<?>> decoded = new Reference2ObjectArrayMap<>();
    private final MessageDirection direction;
    private byte @MonotonicNonNull [] bytes;

    protected InTransit(MessageDirection direction) {
        this.direction = direction;
    }

    final MessageDirection direction() {
        return direction;
    }

    abstract C content();

    /**
     * Gets what handles this, in the order it runs.
     */
    abstract List<ChannelRegistration<?>> handlers(Pipelines pipelines);

    protected abstract byte[] encode();

    /**
     * Gets the content as bytes. Only encoded once a handler needs it.
     */
    final byte[] bytes() {
        if (bytes == null) {
            bytes = encode();
        }
        return bytes;
    }

    /**
     * Gets what the handler sees of this.
     */
    Message<?> messageFor(ChannelRegistration<?> handler) {
        return decoded.computeIfAbsent(handler.channel().messageType(), type -> decode(handler.format()));
    }

    protected Message<?> decode(MessageFormat<?> messageFormat) {
        return messageFormat.decode(bytes());
    }

    /**
     * Goes on after the handler has changed the message it got.
     */
    abstract InTransit<C> modified(ChannelRegistration<?> handler, Message<?> message);

    /**
     * Goes on with what the handler gave instead.
     */
    abstract InTransit<C> replaced(ChannelRegistration<?> handler, Message<?> replacement);
}
