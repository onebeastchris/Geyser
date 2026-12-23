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

package org.geysermc.geyser.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.EventLoop;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.codec.PacketSerializeException;
import org.cloudburstmc.protocol.bedrock.data.PacketRecipient;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.JavaState;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.MessageFlag;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkApiException;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.PacketFlag;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.network.message.BedrockPacketMessage;
import org.geysermc.geyser.network.message.ByteBufCodec;
import org.geysermc.geyser.network.message.ByteBufMessageBuffer;
import org.geysermc.geyser.network.message.JavaPacketMessage;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.DownstreamSession;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.VisibleForTesting;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

public class GeyserNetwork implements Network {
    private final GeyserSession session;
    private final GeyserJavaState javaState;

    // Registered from several threads (transport, auth, tick loop) and read on every packet
    private final Map<NetworkChannel, List<MessageDefinition<?, ?>>> definitions = new ConcurrentHashMap<>();
    private final List<PacketChannelImpl> packetChannels = new CopyOnWriteArrayList<>();
    // The packet channels that can match each packet class, in registration order
    private volatile Map<Class<?>, PacketChannelImpl[]> channelIndex = new ConcurrentHashMap<>();
    private final Map<String, NetworkChannel> pluginChannels = new ConcurrentHashMap<>();
    private final Map<NetworkChannel, List<MessageDefinition<?, ?>>> clientboundOrder = new ConcurrentHashMap<>();
    private final Map<NetworkChannel, List<MessageDefinition<?, ?>>> serverboundOrder = new ConcurrentHashMap<>();
    private final Set<String> reportedAnchors = ConcurrentHashMap.newKeySet();
    private final Set<String> reportedFailures = ConcurrentHashMap.newKeySet();

    // The packet Network#send is passing to Geyser on this thread, and the extension that sent it
    private static final ThreadLocal<Sending> SENDING = new ThreadLocal<>();

    public GeyserNetwork(GeyserSession session) {
        this.session = session;
        this.javaState = new GeyserJavaState(session);
    }

    public void defineNetworkChannels(SessionDefineNetworkChannelsEvent.@NonNull State state) {
        SessionDefineNetworkChannelsEvent event = new SessionDefineNetworkChannelsEvent(session, state) {

            @Override
            public <M extends Message<MessageBuffer>> Builder.@NonNull Initial<M> define(@NonNull NetworkChannel channel, @NonNull MessageFactory<MessageBuffer, M> messageFactory) {
                return new NetworkDefinitionBuilder<>(registration -> onRegister(channel, defaultCodec(channel), messageFactory, registration));
            }

            @Override
            public <P> Builder.@NonNull Initial<Message.PacketWrapped<MessageBuffer, P>> define(@NonNull PacketChannel<P> channel) {
                return this.define(channel, buffer -> {
                    throw new IllegalStateException("Typed packet channels are not decoded from bytes");
                });
            }

            @Override
            public <T extends MessageBuffer, M extends Message<T>> Builder.@NonNull Initial<M> define(@NonNull NetworkChannel channel, @NonNull MessageCodec<T> codec, @NonNull MessageFactory<T, M> messageFactory) {
                return new NetworkDefinitionBuilder<>(registration -> onRegister(channel, codec, messageFactory, registration));
            }
        };

        GeyserImpl.getInstance().getEventBus().fire(event);
    }

    @VisibleForTesting
    <M extends Message<MessageBuffer>> String onRegister(@NonNull NetworkChannel channel, @NonNull MessageFactory<MessageBuffer, M> messageFactory, NetworkDefinitionBuilder.@NonNull RegistrationImpl<M> registration) {
        return this.onRegister(channel, defaultCodec(channel), messageFactory, registration);
    }

    // Bedrock packets are little-endian, Java packets and plugin messages big-endian
    private static MessageCodec<ByteBufMessageBuffer> defaultCodec(@NonNull NetworkChannel channel) {
        return channel instanceof RawPacketChannelImpl raw && !raw.isJava() ? ByteBufCodec.INSTANCE_LE : ByteBufCodec.INSTANCE;
    }

    @SuppressWarnings("unchecked")
    private <T extends MessageBuffer, M extends Message<T>> String onRegister(@NonNull NetworkChannel channel, @NonNull MessageCodec<? extends T> codec,
                                                                              @NonNull MessageFactory<T, M> messageFactory, NetworkDefinitionBuilder.@NonNull RegistrationImpl<M> registration) {
        if (!(channel instanceof BaseNetworkChannel baseChannel)) {
            throw new IllegalArgumentException("Unsupported NetworkChannel implementation: " + channel.getClass().getName() + "; expected BaseNetworkChannel");
        }

        MessageHandler<M> handler;
        int priority;

        NetworkDefinitionBuilder.HandlerEntry<M> bidirectional = registration.handler();
        NetworkDefinitionBuilder.SidedHandlerEntry<M> clientbound = registration.clientbound();
        NetworkDefinitionBuilder.SidedHandlerEntry<M> serverbound = registration.serverbound();

        if (bidirectional != null) {
            handler = bidirectional.handler();
            priority = bidirectional.priority() != null ? bidirectional.priority().value() : 0;
        } else {
            handler = null;

            int cbPriority = clientbound != null && clientbound.priority() != null ? clientbound.priority().value() : Integer.MIN_VALUE;
            int sbPriority = serverbound != null && serverbound.priority() != null ? serverbound.priority().value() : Integer.MIN_VALUE;
            priority = Math.max(cbPriority, sbPriority);

            if (priority == Integer.MIN_VALUE) {
                priority = 0;
            }
        }

        if (channel.isPacket() && handler == null && clientbound == null && serverbound == null) {
            throw new NetworkRegistrationException(sourceOf(channel), "No handler was attached to packet channel '" + channel.identifier()
                    + "' before register() was called. Packets can be sent without registering their channel.");
        }

        // Handlers, or the factory of a send-only channel, are the registering extension's own code
        Object owner = handler != null ? handler : clientbound != null ? clientbound.handler() : serverbound != null ? serverbound.handler() : messageFactory;
        // Packet channels name their extension, which has to match the sender in send and sendPacket
        String source = channel.isPacket() ? sourceOf(channel) : sourceOf(owner, channel);
        String namespace = source != null ? source : "unknown";

        synchronized (this) {
            List<MessageDefinition<?, ?>> existing = this.definitions.getOrDefault(channel, List.of());

            String name;
            if (registration.tag() != null) {
                name = namespace + ":" + registration.tag();
                if (hasName(existing, name)) {
                    throw new NetworkRegistrationException(source, "A handler named '" + name + "' is already registered for channel '"
                            + channel.identifier() + "'. Tags must be unique among your handlers on a pipeline."
                            + " The define event fires once per State, so check state() before registering.");
                }
            } else {
                // Netty-style generated name; lambda class names are meaningless, so those are named after the message type
                Class<?> handlerClass = owner.getClass();
                String base = handlerClass.isHidden() || handlerClass.isSynthetic() || handlerClass.isAnonymousClass()
                        ? baseChannel.messageType().getSimpleName() : handlerClass.getSimpleName();
                int index = 0;
                do {
                    name = namespace + ":" + base + "#" + index++;
                } while (hasName(existing, name));
            }

            MessageDefinition<T, M> definition = new MessageDefinition<>(channel,
                    (MessageCodec<T>) codec,
                    messageFactory,
                    handler,
                    clientbound != null ? clientbound.handler() : null,
                    serverbound != null ? serverbound.handler() : null,
                    priority,
                    clientbound != null && clientbound.priority() != null ? clientbound.priority().value() : null,
                    serverbound != null && serverbound.priority() != null ? serverbound.priority().value() : null,
                    source,
                    name,
                    qualify(registration.beforeTag(), namespace),
                    qualify(registration.afterTag(), namespace)
            );

            this.registerMessage(channel, definition);
            return name;
        }
    }

    private static boolean hasName(List<MessageDefinition<?, ?>> definitions, String name) {
        for (MessageDefinition<?, ?> definition : definitions) {
            if (definition.name().equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable String qualify(@Nullable String anchor, String namespace) {
        if (anchor == null) {
            return null;
        }
        return anchor.contains(":") ? anchor : namespace + ":" + anchor;
    }

    @Override
    public @NonNull JavaState javaState() {
        return this.javaState;
    }

    @Override
    @Nonnull
    public Set<NetworkChannel> registeredChannels() {
        return Set.copyOf(this.definitions.keySet());
    }

    @Override
    public <T extends MessageBuffer> void send(@NonNull NetworkChannel channel, @NonNull Message<T> message, @NonNull MessageDirection direction, @NonNull MessageFlag... flags) {
        if (channel.isPacket() && message instanceof Message.PacketBase<T> packetBase) {
            String sender = sourceOf(channel);
            boolean immediate = Arrays.asList(flags).contains(PacketFlag.IMMEDIATE);
            if (packetBase instanceof BedrockPacketMessage<?> packetMessage) {
                this.sendBedrock(packetMessage.packet(), direction, immediate, sender);
            } else if (packetBase instanceof JavaPacketMessage<?> packetMessage) {
                this.sendJava(packetMessage.packet(), direction, sender);
            } else if (packetBase instanceof Message.Packet packet) {
                if (!(channel instanceof RawPacketChannelImpl packetChannel)) {
                    throw new NetworkRegistrationException(sourceOf(packet, channel),
                            "Message.Packet may only be sent over a RawPacketChannel, but channel '" + channel.identifier()
                                    + "' is a " + channel.getClass().getSimpleName() + ". "
                                    + "Use PacketChannel.bedrock(...)/java(...) with a wrapped packet, or register a RawPacketChannel instead.");
                }
                int packetId = packetChannel.packetId();

                if (packetChannel.isJava()) {
                    if (this.session.getDownstream() == null) {
                        throw new NetworkDispatchException(sender, "Raw Java packet channel '" + channel.identifier()
                                + "' cannot send before the connection to the Java server exists.");
                    }

                    ProtocolState state = this.javaState(direction);
                    if (packetChannel.protocolState() != state) {
                        throw new NetworkDispatchException(sourceOf(channel),
                                "Raw Java packet channel '" + channel.identifier() + "' is for the " + packetChannel.protocolState()
                                        + " protocol state, but the connection is in " + state + " for " + direction.name().toLowerCase(Locale.ROOT) + " packets.");
                    }

                    ByteBufMessageBuffer buffer = ByteBufCodec.INSTANCE.createBuffer();
                    encode(channel, packet, buffer);

                    MinecraftProtocol protocol = this.session.getDownstream().getSession().getPacketProtocol();
                    Packet javaPacket;
                    try {
                        if (direction == MessageDirection.CLIENTBOUND) {
                            javaPacket = protocol.getInboundPacketRegistry().createClientboundPacket(packetId, buffer.buffer());
                        } else {
                            javaPacket = protocol.getOutboundPacketRegistry().createServerboundPacket(packetId, buffer.buffer());
                        }
                    } catch (RuntimeException e) {
                        throw new NetworkDispatchException(sender, "Could not read the message as " + direction.name().toLowerCase(Locale.ROOT)
                                + " Java packet " + packetId + " (channel '" + channel.identifier() + "'). Check the packet ID supplied to"
                                + " RawPacketChannel.java(...) and what encode() writes against the current Java protocol.", e);
                    }

                    this.sendJava(javaPacket, direction, sender);
                } else {
                    ByteBufMessageBuffer buffer = ByteBufCodec.INSTANCE_LE.createBuffer();
                    encode(channel, packet, buffer);
                    this.sendBedrock(this.toBedrockPacket(packetId, buffer, direction), direction, immediate, sender);
                }
            }

            return;
        }

        // TODO: Clientbound plugin messages, for Bedrock proxies in front of Geyser that have their
        //       own plugin messaging (i.e. WaterdogPE)
        if (direction != MessageDirection.SERVERBOUND) {
            throw new IllegalArgumentException("Non-packet network channels only support SERVERBOUND sending (custom payload to the Java server)");
        }

        MessageDefinition<T, Message<T>> definition = this.findMessageDefinition(channel, message);

        T buffer = definition.codec.createBuffer();
        encode(channel, message, buffer);

        Key channelKey = Key.key(channel.identifier().toString());
        byte[] data = buffer.serialize();

        ServerboundCustomPayloadPacket packet = new ServerboundCustomPayloadPacket(channelKey, data);
        this.session.sendDownstreamPacket(packet);
    }

    @Override
    public void sendPacket(@NonNull Extension sender, @NonNull Object packet, @NonNull MessageDirection direction, @NonNull MessageFlag... flags) {
        String source = sender.description().id();
        if (packet instanceof BedrockPacket bedrockPacket) {
            this.sendBedrock(bedrockPacket, direction, Arrays.asList(flags).contains(PacketFlag.IMMEDIATE), source);
        } else if (packet instanceof MinecraftPacket javaPacket) {
            this.sendJava(javaPacket, direction, source);
        } else {
            throw new IllegalArgumentException("Expected a Bedrock (Cloudburst Protocol) or Java (MCProtocolLib) packet, got " + packet.getClass().getName());
        }
    }

    // Decoded where possible, so Geyser and typed channels see the packet too
    private @NonNull BedrockPacket toBedrockPacket(int packetId, @NonNull ByteBufMessageBuffer buffer, @NonNull MessageDirection direction) {
        UnknownPacket unknown = new UnknownPacket();
        unknown.setPacketId(packetId);
        unknown.setPayload(buffer.buffer().duplicate()); // Decoding moves the reader index of the original

        BedrockPacketDefinition<?> definition = this.session.getUpstream().getSession().getCodec().getPacketDefinition(packetId);
        if (definition == null) {
            return unknown;
        }

        BedrockPacketMessage<?> message = new BedrockPacketMessage<>(definition.getFactory().get());
        try {
            message.postProcess(this.session, buffer);
        } catch (PacketSerializeException e) {
            if (direction == MessageDirection.SERVERBOUND) {
                throw e; // Geyser can't handle it, so the sender should know
            }
            return unknown;
        }
        // Bytes the codec doesn't read would be lost on the way to the client
        return direction == MessageDirection.CLIENTBOUND && buffer.length() > 0 ? unknown : message.packet();
    }

    private void sendBedrock(@NonNull BedrockPacket packet, @NonNull MessageDirection direction, boolean immediate, @Nullable String sender) {
        if (direction == MessageDirection.SERVERBOUND) {
            // Handled as if the client sent it, so on the thread that reads the client's packets
            BedrockServerSession upstream = this.session.getUpstream().getSession();
            runOn(upstream.getPeer().getChannel().eventLoop(), () -> this.withSender(packet, direction, sender, () -> upstream.getPacketHandler().handlePacket(packet)));
            return;
        }

        this.withSender(packet, direction, sender, () -> {
            if (immediate) {
                this.session.sendUpstreamPacketImmediately(packet);
            } else {
                this.session.sendUpstreamPacket(packet);
            }
        });
    }

    private void sendJava(@NonNull Packet packet, @NonNull MessageDirection direction, @Nullable String sender) {
        if (direction == MessageDirection.SERVERBOUND) {
            // GeyserSession hops to this event loop itself, but the sender has to be set on the thread that runs the handlers
            DownstreamSession downstream = this.session.getDownstream();
            Channel channel = downstream == null ? null : downstream.getSession().getChannel();
            Runnable send = () -> this.withSender(packet, direction, sender, () -> this.session.sendDownstreamPacket(packet));
            if (channel == null) {
                send.run(); // Not connected yet, which GeyserSession deals with
            } else {
                runOn(channel.eventLoop(), send);
            }
            return;
        }

        // Translated as if the server sent it, so it passes the handlers like a received packet, on the same thread
        runOn(this.session.getTickEventLoop(), () -> this.withSender(packet, direction, sender, () -> {
            MinecraftPacket hooked = this.handleJavaPacket((MinecraftPacket) packet, direction);
            if (hooked != null) {
                Registries.JAVA_PACKET_TRANSLATORS.translate(hooked.getClass(), hooked, this.session, true);
            }
        }));
    }

    // Only packet messages can be replacements so far, see Message.PacketWrapped#replace
    private static @NonNull Object replacementPacket(MessageHandler.@NonNull State state) {
        return ((Message.PacketWrapped<?, ?>) state.replacement()).packet();
    }

    private static void runOn(@NonNull EventLoop eventLoop, @NonNull Runnable task) {
        if (eventLoop.inEventLoop()) {
            task.run();
        } else {
            eventLoop.execute(task);
        }
    }

    private void withSender(@NonNull Object packet, @NonNull MessageDirection direction, @Nullable String sender, @NonNull Runnable send) {
        Sending previous = SENDING.get();
        SENDING.set(new Sending(packet, direction, sender));
        try {
            send.run();
        } finally {
            SENDING.set(previous);
        }
    }

    // Null unless this is the packet being sent: packets Geyser sends as a consequence, which can be the same object
    // echoed back the other way, pass every handler
    private static @Nullable String senderOf(@NonNull Object packet, @NonNull MessageDirection direction) {
        Sending sending = SENDING.get();
        return sending != null && sending.packet() == packet && sending.direction() == direction ? sending.sender() : null;
    }

    private PacketChannelImpl[] channelsFor(@NonNull Object packet) {
        Map<Class<?>, PacketChannelImpl[]> index = this.channelIndex;
        PacketChannelImpl[] channels = index.get(packet.getClass());
        if (channels == null) {
            // Raw channels match by packet ID, which depends on the codec and protocol state, so that is checked per packet
            channels = this.packetChannels.stream()
                    .filter(channel -> channel.isJava() == packet instanceof MinecraftPacket
                            && (channel instanceof RawPacketChannel || channel.messageType().isInstance(packet)))
                    .toArray(PacketChannelImpl[]::new);
            index.put(packet.getClass(), channels);
        }
        return channels;
    }

    /**
     * Where a sent packet enters: the last matching pipeline with a handler of the sender. Always moving on like this
     * is also what stops two extensions that resend each other's packets from looping.
     */
    private int firstChannel(PacketChannelImpl @NonNull [] channels, @NonNull Object packet, @NonNull MessageDirection direction, @NonNull String sender) {
        for (int i = channels.length - 1; i >= 0; i--) {
            if (this.matches(channels[i], packet, direction) && lastHandlerOf(sender, this.ordered(channels[i], direction), direction) != -1) {
                return i;
            }
        }
        return 0;
    }

    // For channels from channelsFor, which leaves only the ID of raw channels to check
    private boolean matches(@NonNull PacketChannelImpl channel, @NonNull Object packet, @NonNull MessageDirection direction) {
        if (!(channel instanceof RawPacketChannelImpl raw)) {
            return true;
        }
        return packet instanceof MinecraftPacket javaPacket
                ? raw.protocolState() == this.javaState(direction) && raw.packetId() == this.packetId(javaPacket, direction)
                : raw.packetId() == this.definition((BedrockPacket) packet).getId();
    }

    private static int lastHandlerOf(@NonNull String source, @NonNull List<MessageDefinition<?, ?>> handlers, @NonNull MessageDirection direction) {
        for (int i = handlers.size() - 1; i >= 0; i--) {
            if (handlers.get(i).handles(direction) && source.equals(handlers.get(i).source())) {
                return i;
            }
        }
        return -1;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private BedrockPacketDefinition<BedrockPacket> definition(@NonNull BedrockPacket packet) {
        if (packet instanceof UnknownPacket unknown) {
            // Not in the codec, but it is its own serializer
            return new BedrockPacketDefinition(unknown.getPacketId(), UnknownPacket::new, unknown, PacketRecipient.BOTH);
        }
        return this.session.getUpstream().getSession().getCodec().getPacketDefinition((Class<BedrockPacket>) packet.getClass());
    }

    private boolean hasHandler(@NonNull PacketChannelImpl channel, @NonNull MessageDirection direction) {
        return this.definitions.get(channel).stream().anyMatch(definition -> definition.handles(direction));
    }

    private int packetId(@NonNull MinecraftPacket packet, @NonNull MessageDirection direction) {
        if (this.session.getDownstream() == null) {
            return -1; // Sent by an extension before the Java connection exists, so there are no IDs yet
        }
        MinecraftProtocol protocol = this.session.getDownstream().getSession().getPacketProtocol();
        return direction == MessageDirection.CLIENTBOUND
                ? protocol.getInboundPacketRegistry().getClientboundId(packet.getClass())
                : protocol.getOutboundPacketRegistry().getServerboundId(packet.getClass());
    }

    /**
     * Whether an extension handles exactly this Bedrock packet from the client. Channels for a superclass don't count,
     * so logging every packet doesn't change which ones Geyser accepts.
     */
    public boolean hasServerboundHandler(@NonNull BedrockPacket packet, int packetId) {
        for (PacketChannelImpl channel : this.packetChannels) {
            boolean matches = channel instanceof RawPacketChannel raw ? !raw.isJava() && raw.packetId() == packetId
                    : channel.messageType() == packet.getClass();
            if (matches && this.hasHandler(channel, MessageDirection.SERVERBOUND)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Runs the extension handlers for a Bedrock packet.
     *
     * @return the packet to continue with, or null if a handler cancelled it
     */
    public @Nullable BedrockPacket handleBedrockPacket(@NonNull BedrockPacket packet, @NonNull MessageDirection direction) {
        if (this.packetChannels.isEmpty() || this.session.isClosed()) {
            return packet; // Avoid processing anything if we have nothing to handle
        }

        String sender = senderOf(packet, direction);
        BedrockPacketDefinition<BedrockPacket> definition = null;
        PacketChannelImpl[] channels = this.channelsFor(packet);
        for (int i = sender == null ? 0 : this.firstChannel(channels, packet, direction, sender); i < channels.length; i++) {
            PacketChannelImpl channel = channels[i];
            MessageHandler.State state;
            if (channel.messageType().isInstance(packet)) {
                Message<?> message = new BedrockPacketMessage<>(packet);
                state = this.dispatch(channel, direction, sender, def -> message);
            } else {
                if (!(channel instanceof RawPacketChannel raw)) {
                    continue;
                }
                if (definition == null) {
                    definition = this.definition(packet);
                }
                if (raw.packetId() != definition.getId() || !this.hasHandler(channel, direction)) {
                    continue;
                }

                ByteBuf buffer = Unpooled.buffer();
                byte[] data;
                try {
                    definition.getSerializer().serialize(buffer, this.session.getUpstream().getCodecHelper(), packet);
                    data = new byte[buffer.readableBytes()];
                    buffer.getBytes(buffer.readerIndex(), data);
                } finally {
                    buffer.release();
                }
                state = this.dispatch(channel, direction, sender, def -> this.decode(def, data, direction));
            }

            if (state == MessageHandler.State.HANDLED) {
                return null;
            }
            if (state.replacement() != null) {
                packet = (BedrockPacket) replacementPacket(state);
                definition = null;
                channels = this.channelsFor(packet);
                i = Arrays.asList(channels).indexOf(channel);
            }
        }

        return packet;
    }

    /**
     * Runs the extension handlers for a Java packet.
     *
     * @return the packet to continue with, or null if a handler cancelled it
     */
    public @Nullable MinecraftPacket handleJavaPacket(@NonNull MinecraftPacket packet, @NonNull MessageDirection direction) {
        if (this.packetChannels.isEmpty() || this.session.isClosed()) {
            return packet; // Avoid processing anything if we have nothing to handle
        }

        String sender = senderOf(packet, direction);
        Integer packetId = null;
        PacketChannelImpl[] channels = this.channelsFor(packet);
        for (int i = sender == null ? 0 : this.firstChannel(channels, packet, direction, sender); i < channels.length; i++) {
            PacketChannelImpl channel = channels[i];
            MessageHandler.State state;
            if (channel.messageType().isInstance(packet)) {
                Message<?> message = new JavaPacketMessage<>(packet);
                state = this.dispatch(channel, direction, sender, def -> message);
            } else {
                if (!(channel instanceof RawPacketChannelImpl raw) || raw.protocolState() != this.javaState(direction)) {
                    continue;
                }
                if (packetId == null) {
                    packetId = this.packetId(packet, direction);
                }
                if (raw.packetId() != packetId || !this.hasHandler(channel, direction)) {
                    continue;
                }

                ByteBuf buffer = Unpooled.buffer();
                byte[] data;
                try {
                    packet.serialize(buffer);
                    data = new byte[buffer.readableBytes()];
                    buffer.getBytes(buffer.readerIndex(), data);
                } finally {
                    buffer.release();
                }
                state = this.dispatch(channel, direction, sender, def -> this.decode(def, data, direction));
            }

            if (state == MessageHandler.State.HANDLED) {
                return null;
            }
            if (state.replacement() != null) {
                packet = (MinecraftPacket) replacementPacket(state);
                packetId = null;
                channels = this.channelsFor(packet);
                i = Arrays.asList(channels).indexOf(channel);
            }
        }

        return packet;
    }

    public void handleCustomPayload(@NonNull String identifier, byte @NonNull [] data) {
        if (this.session.isClosed()) {
            return;
        }

        NetworkChannel channel = this.pluginChannels.get(identifier);
        if (channel != null) {
            this.dispatch(channel, MessageDirection.CLIENTBOUND, null, def -> this.decode(def, data, MessageDirection.CLIENTBOUND));
            return;
        }

        GeyserImpl.getInstance().getLogger().debug("Received a custom payload for an unregistered channel: " + identifier);
    }

    @VisibleForTesting
    <T extends MessageBuffer> boolean handleMessages(@NonNull NetworkChannel channel, @NonNull List<Message<T>> messages, @NonNull MessageDirection direction) {
        for (Message<T> message : messages) {
            if (this.dispatch(channel, direction, null, def -> message) == MessageHandler.State.HANDLED) {
                return false;
            }
        }
        return true;
    }

    /**
     * Runs a pipeline. Handlers that throw are logged and skipped.
     *
     * @param sender the extension that sent this message, if any: only handlers after its last one run, like Netty's ctx.write
     * @return HANDLED if a handler cancelled the message, otherwise the last replacement, or UNHANDLED if there was none
     */
    @SuppressWarnings("unchecked")
    private MessageHandler.@NonNull State dispatch(@NonNull NetworkChannel channel, @NonNull MessageDirection direction, @Nullable String sender,
                                                   @NonNull Function<MessageDefinition<?, ?>, Message<?>> decoder) {
        List<MessageDefinition<?, ?>> ordered = this.ordered(channel, direction);
        // Each message type is decoded once and shared, so handlers of one type see each other's changes.
        // Most pipelines only have one type, so the map is made for a second one.
        Class<?> firstType = null;
        Message<?> firstMessage = null;
        Map<Class<?>, Message<?>> decoded = null;
        MessageHandler.State result = MessageHandler.State.UNHANDLED;
        for (int i = sender == null ? 0 : lastHandlerOf(sender, ordered, direction) + 1; i < ordered.size(); i++) {
            MessageDefinition<?, ?> def = ordered.get(i);
            if (!def.handles(direction)) {
                continue;
            }

            Message<?> decodedMessage;
            if (firstMessage == null) {
                firstType = def.messageType();
                decodedMessage = firstMessage = decoder.apply(def);
            } else if (firstType == def.messageType()) {
                decodedMessage = firstMessage;
            } else {
                if (decoded == null) {
                    decoded = new HashMap<>();
                }
                decodedMessage = decoded.computeIfAbsent(def.messageType(), type -> decoder.apply(def));
            }
            if (decodedMessage == null) {
                continue;
            }

            MessageDefinition<MessageBuffer, Message<MessageBuffer>> definition = (MessageDefinition<MessageBuffer, Message<MessageBuffer>>) def;
            Message<MessageBuffer> message = (Message<MessageBuffer>) decodedMessage;

            try {
                MessageHandler.State state;
                if (definition.handler() != null) {
                    state = definition.handler().handle(message, direction);
                } else if (direction == MessageDirection.CLIENTBOUND) {
                    state = definition.clientboundHandler().handle(message);
                } else {
                    state = definition.serverboundHandler().handle(message);
                }

                if (state == MessageHandler.State.HANDLED) {
                    return state;
                }
                if (state != null && state.replacement() != null) {
                    Object replacement = replacementPacket(state);
                    // The edition is checked too, as a channel for a type like Object would take either
                    if (!def.messageType().isInstance(replacement)
                            || channel instanceof PacketChannelImpl packetChannel && packetChannel.isJava() != replacement instanceof MinecraftPacket) {
                        throw new IllegalArgumentException("Cannot continue with a " + replacement.getClass().getName()
                                + ", expected a packet of type " + def.messageType().getName() + " on a typed packet channel");
                    }
                    firstMessage = state.replacement(); // Typed channels only have this one message type
                    result = state;
                }
                if (state == MessageHandler.State.MODIFIED && channel instanceof RawPacketChannel) {
                    throw new UnsupportedOperationException("Changes to raw packet messages are not passed on; return HANDLED and send the changed message instead");
                }
            } catch (Throwable t) {
                this.report(definition, "Handler '" + definition.name() + "' for channel '" + definition.channel().identifier() + "' threw a "
                        + t.getClass().getSimpleName() + " while dispatching a "
                        + direction.name().toLowerCase(Locale.ROOT) + " "
                        + message.getClass().getName() + ". This is a bug in the handler; the message continues to the next one.", t);
            }
        }

        return result;
    }

    @SuppressWarnings("unchecked")
    private @Nullable Message<?> decode(@NonNull MessageDefinition<?, ?> def, byte @NonNull [] data, @NonNull MessageDirection direction) {
        MessageDefinition<MessageBuffer, Message<MessageBuffer>> definition = (MessageDefinition<MessageBuffer, Message<MessageBuffer>>) def;
        try {
            MessageBuffer buffer = definition.createBuffer(data);
            Message<?> message = definition.createMessage(buffer);
            if (message instanceof BedrockPacketMessage<?> packetMessage) {
                packetMessage.postProcess(this.session, (ByteBufMessageBuffer) buffer);
            }
            return message;
        } catch (Throwable t) {
            this.report(definition, "Decoding a " + direction.name().toLowerCase(Locale.ROOT) + " message on channel '" + definition.channel().identifier()
                    + "' for handler '" + definition.name() + "' threw a " + t.getClass().getSimpleName()
                    + ", so the handler was skipped. The data is malformed, or the message factory does not match it.", t);
            return null;
        }
    }

    // The first failure of each kind is logged in full, repeats only in debug mode, so a broken handler can't flood the log
    private void report(@NonNull MessageDefinition<?, ?> definition, @NonNull String message, @NonNull Throwable cause) {
        NetworkDispatchException exception = new NetworkDispatchException(definition.source(), message, cause);
        if (this.reportedFailures.add(definition.channel().identifier() + " " + definition.name() + " " + cause.getClass().getName())) {
            GeyserImpl.getInstance().getLogger().error(exception.getMessage(), cause);
        } else {
            GeyserImpl.getInstance().getLogger().debug(exception.getMessage());
        }
    }

    private List<MessageDefinition<?, ?>> ordered(@NonNull NetworkChannel channel, @NonNull MessageDirection direction) {
        Map<NetworkChannel, List<MessageDefinition<?, ?>>> cache = direction == MessageDirection.CLIENTBOUND ? this.clientboundOrder : this.serverboundOrder;
        List<MessageDefinition<?, ?>> ordered = cache.get(channel);
        if (ordered != null) {
            return ordered;
        }

        // Ordered lazily, so anchors resolve once every extension has registered, whatever order their listeners ran in
        synchronized (this) {
            return cache.computeIfAbsent(channel, k -> this.order(channel, this.definitions.getOrDefault(channel, List.of()), direction));
        }
    }

    private List<MessageDefinition<?, ?>> order(@NonNull NetworkChannel channel, @NonNull List<MessageDefinition<?, ?>> definitions, @NonNull MessageDirection direction) {
        List<MessageDefinition<?, ?>> ordered = new ArrayList<>();
        List<MessageDefinition<?, ?>> pending = new ArrayList<>();
        for (MessageDefinition<?, ?> definition : definitions) {
            (definition.anchor() == null ? ordered : pending).add(definition);
        }
        ordered.sort(Comparator.comparingInt((MessageDefinition<?, ?> definition) -> definition.priority(direction)).reversed());

        // Anchors can point at other anchored handlers, so place until nothing more resolves
        boolean progress = true;
        while (progress && !pending.isEmpty()) {
            progress = false;
            for (Iterator<MessageDefinition<?, ?>> iterator = pending.iterator(); iterator.hasNext(); ) {
                MessageDefinition<?, ?> definition = iterator.next();
                int index = anchorIndex(definition, ordered, pending);
                if (index >= 0) {
                    ordered.add(index, definition);
                    iterator.remove();
                    progress = true;
                }
            }
        }

        // Missing anchors (e.g. the other extension isn't installed) and anchor loops fall back to priority
        for (MessageDefinition<?, ?> definition : pending) {
            if (this.reportedAnchors.add(channel.identifier() + " " + definition.name())) {
                String namespace = definition.name().substring(0, definition.name().indexOf(':'));
                String message = "Handler '" + definition.name() + "' on channel '" + definition.channel().identifier() + "' is placed "
                        + (definition.beforeTag() != null ? "before" : "after") + " '" + definition.anchor()
                        + "', but no matching handler is registered, or the anchors form a loop. Placing it by priority instead.";
                if (definition.anchor().startsWith(namespace + ":")) {
                    GeyserImpl.getInstance().getLogger().warning(message + " (source: '" + namespace + "')");
                } else {
                    GeyserImpl.getInstance().getLogger().debug(message);
                }
            }

            int index = ordered.size();
            for (int i = 0; i < ordered.size(); i++) {
                if (definition.priority(direction) > ordered.get(i).priority(direction)) {
                    index = i;
                    break;
                }
            }
            ordered.add(index, definition);
        }

        return List.copyOf(ordered);
    }

    private static int anchorIndex(MessageDefinition<?, ?> definition, List<MessageDefinition<?, ?>> ordered, List<MessageDefinition<?, ?>> pending) {
        String anchor = definition.anchor();
        boolean before = definition.beforeTag() != null;

        if (anchor.endsWith(":*")) {
            String source = anchor.substring(0, anchor.length() - 2);
            // Wait until all of that extension's handlers are placed, so "after x:*" really is after all of them
            for (MessageDefinition<?, ?> other : pending) {
                if (other != definition && other.name().startsWith(source + ":")) {
                    return -1;
                }
            }

            int first = -1;
            int last = -1;
            for (int i = 0; i < ordered.size(); i++) {
                if (ordered.get(i).name().startsWith(source + ":")) {
                    if (first == -1) {
                        first = i;
                    }
                    last = i;
                }
            }
            if (first == -1) {
                return -1;
            }
            return before ? first : last + 1;
        }

        for (int i = 0; i < ordered.size(); i++) {
            if (anchor.equals(ordered.get(i).name())) {
                return before ? i : i + 1;
            }
        }
        return -1;
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private <T extends MessageBuffer, M extends Message<T>> MessageDefinition<T, M> findMessageDefinition(@NonNull NetworkChannel channel, @NonNull Message<T> message) {
        List<MessageDefinition<?, ?>> definitions = this.definitions.get(channel);
        if (definitions == null || definitions.isEmpty()) {
            throw new IllegalArgumentException("No message definition registered for channel: " + channel);
        }

        for (MessageDefinition<?, ?> definition : definitions) {
            if (definition.messageType().isInstance(message)) {
                return (MessageDefinition<T, M>) definition;
            }
        }

        throw new IllegalArgumentException("No suitable message definition found for channel: " + channel + " and message type: " + message.getClass());
    }

    private synchronized void registerMessage(@NonNull NetworkChannel channel, @NonNull MessageDefinition<?, ?> definition) {
        this.definitions.computeIfAbsent(channel, key -> new CopyOnWriteArrayList<>()).add(definition);
        this.clientboundOrder.remove(channel);
        this.serverboundOrder.remove(channel);

        if (!channel.isPacket()) {
            this.pluginChannels.put(channel.identifier().toString(), channel);
        } else if (channel instanceof PacketChannelImpl packetChannel && !this.packetChannels.contains(packetChannel)) {
            this.packetChannels.add(packetChannel);
            // Not clear(): a lookup racing this could still store an entry without the new channel
            this.channelIndex = new ConcurrentHashMap<>();
        }
    }

    private ProtocolState javaState(MessageDirection direction) {
        return direction == MessageDirection.CLIENTBOUND ? this.javaState.inbound() : this.javaState.outbound();
    }

    private static <T extends MessageBuffer> void encode(@NonNull NetworkChannel channel, @NonNull Message<T> message, @NonNull T buffer) {
        try {
            message.encode(buffer);
        } catch (NetworkApiException rethrow) {
            throw rethrow;
        } catch (Throwable t) {
            throw new NetworkDispatchException(sourceOf(message, channel),
                    "Encoding " + message.getClass().getName() + " threw a " + t.getClass().getSimpleName()
                            + " on channel '" + channel.identifier()
                            + "'. This is a bug in the message implementation.", t);
        }
    }

    private static @Nullable String sourceOf(@NonNull Object owner, @NonNull NetworkChannel channel) {
        if (owner.getClass().getClassLoader() instanceof GeyserExtensionClassLoader loader) {
            return loader.description().id();
        }

        return sourceOf(channel);
    }

    private static @Nullable String sourceOf(NetworkChannel channel) {
        if (channel == null) {
            return null;
        }

        String ns = channel.identifier().namespace();
        return ns.isBlank() ? null : ns;
    }

    private record Sending(@NonNull Object packet, @NonNull MessageDirection direction, @Nullable String sender) {
    }

    public record MessageDefinition<T extends MessageBuffer, M extends Message<T>>(
            @NonNull NetworkChannel channel,
            @NonNull MessageCodec<T> codec,
            @NonNull MessageFactory<T, M> messageFactory,
            @Nullable MessageHandler<M> handler,
            MessageHandler.Sided<M> clientboundHandler,
            MessageHandler.Sided<M> serverboundHandler,
            int priority,
            @Nullable Integer clientboundPriority,
            @Nullable Integer serverboundPriority,
            @Nullable String source,
            @NonNull String name,
            @Nullable String beforeTag,
            @Nullable String afterTag
    ) {

        @NonNull
        public T createBuffer(byte @NonNull[] data) {
            return this.codec.createBuffer(data);
        }

        @NonNull
        public M createMessage(@NonNull T buffer) {
            return this.messageFactory.create(buffer);
        }

        public @NonNull Class<?> messageType() {
            return ((BaseNetworkChannel) this.channel).messageType();
        }

        public boolean handles(@NonNull MessageDirection direction) {
            return this.handler != null || (direction == MessageDirection.CLIENTBOUND ? this.clientboundHandler != null : this.serverboundHandler != null);
        }

        public @Nullable String anchor() {
            return this.beforeTag != null ? this.beforeTag : this.afterTag;
        }

        public int priority(@NonNull MessageDirection direction) {
            if (this.handler != null) {
                return this.priority;
            }

            if (direction == MessageDirection.CLIENTBOUND) {
                return this.clientboundPriority != null ? this.clientboundPriority : 0;
            }

            return this.serverboundPriority != null ? this.serverboundPriority : 0;
        }
    }
}
