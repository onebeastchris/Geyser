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

package org.geysermc.geyser.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufAllocator;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockPacketDefinition;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.JavaState;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.MessageFlag;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.PacketFlag;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.network.bedrock.CodecProcessor;
import org.geysermc.geyser.network.message.ByteBufCodec;
import org.geysermc.geyser.network.message.ByteBufCodecLE;
import org.geysermc.geyser.network.message.ByteBufMessageBuffer;
import org.geysermc.geyser.session.DownstreamSession;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.session.NetworkSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.jetbrains.annotations.VisibleForTesting;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The networking API of one session.
 * <p>
 * Registrations are rare and run under a lock; every registration rebuilds an immutable {@link DispatchTable}.
 * The packet hooks only read that table, so they need no locking, and with nothing registered they cost one field read.
 * <p>
 * Handlers run on the thread of the hook that calls them: Bedrock serverbound on the Bedrock network thread,
 * Bedrock clientbound on whichever thread sends the packet, Java packets on the Java network thread, and plugin
 * messages on the session's event loop.
 */
public class GeyserNetwork implements Network {
    private static final Route[] NO_ROUTES = new Route[0];
    private static final MessageDefinition<?, ?>[] NO_DEFINITIONS = new MessageDefinition<?, ?>[0];

    private final GeyserSession session;
    private final GeyserJavaState javaState;

    /**
     * What the dispatch table is built from, in registration order. Guarded by {@code this}.
     */
    private final Map<NetworkChannel, List<MessageDefinition<?, ?>>> definitions = new LinkedHashMap<>();
    private volatile DispatchTable table = DispatchTable.EMPTY;

    /**
     * Set while the API sends a Java packet, so the serverbound hook doesn't hand an extension its own packet.
     * Only used on the downstream event loop, where MCPL fires the sending event synchronously.
     */
    private boolean sendingJavaPacket;

    /**
     * Orders definitions by registration, as the definition lists are ordered by priority.
     */
    private int nextSequence;

    /**
     * Channels that already logged a failure with its stack trace; later failures go to the debug log, so a
     * broken handler of a frequent packet doesn't flood the log.
     */
    private final Set<NetworkChannel> failedChannels = ConcurrentHashMap.newKeySet();

    public GeyserNetwork(GeyserSession session) {
        this.session = session;
        this.javaState = new GeyserJavaState(session);
    }

    public void defineNetworkChannels(SessionDefineNetworkChannelsEvent.@NonNull State state) {
        SessionDefineNetworkChannelsEvent event = new SessionDefineNetworkChannelsEvent(this.session, state) {

            @Override
            public <M extends Message<MessageBuffer>> Builder.@NonNull Initial<M> define(@NonNull NetworkChannel channel, @NonNull MessageFactory<MessageBuffer, M> messageFactory) {
                return new NetworkDefinitionBuilder<>(registration -> onRegister(channel, messageFactory, registration));
            }

            @Override
            public <T extends MessageBuffer, M extends Message<T>> Builder.@NonNull Initial<M> define(@NonNull NetworkChannel channel, @NonNull MessageCodec<T> codec, @NonNull MessageFactory<T, M> messageFactory) {
                requireMessageChannel(channel);
                return new NetworkDefinitionBuilder<>(registration -> onRegister(channel, codec, messageFactory, registration));
            }

            @Override
            public <P> PacketBuilder.@NonNull Initial<P> packet(@NonNull PacketChannel<P> channel) {
                return new PacketDefinitionBuilder<>(registration -> onRegisterPacket(channel, registration));
            }
        };

        GeyserImpl.getInstance().eventBus().fire(event);
    }

    @VisibleForTesting
    <M extends Message<MessageBuffer>> Runnable onRegister(@NonNull NetworkChannel channel, @NonNull MessageFactory<MessageBuffer, M> messageFactory,
                                                          NetworkDefinitionBuilder.@NonNull RegistrationImpl<M> registration) {
        requireMessageChannel(channel);
        return this.onRegister(channel, null, messageFactory, registration);
    }

    @VisibleForTesting
    <P> Runnable onRegisterPacket(@NonNull PacketChannel<P> channel, NetworkDefinitionBuilder.@NonNull RegistrationImpl<PacketHolder<P>> registration) {
        if (!(channel instanceof PacketChannelImpl<P>)) {
            throw new NetworkRegistrationException(null, "Unsupported PacketChannel implementation " + channel.getClass().getName()
                    + ". Create packet channels with PacketChannel.bedrock or PacketChannel.java.");
        }
        // Packet channels hand over packet objects, so their messages are never decoded from bytes
        return this.<MessageBuffer, PacketHolder<P>>onRegister(channel, null, buffer -> {
            throw new UnsupportedOperationException("Packet channels don't decode messages");
        }, registration);
    }

    private static void requireMessageChannel(NetworkChannel channel) {
        if (channel instanceof PacketChannel<?>) {
            throw new NetworkRegistrationException(sourceOf(channel), "Channel '" + channel.identifier() + "' is a packet channel, which handles packet objects. "
                    + "Register its handlers with SessionDefineNetworkChannelsEvent#packet(channel) instead of define(...).");
        }
    }

    private <T extends MessageBuffer, M extends Message<T>> Runnable onRegister(@NonNull NetworkChannel channel, @Nullable MessageCodec<? extends T> codec,
                                                                                @NonNull MessageFactory<T, M> messageFactory,
                                                                                NetworkDefinitionBuilder.@NonNull RegistrationImpl<M> registration) {
        BaseNetworkChannel base = requireBase(channel);
        if (channel instanceof RawPacketChannelImpl<?> raw && raw.isJava() && registration.protocolState() == null) {
            throw new NetworkRegistrationException(sourceOf(channel),
                    "Raw Java packet channel '" + channel.identifier() + "' was registered without a protocol state. Java packet IDs differ per state, so "
                            + "call .protocolState(ProtocolState.GAME) (or another state) on the registration builder before .register().");
        }

        if (channel instanceof AbstractPacketChannel packet && !packet.isJava() && registration.protocolState() != null) {
            throw new NetworkRegistrationException(sourceOf(channel),
                    "Bedrock packet channel '" + channel.identifier() + "' was registered with a protocol state. Protocol states only exist on the Java "
                            + "connection; remove the .protocolState(...) call.");
        }

        boolean newPluginMessageChannel;
        MessageDefinition<T, M> definition;
        synchronized (this) {
            definition = MessageDefinition.create(base, codec, messageFactory, registration, this.nextSequence++);
            this.insert(base, definition);
            DispatchTable previous = this.table;
            this.table = DispatchTable.build(this.definitions);
            newPluginMessageChannel = this.table.pluginMessages.size() > previous.pluginMessages.size();
        }

        if (base instanceof AbstractPacketChannel packetChannel && !packetChannel.isJava()) {
            // Packets Geyser has no use for are disabled; registering a channel for one means an extension wants it
            boolean receive = definition.handles(MessageDirection.SERVERBOUND);
            if (base instanceof RawPacketChannelImpl<?> raw) {
                if (receive) {
                    CodecProcessor.enableReceivingPacketId(raw.packetId());
                }
            } else {
                CodecProcessor.enablePacket(base.messageType(), receive);
            }
        }

        if (newPluginMessageChannel) {
            this.announcePluginMessageChannel(base, "register");
        }
        return () -> this.unregister(base, definition);
    }

    private void unregister(BaseNetworkChannel channel, MessageDefinition<?, ?> definition) {
        boolean removedPluginMessageChannel;
        synchronized (this) {
            List<MessageDefinition<?, ?>> list = this.definitions.get(channel);
            if (list == null || !list.remove(definition)) {
                return;
            }

            if (list.isEmpty()) {
                this.definitions.remove(channel);
            }
            DispatchTable previous = this.table;
            this.table = DispatchTable.build(this.definitions);
            removedPluginMessageChannel = this.table.pluginMessages.size() < previous.pluginMessages.size();
        }

        if (removedPluginMessageChannel) {
            this.announcePluginMessageChannel(channel, "unregister");
        }
    }

    /**
     * Tells the Java server about a plugin message channel registered or unregistered after the initial
     * {@code minecraft:register} on login. Before that, the initial one includes it.
     */
    private void announcePluginMessageChannel(BaseNetworkChannel channel, String action) {
        DownstreamSession downstream = this.session.getDownstream();
        if (downstream != null && !downstream.isClosed() && downstream.isState(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME)) {
            this.session.sendDownstreamGamePacket(new ServerboundCustomPayloadPacket(MinecraftKey.key(action),
                    channel.identifier().toString().getBytes(StandardCharsets.UTF_8)));
        }
    }

    private void insert(BaseNetworkChannel channel, MessageDefinition<?, ?> definition) {
        List<MessageDefinition<?, ?>> list = this.definitions.computeIfAbsent(channel, key -> new ArrayList<>());

        String anchor = definition.beforeTag() != null ? definition.beforeTag() : definition.afterTag();
        int insertIndex = -1;
        if (anchor != null) {
            for (int i = 0; i < list.size(); i++) {
                if (anchor.equals(list.get(i).tag())) {
                    insertIndex = definition.beforeTag() != null ? i : i + 1;
                    break;
                }
            }

            if (insertIndex == -1 && !definition.anchorOptional()) {
                if (list.isEmpty()) {
                    this.definitions.remove(channel);
                }

                String relation = definition.beforeTag() != null ? "before" : "after";
                throw new NetworkRegistrationException(sourceOf(channel),
                        "Pipeline anchor tag '" + anchor + "' referenced by " + relation + "(...) was not found for channel '"
                                + channel.identifier() + "'. Make sure the handler that calls .tag(\"" + anchor
                                + "\") is registered before this one, use " + relation + "IfPresent(...), or remove the " + relation + "(...) call.");
            }
        }
        if (insertIndex == -1) {
            // Insert by descending priority, after handlers of equal priority
            insertIndex = list.size();
            for (int i = 0; i < list.size(); i++) {
                if (definition.priority() > list.get(i).priority()) {
                    insertIndex = i;
                    break;
                }
            }
        }

        list.add(insertIndex, definition);
    }

    @Override
    public @NonNull JavaState javaState() {
        return this.javaState;
    }

    @Override
    public @NonNull Set<NetworkChannel> registeredChannels() {
        return this.table.routes.keySet();
    }

    @Override
    public synchronized @NonNull List<String> handlerTags(@NonNull NetworkChannel channel) {
        List<MessageDefinition<?, ?>> definitions = this.definitions.get(channel);
        if (definitions == null) {
            return List.of();
        }

        List<String> tags = new ArrayList<>(definitions.size());
        for (MessageDefinition<?, ?> definition : definitions) {
            if (definition.tag() != null) {
                tags.add(definition.tag());
            }
        }
        return List.copyOf(tags);
    }

    /**
     * @return the plugin message channels to announce to the Java server through {@code minecraft:register}
     */
    public @NonNull Set<String> pluginMessageChannels() {
        return this.table.pluginMessages.keySet();
    }

    /*
     * Dispatching
     */

    /**
     * Runs the handlers registered for a Bedrock packet.
     *
     * @return the packet to continue with, which a raw handler may have replaced, or null if a handler cancelled it
     */
    public @Nullable BedrockPacket handleBedrockPacket(@NonNull BedrockPacket packet, @NonNull MessageDirection direction) {
        DispatchTable table = this.table;
        if (!table.bedrockPackets) {
            return packet;
        }

        packet = this.dispatchTyped(table.typedRoutes(packet.getClass(), false), packet, direction);
        if (packet == null) {
            return null;
        }

        if (table.bedrockRaw.isEmpty()) {
            return packet;
        }

        int packetId = this.bedrockPacketId(packet);
        Route[] routes = table.bedrockRaw.get(packetId);
        return routes == null ? packet : this.dispatchBedrockRaw(packet, packetId, routes, direction);
    }

    /**
     * Runs the handlers of packet channels, which may replace the packet.
     *
     * @return the packet to continue with, or null if a handler cancelled it
     */
    private <P> @Nullable P dispatchTyped(Route[] routes, P packet, MessageDirection direction) {
        PacketHolder<P> holder = null;
        for (Route route : routes) {
            if (route.handlers(direction).length == 0) {
                continue;
            }

            if (holder == null) {
                holder = new PacketHolder<>(packet);
            }
            if (this.dispatch(route, holder, direction) == Outcome.CANCEL) {
                return null;
            }
        }
        return holder == null ? packet : holder.packet();
    }

    private int bedrockPacketId(BedrockPacket packet) {
        if (packet instanceof UnknownPacket unknown) {
            return unknown.getPacketId();
        }

        BedrockPacketDefinition<? extends BedrockPacket> definition = this.bedrockCodec().getPacketDefinition(packet.getClass());
        return definition == null ? -1 : definition.getId();
    }

    private @Nullable BedrockPacket dispatchBedrockRaw(BedrockPacket packet, int packetId, Route[] routes, MessageDirection direction) {
        ByteBuf payload;
        if (packet instanceof UnknownPacket unknown) {
            payload = unknown.getPayload().retainedDuplicate();
        } else {
            payload = ByteBufAllocator.DEFAULT.buffer();
            try {
                this.bedrockCodec().tryEncode(this.session.getUpstream().getCodecHelper(), payload, packet);
            } catch (Exception e) {
                payload.release();
                this.logFailure(routes[0].channel(), "Could not encode " + packet.getClass().getSimpleName() + " for raw packet channels", e);
                return packet;
            }
        }

        try {
            ByteBuf modified = this.dispatchRaw(routes, payload, direction);
            if (modified == null) {
                return packet;
            }
            if (modified == CANCELLED) {
                return null;
            }

            if (direction == MessageDirection.CLIENTBOUND) {
                // Sent as-is, so this works for packets the client's codec has no serializer for, or Geyser disabled
                return unknownPacket(packetId, modified);
            }

            try {
                return this.bedrockCodec().tryDecode(this.session.getUpstream().getCodecHelper(), modified, packetId);
            } catch (Exception e) {
                this.logFailure(routes[0].channel(), "Could not decode the modified Bedrock packet " + packetId + "; continuing with the original", e);
                return packet;
            } finally {
                modified.release();
            }
        } finally {
            payload.release();
        }
    }

    /**
     * Runs the handlers registered for a Java packet.
     *
     * @return the packet to continue with, which a raw handler may have replaced, or null if a handler cancelled it
     */
    public @Nullable Packet handleJavaPacket(@NonNull Packet packet, @NonNull MessageDirection direction) {
        DispatchTable table = this.table;
        if (!table.javaPackets || this.sendingJavaPacket) {
            return packet;
        }

        packet = this.dispatchTyped(table.typedRoutes(packet.getClass(), true), packet, direction);
        if (packet == null) {
            return null;
        }

        if (table.javaRaw.isEmpty() || !(packet instanceof MinecraftPacket minecraftPacket)) {
            return packet;
        }

        MinecraftProtocol protocol = this.javaProtocol();
        if (protocol == null) {
            return packet;
        }

        int packetId;
        try {
            packetId = direction == MessageDirection.CLIENTBOUND
                    ? protocol.getInboundPacketRegistry().getClientboundId(packet.getClass())
                    : protocol.getOutboundPacketRegistry().getServerboundId(packet.getClass());
        } catch (IllegalArgumentException e) {
            return packet; // Not a packet of the current state
        }

        Route[] routes = table.javaRaw.get(packetId);
        if (routes == null) {
            return packet;
        }

        ByteBuf payload = ByteBufAllocator.DEFAULT.buffer();
        try {
            minecraftPacket.serialize(payload);

            ByteBuf modified = this.dispatchRaw(routes, payload, direction);
            if (modified == null) {
                return packet;
            }
            if (modified == CANCELLED) {
                return null;
            }

            try {
                return this.createJavaPacket(protocol, packetId, modified, direction);
            } catch (Exception e) {
                this.logFailure(routes[0].channel(), "Could not decode the modified Java packet " + packetId + "; continuing with the original", e);
                return packet;
            } finally {
                modified.release();
            }
        } catch (Exception e) {
            this.logFailure(routes[0].channel(), "Could not encode " + packet.getClass().getSimpleName() + " for raw packet channels", e);
            return packet;
        } finally {
            payload.release();
        }
    }

    /**
     * Runs the clientbound handlers of a plugin message.
     *
     * @return whether a handler marked the message as handled
     */
    public boolean handlePluginMessage(@NonNull String channel, byte @NonNull [] data) {
        Route[] routes = this.table.pluginMessages.get(channel);
        if (routes == null) {
            return false;
        }

        ByteBuf buffer = Unpooled.wrappedBuffer(data);
        for (Route route : routes) {
            if (route.handlers(MessageDirection.CLIENTBOUND).length == 0) {
                continue;
            }

            Message<?> message = this.decode(route, buffer.duplicate());
            if (message != null && this.dispatch(route, message, MessageDirection.CLIENTBOUND) == Outcome.CANCEL) {
                return true;
            }
        }
        return false;
    }

    /**
     * Marker returned by {@link #dispatchRaw} when a handler cancelled the packet. Not empty, as
     * {@link Unpooled} returns a shared one for empty buffers, which an encoded message may be.
     */
    private static final ByteBuf CANCELLED = Unpooled.wrappedBuffer(new byte[1]);

    /**
     * Decodes the payload for each raw route and runs its handlers.
     *
     * @return the re-encoded payload, which the caller releases, if a handler modified the message;
     *         {@link #CANCELLED}; or null if nothing changed
     */
    private @Nullable ByteBuf dispatchRaw(Route[] routes, ByteBuf payload, MessageDirection direction) {
        ByteBuf modified = null;
        ProtocolState state = null;
        for (Route route : routes) {
            if (route.handlers(direction).length == 0) {
                continue;
            }

            if (route.stateBound(direction)) {
                // Java packet IDs are only unique within a state, so don't decode packets of other states
                if (state == null) {
                    state = this.currentState(direction);
                }
                if (!route.handlesState(direction, state)) {
                    continue;
                }
            }

            Message<?> message = this.decode(route, (modified != null ? modified : payload).duplicate());
            if (message == null) {
                continue;
            }

            Outcome outcome = this.dispatch(route, message, direction);
            if (outcome == Outcome.CANCEL) {
                if (modified != null) {
                    modified.release();
                }
                return CANCELLED;
            }
            if (outcome == Outcome.MODIFIED) {
                ByteBuf encoded = this.encode(route, message);
                if (encoded != null) {
                    if (modified != null) {
                        modified.release();
                    }
                    modified = encoded;
                }
            }
        }
        return modified;
    }

    private ProtocolState currentState(MessageDirection direction) {
        return direction == MessageDirection.CLIENTBOUND ? this.javaState.inbound() : this.javaState.outbound();
    }

    private Outcome dispatch(Route route, Message<?> message, MessageDirection direction) {
        boolean modified = false;
        ProtocolState state = null;
        for (MessageDefinition<?, ?> definition : route.handlers(direction)) {
            if (definition.state() != null) {
                if (state == null) {
                    state = this.currentState(direction);
                }
                if (definition.state() != state) {
                    continue;
                }
            }

            MessageHandler.State result;
            try {
                result = definition.handle(message, direction);
            } catch (Throwable t) {
                // One broken handler shouldn't take Geyser's own handling of the packet with it
                this.logFailure(route.channel(), "Handler threw while handling a " + direction.name().toLowerCase(Locale.ROOT) + " "
                        + describe(message) + "; skipped it", t);
                continue;
            }

            if (result == MessageHandler.State.HANDLED) {
                this.logDispatch(route, message, direction, result);
                return Outcome.CANCEL;
            }
            if (result == MessageHandler.State.MODIFIED) {
                this.logDispatch(route, message, direction, result);
                modified = true;
            }
        }
        return modified ? Outcome.MODIFIED : Outcome.PASS;
    }

    private @Nullable Message<?> decode(Route route, ByteBuf data) {
        MessageDefinition<?, ?> definition = route.decoder();
        try {
            return definition.create(definition.wrap(data));
        } catch (Throwable t) {
            this.logFailure(route.channel(), "Could not decode a message (" + data.readableBytes() + " bytes); the payload doesn't match the message factory", t);
            return null;
        }
    }

    private @Nullable ByteBuf encode(Route route, Message<?> message) {
        try {
            return Unpooled.wrappedBuffer(encodeMessage(route.decoder().codec(), message));
        } catch (Throwable t) {
            this.logFailure(route.channel(), "Could not encode the modified " + describe(message) + "; continuing with the unmodified packet", t);
            return null;
        }
    }

    /*
     * Sending
     */

    @Override
    public <T extends MessageBuffer> void send(@NonNull NetworkChannel channel, @NonNull Message<T> message, @NonNull MessageDirection direction, @NonNull MessageFlag... flags) {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(direction, "direction");
        BaseNetworkChannel base = requireBase(channel);
        boolean immediate = immediate(flags);

        if (base instanceof PacketChannelImpl<?>) {
            throw new NetworkDispatchException(sourceOf(base), "Channel '" + base.identifier() + "' is a packet channel, which sends packet objects. "
                    + "Send the packet with send(PacketChannel, packet, direction) instead of a message.");
        }
        if (base instanceof RawPacketChannelImpl<?> raw) {
            this.sendRaw(raw, message, direction, immediate);
            return;
        }

        // TODO: Proxy level-support for sending custom payloads up to the proxy if Geyser is on the backend
        if (direction != MessageDirection.SERVERBOUND) {
            throw new NetworkDispatchException(sourceOf(base), "Channel '" + base.identifier() + "' is a plugin message channel. "
                    + "Plugin messages can only be sent SERVERBOUND, to the Java server.");
        }

        MessageDefinition<?, ?> definition = this.table.decoder(base);
        byte[] data = this.encodeForSend(base, definition != null ? definition.codec() : ByteBufCodec.INSTANCE, message);
        this.sendJavaPacket(new ServerboundCustomPayloadPacket(base.key(), data), base);
    }

    @Override
    public <P> void send(@NonNull PacketChannel<P> channel, @NonNull P packet, @NonNull MessageDirection direction, @NonNull MessageFlag... flags) {
        Objects.requireNonNull(packet, "packet");
        Objects.requireNonNull(direction, "direction");
        if (!(requireBase(channel) instanceof PacketChannelImpl<?> packetChannel)) {
            throw new NetworkDispatchException(sourceOf(channel), "Unsupported PacketChannel implementation " + channel.getClass().getName()
                    + ". Create packet channels with PacketChannel.bedrock or PacketChannel.java.");
        }
        if (!packetChannel.messageType().isInstance(packet)) {
            throw new NetworkDispatchException(sourceOf(channel), "Channel '" + channel.identifier() + "' sends " + packetChannel.messageType().getSimpleName()
                    + " packets, but was given " + packet.getClass().getSimpleName() + ".");
        }

        if (packet instanceof BedrockPacket bedrockPacket) {
            this.requireSide(packetChannel, false, packet);
            if (direction == MessageDirection.CLIENTBOUND) {
                this.sendBedrockPacket(packetChannel, bedrockPacket, immediate(flags));
            } else {
                this.injectBedrockPacket(bedrockPacket);
            }
        } else if (packet instanceof Packet javaPacket) {
            this.requireSide(packetChannel, true, packet);
            if (direction == MessageDirection.CLIENTBOUND) {
                this.injectJavaPacket(javaPacket, packetChannel);
            } else {
                this.sendJavaPacket(javaPacket, packetChannel);
            }
        } else {
            throw new NetworkDispatchException(sourceOf(channel), packet.getClass().getName() + " is neither a Bedrock nor a Java packet.");
        }
    }

    private static boolean immediate(MessageFlag... flags) {
        for (MessageFlag flag : flags) {
            if (flag == PacketFlag.IMMEDIATE) {
                return true;
            }
        }
        return false;
    }

    private void sendRaw(RawPacketChannelImpl<?> raw, Message<?> message, MessageDirection direction, boolean immediate) {
        MessageDefinition<?, ?> definition = this.table.decoder(raw);
        ByteBuf data = Unpooled.wrappedBuffer(this.encodeForSend(raw, definition != null ? definition.codec() : defaultCodec(raw), message));
        if (raw.isJava()) {
            MinecraftProtocol protocol = this.javaProtocol();
            if (protocol == null) {
                throw new NetworkDispatchException(sourceOf(raw), "Cannot send on raw Java channel '" + raw.identifier() + "' before the Java connection exists.");
            }

            Packet packet;
            try {
                packet = this.createJavaPacket(protocol, raw.packetId(), data, direction);
            } catch (Exception e) {
                throw new NetworkDispatchException(sourceOf(raw), "Java packet ID " + raw.packetId() + " (channel '" + raw.identifier() + "') could not be decoded in the "
                        + (direction == MessageDirection.CLIENTBOUND ? protocol.getInboundState() : protocol.getOutboundState())
                        + " state. Java packet IDs change between Minecraft versions; check it against the server's version.", e);
            }

            if (direction == MessageDirection.CLIENTBOUND) {
                this.injectJavaPacket(packet, raw);
            } else {
                this.sendJavaPacket(packet, raw);
            }
        } else if (direction == MessageDirection.CLIENTBOUND) {
            this.session.getUpstream().sendPacketUnhooked(unknownPacket(raw.packetId(), data), immediate);
        } else {
            BedrockPacket packet;
            try {
                packet = this.bedrockCodec().tryDecode(this.session.getUpstream().getCodecHelper(), data, raw.packetId());
            } catch (Exception e) {
                throw new NetworkDispatchException(sourceOf(raw), "Bedrock packet ID " + raw.packetId() + " (channel '" + raw.identifier()
                        + "') could not be decoded as a packet from the client", e);
            }
            this.injectBedrockPacket(packet);
        }
    }

    private void sendBedrockPacket(PacketChannelImpl<?> channel, BedrockPacket packet, boolean immediate) {
        BedrockCodec codec = this.bedrockCodec();
        BedrockPacketDefinition<? extends BedrockPacket> definition = codec.getPacketDefinition(packet.getClass());
        if (definition == null) {
            throw new NetworkDispatchException(sourceOf(channel), packet.getClass().getSimpleName() + " does not exist in the Bedrock protocol of this client ("
                    + codec.getProtocolVersion() + "). Check GeyserConnection#protocolVersion() before sending it.");
        }
        if (CodecProcessor.isSendingDisabled(definition)) {
            throw new NetworkDispatchException(sourceOf(channel), "Geyser disables " + packet.getClass().getSimpleName()
                    + " until an extension registers a PacketChannel for it. Register PacketChannel.bedrock(extension, "
                    + packet.getClass().getSimpleName() + ".class) in SessionDefineNetworkChannelsEvent first.");
        }

        this.session.getUpstream().sendPacketUnhooked(packet, immediate);
    }

    /**
     * Handles a packet as if the Bedrock client had sent it, on the Bedrock network thread, without running the hooks.
     */
    private void injectBedrockPacket(BedrockPacket packet) {
        BedrockPacketHandler handler = this.session.getUpstream().getSession().getPacketHandler();
        Channel channel = this.session.getUpstream().getSession().getPeer().getChannel();
        if (channel.eventLoop().inEventLoop()) {
            packet.handle(handler);
        } else {
            channel.eventLoop().execute(() -> packet.handle(handler));
        }
    }

    /**
     * Handles a packet as if the Java server had sent it, on the session's event loop, without running the hooks.
     */
    private void injectJavaPacket(Packet packet, NetworkChannel channel) {
        NetworkSession downstream = this.downstreamSession(channel);
        // Like MCProtocolLib's own receiving, so translators run on the thread they expect, in order with real packets
        if (packet.shouldRunOnGameThread()) {
            downstream.getPacketHandlerExecutor().execute(() -> downstream.callPacketReceived(packet));
        } else {
            downstream.getChannel().eventLoop().execute(() -> downstream.callPacketReceived(packet));
        }
    }

    private void sendJavaPacket(Packet packet, NetworkChannel channel) {
        NetworkSession downstream = this.downstreamSession(channel);
        Channel nettyChannel = downstream.getChannel();
        if (nettyChannel.eventLoop().inEventLoop()) {
            this.sendJavaPacket0(downstream, packet);
        } else {
            nettyChannel.eventLoop().execute(() -> this.sendJavaPacket0(downstream, packet));
        }
    }

    private void sendJavaPacket0(NetworkSession downstream, Packet packet) {
        this.sendingJavaPacket = true;
        try {
            downstream.send(packet);
        } finally {
            this.sendingJavaPacket = false;
        }
    }

    private NetworkSession downstreamSession(NetworkChannel channel) {
        DownstreamSession downstream = this.session.getDownstream();
        if (downstream == null || !downstream.getSession().isConnected()) {
            throw new NetworkDispatchException(sourceOf(channel), "Cannot use channel '" + channel.identifier()
                    + "' before the connection to the Java server exists. Send Java messages from SessionDefineNetworkChannelsEvent.State.LOGGED_IN on.");
        }
        return (NetworkSession) downstream.getSession();
    }

    private void requireSide(AbstractPacketChannel channel, boolean java, Object packet) {
        if (channel.isJava() != java) {
            throw new NetworkDispatchException(sourceOf(channel), "Channel '" + channel.identifier() + "' is a " + (channel.isJava() ? "Java" : "Bedrock")
                    + " packet channel, but was given the " + (java ? "Java" : "Bedrock") + " packet " + packet.getClass().getSimpleName() + ".");
        }
    }

    private byte[] encodeForSend(BaseNetworkChannel channel, MessageCodec<?> codec, Message<?> message) {
        try {
            return encodeMessage(codec, message);
        } catch (Throwable t) {
            throw new NetworkDispatchException(sourceOf(channel), "Encoding " + describe(message) + " for channel '" + channel.identifier()
                    + "' threw a " + t.getClass().getSimpleName() + ". This is a bug in the message's encode method.", t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static byte[] encodeMessage(MessageCodec<?> codec, Message<?> message) {
        MessageBuffer buffer = codec.createBuffer();
        ((Message) message).encode(buffer);
        return buffer.serialize();
    }

    private Packet createJavaPacket(MinecraftProtocol protocol, int packetId, ByteBuf data, MessageDirection direction) {
        return direction == MessageDirection.CLIENTBOUND
                ? protocol.getInboundPacketRegistry().createClientboundPacket(packetId, data)
                : protocol.getOutboundPacketRegistry().createServerboundPacket(packetId, data);
    }

    /**
     * @param payload a buffer the packet takes ownership of; it is released once the packet is encoded
     */
    private static UnknownPacket unknownPacket(int packetId, ByteBuf payload) {
        UnknownPacket packet = new UnknownPacket();
        packet.setPacketId(packetId);
        packet.setPayload(payload);
        return packet;
    }

    private BedrockCodec bedrockCodec() {
        return this.session.getUpstream().getSession().getCodec();
    }

    private @Nullable MinecraftProtocol javaProtocol() {
        DownstreamSession downstream = this.session.getDownstream();
        return downstream == null ? null : downstream.getSession().getPacketProtocol();
    }

    /*
     * Diagnostics
     */

    private void logFailure(BaseNetworkChannel channel, String message, Throwable cause) {
        if (cause instanceof VirtualMachineError error) {
            throw error;
        }

        NetworkDispatchException exception = new NetworkDispatchException(sourceOf(channel), "Channel '" + channel.identifier() + "': " + message, cause);
        if (this.failedChannels.add(channel)) {
            this.session.getGeyser().getLogger().error(exception.getMessage() + " (further failures of this channel are only logged in debug mode)", cause);
        } else {
            this.session.getGeyser().getLogger().debug(exception.getMessage() + ": " + cause);
        }
    }

    private void logDispatch(Route route, Message<?> message, MessageDirection direction, MessageHandler.State result) {
        if (this.session.getGeyser().getLogger().isDebug()) {
            this.session.getGeyser().getLogger().debug("[Network API] " + this.session.bedrockUsername() + ": channel '" + route.channel().identifier()
                    + "' marked " + direction.name().toLowerCase(Locale.ROOT) + " " + describe(message) + " as " + result);
        }
    }

    private static String describe(Message<?> message) {
        if (message instanceof PacketHolder<?> holder) {
            return holder.packet().getClass().getSimpleName();
        }
        return message.getClass().getSimpleName();
    }

    private static BaseNetworkChannel requireBase(NetworkChannel channel) {
        Objects.requireNonNull(channel, "channel");
        if (!(channel instanceof BaseNetworkChannel base)) {
            throw new NetworkRegistrationException(null, "Unsupported NetworkChannel implementation " + channel.getClass().getName()
                    + ". Create channels with NetworkChannel.of, PacketChannel or RawPacketChannel.");
        }
        return base;
    }

    private static MessageCodec<? extends MessageBuffer> defaultCodec(BaseNetworkChannel channel) {
        // Bedrock packets are little-endian; Java packets and plugin messages are big-endian
        return channel instanceof AbstractPacketChannel packetChannel && !packetChannel.isJava() ? ByteBufCodec.INSTANCE_LE : ByteBufCodec.INSTANCE;
    }

    private static @Nullable String sourceOf(@Nullable NetworkChannel channel) {
        if (channel == null) {
            return null;
        }

        String namespace = channel.identifier().namespace();
        return namespace.isBlank() ? null : namespace;
    }

    private enum Outcome {
        PASS,
        MODIFIED,
        CANCEL
    }

    /**
     * A channel and its handlers, already filtered and ordered per direction.
     *
     * @param decoder the earliest registered definition; its codec and factory decode the channel's messages
     */
    private record Route(BaseNetworkChannel channel, MessageDefinition<?, ?> decoder,
                         MessageDefinition<?, ?>[] clientbound, MessageDefinition<?, ?>[] serverbound) {

        MessageDefinition<?, ?>[] handlers(MessageDirection direction) {
            return direction == MessageDirection.CLIENTBOUND ? this.clientbound : this.serverbound;
        }

        static Route of(BaseNetworkChannel channel, List<MessageDefinition<?, ?>> definitions) {
            MessageDefinition<?, ?> decoder = definitions.get(0);
            for (MessageDefinition<?, ?> definition : definitions) {
                if (definition.sequence() < decoder.sequence()) {
                    decoder = definition;
                }
            }
            return new Route(channel, decoder, order(definitions, MessageDirection.CLIENTBOUND), order(definitions, MessageDirection.SERVERBOUND));
        }

        /**
         * @return whether every handler for the direction is bound to a protocol state
         */
        boolean stateBound(MessageDirection direction) {
            for (MessageDefinition<?, ?> definition : this.handlers(direction)) {
                if (definition.state() == null) {
                    return false;
                }
            }
            return true;
        }

        boolean handlesState(MessageDirection direction, ProtocolState state) {
            for (MessageDefinition<?, ?> definition : this.handlers(direction)) {
                if (definition.state() == state) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Handlers anchored with pipeline tags keep their place; the runs of handlers between them are sorted by priority for the direction.
         */
        private static MessageDefinition<?, ?>[] order(List<MessageDefinition<?, ?>> definitions, MessageDirection direction) {
            List<MessageDefinition<?, ?>> ordered = new ArrayList<>();
            List<MessageDefinition<?, ?>> unpinned = new ArrayList<>();
            for (MessageDefinition<?, ?> definition : definitions) {
                if (!definition.handles(direction)) {
                    continue;
                }

                if (definition.pinned()) {
                    flush(unpinned, ordered, direction);
                    ordered.add(definition);
                } else {
                    unpinned.add(definition);
                }
            }
            flush(unpinned, ordered, direction);
            return ordered.isEmpty() ? NO_DEFINITIONS : ordered.toArray(NO_DEFINITIONS);
        }

        private static void flush(List<MessageDefinition<?, ?>> unpinned, List<MessageDefinition<?, ?>> ordered, MessageDirection direction) {
            unpinned.sort((a, b) -> Integer.compare(b.priority(direction), a.priority(direction)));
            ordered.addAll(unpinned);
            unpinned.clear();
        }
    }

    /**
     * An immutable snapshot of the registrations, indexed for the packet hooks.
     */
    private static final class DispatchTable {
        static final DispatchTable EMPTY = new DispatchTable(Map.of());

        final Map<NetworkChannel, Route> routes;
        final Map<String, Route[]> pluginMessages;
        final Int2ObjectMap<Route[]> bedrockRaw;
        final Int2ObjectMap<Route[]> javaRaw;
        final boolean bedrockPackets;
        final boolean javaPackets;
        private final Route[] bedrockTyped;
        private final Route[] javaTyped;
        // Typed channels match subclasses too, so the routes of each packet class are resolved on first use
        private final Map<Class<?>, Route[]> bedrockTypedCache = new ConcurrentHashMap<>();
        private final Map<Class<?>, Route[]> javaTypedCache = new ConcurrentHashMap<>();

        private DispatchTable(Map<NetworkChannel, List<MessageDefinition<?, ?>>> definitions) {
            Map<NetworkChannel, Route> routes = new LinkedHashMap<>();
            Map<String, List<Route>> pluginMessages = new LinkedHashMap<>();
            Int2ObjectMap<List<Route>> bedrockRaw = new Int2ObjectOpenHashMap<>();
            Int2ObjectMap<List<Route>> javaRaw = new Int2ObjectOpenHashMap<>();
            List<Route> bedrockTyped = new ArrayList<>();
            List<Route> javaTyped = new ArrayList<>();

            for (Map.Entry<NetworkChannel, List<MessageDefinition<?, ?>>> entry : definitions.entrySet()) {
                BaseNetworkChannel channel = (BaseNetworkChannel) entry.getKey();
                Route route = Route.of(channel, entry.getValue());
                routes.put(channel, route);

                if (channel instanceof RawPacketChannelImpl<?> raw) {
                    (raw.isJava() ? javaRaw : bedrockRaw).computeIfAbsent(raw.packetId(), id -> new ArrayList<>()).add(route);
                } else if (channel instanceof PacketChannelImpl<?> packetChannel) {
                    (packetChannel.isJava() ? javaTyped : bedrockTyped).add(route);
                } else {
                    pluginMessages.computeIfAbsent(channel.identifier().toString(), id -> new ArrayList<>()).add(route);
                }
            }

            this.routes = Collections.unmodifiableMap(routes);
            Map<String, Route[]> pluginMessageArrays = new LinkedHashMap<>();
            pluginMessages.forEach((id, list) -> pluginMessageArrays.put(id, list.toArray(NO_ROUTES)));
            this.pluginMessages = Collections.unmodifiableMap(pluginMessageArrays);
            this.bedrockRaw = toArrays(bedrockRaw);
            this.javaRaw = toArrays(javaRaw);
            this.bedrockTyped = bedrockTyped.toArray(NO_ROUTES);
            this.javaTyped = javaTyped.toArray(NO_ROUTES);
            this.bedrockPackets = this.bedrockTyped.length != 0 || !this.bedrockRaw.isEmpty();
            this.javaPackets = this.javaTyped.length != 0 || !this.javaRaw.isEmpty();
        }

        static DispatchTable build(Map<NetworkChannel, List<MessageDefinition<?, ?>>> definitions) {
            return definitions.isEmpty() ? EMPTY : new DispatchTable(definitions);
        }

        private static Int2ObjectMap<Route[]> toArrays(Int2ObjectMap<List<Route>> lists) {
            if (lists.isEmpty()) {
                return Int2ObjectMaps.emptyMap();
            }

            Int2ObjectMap<Route[]> arrays = new Int2ObjectOpenHashMap<>(lists.size());
            for (Int2ObjectMap.Entry<List<Route>> entry : lists.int2ObjectEntrySet()) {
                arrays.put(entry.getIntKey(), entry.getValue().toArray(NO_ROUTES));
            }
            return Int2ObjectMaps.unmodifiable(arrays);
        }

        Route[] typedRoutes(Class<?> packetClass, boolean java) {
            Route[] candidates = java ? this.javaTyped : this.bedrockTyped;
            if (candidates.length == 0) {
                return NO_ROUTES;
            }

            Map<Class<?>, Route[]> cache = java ? this.javaTypedCache : this.bedrockTypedCache;
            Route[] routes = cache.get(packetClass);
            if (routes == null) {
                List<Route> matches = new ArrayList<>();
                for (Route route : candidates) {
                    if (route.channel().messageType().isAssignableFrom(packetClass)) {
                        matches.add(route);
                    }
                }

                routes = matches.isEmpty() ? NO_ROUTES : matches.toArray(NO_ROUTES);
                Route[] existing = cache.putIfAbsent(packetClass, routes);
                if (existing != null) {
                    routes = existing;
                }
            }
            return routes;
        }

        @Nullable MessageDefinition<?, ?> decoder(NetworkChannel channel) {
            Route route = this.routes.get(channel);
            return route == null ? null : route.decoder();
        }
    }

    /**
     * One registration of a channel.
     */
    public record MessageDefinition<T extends MessageBuffer, M extends Message<T>>(
            @NonNull MessageCodec<T> codec,
            @NonNull MessageFactory<T, M> messageFactory,
            @Nullable MessageHandler<M> handler,
            MessageHandler.@Nullable Sided<M> clientboundHandler,
            MessageHandler.@Nullable Sided<M> serverboundHandler,
            int priority,
            int clientboundPriority,
            int serverboundPriority,
            @Nullable ProtocolState state,
            @Nullable String tag,
            @Nullable String beforeTag,
            @Nullable String afterTag,
            boolean anchorOptional,
            int sequence
    ) {

        @SuppressWarnings("unchecked")
        static <T extends MessageBuffer, M extends Message<T>> MessageDefinition<T, M> create(BaseNetworkChannel channel, @Nullable MessageCodec<? extends T> codec,
                                                                                              MessageFactory<T, M> factory,
                                                                                              NetworkDefinitionBuilder.RegistrationImpl<M> registration, int sequence) {
            NetworkDefinitionBuilder.HandlerEntry<M> bidirectional = registration.handler();
            NetworkDefinitionBuilder.SidedHandlerEntry<M> clientbound = registration.clientbound();
            NetworkDefinitionBuilder.SidedHandlerEntry<M> serverbound = registration.serverbound();

            int clientboundPriority = clientbound != null ? clientbound.priority().value() : 0;
            int serverboundPriority = serverbound != null ? serverbound.priority().value() : 0;
            int priority;
            if (bidirectional != null) {
                priority = bidirectional.priority().value();
            } else if (clientbound != null && serverbound != null) {
                priority = Math.max(clientboundPriority, serverboundPriority);
            } else {
                priority = clientbound != null ? clientboundPriority : serverboundPriority;
            }

            return new MessageDefinition<>(
                    (MessageCodec<T>) (codec != null ? codec : defaultCodec(channel)),
                    factory,
                    bidirectional != null ? bidirectional.handler() : null,
                    clientbound != null ? clientbound.handler() : null,
                    serverbound != null ? serverbound.handler() : null,
                    priority,
                    clientboundPriority,
                    serverboundPriority,
                    registration.protocolState(),
                    registration.tag(),
                    registration.beforeTag(),
                    registration.afterTag(),
                    registration.anchorOptional(),
                    sequence
            );
        }

        boolean handles(MessageDirection direction) {
            return this.handler != null || (direction == MessageDirection.CLIENTBOUND ? this.clientboundHandler : this.serverboundHandler) != null;
        }

        boolean pinned() {
            return this.tag != null || this.beforeTag != null || this.afterTag != null;
        }

        public int priority(@NonNull MessageDirection direction) {
            if (this.handler != null) {
                return this.priority;
            }
            return direction == MessageDirection.CLIENTBOUND ? this.clientboundPriority : this.serverboundPriority;
        }

        @SuppressWarnings("unchecked")
        MessageHandler.State handle(Message<?> message, MessageDirection direction) {
            M typed = (M) message;
            if (this.handler != null) {
                return this.handler.handle(typed, direction);
            }

            MessageHandler.Sided<M> sided = direction == MessageDirection.CLIENTBOUND ? this.clientboundHandler : this.serverboundHandler;
            return sided == null ? MessageHandler.State.UNHANDLED : sided.handle(typed);
        }

        @SuppressWarnings("unchecked")
        MessageBuffer wrap(ByteBuf data) {
            if (this.codec instanceof ByteBufCodec || this.codec instanceof ByteBufCodecLE) {
                return new ByteBufMessageBuffer((MessageCodec<ByteBufMessageBuffer>) this.codec, data);
            }
            return this.codec.createBuffer(ByteBufUtil.getBytes(data));
        }

        @SuppressWarnings("unchecked")
        M create(MessageBuffer buffer) {
            return this.messageFactory.create((T) buffer);
        }
    }
}
