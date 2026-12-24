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
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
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
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class GeyserNetwork implements Network {
    private final GeyserSession session;
    private final GeyserJavaState javaState;

    // Registered from several threads (transport, auth, tick loop) and read on every packet
    private final Map<NetworkChannel, List<MessageDefinition<?, ?>>> definitions = new ConcurrentHashMap<>();
    private final List<PacketChannelImpl> packetChannels = new CopyOnWriteArrayList<>();
    private final Map<PipelineKey, List<MessageDefinition<?, ?>>> orderCache = new ConcurrentHashMap<>();
    private final Set<String> reportedAnchors = ConcurrentHashMap.newKeySet();
    private final Set<String> reportedFailures = ConcurrentHashMap.newKeySet();

    public GeyserNetwork(GeyserSession session) {
        this.session = session;
        this.javaState = new GeyserJavaState(session);
    }

    public void defineNetworkChannels(SessionDefineNetworkChannelsEvent.@NonNull State state) {
        SessionDefineNetworkChannelsEvent event = new SessionDefineNetworkChannelsEvent(session, state) {

            @Override
            public <M extends Message<MessageBuffer>> Builder.@NonNull Initial<M> define(@NonNull NetworkChannel channel, @NonNull MessageFactory<MessageBuffer, M> messageFactory) {
                return new NetworkDefinitionBuilder<>(registration -> onRegister(channel, messageFactory, registration));
            }

            @Override
            public <P> Builder.@NonNull Initial<Message.PacketWrapped<MessageBuffer, P>> define(@NonNull PacketChannel<P> channel) {
                return this.define(channel, buffer -> {
                    throw new UnsupportedOperationException("Typed packet channels are not decoded from a buffer");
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
        boolean littleEndian = channel instanceof RawPacketChannel raw && !raw.isJava(); // As on the wire of Bedrock Edition
        return this.onRegister(channel, littleEndian ? ByteBufCodec.INSTANCE_LE : ByteBufCodec.INSTANCE, messageFactory, registration);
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
            throw new NetworkRegistrationException(sourceOf(channel),
                    "No handler was attached before register() was called. Add at least one of clientbound(...), serverbound(...), or bidirectional(...) so messages have somewhere to go.");
        }

        // Handlers are always the registering extension's own code, and so is the factory of a channel that is only for sending
        Object owner = handler != null ? handler : clientbound != null ? clientbound.handler() : serverbound != null ? serverbound.handler() : messageFactory;
        String source = sourceOf(owner, channel);
        String namespace = source != null ? source : "unknown";

        synchronized (this) {
            List<MessageDefinition<?, ?>> existing = this.definitions.getOrDefault(channel, List.of());

            String name;
            if (registration.tag() != null) {
                name = namespace + ":" + registration.tag();
                if (hasName(existing, name)) {
                    throw new NetworkRegistrationException(source, "A handler named '" + name + "' is already registered for channel '"
                            + channel.identifier() + "'. Tags must be unique among your handlers on a pipeline.");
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
        Set<MessageFlag> flagSet = flags.length == 0 ? Set.of() : new HashSet<>(Arrays.asList(flags));
        if (channel.isPacket() && message instanceof Message.PacketBase<T> packetBase) {
            if (packetBase instanceof BedrockPacketMessage<?> packetMessage) {
                this.sendBedrockPacket(channel, packetMessage.packet(), direction, flagSet);
            } else if (packetBase instanceof JavaPacketMessage<?> packetMessage) {
                this.sendJavaPacket(channel, packetMessage.packet(), direction);
            } else if (packetBase instanceof Message.Packet packet) {
                if (!(channel instanceof RawPacketChannelImpl packetChannel)) {
                    throw new NetworkRegistrationException(sourceOf(packet, channel),
                            "Message.Packet may only be sent over a RawPacketChannel, but channel '" + channel.identifier()
                                    + "' is a " + channel.getClass().getSimpleName() + ". "
                                    + "Use PacketChannel.bedrock(...)/java(...) with a wrapped packet, or register a RawPacketChannel instead.");
                }
                int packetId = packetChannel.packetId();

                if (packetChannel.isJava()) {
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
                    if (direction == MessageDirection.CLIENTBOUND) {
                        javaPacket = protocol.getInboundPacketRegistry().createClientboundPacket(packetId, buffer.buffer());
                    } else {
                        javaPacket = protocol.getOutboundPacketRegistry().createServerboundPacket(packetId, buffer.buffer());
                    }

                    if (javaPacket == null) {
                        throw new NetworkDispatchException(sourceOf(channel),
                                "No Java packet definition found for packet ID " + packetId + " (channel '" + channel.identifier()
                                        + "'). Check the packet ID supplied to RawPacketChannel.java(...) against the current Java protocol.");
                    }

                    this.sendJavaPacket(channel, (MinecraftPacket) javaPacket, direction);
                } else {
                    ByteBufMessageBuffer buffer = ByteBufCodec.INSTANCE_LE.createBuffer();
                    encode(channel, packet, buffer);

                    BedrockCodec codec = this.session.getUpstream().getSession().getCodec();
                    BedrockCodecHelper helper = this.session.getUpstream().getCodecHelper();

                    BedrockPacket bedrockPacket = codec.tryDecode(helper, buffer.buffer(), packetId);
                    if (bedrockPacket == null) {
                        throw new NetworkDispatchException(sourceOf(channel),
                                "No Bedrock packet definition found for packet ID " + packetId + " (channel '" + channel.identifier()
                                        + "'). Check the packet ID supplied to RawPacketChannel.bedrock(...) against the active Bedrock codec.");
                    }

                    this.sendBedrockPacket(channel, bedrockPacket, direction, flagSet);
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
        this.session.sendDownstreamPacket(packet, definition.source());
    }

    @Override
    public void sendPacket(@NonNull Extension sender, @NonNull Object packet, @NonNull MessageDirection direction, @NonNull MessageFlag... flags) {
        PacketChannel<?> channel = packet instanceof BedrockPacket ? PacketChannel.bedrock(sender, packet.getClass()) : PacketChannel.java(sender, packet.getClass());
        this.send(channel, Message.Packet.of(packet), direction, flags);
    }

    private void sendBedrockPacket(@NonNull NetworkChannel channel, @NonNull BedrockPacket packet, @NonNull MessageDirection direction, @NonNull Set<MessageFlag> flags) {
        packet = this.handleBedrockPacket(packet, direction, channel.identifier().namespace());
        if (packet == null || this.session.getUpstream().isClosed()) {
            return;
        }

        // Clientbound packets are sent upstream, serverbound packets are sent downstream
        BedrockServerSession upstream = this.session.getUpstream().getSession();
        if (direction == MessageDirection.SERVERBOUND) {
            packet.handle(upstream.getPacketHandler()); // Not handlePacket, which would run the handlers again
        } else if (flags.contains(PacketFlag.IMMEDIATE)) {
            upstream.sendPacketImmediately(packet);
        } else {
            upstream.sendPacket(packet);
        }
    }

    private void sendJavaPacket(@NonNull NetworkChannel channel, @NonNull MinecraftPacket packet, @NonNull MessageDirection direction) {
        String sender = channel.identifier().namespace();
        if (direction == MessageDirection.SERVERBOUND) {
            this.session.sendDownstreamPacket(packet, sender);
            return;
        }

        packet = this.handleJavaPacket(packet, direction, sender);
        if (packet != null) {
            Registries.JAVA_PACKET_TRANSLATORS.translate(packet.getClass(), packet, this.session, true);
        }
    }

    /**
     * Passes the packet through the handlers for it. If an extension sent it, only those after its last handler run.
     *
     * @return the packet to go on with, or null if a handler took care of it
     */
    public @Nullable BedrockPacket handleBedrockPacket(BedrockPacket packet, MessageDirection direction, @Nullable String sender) {
        if (this.packetChannels.isEmpty()) {
            return packet; // Avoid processing anything if we have nothing to handle
        }

        List<MessageDefinition<?, ?>> handlers = this.ordered(new PipelineKey(packet.getClass(), null, direction), () ->
                this.packetChannels.stream().filter(channel -> !channel.isJava() && (channel.messageType().isInstance(packet)
                        || channel instanceof RawPacketChannelImpl raw && raw.packetId() == this.bedrockPacketId(packet))));
        return this.dispatch(packet, handlers, direction, sender, BedrockPacketMessage::new, (current, buffer) ->
                this.bedrockDefinition(current).getSerializer().serialize(buffer, this.session.getUpstream().getCodecHelper(), current));
    }

    /**
     * @see #handleBedrockPacket
     */
    public @Nullable MinecraftPacket handleJavaPacket(MinecraftPacket packet, MessageDirection direction, @Nullable String sender) {
        if (this.packetChannels.isEmpty()) {
            return packet; // Avoid processing anything if we have nothing to handle
        }

        ProtocolState state = this.javaState(direction);
        List<MessageDefinition<?, ?>> handlers = this.ordered(new PipelineKey(packet.getClass(), state, direction), () ->
                this.packetChannels.stream().filter(channel -> channel.isJava() && (channel.messageType().isInstance(packet)
                        || channel instanceof RawPacketChannelImpl raw && raw.protocolState() == state && raw.packetId() == this.javaPacketId(packet, direction))));
        return this.dispatch(packet, handlers, direction, sender, JavaPacketMessage::new, MinecraftPacket::serialize);
    }

    // Null for packets that the version of the client doesn't have
    @SuppressWarnings("unchecked")
    private @Nullable BedrockPacketDefinition<BedrockPacket> bedrockDefinition(BedrockPacket packet) {
        return this.session.getUpstream().getSession().getCodec().getPacketDefinition((Class<BedrockPacket>) packet.getClass());
    }

    private int bedrockPacketId(BedrockPacket packet) {
        BedrockPacketDefinition<BedrockPacket> definition = this.bedrockDefinition(packet);
        return definition == null ? -1 : definition.getId();
    }

    private int javaPacketId(MinecraftPacket packet, MessageDirection direction) {
        MinecraftProtocol protocol = this.session.getDownstream().getSession().getPacketProtocol();
        return direction == MessageDirection.CLIENTBOUND
                ? protocol.getInboundPacketRegistry().getClientboundId(packet.getClass())
                : protocol.getOutboundPacketRegistry().getServerboundId(packet.getClass());
    }

    @SuppressWarnings("unchecked")
    private <P> @Nullable P dispatch(@NonNull P packet, @NonNull List<MessageDefinition<?, ?>> handlers, @NonNull MessageDirection direction, @Nullable String sender,
                                     @NonNull Function<P, Message<?>> wrapper, @NonNull BiConsumer<P, ByteBuf> serializer) {
        int first = 0;
        for (int i = 0; sender != null && i < handlers.size(); i++) {
            if (handlers.get(i).channel().identifier().namespace().equals(sender)) {
                first = i + 1;
            }
        }

        for (MessageDefinition<?, ?> definition : handlers.subList(first, handlers.size())) {
            try {
                Message<?> message = definition.channel() instanceof RawPacketChannel
                        ? this.decode(definition, serialize(packet, serializer), direction)
                        : wrapper.apply(packet);
                MessageHandler.State state = this.handle(definition, message, direction);
                if (state == MessageHandler.State.HANDLED) {
                    return null;
                }
                if (state.replacement() instanceof Message.PacketWrapped<?, ?> replacement) {
                    if (replacement.packet().getClass() != packet.getClass()) {
                        throw new NetworkDispatchException(definition.source(), "Handler '" + definition.name() + "' replaced a " + packet.getClass().getSimpleName()
                                + " with a " + replacement.packet().getClass().getSimpleName() + ". Return HANDLED and send the other packet instead.");
                    }
                    packet = (P) replacement.packet();
                }
            } catch (Exception e) {
                // Would otherwise disconnect the player. It can happen on every packet, so only the first one is an error
                if (this.reportedFailures.add(definition.channel().identifier() + " " + definition.name())) {
                    GeyserImpl.getInstance().getLogger().error("Skipping the handler '" + definition.name() + "', as it failed", e);
                } else {
                    GeyserImpl.getInstance().getLogger().debug(e);
                }
            }
        }

        return packet;
    }

    private static <P> byte[] serialize(@NonNull P packet, @NonNull BiConsumer<P, ByteBuf> serializer) {
        ByteBuf buffer = Unpooled.buffer();
        try {
            serializer.accept(packet, buffer);
            return ByteBufUtil.getBytes(buffer);
        } finally {
            buffer.release();
        }
    }

    public void handleCustomPayload(@NonNull String identifier, byte @NonNull [] data) {
        for (NetworkChannel channel : this.definitions.keySet()) {
            if (!channel.isPacket() && channel.identifier().toString().equals(identifier)) {
                this.dispatch(channel, MessageDirection.CLIENTBOUND, def -> this.decode(def, data, MessageDirection.CLIENTBOUND));
                return;
            }
        }

        GeyserImpl.getInstance().getLogger().debug("Received a custom payload for an unregistered channel: " + identifier);
    }

    @VisibleForTesting
    <T extends MessageBuffer> boolean handleMessages(@NonNull NetworkChannel channel, @NonNull List<Message<T>> messages, @NonNull MessageDirection direction) {
        for (Message<T> message : messages) {
            if (!this.dispatch(channel, direction, def -> message)) {
                return false;
            }
        }
        return true;
    }

    private boolean dispatch(@NonNull NetworkChannel channel, @NonNull MessageDirection direction, @NonNull Function<MessageDefinition<?, ?>, Message<?>> decoder) {
        // Each message type is decoded once and shared, so handlers of one type see each other's changes
        Map<Class<?>, Message<?>> decoded = new HashMap<>();
        for (MessageDefinition<?, ?> def : this.ordered(new PipelineKey(channel, null, direction), () -> Stream.of(channel))) {
            Message<?> message = decoded.computeIfAbsent(def.messageType(), type -> decoder.apply(def));
            if (message == null) {
                continue;
            }

            if (this.handle(def, message, direction) == MessageHandler.State.HANDLED) {
                return false;
            }
        }

        return true;
    }

    @SuppressWarnings("unchecked")
    private MessageHandler.State handle(@NonNull MessageDefinition<?, ?> def, @NonNull Message<?> decodedMessage, @NonNull MessageDirection direction) {
        MessageDefinition<MessageBuffer, Message<MessageBuffer>> definition = (MessageDefinition<MessageBuffer, Message<MessageBuffer>>) def;
        Message<MessageBuffer> message = (Message<MessageBuffer>) decodedMessage;

        try {
            if (definition.handler() != null) {
                return definition.handler().handle(message, direction);
            } else if (direction == MessageDirection.CLIENTBOUND) {
                return definition.clientboundHandler().handle(message);
            } else {
                return definition.serverboundHandler().handle(message);
            }
        } catch (NetworkApiException rethrow) {
            throw rethrow;
        } catch (Throwable t) {
            throw new NetworkDispatchException(definition.source(),
                    "Handler '" + definition.name() + "' for channel '" + definition.channel().identifier() + "' threw a "
                            + t.getClass().getSimpleName() + " while dispatching a "
                            + direction.name().toLowerCase(Locale.ROOT) + " "
                            + message.getClass().getName() + ". This is a bug in the handler.",
                    t);
        }
    }

    @SuppressWarnings("unchecked")
    private Message<?> decode(@NonNull MessageDefinition<?, ?> def, byte @NonNull [] data, @NonNull MessageDirection direction) {
        MessageDefinition<MessageBuffer, Message<MessageBuffer>> definition = (MessageDefinition<MessageBuffer, Message<MessageBuffer>>) def;
        MessageBuffer buffer = definition.createBuffer(data);
        try {
            Message<?> message = definition.createMessage(buffer);
            if (message instanceof BedrockPacketMessage<?> packetMessage) {
                packetMessage.postProcess(this.session, (ByteBufMessageBuffer) buffer);
            }
            return message;
        } catch (NetworkApiException rethrow) {
            throw rethrow;
        } catch (Throwable t) {
            throw new NetworkDispatchException(definition.source(),
                    "Decoding a " + direction.name().toLowerCase(Locale.ROOT) + " message on channel '" + definition.channel().identifier()
                            + "' for handler '" + definition.name() + "' threw a " + t.getClass().getSimpleName() + ". This is a bug in the message factory.", t);
        }
    }

    private List<MessageDefinition<?, ?>> ordered(@NonNull PipelineKey key, @NonNull Supplier<Stream<? extends NetworkChannel>> channels) {
        List<MessageDefinition<?, ?>> ordered = this.orderCache.get(key);
        if (ordered != null) {
            return ordered;
        }

        // Ordered lazily, so anchors resolve once every extension has registered, whatever order their listeners ran in
        synchronized (this) {
            return this.orderCache.computeIfAbsent(key, k -> this.order(channels.get()
                    .<MessageDefinition<?, ?>>flatMap(channel -> this.definitions.getOrDefault(channel, List.of()).stream()).toList(), key.direction()));
        }
    }

    private List<MessageDefinition<?, ?>> order(@NonNull List<MessageDefinition<?, ?>> definitions, @NonNull MessageDirection direction) {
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
            // Not worth reporting if the anchor is on a channel that doesn't match this packet
            boolean elsewhere = !hasName(definitions, definition.anchor()) && this.definitions.values().stream().anyMatch(other -> hasName(other, definition.anchor()));
            if (!elsewhere && this.reportedAnchors.add(definition.channel().identifier() + " " + definition.name())) {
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

        ordered.removeIf(definition -> !definition.handles(direction));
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
        this.orderCache.clear();

        if (channel instanceof PacketChannelImpl packetChannel && !this.packetChannels.contains(packetChannel)) {
            this.packetChannels.add(packetChannel);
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

    /**
     * @param target the class of the packet, or the channel of the plugin message
     */
    private record PipelineKey(Object target, @Nullable ProtocolState state, MessageDirection direction) {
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
