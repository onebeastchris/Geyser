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

import lombok.RequiredArgsConstructor;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.MessageFlag;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.PacketFlag;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;
import org.geysermc.mcprotocollib.network.packet.Packet;

import java.util.Arrays;

@RequiredArgsConstructor
final class ExtensionSender {
    private final GeyserNetwork network;

    void sendPacket(String sender, Object packet, MessageDirection direction, MessageFlag... flags) {
        boolean clientbound = direction == MessageDirection.CLIENTBOUND;
        if (packet instanceof BedrockPacket bedrockPacket) {
            if (!clientbound) {
                network.runOnClientThread(() -> network.fromClient(bedrockPacket, sender));
            } else if (!network.clientKnows(bedrockPacket)) {
                throw new NetworkDispatchException(sender, "The version of the client has no " + bedrockPacket.getClass().getSimpleName());
            } else if (Arrays.asList(flags).contains(PacketFlag.IMMEDIATE)) {
                network.toClientImmediately(new BedrockPacket[] {bedrockPacket}, sender);
            } else {
                network.toClient(bedrockPacket, sender);
            }
        } else if (packet instanceof Packet javaPacket) {
            if (clientbound) {
                network.runOnSessionThread(() -> network.fromServer(javaPacket, sender));
            } else {
                network.toServer(javaPacket, sender);
            }
        } else {
            throw new IllegalArgumentException("Neither a Bedrock nor a Java packet: " + packet);
        }
    }

    void sendMessage(GeyserChannel channel, Message<?> message, MessageDirection direction, MessageFlag... flags) {
        if (channel instanceof PluginChannel pluginChannel) {
            sendPluginMessage(pluginChannel, message, direction);
        } else {
            sendPacket(channel.extensionId(), packetOf(message, channel, direction), direction, flags);
        }
    }

    private Object packetOf(Message<?> message, GeyserChannel channel, MessageDirection direction) {
        if (message instanceof Message.PacketWrapped<?, ?> wrapped) {
            if (channel instanceof TypedPacketChannel && !channel.messageType().isInstance(wrapped.packet())) {
                throw new IllegalArgumentException("Channel '" + channel.identifier() + "' isn't for a " + wrapped.packet().getClass().getSimpleName());
            }
            return wrapped.packet();
        }
        if (!(channel instanceof GeyserRawPacketChannel rawChannel)) {
            throw new IllegalArgumentException("Bytes can only be sent on raw packet channels, not on '" + channel.identifier() + "'");
        }

        byte[] body = encode(message, rawChannel.defaultCodec(), channel, channel.extensionId());
        return network.formatOf(rawChannel).decode(rawChannel, body, direction);
    }

    private void sendPluginMessage(PluginChannel channel, Message<?> message, MessageDirection direction) {
        if (message instanceof Message.Packet) {
            throw new IllegalArgumentException("Packets can't be sent on plugin channel '" + channel.identifier() + "'");
        }
        if (direction == MessageDirection.CLIENTBOUND) {
            throw new IllegalArgumentException("Plugin messages can only be sent to the Java server, Bedrock clients don't know them");
        }

        ChannelRegistration<?> registration = network.registrations().registrationFor(channel, message);
        if (registration == null) {
            throw new IllegalArgumentException("Nothing registered on channel '" + channel.identifier() + "' has the message type " + message.getClass().getName()
                + ". Define and register the channel first, which also works without a handler");
        }

        String sender = channel.extensionId();
        if (sender == null) {
            // Several extensions can register the same channel of a plugin
            sender = message.getClass().getClassLoader() instanceof GeyserExtensionClassLoader loader ? loader.extensionId() : registration.owner();
        }
        byte[] data = encode(message, registration.format().codec(), channel, sender);
        network.pluginMessageToServer(channel, data, sender);
    }

    private static byte[] encode(Message<?> message, MessageCodec<?> codec, GeyserChannel channel, String sender) {
        try {
            return MessageFormat.encode(codec, message);
        } catch (Throwable error) {
            throw new NetworkDispatchException(sender, "Failed to encode a message for channel '" + channel.identifier() + "'", error);
        }
    }
}
