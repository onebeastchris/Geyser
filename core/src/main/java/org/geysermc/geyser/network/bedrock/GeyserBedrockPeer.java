/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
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

import io.netty.channel.Channel;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.BedrockSession;
import org.cloudburstmc.protocol.bedrock.BedrockSessionFactory;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer;
import org.cloudburstmc.protocol.bedrock.codec.PacketSerializeException;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

import java.net.SocketAddress;

public class GeyserBedrockPeer extends BedrockPeer {
    private SocketAddress proxiedAddress;

    public GeyserBedrockPeer(Channel channel, BedrockSessionFactory sessionFactory) {
        super(channel, sessionFactory);
    }

    @Override
    @SuppressWarnings("unchecked")
    protected void onBedrockPacket(BedrockPacketWrapper wrapper) {
        BedrockPacketDefinition<?> definition = this.getCodec().getPacketDefinition(wrapper.getPacketId());
        if (definition != null && definition.getSerializer() instanceof CodecProcessor.ClientDecoder<?> decoder) {
            // Before super, as rejected packets must not open a sub-client session or reach the login sequence
            this.decode(wrapper, (CodecProcessor.ClientDecoder<BedrockPacket>) decoder);
        }
        super.onBedrockPacket(wrapper);
    }

    private void decode(BedrockPacketWrapper wrapper, CodecProcessor.ClientDecoder<BedrockPacket> decoder) {
        BedrockPacket packet = wrapper.getPacket();
        BedrockSession session = this.sessions.get(wrapper.getTargetSubClientId());
        // Only installed after login, so extensions can't widen what is accepted before it
        boolean handled = session != null && session.getPacketHandler() instanceof UpstreamPacketHandler handler
            && handler.session.getNetwork().hasServerboundHandler(packet, wrapper.getPacketId());
        BedrockPacketSerializer<BedrockPacket> serializer = handled ? decoder.original() : decoder.fromClient();
        try {
            serializer.deserialize(wrapper.getPacketBuffer().slice().skipBytes(wrapper.getHeaderLength()), this.getCodecHelper(), packet);
        } catch (Exception e) {
            throw new PacketSerializeException("Error whilst deserializing " + packet, e);
        }
    }

    public SocketAddress getRealAddress() {
        SocketAddress proxied = this.proxiedAddress;
        return proxied == null ? this.getSocketAddress() : proxied;
    }

    public void setProxiedAddress(SocketAddress proxiedAddress) {
        this.proxiedAddress = proxiedAddress;
    }
}
