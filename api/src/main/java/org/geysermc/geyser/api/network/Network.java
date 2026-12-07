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

import org.geysermc.geyser.api.connection.GeyserConnection;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;

import java.util.List;
import java.util.Set;

/**
 * Represents the network handler responsible for handling network operations
 * for a {@link GeyserConnection}.
 *
 * @since 2.12.1
 */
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
     * Gets the pipeline tags of the handlers registered on a channel, in the order the
     * handlers were placed. Handlers without a tag are left out.
     * <p>
     * Useful to check whether another extension registered a handler before anchoring
     * to it, and to debug the handler order of a channel.
     *
     * @param channel the channel to get the handler tags of
     * @return the tags, or an empty list if the channel has no tagged handlers
     */
    List<String> handlerTags(NetworkChannel channel);

    /**
     * Sends a message to this connection on a plugin message channel or {@link RawPacketChannel}.
     * <p>
     * Where the message goes depends on the channel and direction:
     * <ul>
     *     <li>Plugin message channels only send {@link MessageDirection#SERVERBOUND SERVERBOUND}, to the Java server.</li>
     *     <li>Raw packets go where the packets of {@link #send(PacketChannel, Object, MessageDirection, MessageFlag...)} go.</li>
     * </ul>
     * Sent messages skip the handlers of this connection. This method can be called from any thread.
     *
     * @param channel the channel to send the message on
     * @param message the message to send
     * @param direction the direction of the message (clientbound or serverbound)
     * @param flags the message flags to use when sending the message
     * @throws NetworkDispatchException if the message cannot be sent, such as a plugin message sent clientbound,
     *         or a Java message before the Java connection exists
     */
    <T extends MessageBuffer> void send(NetworkChannel channel, Message<T> message, MessageDirection direction, MessageFlag... flags);

    /**
     * Sends a packet to this connection on a {@link PacketChannel}.
     * <p>
     * Where the packet goes depends on its edition and direction:
     * <ul>
     *     <li>Bedrock packets sent {@link MessageDirection#CLIENTBOUND CLIENTBOUND} go to the Bedrock client;
     *     sent {@link MessageDirection#SERVERBOUND SERVERBOUND}, Geyser handles them as if the client had sent them.</li>
     *     <li>Java packets sent {@link MessageDirection#SERVERBOUND SERVERBOUND} go to the Java server;
     *     sent {@link MessageDirection#CLIENTBOUND CLIENTBOUND}, Geyser handles them as if the server had sent them.</li>
     * </ul>
     * Sent packets skip the handlers of this connection. This method can be called from any thread.
     *
     * @param channel the channel to send the packet on
     * @param packet the packet to send
     * @param direction the direction of the packet (clientbound or serverbound)
     * @param flags the message flags to use when sending the packet
     * @param <P> the packet type
     * @throws NetworkDispatchException if the packet cannot be sent, such as a packet that doesn't
     *         exist in this client's protocol version, or a Java packet before the Java connection exists
     */
    <P> void send(PacketChannel<P> channel, P packet, MessageDirection direction, MessageFlag... flags);
}
