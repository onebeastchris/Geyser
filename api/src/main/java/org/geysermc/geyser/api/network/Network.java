/*
 * Copyright (c) 2025-2026 GeyserMC. http://geysermc.org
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

import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.jetbrains.annotations.ApiStatus;

import java.util.Set;

/**
 * Represents the network handler responsible for handling network operations
 * for a {@link GeyserConnection}.
 *
 * @since 2.13.0
 */
@ApiStatus.Experimental
public interface Network {

    /**
     * Gets the Java protocol state of the connection.
     *
     * @return the Java protocol state
     */
    JavaState javaState();

    /**
     * Gets the registered network channels.
     *
     * @return the registered network channels
     */
    Set<NetworkChannel> registeredChannels();

    /**
     * Sends a message to this connection on the specified channel. Plugin messages can only
     * be sent serverbound, and only on a channel that is registered with their type.
     * <p>
     * Packets sent this way pass through the handlers registered for them, like Netty's
     * {@code ctx.write}: only handlers placed after the last handler of the extension that
     * owns {@code channel} run. So an extension can cancel a packet and send it again later,
     * or send a packet from its own handler, without its handlers seeing it twice. Handlers of
     * other extensions placed between two handlers of the sender are skipped as well.
     * <p>
     * Can be called from any thread. Messages are moved to the thread their handlers run on
     * (see {@link org.geysermc.geyser.api.network.message.MessageHandler}), so they may be
     * processed after this method returns. If it is called on that thread, they are processed
     * before it returns.
     *
     * @param channel the channel to send the message on
     * @param message the message to send
     * @param direction the direction of the message (clientbound or serverbound)
     * @param flags the message flags to use when sending the message
     * @throws IllegalArgumentException if the channel can't take this message or direction
     * @throws NetworkDispatchException if the message can't be encoded, or not be read as a packet
     */
    <T extends MessageBuffer> void send(NetworkChannel channel, Message<T> message, MessageDirection direction, MessageFlag... flags);

    /**
     * Sends a packet to this connection. Like {@link #send}, only handlers placed after
     * the last handler of {@code sender} run.
     * <p>
     * Packets that hold a buffer are released once they are sent, so call {@code retain()} on
     * them before keeping one or sending it more than once.
     *
     * @param sender the extension sending the packet
     * @param packet a Bedrock packet (Cloudburst Protocol) or a Java packet (MCProtocolLib)
     * @param direction the direction of the packet (clientbound or serverbound)
     * @param flags the message flags to use when sending the packet
     * @throws IllegalArgumentException if the packet is neither a Bedrock nor a Java packet
     * @throws NetworkDispatchException if the version of the client doesn't have this Bedrock packet
     */
    void sendPacket(Extension sender, Object packet, MessageDirection direction, MessageFlag... flags);
}
