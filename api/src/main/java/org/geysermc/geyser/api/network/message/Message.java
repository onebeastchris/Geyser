/*
 * Copyright (c) 2025 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.api.network.message;

/**
 * Represents a message that can be sent over the network.
 *
 * @since 2.12.1
 */
public interface Message<T extends MessageBuffer> {

    /**
     * Encodes the message to the given buffer.
     *
     * @param buffer the buffer to write to
     */
    void encode(T buffer);

    /**
     * Represents a simple message using the built-in {@link MessageBuffer} implementation.
     */
    interface Simple extends Message<MessageBuffer> {
    }

    /**
     * A message of a Bedrock {@link org.geysermc.geyser.api.network.RawPacketChannel}: the
     * payload of a Bedrock packet, which is little-endian.
     */
    interface BedrockPacket extends Message<MessageBuffer> {
    }

    /**
     * A message of a Java {@link org.geysermc.geyser.api.network.RawPacketChannel}: the
     * payload of a Java packet, which is big-endian.
     */
    interface JavaPacket extends Message<MessageBuffer> {
    }
}
