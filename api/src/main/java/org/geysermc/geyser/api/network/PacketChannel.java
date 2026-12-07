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

/**
 * A channel for the packets of one packet class, of either Minecraft edition.
 * <p>
 * Handlers registered with
 * {@link org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent#packet(PacketChannel)}
 * receive the packet objects themselves, and {@link Network#send(PacketChannel, Object, MessageDirection, MessageFlag...)}
 * sends them. A channel also matches subclasses of its packet class.
 * <pre>
 * {@code
 *     PacketChannel<AnimatePacket> animate = PacketChannel.bedrock(this, AnimatePacket.class);
 *
 *     event.packet(animate)
 *          .clientbound(packet -> {
 *              packet.setRowingTime(1f);
 *              return packet;
 *          })
 *          .register();
 * }
 * </pre>
 * Packet classes come from the protocol libraries Geyser uses, so extensions must use
 * Geyser's copies rather than shading their own; classes from another copy never match.
 * A Bedrock packet's ID and format are looked up in the client's protocol version, so a
 * packet class works across all Bedrock versions that have it. Registering a Bedrock packet
 * class also enables it if Geyser otherwise rejects or ignores it, such as
 * {@code NpcRequestPacket} or {@code ScriptMessagePacket}. Geyser's protocol libraries are
 * not part of this API, so their packet classes can change between Geyser versions.
 * <p>
 * For packets without a packet class, such as custom Bedrock packet IDs, use a {@link RawPacketChannel}.
 *
 * @param <P> the packet type
 * @since 2.12.1
 */
public interface PacketChannel<P> extends NetworkChannel {

    /**
     * Checks whether this channel carries Java Edition packets, rather than Bedrock Edition packets.
     *
     * @return true for Java packets, false for Bedrock packets
     */
    boolean isJava();

    /**
     * Creates a channel for a Bedrock packet class from Cloudburst Protocol,
     * a subclass of {@code org.cloudburstmc.protocol.bedrock.packet.BedrockPacket}.
     *
     * @param extension the extension creating the channel
     * @param packetType the packet class this channel handles
     * @param <P> the packet type
     * @return a new Bedrock packet channel
     * @throws IllegalArgumentException if the class is not a Bedrock packet class
     */
    @SuppressWarnings("unchecked")
    static <P> PacketChannel<P> bedrock(Extension extension, Class<P> packetType) {
        return GeyserApi.api().provider(PacketChannel.class, extension, "bedrock", packetType);
    }

    /**
     * Creates a channel for a Java packet class from MCProtocolLib,
     * a subclass of {@code org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket}.
     *
     * @param extension the extension creating the channel
     * @param packetType the packet class this channel handles
     * @param <P> the packet type
     * @return a new Java packet channel
     * @throws IllegalArgumentException if the class is not a Java packet class
     */
    @SuppressWarnings("unchecked")
    static <P> PacketChannel<P> java(Extension extension, Class<P> packetType) {
        return GeyserApi.api().provider(PacketChannel.class, extension, "java", packetType);
    }
}
