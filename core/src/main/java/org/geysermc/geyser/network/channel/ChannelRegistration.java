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
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;

import java.util.Map;
import java.util.Set;

/**
 * What an extension has registered on a channel under one name.
 *
 * @param name the full name, including the owner
 * @param owner the ID of the extension
 * @param channel the channel it is on
 * @param format how to read the messages. Not needed on typed packet channels, which give the packet itself
 * @param anchor where to place the handlers, or null to go by priority
 * @param handlers the handler for each direction. Both can have the same one, and there are none on a channel that is
 *                 only used to send
 */
record ChannelRegistration<M extends Message<?>>(String name, String owner, GeyserChannel channel, @Nullable MessageFormat<?> format,
                                                 @Nullable Anchor anchor, Map<MessageDirection, Handler> handlers
) implements SessionDefineNetworkChannelsEvent.Registration<M> {

    /**
     * @param loggedFailures the kinds of failures that have been logged
     */
    record Handler(MessageHandler<?> function, MessagePriority priority, Set<Class<?>> loggedFailures) {
    }

    boolean handles(MessageDirection direction) {
        return handlers.containsKey(direction);
    }

    int priority(MessageDirection direction) {
        return handlers.get(direction).priority().value();
    }

    boolean isAnchoredBefore(ChannelRegistration<?> other) {
        return anchor != null && anchor.before() && anchor.matches(other);
    }

    boolean isAnchoredAfter(ChannelRegistration<?> other) {
        return anchor != null && !anchor.before() && anchor.matches(other);
    }

    /**
     * Whether the handlers get a message that is read from bytes, instead of the packet itself.
     */
    boolean readsBytes() {
        return !(channel instanceof TypedPacketChannel);
    }

    @SuppressWarnings("unchecked") // The builder only takes handlers for the messages its channel and factory give
    MessageHandler.@Nullable State handle(Message<?> message, MessageDirection direction) {
        return ((MessageHandler<Message<?>>) handlers.get(direction).function()).handle(message, direction);
    }

    /**
     * Logs that a handler failed. Only its first failure of a kind is an error, as a broken handler can fail on every
     * packet.
     */
    void logFailure(GeyserLogger logger, MessageDirection direction, Throwable failure) {
        String message = new NetworkDispatchException(owner, "Handler '" + name + "' failed on channel '" + channel.identifier() + "'", failure).getMessage();
        if (handlers.get(direction).loggedFailures().add(failure.getClass())) {
            logger.error(message, failure);
        } else {
            logger.debug(message + ": " + failure);
        }
    }
}
