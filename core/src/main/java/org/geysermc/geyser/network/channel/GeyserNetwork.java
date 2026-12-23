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

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.channel.EventLoop;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.geysermc.erosion.Constants;
import org.geysermc.floodgate.pluginmessage.PluginMessageChannels;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.AuthType;
import org.geysermc.geyser.api.network.JavaState;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.MessageFlag;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.event.type.SessionDefineNetworkChannelsEventImpl;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.bedrock.GeyserBedrockPeer;
import org.geysermc.geyser.network.bedrock.UpstreamPacketHandler;
import org.geysermc.geyser.session.DownstreamSession;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.GeyserSessionAdapter;
import org.geysermc.geyser.translator.protocol.java.JavaCustomPayloadTranslator;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.cookie.serverbound.ServerboundCookieResponsePacket;
import org.geysermc.mcprotocollib.protocol.packet.login.serverbound.ServerboundCustomQueryAnswerPacket;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Where all packets of a player pass the handlers of extensions, in both directions and on both sides of Geyser:
 * <pre>{@code
 *                 --- fromClient --->        ---- toServer ---->
 * Bedrock client                      Geyser                     Java server
 *                 <---- toClient ----        <--- fromServer ---
 * }</pre>
 * They get here from {@link GeyserBedrockPeer}, {@link GeyserSessionAdapter#packetReceived} and
 * {@link GeyserSession#sendDownstreamPacket}.
 * <p>
 * Packets that extensions send take the same ways, but skip the handlers up to the last one of the {@code sender}. That
 * is the ID of the extension, or null for packets that come from the client, the server or Geyser.
 */
public final class GeyserNetwork implements Network {
    /**
     * The plugin channels that Geyser itself uses if the server has Floodgate, see {@link JavaCustomPayloadTranslator}.
     */
    private static final Set<String> FLOODGATE_CHANNELS = Set.of(Constants.PLUGIN_MESSAGE,
        PluginMessageChannels.SKIN, PluginMessageChannels.FORM, PluginMessageChannels.TRANSFER, PluginMessageChannels.PACKET);

    private final GeyserSession session;
    private final GeyserBedrockPeer client;
    private final BedrockPacketFormat bedrockFormat;
    private final JavaPacketFormat javaFormat;
    private final ExtensionSender extensionSender = new ExtensionSender(this);
    /**
     * Never changes itself, but is replaced when an extension registers something.
     */
    private volatile Pipelines pipelines = Pipelines.EMPTY;

    public GeyserNetwork(GeyserSession session, GeyserBedrockPeer client) {
        this.session = session;
        this.client = client;
        this.bedrockFormat = new BedrockPacketFormat(client.getChannel().pipeline().get(BedrockPacketCodec.class));
        this.javaFormat = new JavaPacketFormat(session);
    }

    // The ways of a packet

    /**
     * Handles a packet from the Bedrock client. To be called on the client's network thread.
     *
     * @param body the bytes of the packet, only needed until this returns
     */
    public void fromClient(BedrockPacket packet, ByteBuf body) {
        fromClient(new PacketInTransit<>(bedrockFormat, packet, MessageDirection.SERVERBOUND, body), null);
    }

    void fromClient(BedrockPacket packet, String sender) {
        fromClient(new PacketInTransit<>(bedrockFormat, packet, MessageDirection.SERVERBOUND), sender);
    }

    private void fromClient(PacketInTransit<BedrockPacket> packet, @Nullable String sender) {
        BedrockPacket passed = passHandlers(packet, sender);
        if (passed == null) {
            return;
        }

        try {
            client.handle(passed);
        } catch (Throwable error) {
            endConnection(client.getChannel(), error);
        }
    }

    /**
     * Sends a packet to the Bedrock client with the next batch.
     */
    public void toClient(BedrockPacket packet) {
        toClient(packet, null);
    }

    void toClient(BedrockPacket packet, @Nullable String sender) {
        BedrockPacket passed = passHandlers(new PacketInTransit<>(bedrockFormat, packet, MessageDirection.CLIENTBOUND), sender);
        if (passed != null) {
            client.write(passed);
        }
    }

    /**
     * Sends packets to the Bedrock client in a batch of their own.
     */
    public void toClientImmediately(BedrockPacket[] packets) {
        toClientImmediately(packets, null);
    }

    void toClientImmediately(BedrockPacket[] packets, @Nullable String sender) {
        BedrockPacket[] passed = Arrays.stream(packets)
            .map(packet -> passHandlers(new PacketInTransit<>(bedrockFormat, packet, MessageDirection.CLIENTBOUND), sender))
            .filter(Objects::nonNull)
            .toArray(BedrockPacket[]::new);
        client.writeImmediately(passed);
    }

    /**
     * Handles a packet from the Java server. To be called on the thread that MCProtocolLib handles it on.
     */
    public void fromServer(GeyserSessionAdapter server, Packet packet) {
        fromServer(server, packet, null);
    }

    void fromServer(Packet packet, String sender) {
        GeyserSessionAdapter server = session.getDownstreamAdapter();
        if (server == null) {
            logger().debug("Tried to handle " + packet.getClass().getSimpleName() + " without a connection to the Java server");
            return;
        }

        try {
            fromServer(server, packet, sender);
        } catch (Throwable error) {
            // For packets that really come from the server, MCProtocolLib does this
            endConnection(session.getDownstream().getSession().getChannel(), error);
        }
    }

    private void fromServer(GeyserSessionAdapter server, Packet packet, @Nullable String sender) {
        boolean skipsAll = packet instanceof ClientboundCustomPayloadPacket message && hasLaterHandler(sender, pluginMessageOf(message));
        Packet passed = skipsAll ? packet : passHandlers(new PacketInTransit<>(javaFormat, packet, MessageDirection.CLIENTBOUND), sender);
        if (passed != null) {
            server.handle(passed);
            if (passed instanceof ClientboundCustomPayloadPacket message && !isForGeyser(message)) {
                runOnSessionThread(() -> passHandlers(pluginMessageOf(message), sender));
            }
        }
    }

    private static PluginMessageInTransit pluginMessageOf(ClientboundCustomPayloadPacket packet) {
        PluginChannel channel = new PluginChannel(new IdentifierImpl(packet.getChannel()), byte[].class);
        return new PluginMessageInTransit(channel, packet.getData(), MessageDirection.CLIENTBOUND);
    }

    private boolean isForGeyser(ClientboundCustomPayloadPacket packet) {
        return session.getGeyser().config().java().authType() == AuthType.FLOODGATE && FLOODGATE_CHANNELS.contains(packet.getChannel().asString());
    }

    /**
     * Sends a packet to the Java server, unless there is no connection that can take it.
     */
    public void toServer(Packet packet) {
        toServer(packet, null);
    }

    void toServer(Packet packet, @Nullable String sender) {
        DownstreamSession server = session.getDownstream();
        if (!isConnected(server)) {
            logger().debug("Tried to send " + packet.getClass().getSimpleName() + " without a connection to the Java server");
            return;
        }

        runOn(server.getSession().getChannel().eventLoop(), () -> {
            if (!isSendable(packet, server)) {
                logger().debug("Tried to send downstream packet " + packet.getClass().getSimpleName() + " before connected to the server");
                return;
            }

            Packet passed = passHandlers(new PacketInTransit<>(javaFormat, packet, MessageDirection.SERVERBOUND), sender);
            if (passed != null) {
                server.sendPacket(passed);
            }
        });
    }

    private boolean isConnected(@Nullable DownstreamSession server) {
        return !session.isClosed() && server != null && !server.isClosed();
    }

    private boolean isSendable(Packet packet, DownstreamSession server) {
        ProtocolState state = server.getSession().getPacketProtocol().getOutboundState();
        return isConnected(server) && (state == ProtocolState.GAME || state == ProtocolState.CONFIGURATION
            || packet instanceof ServerboundCustomQueryAnswerPacket || packet instanceof ServerboundCookieResponsePacket);
    }

    /**
     * Sends a plugin message to the Java server. To be called on the session's thread.
     */
    void pluginMessageToServer(PluginChannel channel, byte[] data, String sender) {
        Key key = MinecraftKey.identifierToKey(channel.identifier());
        ServerboundCustomPayloadPacket packet = new ServerboundCustomPayloadPacket(key, data);
        boolean skipsAll = !isConnected(session.getDownstream()) // Then it isn't sent
            || hasLaterHandler(sender, new PacketInTransit<>(javaFormat, packet, MessageDirection.SERVERBOUND));
        byte[] passed = skipsAll ? data : passHandlers(new PluginMessageInTransit(channel, data, MessageDirection.SERVERBOUND), sender);
        if (passed != null) {
            toServer(new ServerboundCustomPayloadPacket(key, passed), sender);
        }
    }

    /**
     * A plugin message passes handlers twice: the ones of its channel, and the ones of the packet it is in. If the sender
     * has one among those that come second, it skips all that come first.
     */
    private boolean hasLaterHandler(@Nullable String sender, InTransit<?> second) {
        return second.handlers(pipelines).stream().anyMatch(handler -> handler.owner().equals(sender));
    }

    /**
     * @return the packet or plugin message to go on with, or null if a handler stopped it
     */
    private <C> @Nullable C passHandlers(InTransit<C> inTransit, @Nullable String sender) {
        if (pipelines.isEmpty()) {
            return inTransit.content();
        }

        try {
            return new HandlerRun(pipelines, this::isClosed, logger()).run(inTransit, sender);
        } catch (Throwable error) {
            // Failures of handlers don't get here, only a packet that Geyser can't encode for them
            endConnection(client.getChannel(), error);
            return null;
        }
    }

    PacketFormat<?> formatOf(GeyserRawPacketChannel channel) {
        return channel.isJava() ? javaFormat : bedrockFormat;
    }

    private boolean isClosed() {
        return session.isClosed() || !client.getChannel().isOpen();
    }

    /**
     * Kicks the player with this error, like for any other error on the network thread of the connection.
     */
    private static void endConnection(Channel connection, Throwable error) {
        connection.pipeline().fireExceptionCaught(error);
    }

    private GeyserLogger logger() {
        return session.getGeyser().getLogger();
    }

    // Threads

    void runOnClientThread(Runnable task) {
        runOn(client.getChannel().eventLoop(), task);
    }

    void runOnSessionThread(Runnable task) {
        session.ensureInEventLoop(task);
    }

    private static void runOn(EventLoop thread, Runnable task) {
        if (thread.inEventLoop()) {
            task.run();
        } else {
            thread.execute(task);
        }
    }

    // Registration

    /**
     * Lets extensions register channels.
     */
    public void defineChannels(SessionDefineNetworkChannelsEvent.State state) {
        session.getGeyser().eventBus().fire(new SessionDefineNetworkChannelsEventImpl(session, state));
        if (state == SessionDefineNetworkChannelsEvent.State.LOGGED_IN) {
            // This was the last chance to register what an anchor points at
            pipelines.logUnusedAnchors(logger());
        }
    }

    /**
     * Adds what the builder makes. Synchronised, as extensions can register on any thread.
     */
    synchronized <M extends Message<? extends MessageBuffer>> ChannelRegistration<M> register(RegistrationBuilder<M> builder) {
        ChannelRegistration<M> registration = builder.build(pipelines);
        pipelines = pipelines.with(registration);
        return registration;
    }

    Pipelines pipelines() {
        return pipelines;
    }

    /**
     * Tells the Java server on which channels extensions expect plugin messages, as plugins only send those.
     */
    public void announcePluginChannels() {
        String identifiers = registeredChannels().stream()
            .filter(channel -> !channel.isPacket())
            .map(channel -> channel.identifier().toString())
            .collect(Collectors.joining("\0"));
        if (!identifiers.isEmpty()) {
            toServer(new ServerboundCustomPayloadPacket(MinecraftKey.key("register"), identifiers.getBytes(StandardCharsets.UTF_8)));
        }
    }

    /**
     * Whether an extension handles exactly this kind of packet from the client, even if Geyser has no use for it.
     * Extensions have no say before the client has logged in, as they could weaken the checks for unknown players.
     */
    public boolean isWantedFromClient(BedrockPacket packet) {
        boolean loggedIn = session.getUpstream().getSession().getPacketHandler() instanceof UpstreamPacketHandler;
        return loggedIn && pipelines.handlers(bedrockFormat.typeOf(packet, MessageDirection.SERVERBOUND)).stream()
            .map(ChannelRegistration::channel)
            .anyMatch(channel -> channel instanceof GeyserRawPacketChannel || channel.messageType() == packet.getClass());
    }

    // The API for extensions

    @Override
    public JavaState javaState() {
        return javaFormat;
    }

    @Override
    public Set<NetworkChannel> registeredChannels() {
        return pipelines.channels();
    }

    @Override
    public <T extends MessageBuffer> void send(NetworkChannel channel, Message<T> message, MessageDirection direction, MessageFlag... flags) {
        extensionSender.sendMessage((GeyserChannel) channel, message, direction, flags);
    }

    @Override
    public void sendPacket(Extension sender, Object packet, MessageDirection direction, MessageFlag... flags) {
        extensionSender.sendPacket(sender.description().id(), packet, direction, flags);
    }
}
