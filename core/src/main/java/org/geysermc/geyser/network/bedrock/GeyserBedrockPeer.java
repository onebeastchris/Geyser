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
import io.netty.channel.ChannelHandlerContext;
import lombok.Getter;
import lombok.Setter;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.BedrockSessionFactory;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.network.channel.GeyserNetwork;

import java.net.SocketAddress;

/**
 * The connection to a Bedrock client. Takes all packets through the {@link GeyserNetwork}, which gives back the ones to
 * {@link #handle}, {@link #write} or {@link #writeImmediately}.
 */
public class GeyserBedrockPeer extends BedrockPeer {
    /**
     * Geyser doesn't support split screen, so there is only one client per connection.
     */
    private static final int CLIENT_ID = 0;

    private SocketAddress proxiedAddress;
    /**
     * Null until the session is created, or if that failed.
     */
    @Getter
    @Setter
    private @Nullable GeyserNetwork network;

    public GeyserBedrockPeer(Channel channel, BedrockSessionFactory sessionFactory) {
        super(channel, sessionFactory);
    }

    public SocketAddress getRealAddress() {
        SocketAddress proxied = this.proxiedAddress;
        return proxied == null ? this.getSocketAddress() : proxied;
    }

    public void setProxiedAddress(SocketAddress proxiedAddress) {
        this.proxiedAddress = proxiedAddress;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        super.channelActive(ctx); // Creates the session
        if (network != null) {
            network.defineChannels(SessionDefineNetworkChannelsEvent.State.CREATED);
        }
    }

    @Override
    protected void onBedrockPacket(BedrockPacketWrapper wrapper) {
        if (network != null && wrapper.getTargetSubClientId() == CLIENT_ID) {
            network.fromClient(wrapper.getPacket(), wrapper.getPacketBuffer());
        }
    }

    /**
     * Has Geyser handle a packet from the client.
     */
    public void handle(BedrockPacket packet) {
        if (isConnected()) {
            // The wrapper isn't released, as that would release the packet, which belongs to the caller
            super.onBedrockPacket(BedrockPacketWrapper.create(0, CLIENT_ID, CLIENT_ID, packet, null));
        }
    }

    @Override
    public void sendPacket(int senderClientId, int targetClientId, BedrockPacket packet) {
        if (network == null) {
            write(packet);
        } else {
            network.toClient(packet);
        }
    }

    @Override
    public void sendPacketImmediately(int senderClientId, int targetClientId, BedrockPacket packet) {
        sendPacketsImmediately(senderClientId, targetClientId, packet);
    }

    @Override
    public void sendPacketsImmediately(int senderClientId, int targetClientId, BedrockPacket... packets) {
        if (network == null) {
            writeImmediately(packets);
        } else {
            network.toClientImmediately(packets);
        }
    }

    /**
     * Writes a packet to the client with the next batch.
     */
    public void write(BedrockPacket packet) {
        super.sendPacket(CLIENT_ID, CLIENT_ID, packet);
    }

    /**
     * Writes packets to the client in a batch of their own.
     */
    public void writeImmediately(BedrockPacket... packets) {
        if (packets.length == 1) {
            super.sendPacketImmediately(CLIENT_ID, CLIENT_ID, packets[0]); // In one step, so the next batch can't get in between
        } else {
            super.sendPacketsImmediately(CLIENT_ID, CLIENT_ID, packets);
        }
    }
}
