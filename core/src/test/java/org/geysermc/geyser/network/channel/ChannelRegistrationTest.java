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

import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.Note;
import org.geysermc.geyser.network.channel.TestMessages.RawBody;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.geysermc.geyser.network.bedrock.FakeConnection.classOf;
import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChannelRegistrationTest {
    @Test
    void theEventFiresOncePerStateInOrder() {
        List<State> states = new CopyOnWriteArrayList<>();
        List<Object> javaStates = new CopyOnWriteArrayList<>();
        try (FakeConnection connection = new FakeConnection().onDefine(extension("a"), event -> {
            states.add(event.state());
            javaStates.add(event.connection().network().javaState().inbound());
        }).connect()) {
            assertEquals(List.of(State.CREATED), states);
            // The login packets that would cause INITIALIZED are skipped
            connection.join();
            assertEquals(List.of(State.CREATED, State.AUTHENTICATED, State.LOGGED_IN), states);
            assertEquals(List.of(ProtocolState.HANDSHAKE, ProtocolState.HANDSHAKE, ProtocolState.CONFIGURATION), javaStates);
            assertEquals(ProtocolState.GAME, connection.session().network().javaState().inbound());
            assertEquals(ProtocolState.GAME, connection.session().network().javaState().outbound());
        }
    }

    @Test
    void packetsCanBeSentWhileTheSessionIsCreated() {
        RequestNetworkSettingsPacket packet = new RequestNetworkSettingsPacket();
        packet.setProtocolVersion(FakeConnection.CODEC.getProtocolVersion());
        List<Object> sessions = new CopyOnWriteArrayList<>();
        try (FakeConnection connection = new FakeConnection().onDefine(extension("a"), event -> {
            sessions.add(event.connection());
            if (sessions.size() == 1) { // Would go on forever if this created another session
                event.connection().network().sendPacket(extension("a"), packet, MessageDirection.SERVERBOUND);
            }
        }).connect()) {
            assertEquals(List.of(connection.session()), sessions);
        }
    }

    @Test
    void namesAreTagsOrGenerated() {
        define(event -> {
            PacketChannel<TextPacket> channel = PacketChannel.bedrock(extension("a"), TextPacket.class);
            MessageHandler.Sided<Message.PacketWrapped<MessageBuffer, TextPacket>> lambda = message -> null;

            assertEquals("a:filter", event.define(channel).clientbound(lambda).pipeline(pipeline -> pipeline.tag("filter")).register().name());
            assertEquals("a:TextPacket#0", event.define(channel).clientbound(lambda).register().name());
            assertEquals("a:TextPacket#1", event.define(channel).serverbound(lambda).register().name());
            assertEquals("a:NamedHandler#0", event.define(channel).clientbound(new NamedHandler<>()).register().name());
            assertEquals("a:TextPacket#2", event.define(channel).clientbound(new MessageHandler.Sided<>() {
                @Override
                public MessageHandler.State handle(Message.PacketWrapped<MessageBuffer, TextPacket> message) {
                    return null;
                }
            }).register().name());
            // Names are per pipeline and extension
            assertEquals("a:ServerboundChatCommandPacket#0", event.define(PacketChannel.java(extension("a"), ServerboundChatCommandPacket.class)).serverbound(message -> null).register().name());
            assertEquals("b:filter", event.define(PacketChannel.bedrock(extension("b"), TextPacket.class)).clientbound(lambda).pipeline(pipeline -> pipeline.tag("filter")).register().name());
        });
    }

    @Test
    void handlersOnPluginChannelsBelongToTheExtensionOfTheirCode() {
        define(event -> {
            NetworkChannel channel = NetworkChannel.of("plugin", "chat", Note.class);
            MessageFactory<MessageBuffer, Note> factory = Note::new;
            MessageHandler.Sided<Note> handler = classOf("a", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) message -> null);

            assertEquals("a:Note#0", event.define(channel, factory).clientbound(handler).register().name());
            assertEquals("plugin:Note#0", event.define(channel, factory).clientbound(message -> null).register().name());
            assertEquals("b:Note#0", event.define(channel, classOf("b", MessageFactory.class, factory)).register().name());
            // The handler counts if there is one, not the factory
            assertEquals("a:Note#1", event.define(channel, classOf("b", MessageFactory.class, factory)).clientbound(handler).register().name());
        });
    }

    @Test
    void misuseIsRefused() {
        define(event -> {
            PacketChannel<TextPacket> channel = PacketChannel.bedrock(extension("a"), TextPacket.class);
            for (String tag : List.of("", " ", "a:b", "a#0")) {
                assertRefused(() -> event.define(channel).clientbound(message -> null).pipeline(pipeline -> pipeline.tag(tag)).register());
            }

            event.define(channel).clientbound(message -> null).pipeline(pipeline -> pipeline.tag("used")).register();
            assertRefused(() -> event.define(channel).serverbound(message -> null).pipeline(pipeline -> pipeline.tag("used")).register());

            Builder.Initial<Message.PacketWrapped<MessageBuffer, TextPacket>> mixed = event.define(channel);
            mixed.clientbound(message -> null);
            assertRefused(() -> mixed.bidirectional((message, direction) -> null).register());
            assertRefused(() -> mixed.clientbound(message -> null));

            Builder<?> twice = event.define(channel).clientbound(message -> null);
            twice.register();
            assertRefused(twice::register);

            assertRefused(() -> event.define(channel).register());
            assertRefused(() -> event.define(channel).pipeline(pipeline -> pipeline.tag("")));
            assertRefused(() -> event.define(channel).clientbound(message -> null).pipeline(pipeline -> pipeline.before("used").after("b:*")).register());
            assertRefused(() -> event.define(RawPacketChannel.bedrock(extension("a"), 9, RawBody.class), RawBody::new).register());
        });
    }

    @Test
    void equalChannelsAreRegisteredOnce() {
        define(event -> {
            Extension a = extension("a");
            Extension b = extension("b");
            NetworkChannel plugin = NetworkChannel.of(a, "chat", Note.class);
            event.define(plugin, Note::new).register();
            event.define(NetworkChannel.of("a", "chat", RawBody.class), RawBody::new).register();
            event.define(PacketChannel.bedrock(a, TextPacket.class)).clientbound(message -> null).register();
            event.define(PacketChannel.bedrock(b, TextPacket.class)).clientbound(message -> null).register();
            event.define(RawPacketChannel.java(a, ProtocolState.GAME, 1, RawBody.class), RawBody::new).clientbound(message -> null).register();
            event.define(RawPacketChannel.java(b, ProtocolState.GAME, 1, Message.Packet.class), RawBody::new).clientbound(message -> null).register();

            Set<NetworkChannel> channels = event.connection().network().registeredChannels();
            assertEquals(3, channels.size());
            assertTrue(channels.contains(plugin));

            // Each of these differs in one thing from the ones above
            event.define(NetworkChannel.of("a", "chat2", Note.class), Note::new).register();
            event.define(PacketChannel.java(a, ClientboundSetHealthPacket.class)).clientbound(message -> null).register();
            event.define(RawPacketChannel.java(a, ProtocolState.CONFIGURATION, 1, RawBody.class), RawBody::new).clientbound(message -> null).register();
            event.define(RawPacketChannel.java(a, ProtocolState.GAME, 2, RawBody.class), RawBody::new).clientbound(message -> null).register();
            event.define(RawPacketChannel.bedrock(a, 1, RawBody.class), RawBody::new).clientbound(message -> null).register();
            assertEquals(8, event.connection().network().registeredChannels().size());
        });
    }

    @Test
    void channelsCanBeRegisteredWhilePacketsPass() throws InterruptedException {
        List<SessionDefineNetworkChannelsEvent> events = new CopyOnWriteArrayList<>();
        try (FakeConnection connection = TestConnection.joined(events::add)) {
            List<Thread> threads = new ArrayList<>();
            for (String id : List.of("a", "b", "c", "d")) {
                PacketChannel<TextPacket> channel = PacketChannel.bedrock(extension(id), TextPacket.class);
                threads.add(Thread.ofPlatform().start(() -> {
                    for (int i = 0; i < 10; i++) {
                        events.getFirst().define(channel).clientbound(message -> null).pipeline(pipeline -> pipeline.after("a:*")).register();
                        connection.session().sendUpstreamPacket(TestMessages.text("hello"));
                    }
                }));
            }
            for (Thread thread : threads) {
                thread.join();
            }
            connection.settle();

            assertEquals(40, connection.clientReceived(TextPacket.class).size());
            assertEquals("a:TextPacket#10", events.getFirst().define(PacketChannel.bedrock(extension("a"), TextPacket.class)).clientbound(message -> null).register().name());
        }
    }

    private static void assertRefused(Executable registration) {
        assertThrows(NetworkRegistrationException.class, registration);
    }

    /** Runs the test in the event of a connection. */
    private static void define(Consumer<SessionDefineNetworkChannelsEvent> test) {
        try (FakeConnection connection = new FakeConnection().onDefine(extension("a"), test).connect()) {
            assertEquals(List.of(), connection.log.errors);
        }
    }

    private static final class NamedHandler<T extends Message<MessageBuffer>> implements MessageHandler.Sided<T> {
        @Override
        public MessageHandler.State handle(T message) {
            return null;
        }
    }
}
