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
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Everything extensions registered for a session. Immutable, as packets are handled while others register.
 */
final class Registrations {
    static final Registrations EMPTY = new Registrations(List.of());

    private final List<ChannelRegistration<?>> registrations;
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

    boolean hasName(GeyserChannel channel, String name) {
        return registrations.stream().anyMatch(registration -> registration.channel().equals(channel) && registration.name().equals(name));
    }

    /**
     * Finds a registration for the type of the message, preferably one of the extension whose message this is. Several
     * extensions can register the same channel of a plugin.
     */
    @Nullable ChannelRegistration<?> registrationFor(GeyserChannel channel, Message<?> message) {
        List<ChannelRegistration<?>> suitable = registrations.stream()
            .filter(registration -> registration.channel().equals(channel) && registration.channel().messageType().isInstance(message))
            .toList();
        String owner = message.getClass().getClassLoader() instanceof GeyserExtensionClassLoader loader ? loader.extensionId() : null;
        return suitable.stream().filter(registration -> registration.owner().equals(owner)).findFirst()
            .or(() -> suitable.stream().filter(registration -> registration.channel() == channel).findFirst())
            .or(() -> suitable.stream().findFirst())
            .orElse(null);
    }

    List<ChannelRegistration<?>> handlers(PacketType type) {
        return handlersByPacket.computeIfAbsent(type, ignored -> handlers(channel -> channel.matches(type), type.direction()));
    }

    List<ChannelRegistration<?>> handlers(PluginChannel channel, MessageDirection direction) {
        return handlers(channel::equals, direction); // Not cached, as the server can send on any number of channels
    }

    private List<ChannelRegistration<?>> handlers(Predicate<GeyserChannel> channels, MessageDirection direction) {
        List<ChannelRegistration<?>> handlers = registrations.stream()
            .filter(registration -> registration.handles(direction) && channels.test(registration.channel()))
            .sorted(Comparator.comparingInt(registration -> -registration.priority(direction)))
            .collect(Collectors.toCollection(ArrayList::new));

        // A handler can be anchored to one that is moved later. The limit is for anchors that contradict each other
        boolean moved = true;
        for (int i = 0; i < handlers.size() && moved; i++) {
            moved = moveAnchored(handlers);
        }
        return handlers;
    }

    private static boolean moveAnchored(List<ChannelRegistration<?>> handlers) {
        List<ChannelRegistration<?>> previous = List.copyOf(handlers);
        previous.forEach(handler -> move(handler, true, handlers));
        // The other way around, so that handlers after the same one stay in order
        previous.reversed().forEach(handler -> move(handler, false, handlers));
        return !previous.equals(handlers);
    }

    private static void move(ChannelRegistration<?> handler, boolean before, List<ChannelRegistration<?>> handlers) {
        int from = handlers.indexOf(handler);
        int first = positions(handler.before(), handler, handlers).min().orElse(handlers.size());
        int last = positions(handler.after(), handler, handlers).max().orElse(-1);
        if (before ? first < from : from < last && last < first) {
            handlers.remove(from);
            handlers.add(before ? first : last, handler);
        }
    }

    private static IntStream positions(@Nullable Anchor anchor, ChannelRegistration<?> handler, List<ChannelRegistration<?>> handlers) {
        return IntStream.range(0, handlers.size()).filter(i -> anchor != null && handlers.get(i) != handler && anchor.matches(handlers.get(i)));
    }

    void logMissingAnchors(GeyserLogger logger) {
        for (ChannelRegistration<?> registration : registrations) {
            logIfMissing(registration.before(), "before", registration, logger);
            logIfMissing(registration.after(), "after", registration, logger);
        }
    }

    private void logIfMissing(@Nullable Anchor anchor, String side, ChannelRegistration<?> registration, GeyserLogger logger) {
        if (anchor == null || registrations.stream().anyMatch(other -> other != registration && anchor.matches(other))) {
            return;
        }

        String message = "Handler '" + registration.name() + "' on channel '" + registration.channel().identifier() + "' can't be placed " + side
            + " '" + anchor.namespace() + ":" + anchor.tag() + "', as there is no such handler";
        if (anchor.namespace().equals(registration.owner())) {
            logger.warning(message);
        } else {
            logger.debug(message); // The other extension may not be installed
        }
    }
}
