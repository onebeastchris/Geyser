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
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;

import java.util.List;
import java.util.stream.Stream;

/**
 * Everything registered on one channel, across all extensions. Immutable, as packets pass it while others register.
 */
final class HandlerPipeline {
    static final HandlerPipeline EMPTY = new HandlerPipeline(List.of());

    /**
     * In the order they were registered.
     */
    private final List<ChannelRegistration<?>> registrations;
    private final HandlerOrder clientbound;
    private final HandlerOrder serverbound;

    private HandlerPipeline(List<ChannelRegistration<?>> registrations) {
        this.registrations = registrations;
        this.clientbound = new HandlerOrder(registrations, MessageDirection.CLIENTBOUND);
        this.serverbound = new HandlerOrder(registrations, MessageDirection.SERVERBOUND);
    }

    HandlerPipeline with(ChannelRegistration<?> registration) {
        return new HandlerPipeline(Stream.concat(registrations.stream(), Stream.of(registration)).toList());
    }

    /**
     * Gets what handles a direction, in the order it runs.
     */
    List<ChannelRegistration<?>> handlers(MessageDirection direction) {
        return (direction == MessageDirection.CLIENTBOUND ? clientbound : serverbound).handlers();
    }

    boolean hasName(String name) {
        return registrations.stream().anyMatch(registration -> registration.name().equals(name));
    }

    /**
     * Finds a registration that has the type of the message.
     *
     * @param channel the channel the message is sent on. A registration of that very object is preferred over one of an
     *                equal channel, which another extension may have made
     */
    @Nullable ChannelRegistration<?> registrationFor(GeyserChannel channel, Message<?> message) {
        List<ChannelRegistration<?>> suitable = registrations.stream()
            .filter(registration -> registration.channel().messageType().isInstance(message))
            .toList();
        return suitable.stream().filter(registration -> registration.channel() == channel).findFirst()
            .or(() -> suitable.stream().findFirst())
            .orElse(null);
    }

    /**
     * Logs which registrations have an anchor that doesn't lead anywhere. Not known before everything is registered.
     */
    void logUnusedAnchors(GeyserLogger logger) {
        for (ChannelRegistration<?> registration : registrations) {
            Anchor anchor = registration.anchor();
            if (anchor == null || clientbound.isAnchored(registration) || serverbound.isAnchored(registration)) {
                continue;
            }

            String message = "Handler '" + registration.name() + "' on channel '" + registration.channel().identifier() + "' is placed by priority, "
                + "as '" + anchor + "' matches no other handler or leads back to it";
            // Another extension may not be installed, but one should know its own handlers
            if (anchor.namespace().equals(registration.owner())) {
                logger.warning(message);
            } else {
                logger.debug(message);
            }
        }
    }
}
