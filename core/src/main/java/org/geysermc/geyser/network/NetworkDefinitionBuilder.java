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

import org.checkerframework.checker.nullness.qual.NonNull;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;

public class NetworkDefinitionBuilder<M extends Message<? extends MessageBuffer>> implements SessionDefineNetworkChannelsEvent.Builder.Initial<M> {
    private ProtocolState protocolState;
    private HandlerEntry<M> handler;
    private SidedHandlerEntry<M> clientbound;
    private SidedHandlerEntry<M> serverbound;

    private String tag;
    private String beforeTag;
    private String afterTag;
    private boolean anchorOptional;

    private final Function<RegistrationImpl<M>, Runnable> registrationCallback;
    private boolean registered;

    /**
     * @param registrationCallback registers the definition and returns the action that unregisters it
     */
    public NetworkDefinitionBuilder(@NonNull Function<RegistrationImpl<M>, Runnable> registrationCallback) {
        this.registrationCallback = registrationCallback;
    }

    @Override
    public @NonNull Initial<M> protocolState(@NonNull ProtocolState state) {
        this.protocolState = Objects.requireNonNull(state, "state");
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Initial<M> pipeline(@NonNull Consumer<Pipeline> pipeline) {
        Objects.requireNonNull(pipeline, "pipeline");
        PipelineImpl impl = new PipelineImpl();
        pipeline.accept(impl);
        this.tag = impl.tag;
        this.beforeTag = impl.beforeTag;
        this.afterTag = impl.afterTag;
        this.anchorOptional = impl.anchorOptional;
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Sided<M> clientbound(MessageHandler.@NonNull Sided<M> handler) {
        return this.clientbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Sided<M> clientbound(@NonNull MessagePriority priority, MessageHandler.@NonNull Sided<M> handler) {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");
        this.clientbound = new SidedHandlerEntry<>(priority, handler);
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Sided<M> serverbound(MessageHandler.@NonNull Sided<M> handler) {
        return this.serverbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Sided<M> serverbound(@NonNull MessagePriority priority, MessageHandler.@NonNull Sided<M> handler) {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");
        this.serverbound = new SidedHandlerEntry<>(priority, handler);
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Bidirectional<M> bidirectional(@NonNull MessageHandler<M> handler) {
        return this.bidirectional(MessagePriority.NORMAL, handler);
    }

    @Override
    public SessionDefineNetworkChannelsEvent.Builder.@NonNull Bidirectional<M> bidirectional(@NonNull MessagePriority priority, @NonNull MessageHandler<M> handler) {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");
        this.handler = new HandlerEntry<>(priority, handler);
        return this;
    }

    @Override
    public SessionDefineNetworkChannelsEvent.@NonNull Registration<M> register() {
        if (this.registered) {
            throw new NetworkRegistrationException(null,
                    "register() has already been called on this builder. Each define(...) call must be paired with exactly one register() call.");
        }
        if (this.handler != null && (this.clientbound != null || this.serverbound != null)) {
            throw new NetworkRegistrationException(null,
                    "Cannot mix bidirectional() with clientbound()/serverbound() on the same registration. Pick one style: either a single bidirectional handler, or one or more sided handlers.");
        }
        RegistrationImpl<M> registration = new RegistrationImpl<>(
                this.protocolState,
                this.handler,
                this.clientbound,
                this.serverbound,
                this.tag,
                this.beforeTag,
                this.afterTag,
                this.anchorOptional
        );

        Runnable unregister = this.registrationCallback.apply(registration);
        this.registered = true;
        return new Handle<>(unregister);
    }

    private static final class PipelineImpl implements SessionDefineNetworkChannelsEvent.Builder.Pipeline {
        private String tag;
        private String beforeTag;
        private String afterTag;
        private boolean anchorOptional;

        @Override
        public SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline tag(@NonNull String tag) {
            Objects.requireNonNull(tag, "tag");
            if (tag.isBlank()) {
                throw new NetworkRegistrationException(null,
                        "Pipeline tags cannot be blank. Provide a non-empty identifier so other handlers can target it with before(...) / after(...).");
            }

            this.tag = tag;
            return this;
        }

        @Override
        public SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline before(@NonNull String tag) {
            return this.anchor(tag, null, false);
        }

        @Override
        public SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline after(@NonNull String tag) {
            return this.anchor(null, tag, false);
        }

        @Override
        public SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline beforeIfPresent(@NonNull String tag) {
            return this.anchor(tag, null, true);
        }

        @Override
        public SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline afterIfPresent(@NonNull String tag) {
            return this.anchor(null, tag, true);
        }

        private SessionDefineNetworkChannelsEvent.Builder.@NonNull Pipeline anchor(String beforeTag, String afterTag, boolean optional) {
            Objects.requireNonNull(beforeTag != null ? beforeTag : afterTag, "tag");
            // A handler has one anchor; the last call wins
            this.beforeTag = beforeTag;
            this.afterTag = afterTag;
            this.anchorOptional = optional;
            return this;
        }
    }

    public record RegistrationImpl<M extends Message<? extends MessageBuffer>>(
            ProtocolState protocolState,
            HandlerEntry<M> handler,
            SidedHandlerEntry<M> clientbound,
            SidedHandlerEntry<M> serverbound,
            String tag,
            String beforeTag,
            String afterTag,
            boolean anchorOptional
    ) {
    }

    private static final class Handle<M extends Message<? extends MessageBuffer>> implements SessionDefineNetworkChannelsEvent.Registration<M> {
        private Runnable unregister;

        private Handle(Runnable unregister) {
            this.unregister = unregister;
        }

        @Override
        public synchronized void unregister() {
            if (this.unregister != null) {
                this.unregister.run();
                this.unregister = null;
            }
        }
    }

    public record SidedHandlerEntry<T extends Message<? extends MessageBuffer>>(
            MessagePriority priority,
            MessageHandler.Sided<T> handler
    ) {
    }

    public record HandlerEntry<T extends Message<? extends MessageBuffer>>(
            MessagePriority priority,
            MessageHandler<T> handler
    ) {
    }
}
