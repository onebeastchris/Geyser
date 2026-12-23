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

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.api.network.NetworkChannel;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The channels of a connection and their pipelines. Immutable, as packets pass them while others register.
 */
final class Pipelines {
    static final Pipelines EMPTY = new Pipelines(Map.of());

    /**
     * In the order the channels were first registered.
     */
    private final Map<GeyserChannel, HandlerPipeline> pipelines;
    /**
     * Looking through all channels for every packet would make each packet slower with every channel.
     */
    private final Map<PacketType, List<ChannelRegistration<?>>> handlersByPacket = new ConcurrentHashMap<>();

    private Pipelines(Map<GeyserChannel, HandlerPipeline> pipelines) {
        this.pipelines = pipelines;
    }

    Pipelines with(ChannelRegistration<?> registration) {
        Map<GeyserChannel, HandlerPipeline> pipelines = new Object2ObjectLinkedOpenHashMap<>(this.pipelines);
        pipelines.put(registration.channel(), pipeline(registration.channel()).with(registration));
        return new Pipelines(pipelines);
    }

    boolean isEmpty() {
        return pipelines.isEmpty();
    }

    Set<NetworkChannel> channels() {
        return Collections.unmodifiableSet(pipelines.keySet());
    }

    HandlerPipeline pipeline(GeyserChannel channel) {
        return pipelines.getOrDefault(channel, HandlerPipeline.EMPTY);
    }

    /**
     * Gets what handles this type of packet, across all channels it matches, in the order it runs.
     */
    List<ChannelRegistration<?>> handlers(PacketType type) {
        return handlersByPacket.computeIfAbsent(type, this::findHandlers);
    }

    private List<ChannelRegistration<?>> findHandlers(PacketType type) {
        return pipelines.entrySet().stream()
            .filter(entry -> entry.getKey().matches(type))
            .flatMap(entry -> entry.getValue().handlers(type.direction()).stream())
            .toList();
    }

    void logUnusedAnchors(GeyserLogger logger) {
        pipelines.values().forEach(pipeline -> pipeline.logUnusedAnchors(logger));
    }
}
