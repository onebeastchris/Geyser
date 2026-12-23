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

import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageFactory;

import java.util.Objects;

/**
 * How the messages of a registration are read from bytes and written to them.
 */
public record MessageFormat<T extends MessageBuffer>(MessageCodec<T> codec, MessageFactory<T, ? extends Message<T>> factory) {

    Message<T> decode(byte[] data) {
        return Objects.requireNonNull(factory.create(codec.createBuffer(data)), "The message factory returned null");
    }

    byte[] encode(Message<?> message) {
        return encode(codec, message);
    }

    @SuppressWarnings("unchecked") // The channel an extension sends a message on says which buffer the message takes
    static <T extends MessageBuffer> byte[] encode(MessageCodec<T> codec, Message<?> message) {
        T buffer = codec.createBuffer();
        ((Message<T>) message).encode(buffer);
        return buffer.serialize();
    }
}
