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

record ChannelRegistration<M extends Message<?>>(String name, String owner, GeyserChannel channel, @Nullable MessageFormat<?> format,
                                                 @Nullable Anchor before, @Nullable Anchor after, Map<MessageDirection, Handler> handlers
) implements SessionDefineNetworkChannelsEvent.Registration<M> {

    record Handler(MessageHandler<?> function, MessagePriority priority, Set<Class<?>> loggedFailures) {
    }

    boolean handles(MessageDirection direction) {
        return handlers.containsKey(direction);
    }

    int priority(MessageDirection direction) {
        return handlers.get(direction).priority().value();
    }

    boolean readsBytes() {
        return !(channel instanceof TypedPacketChannel);
    }

    @SuppressWarnings("unchecked")
    MessageHandler.@Nullable State handle(Message<?> message, MessageDirection direction) {
        return ((MessageHandler<Message<?>>) handlers.get(direction).function()).handle(message, direction);
    }

    void logFailure(GeyserLogger logger, MessageDirection direction, Throwable failure) {
        String message = new NetworkDispatchException(owner, "Handler '" + name + "' failed on channel '" + channel.identifier() + "'", failure).getMessage();
        // Broken handlers can fail on every packet, so only the first failure of a kind is an error
        if (handlers.get(direction).loggedFailures().add(failure.getClass())) {
            logger.error(message, failure);
        } else {
            logger.debug(message + ": " + failure);
        }
    }
}
