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

import org.checkerframework.checker.index.qual.NonNegative;
import org.geysermc.geyser.api.GeyserApi;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;

/**
 * A channel for a packet ID whose payload is read and written by a {@link Message}.
 * <p>
 * Use this for packets without a packet class, such as custom Bedrock packet IDs. For
 * packets that have one, a {@link PacketChannel} is simpler and doesn't depend on packet IDs.
 * <p>
 * The message type decides the edition: it implements {@link Message.BedrockPacket} or
 * {@link Message.JavaPacket}. Bedrock payloads are encoded little-endian, Java payloads big-endian.
 * <pre>
 * {@code
 *     public record Ping(long time) implements Message.BedrockPacket {
 *         public Ping(MessageBuffer buffer) {
 *             this(buffer.read(DataType.LONG));
 *         }
 *
 *         @Override
 *         public void encode(MessageBuffer buffer) {
 *             buffer.write(DataType.LONG, this.time);
 *         }
 *     }
 *
 *     RawPacketChannel<Ping> ping = RawPacketChannel.of(this, 1000, Ping.class);
 *     event.define(ping, Ping::new).serverbound(message -> MessageHandler.State.UNHANDLED).register();
 * }
 * </pre>
 * Bedrock raw channels work for any packet ID, including IDs the client's protocol
 * version doesn't define: such packets are sent and received as raw bytes. The
 * message's wire format is the extension's responsibility.
 * <p>
 * Java packet IDs change between Minecraft versions and differ per protocol state,
 * so raw Java channels must set a {@link ProtocolState} and break when the server's
 * version changes. Prefer {@link PacketChannel#java} where possible.
 * <p>
 * For packets the client's protocol does define, Geyser encodes the packet object it decoded or
 * built, so the bytes are those of Geyser's packet object rather than the original ones.
 * Registering a serverbound handler also makes Geyser accept that packet ID if it otherwise
 * rejects or ignores it.
 * <p>
 * A raw channel decodes and, when a handler returns
 * {@link org.geysermc.geyser.api.network.message.MessageHandler.State#MODIFIED MODIFIED},
 * re-encodes every matching packet, so avoid it for frequent packets.
 *
 * @param <M> the message type
 * @since 2.12.1
 */
public interface RawPacketChannel<M extends Message<MessageBuffer>> extends NetworkChannel {

    /**
     * Gets the packet ID associated with this channel.
     *
     * @return the packet ID
     */
    @NonNegative
    int packetId();

    /**
     * Checks whether this channel carries Java Edition packets, rather than Bedrock Edition packets.
     *
     * @return true for Java packets, false for Bedrock packets
     */
    boolean isJava();

    /**
     * Creates a raw packet channel for the given packet ID. The message type decides the edition.
     *
     * @param extension the extension creating the channel
     * @param packetId the packet ID
     * @param messageType the message type, which implements {@link Message.BedrockPacket} or {@link Message.JavaPacket}
     * @param <M> the message type
     * @return a new raw packet channel
     * @throws IllegalArgumentException if the message type implements neither or both of them
     */
    @SuppressWarnings("unchecked")
    static <M extends Message<MessageBuffer>> RawPacketChannel<M> of(Extension extension, @NonNegative int packetId, Class<M> messageType) {
        return GeyserApi.api().provider(RawPacketChannel.class, extension, packetId, messageType);
    }
}
