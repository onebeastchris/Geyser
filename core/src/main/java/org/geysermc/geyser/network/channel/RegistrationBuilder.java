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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Registration;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Collects what an extension registers on a channel, and adds it to the network once it is complete.
 */
public final class RegistrationBuilder<M extends Message<? extends MessageBuffer>> implements Builder.Initial<M>, Builder.Pipeline {
    private final GeyserNetwork network;
    private final GeyserChannel channel;
    private final @Nullable MessageFormat<?> format;

    private final Map<MessageDirection, ChannelRegistration.Handler> handlers = new EnumMap<>(MessageDirection.class);
    /**
     * The class of the first handler, as the extension gave it.
     */
    private @Nullable Class<?> handlerClass;
    private @Nullable String tag;
    private @Nullable String before;
    private @Nullable String after;
    private @Nullable ChannelRegistration<M> registration;

    /**
     * @param format how to read messages from bytes. Not needed on typed packet channels, which give the packet itself
     */
    public RegistrationBuilder(GeyserNetwork network, GeyserChannel channel, @Nullable MessageFormat<?> format) {
        this.network = network;
        this.channel = channel;
        this.format = format;
    }

    @Override
    public Builder.Sided<M> clientbound(MessageHandler.Sided<M> handler) {
        return clientbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public Builder.Sided<M> clientbound(MessagePriority priority, MessageHandler.Sided<M> handler) {
        return sided(MessageDirection.CLIENTBOUND, priority, handler);
    }

    @Override
    public Builder.Sided<M> serverbound(MessageHandler.Sided<M> handler) {
        return serverbound(MessagePriority.NORMAL, handler);
    }

    @Override
    public Builder.Sided<M> serverbound(MessagePriority priority, MessageHandler.Sided<M> handler) {
        return sided(MessageDirection.SERVERBOUND, priority, handler);
    }

    private Builder.Sided<M> sided(MessageDirection direction, MessagePriority priority, MessageHandler.Sided<M> handler) {
        add(handler.getClass(), priority, (message, ignored) -> handler.handle(message), direction);
        return this;
    }

    @Override
    public Builder.Bidirectional<M> bidirectional(MessageHandler<M> handler) {
        return bidirectional(MessagePriority.NORMAL, handler);
    }

    @Override
    public Builder.Bidirectional<M> bidirectional(MessagePriority priority, MessageHandler<M> handler) {
        add(handler.getClass(), priority, handler, MessageDirection.values());
        return this;
    }

    private void add(Class<?> handlerClass, MessagePriority priority, MessageHandler<M> function, MessageDirection... directions) {
        ChannelRegistration.Handler handler = new ChannelRegistration.Handler(function, priority, ConcurrentHashMap.newKeySet());
        for (MessageDirection direction : directions) {
            if (handlers.putIfAbsent(direction, handler) != null) {
                throw failure("can only have one handler for each direction");
            }
        }
        if (this.handlerClass == null) {
            this.handlerClass = handlerClass;
        }
    }

    @Override
    public Builder.Initial<M> pipeline(Consumer<Builder.Pipeline> pipeline) {
        pipeline.accept(this);
        return this;
    }

    @Override
    public Builder.Pipeline tag(String tag) {
        if (tag.isBlank() || tag.contains(":") || tag.contains("#")) {
            throw failure("can't have the tag '" + tag + "', it must not be blank or contain ':' or '#'");
        }
        this.tag = tag;
        return this;
    }

    @Override
    public Builder.Pipeline before(String tag) {
        this.before = tag;
        return this;
    }

    @Override
    public Builder.Pipeline after(String tag) {
        this.after = tag;
        return this;
    }

    @Override
    public Registration<M> register() {
        if (registration != null) {
            throw failure("is already registered as '" + registration.name() + "'");
        }
        if (channel.isPacket() && handlers.isEmpty()) {
            throw failure("needs a handler, as packets can be sent without registering anything");
        }

        registration = network.register(this);
        return registration;
    }

    ChannelRegistration<M> build(Pipelines pipelines) {
        return new ChannelRegistration<>(name(pipelines.pipeline(channel)), owner(), channel, format, anchor(), Map.copyOf(handlers));
    }

    /**
     * The ID of the extension that registers this. Any extension can use the channel of a plugin, so there only the code
     * it gave tells which one it is.
     */
    private String owner() {
        if (channel.isPacket()) {
            return channel.extensionId();
        }
        Class<?> code = handlerClass == null ? format.factory().getClass() : handlerClass;
        return code.getClassLoader() instanceof GeyserExtensionClassLoader loader ? loader.extensionId() : channel.identifier().namespace();
    }

    private String name(HandlerPipeline pipeline) {
        if (tag != null) {
            String name = owner() + ":" + tag;
            if (pipeline.hasName(name)) {
                throw failure("already has a handler with the tag '" + tag + "'. The define event fires once per State, so check state() before registering");
            }
            return name;
        }

        String base = owner() + ":" + baseName() + "#";
        int number = 0;
        while (pipeline.hasName(base + number)) {
            number++;
        }
        return base + number;
    }

    private String baseName() {
        // Anonymous classes have no name, and Java generates one with a $ for lambdas and proxies
        boolean hasName = handlerClass != null && !handlerClass.getSimpleName().isEmpty() && !handlerClass.getSimpleName().contains("$");
        return (hasName ? handlerClass : channel.messageType()).getSimpleName();
    }

    private @Nullable Anchor anchor() {
        if (before != null) {
            return Anchor.of(true, before, owner());
        }
        return after == null ? null : Anchor.of(false, after, owner());
    }

    private NetworkRegistrationException failure(String problem) {
        return new NetworkRegistrationException(owner(), "The registration on channel '" + channel.identifier() + "' " + problem);
    }
}
