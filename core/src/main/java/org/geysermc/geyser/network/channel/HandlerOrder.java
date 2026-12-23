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

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import lombok.Getter;
import lombok.experimental.Accessors;
import org.geysermc.geyser.api.network.MessageDirection;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * The order in which the handlers of a pipeline run in one direction. They go by priority, but a handler with an
 * {@link Anchor} goes right before or after the ones it points at, whatever its own priority is.
 */
final class HandlerOrder {
    @Getter
    @Accessors(fluent = true)
    private final List<ChannelRegistration<?>> handlers;
    private final List<ChannelRegistration<?>> byPriority;
    /**
     * The handlers whose anchor counts. The others only go by priority.
     */
    private final Set<ChannelRegistration<?>> anchored = new ReferenceOpenHashSet<>();

    /**
     * @param registrations in the order they were registered
     */
    HandlerOrder(List<ChannelRegistration<?>> registrations, MessageDirection direction) {
        // The sort is stable, so handlers of the same priority stay in the order they were registered
        this.byPriority = registrations.stream()
            .filter(registration -> registration.handles(direction))
            .sorted(Comparator.comparingInt((ChannelRegistration<?> registration) -> registration.priority(direction)).reversed())
            .toList();

        byPriority.stream().filter(handler -> !targets(handler).isEmpty()).forEach(anchored::add);
        List<ChannelRegistration<?>> contradicted = anchored.stream().filter(this::isContradicted).toList();
        contradicted.forEach(anchored::remove);

        this.handlers = order();
    }

    /**
     * Whether the anchor of the handler counts. It doesn't if it matches nothing or if others ask for the opposite.
     */
    boolean isAnchored(ChannelRegistration<?> handler) {
        return anchored.contains(handler);
    }

    /**
     * The other handlers that the anchor of this one points at.
     */
    private List<ChannelRegistration<?>> targets(ChannelRegistration<?> handler) {
        return byPriority.stream()
            .filter(other -> other != handler && (handler.isAnchoredBefore(other) || handler.isAnchoredAfter(other)))
            .toList();
    }

    /**
     * Whether the anchor of one of the two asks for this order.
     */
    private boolean comesBefore(ChannelRegistration<?> first, ChannelRegistration<?> second) {
        return first != second
            && (isAnchored(first) && first.isAnchoredBefore(second) || isAnchored(second) && second.isAnchoredAfter(first));
    }

    private boolean isContradicted(ChannelRegistration<?> handler) {
        return targets(handler).stream()
            .anyMatch(target -> handler.isAnchoredBefore(target) ? leadsTo(target, handler) : leadsTo(handler, target));
    }

    /**
     * Whether the first handler has to come before the second one, also because of others in between.
     */
    private boolean leadsTo(ChannelRegistration<?> first, ChannelRegistration<?> second) {
        Set<ChannelRegistration<?>> reached = new ReferenceOpenHashSet<>();
        Deque<ChannelRegistration<?>> toFollow = new ArrayDeque<>(List.of(first));
        while (!toFollow.isEmpty()) {
            ChannelRegistration<?> current = toFollow.pop();
            byPriority.stream().filter(next -> comesBefore(current, next) && reached.add(next)).forEach(toFollow::push);
        }
        return reached.contains(second);
    }

    private List<ChannelRegistration<?>> order() {
        List<ChannelRegistration<?>> waiting = new ArrayList<>(byPriority);
        waiting.sort(Comparator.comparingInt(handler -> place(handler, Set.of())));

        List<ChannelRegistration<?>> ordered = new ArrayList<>();
        while (!waiting.isEmpty()) {
            // There always is one, as anchors that contradict each other don't count
            ChannelRegistration<?> next = waiting.stream()
                .filter(handler -> waiting.stream().noneMatch(other -> comesBefore(other, handler)))
                .findFirst().orElseThrow();
            waiting.remove(next);
            ordered.add(next);
        }
        return List.copyOf(ordered);
    }

    /**
     * Gets the place among all handlers by priority. With an anchor, that is the place of the handler it points at.
     *
     * @param path the handlers whose anchors led to this one
     */
    private int place(ChannelRegistration<?> handler, Set<ChannelRegistration<?>> path) {
        if (!isAnchored(handler) || path.contains(handler)) {
            return byPriority.indexOf(handler);
        }

        Set<ChannelRegistration<?>> newPath = new ReferenceOpenHashSet<>(path);
        newPath.add(handler);
        IntStream places = targets(handler).stream()
            // If both point at each other, the second one stays at its place
            .filter(target -> !(handler.isAnchoredAfter(target) && isAnchored(target) && target.isAnchoredBefore(handler)))
            .mapToInt(target -> place(target, newPath));
        return (handler.anchor().before() ? places.min() : places.max()).orElse(byPriority.indexOf(handler));
    }
}
