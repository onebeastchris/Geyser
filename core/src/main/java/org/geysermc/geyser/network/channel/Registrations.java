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
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.message.Message;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Everything that extensions have registered on a connection. Immutable, as packets pass the handlers while others
 * register.
 */
final class Registrations {
    static final Registrations EMPTY = new Registrations(List.of());

    /**
     * In the order they were registered.
     */
    private final List<ChannelRegistration<?>> registrations;
    /**
     * Looking through all channels for every packet would make each packet slower with every channel.
     */
    private final Map<PacketType, List<ChannelRegistration<?>>> handlersByPacket = new ConcurrentHashMap<>();

    private Registrations(List<ChannelRegistration<?>> registrations) {
        this.registrations = registrations;
    }

    Registrations with(ChannelRegistration<?> registration) {
        return new Registrations(Stream.concat(registrations.stream(), Stream.of(registration)).toList());
    }

    boolean isEmpty() {
        return registrations.isEmpty();
    }

    Set<NetworkChannel> channels() {
        return registrations.stream().map(ChannelRegistration::channel).collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Gets what handles this type of packet, on all channels it matches, in the order it runs.
     */
    List<ChannelRegistration<?>> handlers(PacketType type) {
        return handlersByPacket.computeIfAbsent(type, ignored -> on(channel -> channel.matches(type), type.direction()).handlers());
    }

    /**
     * Gets what handles plugin messages on this channel, in the order it runs. Not remembered, as the server can send
     * them on any number of channels.
     */
    List<ChannelRegistration<?>> handlers(PluginChannel channel, MessageDirection direction) {
        return on(channel::equals, direction).handlers();
    }

    private HandlerOrder on(Predicate<GeyserChannel> channels, MessageDirection direction) {
        return new HandlerOrder(registrations.stream().filter(registration -> channels.test(registration.channel())).toList(), direction);
    }

    boolean hasName(GeyserChannel channel, String name) {
        return registrations.stream().anyMatch(registration -> registration.channel().equals(channel) && registration.name().equals(name));
    }

    /**
     * Finds a registration that has the type of the message.
     *
     * @param channel the channel the message is sent on. A registration of that very object is preferred over one of an
     *                equal channel, which another extension may have made
     */
    @Nullable ChannelRegistration<?> registrationFor(GeyserChannel channel, Message<?> message) {
        List<ChannelRegistration<?>> suitable = registrations.stream()
            .filter(registration -> registration.channel().equals(channel) && registration.channel().messageType().isInstance(message))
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
            // Handlers on other channels can have the same names, and ask for another order there
            if (anchor == null || isAnchored(registration, registration.channel()::equals) || isAnchored(registration, channel -> true)) {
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

    /**
     * Whether the anchor of this registration counts among the handlers on these channels.
     */
    private boolean isAnchored(ChannelRegistration<?> registration, Predicate<GeyserChannel> channels) {
        return Arrays.stream(MessageDirection.values()).anyMatch(direction -> on(channels, direction).isAnchored(registration));
    }
}
