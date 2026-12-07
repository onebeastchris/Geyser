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

package org.geysermc.geyser.api.network;

import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.util.Identifier;

/**
 * Represents a channel used for network communication.
 * <p>
 * A network channel can either be an external channel or a
 * packet channel. External channels are identified by a unique
 * key and are backed by custom payload packets (plugin messages).
 * They only exist between Geyser and the Java server; Bedrock clients
 * have no plugin messages. Packet channels represent packets of either
 * edition, identified by a packet type or ID.
 * <p>
 * For constructing an external NetworkChannel, the following
 * can be done:
 *
 * <pre>
 * {@code
 *     private final NetworkChannel myChannel = NetworkChannel.of(Identifier.of("example", "my_channel"), MyMessage.class);
 * }
 * </pre>
 * Or when inside an extension, with 'this' being the extension instance:
 * <pre>
 * {@code
 *     private final NetworkChannel myChannel = NetworkChannel.of(this, "my_channel", MyMessage.class);
 * }
 * </pre>
 *
 * <p>
 * For packets, see {@link PacketChannel}, which handles packet objects of a packet class, and
 * {@link RawPacketChannel}, which reads and writes a packet ID's payload with a {@link org.geysermc.geyser.api.network.message.Message}.
 *
 * @since 2.12.1
 */
public interface NetworkChannel {

    /**
     * Gets the identifier that owns this channel.
     *
     * @return the identifier that owns this channel
     */
    Identifier identifier();

    /**
     * Checks if this channel is a packet channel.
     *
     * @return true if this channel is a packet channel, false otherwise
     */
    boolean isPacket();

    /**
     * Creates a new external {@link NetworkChannel} instance.
     * <p>
     * Extensions should use this method to register
     * their own channels for more robust identification.
     *
     * @param extension the extension that registered this channel
     * @param channel the name of the channel
     * @param messageType the type of the message sent over this channel
     * @return a new external {@link NetworkChannel} instance
     */
    static NetworkChannel of(Extension extension, String channel, Class<?> messageType) {
        return GeyserApi.api().provider(NetworkChannel.class, extension, channel, messageType);
    }

    /**
     * Creates a new external {@link NetworkChannel} instance.
     * <p>
     * This method is used for external channels provided
     * by third parties, such as plugins or mods.
     *
     * @param identifier the {@link Identifier} of the channel
     * @param messageType the type of the message sent over this channel
     * @return a new external {@link NetworkChannel} instance
     */
    static NetworkChannel of(Identifier identifier, Class<?> messageType) {
        return GeyserApi.api().provider(NetworkChannel.class, identifier, messageType);
    }
}
