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

import org.checkerframework.checker.nullness.qual.MonotonicNonNull;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;

/**
 * A packet or plugin message on its way through the handlers. Changing or replacing it gives a new one.
 */
abstract class InTransit<C> {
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
     * The type of the packet, or the channel of the plugin message.
     */
    abstract Object type();

    abstract List<ChannelRegistration<?>> handlers(Registrations registrations);

    protected abstract byte[] encode();

    final byte[] bytes() {
        if (bytes == null) {
            bytes = encode();
        }
        return bytes;
    }

    Message<?> messageFor(ChannelRegistration<?> handler) {
        return handler.format().decode(bytes());
    }

    abstract InTransit<C> modified(ChannelRegistration<?> handler, Message<?> message);

    abstract InTransit<C> replaced(ChannelRegistration<?> handler, Message<?> replacement);
}
