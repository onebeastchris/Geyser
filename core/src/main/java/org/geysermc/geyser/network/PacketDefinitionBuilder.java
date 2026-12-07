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

package org.geysermc.geyser.network;

import org.checkerframework.checker.nullness.qual.NonNull;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.api.network.message.PacketHandler;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Builds a packet channel registration on top of {@link NetworkDefinitionBuilder}: the packet travels
 * in a {@link PacketHolder}, and the packet handlers are adapted to message handlers.
 */
public class PacketDefinitionBuilder<P> implements SessionDefineNetworkChannelsEvent.PacketBuilder.Initial<P> {
    private final NetworkDefinitionBuilder<PacketHolder<P>> delegate;

    /**
     * @param registrationCallback registers the definition and returns the action that unregisters it
     */
    public PacketDefinitionBuilder(@NonNull Function<NetworkDefinitionBuilder.RegistrationImpl<PacketHolder<P>>, Runnable> registrationCallback) {
        this.delegate = new NetworkDefinitionBuilder<>(registrationCallback);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Initial<P> protocolState(@NonNull ProtocolState state) {
        this.delegate.protocolState(state);
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Initial<P> pipeline(@NonNull Consumer<SessionDefineNetworkChannelsEvent.Builder.Pipeline> pipeline) {
        this.delegate.pipeline(pipeline);
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Sided<P> clientbound(PacketHandler.@NonNull Sided<P> handler) {
        return this.clientbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Sided<P> clientbound(@NonNull MessagePriority priority, PacketHandler.@NonNull Sided<P> handler) {
        Objects.requireNonNull(handler, "handler");
        this.delegate.clientbound(priority, holder -> apply(holder, handler.handle(holder.packet())));
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Sided<P> serverbound(PacketHandler.@NonNull Sided<P> handler) {
        return this.serverbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Sided<P> serverbound(@NonNull MessagePriority priority, PacketHandler.@NonNull Sided<P> handler) {
        Objects.requireNonNull(handler, "handler");
        this.delegate.serverbound(priority, holder -> apply(holder, handler.handle(holder.packet())));
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Bidirectional<P> bidirectional(@NonNull PacketHandler<P> handler) {
        return this.bidirectional(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.PacketBuilder.@NonNull Bidirectional<P> bidirectional(@NonNull MessagePriority priority, @NonNull PacketHandler<P> handler) {
        Objects.requireNonNull(handler, "handler");
        this.delegate.bidirectional(priority, (holder, direction) -> apply(holder, handler.handle(holder.packet(), direction)));
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.@NonNull Registration register() {
        return this.delegate.register();
    }

    private static <P> MessageHandler.State apply(PacketHolder<P> holder, P result) {
        if (result == null) {
            return MessageHandler.State.HANDLED;
        }
        if (result != holder.packet()) {
            holder.replace(result);
            return MessageHandler.State.MODIFIED;
        }
        return MessageHandler.State.UNHANDLED;
    }
}
