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

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.common.PacketSignal;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.RawBody;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.bedrock.BedrockContainerCloseTranslator;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.Attribute;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.AttributeType;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundDisconnectPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.configuration.clientbound.ClientboundFinishConfigurationPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundUpdateAttributesPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundPlayerCombatEndPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.geysermc.mcprotocollib.protocol.packet.login.clientbound.ClientboundLoginFinishedPacket;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.geysermc.geyser.network.channel.TestConnection.joined;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HandlerRunTest {
    private static final Extension A = extension("a");
    private static final Extension B = extension("b");
    private static final int TEXT_ID = FakeConnection.id(TextPacket.class);

    private final List<Object> seen = new CopyOnWriteArrayList<>();

    @Test
    void handledStopsAllKindsOfPackets() {
        for (MessageHandler.State state : new MessageHandler.State[] {null, MessageHandler.State.UNHANDLED, MessageHandler.State.HANDLED}) {
            seen.clear();
            try (FakeConnection connection = joined(event -> {
                for (PacketChannel<?> channel : List.of(PacketChannel.bedrock(A, TextPacket.class),
                    PacketChannel.java(A, ClientboundSetHealthPacket.class), PacketChannel.java(A, ServerboundChatCommandPacket.class))) {
                    event.define(channel).bidirectional((message, direction) -> state).register();
                    event.define(channel).bidirectional((message, direction) -> see(message.packet())).register();
                }
            })) {
                sendOneOfEachKind(connection);

                int expected = state == MessageHandler.State.HANDLED ? 0 : 1;
                assertEquals(expected, connection.clientReceived(TextPacket.class).size());
                assertEquals(expected, connection.serverReceived(ServerboundChatCommandPacket.class).size());
                assertEquals(expected * 2, connection.translated.size());
                assertEquals(expected * 4, seen.size());
            }
        }
    }

    @Test
    void modifiedPacketsGoOn() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, TextPacket.class)).bidirectional((message, direction) -> {
                message.packet().setMessage("changed");
                return MessageHandler.State.MODIFIED;
            }).register();
            event.define(RawPacketChannel.bedrock(B, TEXT_ID, RawBody.class), RawBody::new).bidirectional((message, direction) -> see(message)).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.clientSends(TestMessages.text("hello"));
            connection.settle();

            assertEquals("changed", connection.clientReceived(TextPacket.class).getFirst().getMessage().toString());
            assertEquals("changed", ((TextPacket) connection.translated.getFirst()).getMessage().toString());
            assertArrayEquals(FakeConnection.encode(TestMessages.text("changed")), ((RawBody) seen.getFirst()).bytes());
        }
    }

    @Test
    void replacedPacketsGoOnOnAllChannels() {
        ClientboundSetHealthPacket original = new ClientboundSetHealthPacket(1, 2, 3);
        ClientboundSetHealthPacket replacement = original.withHealth(20);
        int id = TestMessages.JAVA_GAME_PACKETS.getClientboundId(original);
        try (FakeConnection connection = joined(event -> {
            // Another class than the one the channels after it are for
            event.define(PacketChannel.java(A, Packet.class)).clientbound(message ->
                message.packet() instanceof ClientboundSetHealthPacket ? null : message.replace(original)).register();
            event.define(PacketChannel.java(A, ClientboundSetHealthPacket.class)).clientbound(message -> message.replace(message.packet().withHealth(20))).register();
            event.define(PacketChannel.java(B, ClientboundSetHealthPacket.class)).clientbound(message -> see(message.packet())).register();
            event.define(RawPacketChannel.java(B, ProtocolState.GAME, id, RawBody.class), RawBody::new).clientbound(message -> see(message)).register();
        })) {
            connection.session().network().sendPacket(extension("other"), new ServerboundChatCommandPacket("help"), MessageDirection.CLIENTBOUND);
            connection.settle();

            assertEquals(List.of(replacement), connection.translated);
            assertEquals(replacement, seen.getFirst());
            assertArrayEquals(FakeConnection.encode(replacement), ((RawBody) seen.get(1)).bytes());
            assertEquals(List.of(), connection.log.messages);
        }
    }

    /** Here, the anchor of the first one only counts for the original packet. It would be next after the replacement. */
    @Test
    void handlersRunOnceEvenIfTheReplacementHasAnotherOrder() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).clientbound(MessagePriority.LAST, message -> see("first"))
                .pipeline(pipeline -> pipeline.before("text")).register();
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(MessagePriority.FIRST, message -> see("text"))
                .pipeline(pipeline -> pipeline.tag("text")).register();
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).clientbound(message -> {
                see("replace");
                return message.replace(new SetTimePacket());
            }).register();
            event.define(PacketChannel.bedrock(B, SetTimePacket.class)).clientbound(message -> see("time")).register();
        })) {
            seen.clear();
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(List.of("first", "text", "replace", "time"), seen);
        }
    }

    @Test
    void handlersStillToComeRunAfterAReplacement() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).clientbound(MessagePriority.FIRST, message -> see("log"))
                .pipeline(pipeline -> pipeline.after("text")).register();
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(MessagePriority.LATE, message -> see("text"))
                .pipeline(pipeline -> pipeline.tag("text")).register();
            event.define(PacketChannel.bedrock(B, BedrockPacket.class)).clientbound(message -> message.replace(new SetTimePacket())).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(List.of("log"), seen);
        }
    }

    @Test
    void sendersDontSeeWhatOthersMakeOfTheirPackets() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, SetTimePacket.class)).clientbound(message -> see("a")).register();
            event.define(PacketChannel.bedrock(B, BedrockPacket.class)).clientbound(message ->
                message.packet() instanceof TextPacket ? message.replace(new SetTimePacket()) : see("b")).register();
        })) {
            connection.session().network().sendPacket(A, TestMessages.text("hello"), MessageDirection.CLIENTBOUND);
            assertEquals(List.of(), seen);
        }
    }

    @Test
    void extensionsCantAnswerEachOtherForeverOnTheSessionThread() {
        try (FakeConnection connection = joined(event -> {
            Network network = event.connection().network();
            event.define(PacketChannel.java(A, ServerboundChatCommandPacket.class)).serverbound(message -> {
                network.sendPacket(A, new ClientboundPlayerCombatEndPacket(0), MessageDirection.CLIENTBOUND);
                see("a");
                return MessageHandler.State.HANDLED;
            }).register();
            event.define(PacketChannel.java(B, ClientboundPlayerCombatEndPacket.class)).clientbound(message -> {
                network.sendPacket(B, new ServerboundChatCommandPacket("help"), MessageDirection.SERVERBOUND);
                see("b");
                return MessageHandler.State.HANDLED;
            }).register();
        })) {
            connection.session().sendDownstreamPacket(new ServerboundChatCommandPacket("help"));
            connection.settle();
            assertEquals(List.of("a", "b"), seen.stream().sorted().toList());
        }
    }

    @Test
    void extensionsCantLoopThroughTranslators() {
        Registries.BEDROCK_PACKET_TRANSLATORS.register(ContainerClosePacket.class, new BedrockContainerCloseTranslator());
        ContainerClosePacket packet = new ContainerClosePacket();
        packet.setType(ContainerType.CONTAINER);
        try (FakeConnection connection = joined(event -> {
            Network network = event.connection().network();
            event.define(PacketChannel.bedrock(A, ContainerClosePacket.class)).clientbound(message -> {
                network.sendPacket(A, packet, MessageDirection.SERVERBOUND);
                return see("a");
            }).register();
        })) {
            connection.session().sendUpstreamPacket(packet);
            connection.settle();
            assertEquals(List.of("a"), seen);
            assertEquals(2, connection.clientReceived(ContainerClosePacket.class).size());
        }
    }

    @Test
    void replacementsThatTheClientDoesntHaveAreIgnored() {
        BedrockPacket unknown = Mockito.mock(BedrockPacket.class);
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).clientbound(message -> message.packet() instanceof TextPacket ? message.replace(unknown) : null).register()
        )) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.settle();
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void extensionsCantAnswerEachOtherForever() {
        try (FakeConnection connection = joined(event -> {
            Network network = event.connection().network();
            // On one thread, and between those of the client and the server
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(message -> {
                network.sendPacket(A, new SetTimePacket(), MessageDirection.CLIENTBOUND);
                see("a");
                return MessageHandler.State.HANDLED;
            }).register();
            event.define(PacketChannel.bedrock(B, SetTimePacket.class)).clientbound(message -> {
                network.sendPacket(B, new ServerboundChatCommandPacket("help"), MessageDirection.SERVERBOUND);
                see("b");
                return MessageHandler.State.HANDLED;
            }).register();
            event.define(PacketChannel.java(B, ServerboundChatCommandPacket.class)).serverbound(message -> see("b2")).register();
            event.define(PacketChannel.java(extension("c"), ServerboundChatCommandPacket.class)).serverbound(message -> {
                network.sendPacket(extension("c"), TestMessages.text("hello"), MessageDirection.CLIENTBOUND);
                see("c");
                return MessageHandler.State.HANDLED;
            }).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.settle();
            assertEquals(List.of("a", "b", "c"), seen.stream().sorted().toList());
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void replacementsHaveToFitTheChannel() {
        for (Object wrong : new Object[] {new SetTimePacket(), new ServerboundChatCommandPacket("help"), "text"}) {
            TextPacket text = TestMessages.text("hello");
            try (FakeConnection connection = joined(event ->
                event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(message -> ((Message.PacketWrapped) message).replace(wrong)).register()
            )) {
                connection.session().sendUpstreamPacket(text);
                connection.settle();
                assertEquals(List.of(text), connection.clientReceived(TextPacket.class));
                assertEquals(1, connection.log.errors.size());
            }
        }
    }

    @Test
    void editionsDontMixEvenOnWideChannels() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, Object.class)).clientbound(message ->
                message.packet() instanceof TextPacket ? message.replace(new ServerboundChatCommandPacket("help")) : null).register()
        )) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.settle();
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
            assertInstanceOf(ClassCastException.class, connection.log.errors.getFirst());
        }
    }

    /** Even though it isn't needed, extensions can give one, such as {@code Message.Packet.of(TextPacket::new)}. */
    @Test
    void typedChannelsGiveThePacketDespiteAMessageFactory() {
        TextPacket text = TestMessages.text("hello");
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, TextPacket.class), Message.Packet.<MessageBuffer, TextPacket>of(TextPacket::new))
                .clientbound(message -> see(message.packet())).register()
        )) {
            connection.session().sendUpstreamPacket(text);
            assertSame(text, seen.getFirst());
        }
    }

    /** It answers some packets, closes the connection or switches the protocol state. */
    @Test
    void mcProtocolLibGetsJavaPacketsAfterTheHandlers() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.java(A, ClientboundKeepAlivePacket.class)).clientbound(message -> message.replace(new ClientboundKeepAlivePacket(2))).register();
            event.define(PacketChannel.java(A, ClientboundDisconnectPacket.class)).clientbound(message -> see(message.packet())).register();
        })) {
            connection.serverSends(new ClientboundKeepAlivePacket(1));
            connection.settle();
            assertEquals(List.of(new ServerboundKeepAlivePacket(2)), connection.serverReceived(ServerboundKeepAlivePacket.class));

            connection.serverSends(new ClientboundDisconnectPacket(Component.text("bye")));
            connection.settle();
            assertEquals(1, seen.size());
            assertTrue(connection.session().isClosed());
        }
    }

    @Test
    void packetsThatEndAProtocolStateStillBelongToIt() {
        try (FakeConnection connection = new FakeConnection()) {
            connection.onDefine(A, SessionDefineNetworkChannelsEvent.State.CREATED, event -> {
                Map<ProtocolState, Packet> packets = Map.of(ProtocolState.LOGIN, new ClientboundLoginFinishedPacket(null, null),
                    ProtocolState.CONFIGURATION, new ClientboundFinishConfigurationPacket());
                packets.forEach((state, packet) -> {
                    int id = MinecraftCodec.CODEC.getCodec(org.geysermc.mcprotocollib.protocol.data.ProtocolState.valueOf(state.name())).getClientboundId(packet);
                    event.define(RawPacketChannel.java(A, state, id, RawBody.class), RawBody::new)
                        .clientbound(message -> see(event.connection().network().javaState().inbound())).register();
                });
            }).connect().join();
            assertEquals(List.of(ProtocolState.LOGIN, ProtocolState.CONFIGURATION), seen);
        }
    }

    @Test
    void rawMessagesAreDecodedForEachHandlerThatRuns() {
        AtomicInteger decoded = new AtomicInteger();
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, TextPacket.class)).serverbound(message -> MessageHandler.State.HANDLED).register();
            for (Extension extension : List.of(A, B)) {
                event.define(RawPacketChannel.bedrock(extension, TEXT_ID, RawBody.class), buffer -> {
                    decoded.incrementAndGet();
                    return new RawBody(buffer);
                }).bidirectional((message, direction) -> see(message)).register();
            }
            event.define(RawPacketChannel.bedrock(B, TEXT_ID, OtherBody.class), OtherBody::new).clientbound(message -> see(message)).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(2, decoded.get());
            assertNotSame(seen.get(0), seen.get(1));
            assertInstanceOf(OtherBody.class, seen.get(2));

            connection.clientSends(TestMessages.text("hello"));
            connection.settle();
            assertEquals(2, decoded.get());
        }
    }

    @Test
    void modifiedRawMessagesReachLaterHandlersAndTheClient() {
        TextPacket text = TestMessages.text("hello");
        try (FakeConnection connection = joined(event -> {
            event.define(RawPacketChannel.bedrock(A, TEXT_ID, RawBody.class), RawBody::new).clientbound(message -> {
                byte[] bytes = message.bytes();
                bytes[new String(bytes, StandardCharsets.ISO_8859_1).indexOf("hello")] = 'j';
                return MessageHandler.State.MODIFIED;
            }).register();
            event.define(RawPacketChannel.bedrock(B, TEXT_ID, RawBody.class), RawBody::new).clientbound(message -> see(message)).register();
        })) {
            connection.session().sendUpstreamPacket(text);
            connection.settle();

            TextPacket changed = TestMessages.text("jello");
            assertArrayEquals(FakeConnection.encode(changed), ((RawBody) seen.getFirst()).bytes());
            assertEquals(List.of("jello"), connection.clientReceived(TextPacket.class).stream().map(TextPacket::getMessage).toList());
            assertEquals(List.of(), connection.log.errors);
        }
    }

    @Test
    void failuresAreLoggedOncePerKindAndHandler() {
        List<RuntimeException> failures = new ArrayList<>(List.of(new IllegalStateException("1"), new IllegalStateException("2"), new NullPointerException("3")));
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(message -> {
                throw failures.removeFirst();
            }).pipeline(pipeline -> pipeline.tag("broken")).register();
            event.define(PacketChannel.bedrock(B, TextPacket.class)).clientbound(message -> {
                throw new StackOverflowError();
            }).register();
            event.define(PacketChannel.bedrock(B, TextPacket.class)).clientbound(message -> see(message)).register();
        })) {
            for (int i = 0; i < 3; i++) {
                connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            }
            connection.settle();

            assertEquals(List.of("1", "null", "3"), connection.log.errors.stream().map(error -> String.valueOf(error.getMessage())).toList());
            String message = connection.log.messages.getFirst();
            assertTrue(message.contains("a:broken") && message.contains("a:bedrock/textpacket"), message);
            assertEquals(3, seen.size());
            assertEquals(3, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void handlersOfUndecodableMessagesAreSkipped() {
        try (FakeConnection connection = joined(event -> {
            event.define(RawPacketChannel.bedrock(A, TEXT_ID, RawBody.class), buffer -> {
                buffer.read(DataType.BYTE);
                throw new IllegalStateException("can't read this");
            }).clientbound(message -> see(message)).register();
            event.define(RawPacketChannel.bedrock(B, TEXT_ID, RawBody.class), RawBody::new).clientbound(message -> see(message)).register();
        })) {
            TextPacket text = TestMessages.text("hello");
            connection.session().sendUpstreamPacket(text);
            connection.settle();

            assertEquals(1, connection.log.errors.size());
            assertEquals(1, seen.size());
            assertArrayEquals(FakeConnection.encode(text), ((RawBody) seen.getFirst()).bytes());
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void theConnectionEndsIfAPacketCantBeSerialised() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(message -> see(message)).register();
            event.define(RawPacketChannel.bedrock(A, TEXT_ID, RawBody.class), RawBody::new).clientbound(message -> see(message)).register();
        })) {
            connection.session().sendUpstreamPacket(new TextPacket()); // Has no type
            connection.settle();

            assertTrue(connection.kicked());
            assertEquals(1, seen.size());
            assertEquals(2, connection.log.errors.size()); // The raw handler that couldn't get it, and the end of the connection
        }
    }

    /** Geyser reads attributes that it doesn't know, but can't write them. */
    @Test
    void packetsThatOnlyCantBeEncodedForAHandlerGoOn() {
        ClientboundUpdateAttributesPacket packet = new ClientboundUpdateAttributesPacket(1, List.of(new Attribute(new UnknownAttribute(), 1)));
        int id = TestMessages.JAVA_GAME_PACKETS.getClientboundId(packet);
        try (FakeConnection connection = joined(event ->
            event.define(RawPacketChannel.java(A, ProtocolState.GAME, id, RawBody.class), RawBody::new).clientbound(message -> see(message)).register()
        ).translate(ClientboundUpdateAttributesPacket.class)) {
            connection.serverSends(packet);
            connection.serverSends(packet);
            connection.settle();

            assertFalse(connection.kicked());
            assertEquals(List.of(), seen);
            assertEquals(1, connection.log.errors.size());
            assertEquals(2, connection.translated.size());
        }
    }

    @Test
    void theConnectionEndsIfGeyserFailsToHandleAClientPacket() {
        for (boolean sentByExtension : new boolean[] {false, true}) {
            try (FakeConnection connection = joined(event -> {})) {
                connection.bedrockSession().setPacketHandler(new BedrockPacketHandler() {
                    @Override
                    public PacketSignal handlePacket(BedrockPacket packet) {
                        throw new IllegalStateException("failure of Geyser");
                    }
                });
                if (sentByExtension) {
                    connection.session().network().sendPacket(A, TestMessages.text("hello"), MessageDirection.SERVERBOUND);
                } else {
                    connection.clientSends(TestMessages.text("hello"));
                }
                connection.settle();
                assertTrue(connection.kicked());
            }
        }
    }

    @Test
    void nothingRunsOnceTheConnectionIsClosed() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).bidirectional((message, direction) -> {
                if (message.packet() instanceof TextPacket) {
                    see(message);
                    ((GeyserSession) event.connection()).disconnect("closed by a handler");
                }
                return null;
            }).register();
            event.define(PacketChannel.bedrock(B, TextPacket.class)).clientbound(message -> see(message)).register();
            event.define(PacketChannel.java(B, ServerboundChatCommandPacket.class)).serverbound(message -> see(message)).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(1, seen.size());

            sendOneOfEachKind(connection);
            connection.session().network().sendPacket(A, new ServerboundChatCommandPacket("help"), MessageDirection.SERVERBOUND);
            connection.settle();
            assertEquals(1, seen.size());
        }
    }

    /** The peer only knows a moment later that the channel is closed. */
    @Test
    void nothingRunsOnceTheChannelIsClosed() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(message -> see(message)).register()
        )) {
            connection.bedrockThread().submit(() -> {
                connection.bedrockSession().getPeer().getChannel().close();
                connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            }).syncUninterruptibly();
            assertEquals(List.of(), seen);
        }
    }

    private static void sendOneOfEachKind(FakeConnection connection) {
        connection.session().sendUpstreamPacket(TestMessages.text("hello"));
        connection.session().sendDownstreamPacket(new ServerboundChatCommandPacket("help"));
        if (!connection.session().isClosed()) {
            connection.clientSends(TestMessages.text("hello"));
            connection.serverSends(new ClientboundSetHealthPacket(20, 20, 5));
        }
        connection.settle();
    }

    private MessageHandler.State see(Object message) {
        seen.add(message);
        return null;
    }

    private static final class UnknownAttribute implements AttributeType {
        @Override
        public Key getIdentifier() {
            return MinecraftKey.key("mod:attribute");
        }

        @Override
        public int getId() {
            return 9999;
        }
    }

    private record OtherBody(byte[] bytes) implements Message.Packet {
        private OtherBody(MessageBuffer buffer) {
            this(buffer.serialize());
        }

        @Override
        public void encode(MessageBuffer buffer) {
            new RawBody(bytes).encode(buffer);
        }
    }
}
