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
import io.netty.channel.EventLoop;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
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
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.java.JavaCustomPayloadTranslator;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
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
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

public class GeyserNetwork implements Network {
    // Handlers aren't called again for what they cause while they run, or two extensions could answer each other forever
    private static final ThreadLocal<Call> CURRENT_CALL = new ThreadLocal<>();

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
        return this.onRegister(channel, codecOf(channel), messageFactory, registration);
    }

    // Little-endian for Bedrock packets, as on the wire
    private static MessageCodec<ByteBufMessageBuffer> codecOf(@NonNull NetworkChannel channel) {
        return channel instanceof RawPacketChannel raw && !raw.isJava() ? ByteBufCodec.INSTANCE_LE : ByteBufCodec.INSTANCE;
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
        if (channel instanceof PacketChannelImpl packetChannel && !packetChannel.isJava() && this.session.getUpstream().isClosed()) {
            return; // The player has left
        }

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
                if (packetChannel.isJava() && packetChannel.protocolState() != this.javaState(direction)) {
                    throw new NetworkDispatchException(sourceOf(channel),
                            "Raw Java packet channel '" + channel.identifier() + "' is for the " + packetChannel.protocolState()
                                    + " protocol state, but the connection is in " + this.javaState(direction) + " for " + direction.name().toLowerCase(Locale.ROOT) + " packets.");
                }

                ByteBufMessageBuffer buffer = codecOf(channel).createBuffer();
                encode(channel, packet, buffer);
                Object decoded = this.toPacket(packetChannel, buffer, direction);
                if (decoded instanceof BedrockPacket bedrockPacket) {
                    this.sendBedrockPacket(channel, bedrockPacket, direction, flagSet);
                } else {
                    this.sendJavaPacket(channel, (MinecraftPacket) decoded, direction);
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
        String sender = channel.identifier().namespace();
        BedrockServerSession upstream = this.session.getUpstream().getSession();
        if (direction == MessageDirection.SERVERBOUND) {
            // Handled as if the client sent it, so on the thread that reads its packets
            EventLoop eventLoop = upstream.getPeer().getChannel().eventLoop();
            Runnable task = () -> {
                BedrockPacket handled = this.handleBedrockPacket(packet, direction, sender);
                if (handled != null) {
                    handled.handle(upstream.getPacketHandler()); // Not handlePacket, which would run the handlers again
                }
            };
            if (eventLoop.inEventLoop()) {
                task.run();
            } else {
                eventLoop.execute(withinCurrentCall(task));
            }
            return;
        }

        this.checkClientKnows(packet, sender);
        BedrockPacket handled = this.handleBedrockPacket(packet, direction, sender);
        if (handled == null || this.session.getUpstream().isClosed()) {
            return;
        }
        if (flags.contains(PacketFlag.IMMEDIATE)) {
            upstream.sendPacketImmediately(handled);
        } else {
            upstream.sendPacket(handled);
        }
    }

    private void sendJavaPacket(@NonNull NetworkChannel channel, @NonNull MinecraftPacket packet, @NonNull MessageDirection direction) {
        String sender = channel.identifier().namespace();
        if (direction == MessageDirection.SERVERBOUND) {
            this.session.sendDownstreamPacket(packet, sender);
            return;
        }

        this.session.ensureInEventLoop(() -> {
            // Handlers on plugin channels come after those for the packet, so a sender that has one skips all of the latter
            boolean skip = packet instanceof ClientboundCustomPayloadPacket message && this.handlesPluginMessages(sender, message.getChannel().asString());
            MinecraftPacket handled = skip ? packet : this.handleJavaPacket(packet, direction, sender);
            if (handled instanceof ClientboundCustomPayloadPacket message && !JavaCustomPayloadTranslator.isForGeyser(this.session, message)) {
                this.handleCustomPayload(message.getChannel().asString(), message.getData(), sender);
            } else if (handled != null) {
                Registries.JAVA_PACKET_TRANSLATORS.translate(handled.getClass(), handled, this.session, true);
            }
        });
    }

    /**
     * Passes the packet through the handlers for it. If an extension sent it, only those after its last handler run.
     *
     * @return the packet to go on with, or null if a handler took care of it
     */
    public @Nullable BedrockPacket handleBedrockPacket(BedrockPacket packet, MessageDirection direction, @Nullable String sender) {
        return (BedrockPacket) this.handlePacket(packet, direction, sender);
    }

    /**
     * @see #handleBedrockPacket
     */
    public @Nullable MinecraftPacket handleJavaPacket(MinecraftPacket packet, MessageDirection direction, @Nullable String sender) {
        return (MinecraftPacket) this.handlePacket(packet, direction, sender);
    }

    private @Nullable Object handlePacket(@NonNull Object packet, @NonNull MessageDirection direction, @Nullable String sender) {
        if (this.packetChannels.isEmpty() || this.session.isClosed() || packet instanceof BedrockPacket && this.session.getUpstream().isClosed()) {
            return packet; // Avoid processing anything if we have nothing to handle
        }

        List<MessageDefinition<?, ?>> handlers = this.handlers(packet, direction);
        int next = indexAfter(sender, handlers);
        while (next < handlers.size()) {
            MessageDefinition<?, ?> definition = handlers.get(next++);
            try {
                Message<?> message = this.toMessage(definition, packet, direction);
                if (message == null) {
                    continue;
                }

                MessageHandler.State state = this.handle(definition, message, direction, typeOf(packet));
                if (state == MessageHandler.State.HANDLED) {
                    return null;
                }

                Object result = this.changedPacket(definition, message, state, packet, direction);
                if (!typeOf(result).equals(typeOf(packet))) {
                    // Go on with the handlers for the new packet that haven't seen the old one
                    List<MessageDefinition<?, ?>> passed = handlers.subList(0, next);
                    handlers = Stream.concat(passed.stream(), this.handlers(result, direction).stream()
                            .filter(other -> !passed.contains(other) && !other.extension().equals(sender))).toList();
                }
                packet = result;
            } catch (Exception e) {
                this.reportFailure(definition, e);
            }
        }

        return packet;
    }

    // Senders don't see their own packets, so everything up to their last handler is skipped
    private static int indexAfter(@Nullable String sender, @NonNull List<MessageDefinition<?, ?>> handlers) {
        int index = sender == null ? 0 : handlers.size();
        while (index > 0 && !sender.equals(handlers.get(index - 1).extension())) {
            index--;
        }
        return index;
    }

    private List<MessageDefinition<?, ?>> handlers(@NonNull Object packet, @NonNull MessageDirection direction) {
        boolean java = packet instanceof MinecraftPacket;
        ProtocolState state = java ? this.javaState(direction) : null;
        return this.ordered(new PipelineKey(typeOf(packet), state, direction), () -> this.packetChannels.stream()
                .filter(channel -> channel.isJava() == java && (channel.messageType().isInstance(packet)
                        || channel instanceof RawPacketChannelImpl raw && raw.protocolState() == state && raw.packetId() == this.packetId(packet, direction))));
    }

    // Packets that Geyser doesn't know share a class
    private static Object typeOf(@NonNull Object packet) {
        return packet instanceof UnknownPacket unknown ? unknown.getPacketId() : packet.getClass();
    }

    private int packetId(@NonNull Object packet, @NonNull MessageDirection direction) {
        if (packet instanceof UnknownPacket unknown) {
            return unknown.getPacketId();
        }
        if (packet instanceof BedrockPacket bedrockPacket) {
            BedrockPacketDefinition<BedrockPacket> definition = this.definitionOf(bedrockPacket);
            return definition == null ? -1 : definition.getId();
        }

        Class<? extends MinecraftPacket> type = ((MinecraftPacket) packet).getClass();
        MinecraftProtocol protocol = this.session.getDownstream().getSession().getPacketProtocol();
        try {
            return direction == MessageDirection.CLIENTBOUND
                    ? protocol.getInboundPacketRegistry().getClientboundId(type)
                    : protocol.getOutboundPacketRegistry().getServerboundId(type);
        } catch (IllegalArgumentException e) {
            return -1; // Not a packet of the current protocol state
        }
    }

    private void checkClientKnows(@NonNull BedrockPacket packet, @Nullable String source) {
        if (!(packet instanceof UnknownPacket) && this.definitionOf(packet) == null) {
            throw new NetworkDispatchException(source, "The version of the client has no " + packet.getClass().getSimpleName());
        }
    }

    // Null for packets that the version of the client doesn't have
    @SuppressWarnings("unchecked")
    private @Nullable BedrockPacketDefinition<BedrockPacket> definitionOf(@NonNull BedrockPacket packet) {
        return this.session.getUpstream().getSession().getCodec().getPacketDefinition((Class<BedrockPacket>) packet.getClass());
    }

    private @Nullable Message<?> toMessage(@NonNull MessageDefinition<?, ?> definition, @NonNull Object packet, @NonNull MessageDirection direction) {
        if (!(definition.channel() instanceof RawPacketChannel)) {
            return packet instanceof BedrockPacket bedrockPacket ? new BedrockPacketMessage<>(bedrockPacket) : new JavaPacketMessage<>((MinecraftPacket) packet);
        }

        ByteBuf buffer = Unpooled.buffer();
        try {
            if (packet instanceof MinecraftPacket javaPacket) {
                javaPacket.serialize(buffer);
            } else if (packet instanceof UnknownPacket unknown) {
                buffer.writeBytes(unknown.getPayload().duplicate());
            } else {
                BedrockPacket bedrockPacket = (BedrockPacket) packet;
                this.definitionOf(bedrockPacket).getSerializer().serialize(buffer, this.session.getUpstream().getCodecHelper(), bedrockPacket);
            }
            return this.decode(definition, ByteBufUtil.getBytes(buffer), direction);
        } finally {
            buffer.release();
        }
    }

    // The packet after the handler: replaced, changed as raw message, or still the same
    private Object changedPacket(@NonNull MessageDefinition<?, ?> definition, @NonNull Message<?> message, MessageHandler.@NonNull State state,
                                 @NonNull Object packet, @NonNull MessageDirection direction) {
        if (state.replacement() instanceof Message.PacketWrapped<?, ?> replacement) {
            if (packet instanceof BedrockPacket != replacement.packet() instanceof BedrockPacket) {
                throw new NetworkDispatchException(definition.source(), "Handler '" + definition.name() + "' replaced a " + packet.getClass().getSimpleName()
                        + " with a " + replacement.packet().getClass().getSimpleName() + ", which is for the other edition");
            }
            if (direction == MessageDirection.CLIENTBOUND && replacement.packet() instanceof BedrockPacket bedrockPacket) {
                this.checkClientKnows(bedrockPacket, definition.source());
            }
            return replacement.packet();
        }
        if (state != MessageHandler.State.MODIFIED || !(definition.channel() instanceof RawPacketChannelImpl channel)) {
            return packet;
        }
        if (message instanceof Message.PacketWrapped<?, ?> wrapped) {
            return wrapped.packet();
        }
        return this.toPacket(channel, codecOf(channel).createBuffer(definition.encode(message)), direction);
    }

    private @NonNull Object toPacket(@NonNull RawPacketChannelImpl channel, @NonNull ByteBufMessageBuffer body, @NonNull MessageDirection direction) {
        int packetId = channel.packetId();
        try {
            if (channel.isJava()) {
                MinecraftProtocol protocol = this.session.getDownstream().getSession().getPacketProtocol();
                return direction == MessageDirection.CLIENTBOUND
                        ? protocol.getInboundPacketRegistry().createClientboundPacket(packetId, body.buffer())
                        : protocol.getOutboundPacketRegistry().createServerboundPacket(packetId, body.buffer());
            }

            BedrockPacketDefinition<?> definition = this.session.getUpstream().getSession().getCodec().getPacketDefinition(packetId);
            if (definition == null) {
                UnknownPacket unknown = new UnknownPacket();
                unknown.setPacketId(packetId);
                unknown.setPayload(body.buffer());
                return unknown;
            }

            BedrockPacketMessage<?> message = new BedrockPacketMessage<>(definition.getFactory().get());
            message.postProcess(this.session, body);
            return message.packet();
        } catch (RuntimeException e) {
            throw new NetworkDispatchException(sourceOf(channel),
                    "Could not read a packet with ID " + packetId + " (channel '" + channel.identifier() + "') from what was written. Check the packet ID and the fields.", e);
        }
    }

    // It can happen on every packet, so only the first one is an error
    private void reportFailure(@NonNull MessageDefinition<?, ?> definition, @NonNull Exception failure) {
        String message = "Skipping the handler '" + definition.name() + "', as it failed";
        if (this.reportedFailures.add(definition.channel().identifier() + " " + definition.name())) {
            GeyserImpl.getInstance().getLogger().error(message, failure);
        } else {
            GeyserImpl.getInstance().getLogger().debug(message + ": " + failure);
        }
    }

    private boolean handlesPluginMessages(@NonNull String extension, @NonNull String identifier) {
        return this.definitions.values().stream().flatMap(List::stream).anyMatch(definition -> !definition.channel().isPacket()
                && definition.channel().identifier().toString().equals(identifier)
                && definition.handles(MessageDirection.CLIENTBOUND) && extension.equals(definition.extension()));
    }

    public void handleCustomPayload(@NonNull String identifier, byte @NonNull [] data, @Nullable String sender) {
        if (this.session.isClosed()) {
            return;
        }

        for (NetworkChannel channel : this.definitions.keySet()) {
            if (!channel.isPacket() && channel.identifier().toString().equals(identifier)) {
                this.dispatch(channel, MessageDirection.CLIENTBOUND, sender, def -> this.decode(def, data, MessageDirection.CLIENTBOUND));
                return;
            }
        }

        GeyserImpl.getInstance().getLogger().debug("Received a custom payload for an unregistered channel: " + identifier);
    }

    @VisibleForTesting
    <T extends MessageBuffer> boolean handleMessages(@NonNull NetworkChannel channel, @NonNull List<Message<T>> messages, @NonNull MessageDirection direction) {
        for (Message<T> message : messages) {
            if (!this.dispatch(channel, direction, null, def -> message)) {
                return false;
            }
        }
        return true;
    }

    private boolean dispatch(@NonNull NetworkChannel channel, @NonNull MessageDirection direction, @Nullable String sender,
                             @NonNull Function<MessageDefinition<?, ?>, Message<?>> decoder) {
        // Each message type is decoded once and shared, so handlers of one type see each other's changes
        Map<Class<?>, Message<?>> decoded = new HashMap<>();
        List<MessageDefinition<?, ?>> handlers = this.ordered(new PipelineKey(channel, null, direction), () -> Stream.of(channel));
        for (MessageDefinition<?, ?> def : handlers.subList(indexAfter(sender, handlers), handlers.size())) {
            try {
                Message<?> message = decoded.computeIfAbsent(def.messageType(), type -> decoder.apply(def));
                if (message != null && this.handle(def, message, direction, channel) == MessageHandler.State.HANDLED) {
                    return false;
                }
            } catch (NetworkApiException e) {
                this.reportFailure(def, e);
            }
        }

        return true;
    }

    @SuppressWarnings("unchecked")
    private MessageHandler.State handle(@NonNull MessageDefinition<?, ?> def, @NonNull Message<?> decodedMessage, @NonNull MessageDirection direction, @NonNull Object type) {
        Call outer = CURRENT_CALL.get();
        for (Call call = outer; call != null; call = call.outer()) {
            if (call.handler() == def && call.direction() == direction && call.type().equals(type)) {
                return MessageHandler.State.UNHANDLED;
            }
        }

        MessageDefinition<MessageBuffer, Message<MessageBuffer>> definition = (MessageDefinition<MessageBuffer, Message<MessageBuffer>>) def;
        Message<MessageBuffer> message = (Message<MessageBuffer>) decodedMessage;

        CURRENT_CALL.set(new Call(def, direction, type, outer));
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
        } finally {
            CURRENT_CALL.set(outer);
        }
    }

    /**
     * Has to wrap whatever sends a packet on another thread, so that it still counts as sent by the current handler.
     */
    public static Runnable withinCurrentCall(@NonNull Runnable task) {
        Call call = CURRENT_CALL.get();
        if (call == null) {
            return task;
        }
        return () -> {
            Call outer = CURRENT_CALL.get();
            CURRENT_CALL.set(call);
            try {
                task.run();
            } finally {
                CURRENT_CALL.set(outer);
            }
        };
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
            (definition.anchors().isEmpty() ? ordered : pending).add(definition);
            for (String anchor : definition.anchors()) {
                // Not worth reporting if it is on a channel that doesn't match this packet
                if (this.definitions.values().stream().flatMap(List::stream).noneMatch(other -> definition.isAnchoredTo(other, anchor))) {
                    this.reportAnchor(definition, anchor, "no such handler is registered");
                }
            }
        }
        ordered.sort(Comparator.comparingInt((MessageDefinition<?, ?> definition) -> definition.priority(direction)).reversed());

        placeAnchored(ordered, pending);

        // Missing anchors (e.g. the other extension isn't installed) and anchor loops fall back to priority
        while (!pending.isEmpty()) {
            MessageDefinition<?, ?> next = pending.getFirst();
            for (int i = pending.size(); i > 0; i--) { // Ends at the handler with the missing anchor, or in the loop
                next = pending.stream().filter(next::isAnchoredTo).findFirst().orElse(next);
            }
            MessageDefinition<?, ?> definition = next;
            pending.remove(definition);

            int index = anchorIndex(definition, ordered);
            if (index < 0) {
                for (String anchor : definition.anchors()) {
                    if (pending.stream().anyMatch(other -> definition.isAnchoredTo(other, anchor))) {
                        this.reportAnchor(definition, anchor, "the anchors form a loop");
                    }
                }
                index = 0;
                while (index < ordered.size() && definition.priority(direction) <= ordered.get(index).priority(direction)) {
                    index++;
                }
            }
            ordered.add(index, definition);
            placeAnchored(ordered, pending);
        }

        ordered.removeIf(definition -> !definition.handles(direction));
        return List.copyOf(ordered);
    }

    private void reportAnchor(@NonNull MessageDefinition<?, ?> definition, @NonNull String anchor, @NonNull String problem) {
        if (!this.reportedAnchors.add(definition.channel().identifier() + " " + definition.name() + " " + anchor)) {
            return;
        }

        String namespace = definition.name().substring(0, definition.name().indexOf(':'));
        String message = "Handler '" + definition.name() + "' on channel '" + definition.channel().identifier() + "' can't be placed "
                + (anchor.equals(definition.beforeTag()) ? "before" : "after") + " '" + anchor + "', as " + problem + ".";
        if (anchor.startsWith(namespace + ":")) {
            GeyserImpl.getInstance().getLogger().warning(message + " (source: '" + namespace + "')");
        } else {
            GeyserImpl.getInstance().getLogger().debug(message);
        }
    }

    private static void placeAnchored(List<MessageDefinition<?, ?>> ordered, List<MessageDefinition<?, ?>> pending) {
        // Anchors can point at other anchored handlers, so place until nothing more resolves
        boolean progress = true;
        while (progress && !pending.isEmpty()) {
            progress = false;
            for (Iterator<MessageDefinition<?, ?>> iterator = pending.iterator(); iterator.hasNext(); ) {
                MessageDefinition<?, ?> definition = iterator.next();
                // Wait until all of them are placed, as "x:*" and a tag used on several channels stand for more than one handler
                int index = pending.stream().anyMatch(definition::isAnchoredTo) ? -1 : anchorIndex(definition, ordered);
                if (index >= 0) {
                    ordered.add(index, definition);
                    iterator.remove();
                    progress = true;
                }
            }
        }
    }

    private static int anchorIndex(MessageDefinition<?, ?> definition, List<MessageDefinition<?, ?>> ordered) {
        int before = -1;
        int after = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (before == -1 && definition.isAnchoredTo(ordered.get(i), definition.beforeTag())) {
                before = i;
            }
            if (definition.isAnchoredTo(ordered.get(i), definition.afterTag())) {
                after = i;
            }
        }
        return before != -1 || after == -1 ? before : after + 1;
    }

    @SuppressWarnings("unchecked")
    @NonNull
    private <T extends MessageBuffer, M extends Message<T>> MessageDefinition<T, M> findMessageDefinition(@NonNull NetworkChannel channel, @NonNull Message<T> message) {
        List<MessageDefinition<?, ?>> definitions = this.definitions.get(channel);
        if (definitions == null || definitions.isEmpty()) {
            throw new IllegalArgumentException("No message definition registered for channel: " + channel);
        }

        List<MessageDefinition<?, ?>> suitable = definitions.stream().filter(definition -> definition.messageType().isInstance(message)).toList();
        if (!suitable.isEmpty()) {
            // Several extensions can register the same channel, so preferably the definition of the one whose message this is
            String source = sourceOf(message, channel);
            return (MessageDefinition<T, M>) suitable.stream().filter(definition -> Objects.equals(definition.source(), source)).findFirst().orElse(suitable.getFirst());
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
     * @param type the type of the packet, or the channel of the plugin message
     * @param outer the call that led to this one
     */
    private record Call(MessageDefinition<?, ?> handler, MessageDirection direction, Object type, @Nullable Call outer) {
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

        // Any extension can use a plugin's channel, so there it's the one whose code this is
        @Nullable String extension() {
            return this.channel.isPacket() ? this.channel.identifier().namespace() : this.source;
        }

        @NonNull List<String> anchors() {
            return Stream.of(this.beforeTag, this.afterTag).filter(Objects::nonNull).toList();
        }

        boolean isAnchoredTo(@NonNull MessageDefinition<?, ?> other) {
            return this.isAnchoredTo(other, this.beforeTag) || this.isAnchoredTo(other, this.afterTag);
        }

        boolean isAnchoredTo(@NonNull MessageDefinition<?, ?> other, @Nullable String anchor) {
            return other != this && anchor != null
                    && (anchor.endsWith(":*") ? other.name().startsWith(anchor.substring(0, anchor.length() - 1)) : other.name().equals(anchor));
        }

        @SuppressWarnings("unchecked")
        byte @NonNull [] encode(@NonNull Message<?> message) {
            T buffer = this.codec.createBuffer();
            GeyserNetwork.encode(this.channel, (Message<T>) message, buffer);
            return buffer.serialize();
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
