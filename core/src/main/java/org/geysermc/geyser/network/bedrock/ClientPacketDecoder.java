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

package org.geysermc.geyser.network.bedrock;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToMessageDecoder;
import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.network.channel.GeyserNetwork;

import java.util.List;

/**
 * Reads the packets of a Bedrock client. Those that {@link CodecProcessor} restricts are only read in full if an
 * extension wants them. Comes before the {@link BedrockPacketCodec}, which reads and writes every packet in full, and so
 * only has the packets to the client left to do.
 */
@RequiredArgsConstructor
public final class ClientPacketDecoder extends MessageToMessageDecoder<ByteBuf> {
    public static final String NAME = "geyser-client-packet-decoder";

    private final BedrockPacketCodec packetCodec;
    private final GeyserBedrockPeer client;

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf buffer, List<Object> out) {
        BedrockPacketWrapper wrapper = BedrockPacketWrapper.create();
        packetCodec.decodeHeader(buffer, wrapper);
        ByteBuf body = buffer.slice();
        BedrockCodec codec = codecFor(wrapper.getPacketId());
        BedrockPacket packet = codec.tryDecode(packetCodec.getHelper(), buffer, wrapper.getPacketId(), PacketRecipient.SERVER);
        if (packet instanceof UnknownPacket unknown) {
            copyPayload(unknown);
        }
        wrapper.setPacket(packet);
        wrapper.setPacketBuffer(body.retain());
        out.add(wrapper);
    }

    /**
     * Extensions can keep a packet, but the buffer in this one would be released once Geyser has handled it.
     */
    private static void copyPayload(UnknownPacket packet) {
        ByteBuf payload = packet.getPayload();
        packet.setPayload(Unpooled.unreleasableBuffer(Unpooled.copiedBuffer(payload)));
        payload.release();
    }

    private BedrockCodec codecFor(int packetId) {
        BedrockCodec full = packetCodec.getCodec();
        BedrockCodec restricted = CodecProcessor.restrictedCodec(full);
        BedrockPacketDefinition<?> definition = full.getPacketDefinition(packetId);
        boolean isRestricted = definition != restricted.getPacketDefinition(packetId);
        return isRestricted && isWanted(definition.getFactory().get()) ? full : restricted;
    }

    private boolean isWanted(BedrockPacket packet) {
        GeyserNetwork network = client.getNetwork();
        return network != null && network.isWantedFromClient(packet);
    }
}
