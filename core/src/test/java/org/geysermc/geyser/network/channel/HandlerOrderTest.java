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

import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder.Pipeline;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.RawBody;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandlerOrderTest {
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private List<String> warnings = List.of();

    @Test
    void priorityThenRegistration() {
        assertOrder("a:first a:early a:one b:two a:late b:last", event -> {
            handler(event, "b:last", MessagePriority.LAST);
            handler(event, "a:one", MessagePriority.NORMAL);
            handler(event, "a:late", MessagePriority.LATE);
            handler(event, "b:two", MessagePriority.NORMAL);
            handler(event, "a:early", MessagePriority.EARLY);
            handler(event, "a:first", MessagePriority.FIRST);
        });
    }

    @Test
    void priorityIsPerDirection() {
        try (FakeConnection connection = connect(event -> {
            handler(event, "a:normal", MessagePriority.NORMAL);
            event.define(PacketChannel.bedrock(extension("a"), TextPacket.class))
                .clientbound(MessagePriority.FIRST, message -> record("a:sided"))
                .serverbound(MessagePriority.LAST, message -> record("a:sided"))
                .register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.clientSends(TestMessages.text("hello"));
            connection.settle();
            assertEquals(List.of("a:sided", "a:normal", "a:normal", "a:sided"), calls);
        }
    }

    @Test
    void anchorsOverridePriority() {
        assertOrder("a:before a:target a:after a:other", event -> {
            handler(event, "a:other", MessagePriority.NORMAL);
            handler(event, "a:before", MessagePriority.LAST, pipeline -> pipeline.before("target"));
            handler(event, "a:after", MessagePriority.LAST, pipeline -> pipeline.after("a:target"));
            handler(event, "a:target", MessagePriority.FIRST);
        });
    }

    @Test
    void anchorsCanPointAtAnchoredHandlers() {
        assertOrder("a:three b:two a:one a:zero", event -> {
            handler(event, "a:three", MessagePriority.LAST, pipeline -> pipeline.before("b:two"));
            handler(event, "b:two", MessagePriority.LAST, pipeline -> pipeline.before("a:one"));
            handler(event, "a:one", MessagePriority.LAST, pipeline -> pipeline.before("zero"));
            handler(event, "a:zero", MessagePriority.NORMAL);
        });
    }

    @Test
    void handlersWithTheSameAnchorGoByPriority() {
        assertOrder("a:before1 a:before2 a:target a:after1 a:after2", event -> {
            handler(event, "a:after2", MessagePriority.LATE, pipeline -> pipeline.after("target"));
            handler(event, "a:after1", MessagePriority.EARLY, pipeline -> pipeline.after("target"));
            handler(event, "a:before2", MessagePriority.LATE, pipeline -> pipeline.before("target"));
            handler(event, "a:before1", MessagePriority.EARLY, pipeline -> pipeline.before("target"));
            handler(event, "a:target", MessagePriority.NORMAL);
        });
    }

    @Test
    void wildcardsCoverAllHandlersOfAnExtension() {
        assertOrder("a:before b:first a:target b:anchored a:after a:last", event -> {
            handler(event, "a:after", MessagePriority.FIRST, pipeline -> pipeline.after("b:*"));
            handler(event, "a:before", MessagePriority.LAST, pipeline -> pipeline.before("b:*"));
            handler(event, "b:first", MessagePriority.FIRST);
            handler(event, "b:anchored", MessagePriority.FIRST, pipeline -> pipeline.after("a:target"));
            handler(event, "a:target", MessagePriority.LATE);
            handler(event, "a:last", MessagePriority.LAST);
        });
    }

    @Test
    void anchorsCanAskForTheSame() {
        assertOrder("a:one a:two a:other", event -> {
            handler(event, "a:one", MessagePriority.LAST, pipeline -> pipeline.before("two"));
            handler(event, "a:other", MessagePriority.NORMAL);
            handler(event, "a:two", MessagePriority.FIRST, pipeline -> pipeline.after("one"));
        });
        assertEquals(List.of(), warnings);

        calls.clear();
        assertOrder("b:filter b:censor a:log", event -> {
            handler(event, "a:log", MessagePriority.FIRST, pipeline -> pipeline.after("b:*"));
            handler(event, "b:filter", MessagePriority.NORMAL);
            handler(event, "b:censor", MessagePriority.NORMAL, pipeline -> pipeline.before("a:log"));
        });
    }

    @Test
    void anchorsOfThreeHandlersCanAskForTheSame() {
        assertOrder("a:filter b:censor c:log", event -> {
            handler(event, "c:log", MessagePriority.NORMAL, pipeline -> pipeline.after("a:filter"));
            handler(event, "b:censor", MessagePriority.NORMAL, pipeline -> pipeline.before("c:log"));
            handler(event, "a:filter", MessagePriority.NORMAL, pipeline -> pipeline.before("b:censor"));
        });
        assertEquals(List.of(), warnings);
    }

    @Test
    void anchorsCountIfOnlyTheirTargetsContradictEachOther() {
        assertOrder("a:one a:two a:last", event -> {
            handler(event, "a:last", MessagePriority.FIRST, pipeline -> pipeline.after("a:*"));
            handler(event, "a:one", MessagePriority.NORMAL, pipeline -> pipeline.before("a:*"));
            handler(event, "a:two", MessagePriority.NORMAL, pipeline -> pipeline.before("a:*"));
        });
    }

    @Test
    void beforeCountsIfThereAreBoth() {
        assertOrder("a:both a:one a:two", event -> {
            handler(event, "a:one", MessagePriority.NORMAL);
            handler(event, "a:two", MessagePriority.NORMAL);
            // Two calls add up
            event.define(PacketChannel.bedrock(extension("a"), TextPacket.class)).bidirectional((message, direction) -> record("a:both"))
                .pipeline(pipeline -> pipeline.tag("both").after("two")).pipeline(pipeline -> pipeline.before("one")).register();
        });
    }

    @Test
    void unusedAnchorsGoByPriority() {
        assertOrder("a:foreign a:own a:loop1 a:loop2 b:loop1 c:loop1 a:self", event -> {
            handler(event, "a:self", MessagePriority.LAST, pipeline -> pipeline.before("self"));
            handler(event, "a:foreign", MessagePriority.FIRST, pipeline -> pipeline.after("missing:*"));
            handler(event, "a:own", MessagePriority.EARLY, pipeline -> pipeline.after("missing"));
            handler(event, "a:loop1", MessagePriority.NORMAL, pipeline -> pipeline.after("loop2"));
            handler(event, "a:loop2", MessagePriority.NORMAL, pipeline -> pipeline.after("loop1"));
            handler(event, "b:loop1", MessagePriority.NORMAL, pipeline -> pipeline.after("c:loop1"));
            handler(event, "c:loop1", MessagePriority.NORMAL, pipeline -> pipeline.after("b:loop1"));
        });
        for (String mistake : List.of("a:own", "a:loop1", "a:loop2", "a:self")) {
            assertEquals(1, warnings.stream().filter(warning -> warning.contains("'" + mistake + "' on channel")).count(), warnings.toString());
        }
        assertEquals(4, warnings.size(), warnings.toString());
    }

    @Test
    void anchorsOnLaterRegistrationsGiveNoWarning() {
        try (FakeConnection connection = new FakeConnection().onDefine(extension("a"), event -> {
            if (event.state() == State.CREATED) {
                handler(event, "a:early", MessagePriority.FIRST, pipeline -> pipeline.after("late"));
            } else if (event.state() == State.LOGGED_IN) {
                handler(event, "a:late", MessagePriority.LAST);
            }
        }).connect().join()) {
            calls.clear(); // Geyser sends a text while joining
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(List.of("a:late", "a:early"), calls);
            assertTrue(connection.log.messages.stream().noneMatch(message -> message.contains("on channel")), connection.log.messages.toString());
        }
    }

    @Test
    void priorityCountsAcrossChannels() {
        assertOrder("class superclass superclass2 raw", event -> {
            event.define(RawPacketChannel.bedrock(extension("a"), FakeConnection.id(TextPacket.class), RawBody.class), RawBody::new)
                .clientbound(MessagePriority.LAST, message -> record("raw")).register();
            event.define(PacketChannel.bedrock(extension("a"), BedrockPacket.class)).clientbound(message -> record("superclass")).register();
            event.define(PacketChannel.bedrock(extension("a"), TextPacket.class)).clientbound(MessagePriority.FIRST, message -> record("class")).register();
            event.define(PacketChannel.bedrock(extension("b"), BedrockPacket.class)).clientbound(message -> record("superclass2")).register();
        });
    }

    @Test
    void anchorsCountAcrossChannels() {
        assertOrder("a:first b:filter c:raw a:last", event -> {
            event.define(PacketChannel.bedrock(extension("a"), BedrockPacket.class)).clientbound(MessagePriority.LAST, message -> record("a:first"))
                .pipeline(pipeline -> pipeline.before("b:filter")).register();
            event.define(PacketChannel.bedrock(extension("a"), BedrockPacket.class)).clientbound(MessagePriority.FIRST, message -> record("a:last"))
                .pipeline(pipeline -> pipeline.after("c:*")).register();
            event.define(RawPacketChannel.bedrock(extension("c"), FakeConnection.id(TextPacket.class), RawBody.class), RawBody::new)
                .clientbound(message -> record("c:raw")).register();
            handler(event, "b:filter", MessagePriority.EARLY);
        });
        assertEquals(List.of(), warnings);
    }

    @Test
    void anchorsOnlyCountForPacketsThatTheirTargetHandles() {
        try (FakeConnection connection = connect(event -> {
            event.define(PacketChannel.bedrock(extension("a"), BedrockPacket.class)).clientbound(MessagePriority.LAST, message -> record("a:all"))
                .pipeline(pipeline -> pipeline.before("b:text")).register();
            event.define(PacketChannel.bedrock(extension("b"), BedrockPacket.class)).clientbound(message -> record("b:all")).register();
            handler(event, "b:text", MessagePriority.FIRST);
        })) {
            calls.clear();
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.session().sendUpstreamPacket(new SetTimePacket());
            assertEquals(List.of("a:all", "b:text", "b:all", "b:all", "a:all"), calls);
        }
    }

    @Test
    void sameNamesOnOtherChannelsCanAskForAnotherOrder() {
        assertOrder("a:filter a:log", event -> {
            handler(event, "a:log", MessagePriority.FIRST, pipeline -> pipeline.after("filter"));
            handler(event, "a:filter", MessagePriority.NORMAL);
            PacketChannel<SetTimePacket> other = PacketChannel.bedrock(extension("a"), SetTimePacket.class);
            event.define(other).clientbound(message -> null).pipeline(pipeline -> pipeline.tag("filter").after("log")).register();
            event.define(other).clientbound(message -> null).pipeline(pipeline -> pipeline.tag("log")).register();
        });
        assertEquals(List.of(), warnings);
    }

    @Test
    void anchorsAcrossChannelsCanContradictEachOther() {
        assertOrder("a:all a:text", event -> {
            event.define(PacketChannel.bedrock(extension("a"), BedrockPacket.class)).clientbound(MessagePriority.EARLY, message -> record("a:all"))
                .pipeline(pipeline -> pipeline.tag("all").after("text")).register();
            handler(event, "a:text", MessagePriority.NORMAL, pipeline -> pipeline.after("all"));
        });
        assertEquals(2, warnings.size(), warnings.toString());
    }

    private void assertOrder(String expected, Consumer<SessionDefineNetworkChannelsEvent> listener) {
        try (FakeConnection connection = connect(listener)) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(expected, String.join(" ", calls));
            assertTrue(connection.log.errors.isEmpty(), connection.log.messages.toString());
            warnings = connection.log.messages.stream().filter(message -> message.contains("on channel")).toList();
        }
    }

    private static FakeConnection connect(Consumer<SessionDefineNetworkChannelsEvent> listener) {
        return new FakeConnection().onDefine(extension("a"), State.LOGGED_IN, listener).connect().join();
    }

    private void handler(SessionDefineNetworkChannelsEvent event, String name, MessagePriority priority) {
        handler(event, name, priority, pipeline -> {});
    }

    private void handler(SessionDefineNetworkChannelsEvent event, String name, MessagePriority priority, Consumer<Pipeline> configuration) {
        String[] parts = name.split(":");
        event.define(PacketChannel.bedrock(extension(parts[0]), TextPacket.class))
            .bidirectional(priority, (message, direction) -> record(name))
            .pipeline(pipeline -> configuration.accept(pipeline.tag(parts[1])))
            .register();
    }

    private MessageHandler.State record(String name) {
        calls.add(name);
        return null;
    }
}
