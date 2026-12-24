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

import io.netty.channel.EventLoop;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.LabTableReactionType;
import org.cloudburstmc.protocol.bedrock.data.inventory.LabTableType;
import org.cloudburstmc.protocol.bedrock.packet.AddVolumeEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.LabTablePacket;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.common.SimpleDefinitionRegistry;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.PacketFlag;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.RawBody;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.configuration.clientbound.ClientboundFinishConfigurationPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.geysermc.geyser.api.network.MessageDirection.CLIENTBOUND;
import static org.geysermc.geyser.api.network.MessageDirection.SERVERBOUND;
import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.geysermc.geyser.network.channel.TestConnection.joined;
import static org.geysermc.geyser.network.channel.TestConnection.receivedBytes;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SendingTest {
    private static final Extension A = extension("a");
    private static final Extension B = extension("b");
    private static final int UNKNOWN_ID = 1000;

    private final List<Object> calls = new CopyOnWriteArrayList<>();

    @Test
    void handlersUpToTheLastOfTheSenderAreSkipped() {
        try (FakeConnection connection = joined(event -> {
            PacketChannel<TextPacket> channel = PacketChannel.bedrock(A, TextPacket.class);
            event.define(channel).clientbound(MessagePriority.FIRST, message -> call("a1")).register();
            event.define(PacketChannel.bedrock(B, TextPacket.class)).clientbound(message -> call("b1")).register();
            event.define(channel).clientbound(MessagePriority.LATE, message -> call("a2")).register();
            event.define(PacketChannel.bedrock(B, TextPacket.class)).clientbound(MessagePriority.LAST, message -> call("b2")).register();
            event.define(channel).serverbound(MessagePriority.LAST, message -> call("other direction")).register();
            event.define(PacketChannel.bedrock(B, BedrockPacket.class)).clientbound(MessagePriority.LAST, message -> message.packet() instanceof TextPacket ? call("b3") : null).register();
        })) {
            Network network = connection.session().network();
            network.sendPacket(A, TestMessages.text("hello"), CLIENTBOUND);
            assertEquals(List.of("b2", "b3"), calls);

            calls.clear();
            network.send(PacketChannel.bedrock(A, TextPacket.class), Message.Packet.of(TestMessages.text("hello")), CLIENTBOUND);
            assertEquals(List.of("b2", "b3"), calls);

            calls.clear();
            network.sendPacket(B, TestMessages.text("hello"), CLIENTBOUND);
            assertEquals(List.of(), calls);

            network.sendPacket(extension("c"), TestMessages.text("hello"), CLIENTBOUND);
            assertEquals(List.of("a1", "b1", "a2", "b2", "b3"), calls);
        }
    }

    @Test
    void extensionsResendingEachOthersPacketsComeToAnEnd() {
        try (FakeConnection connection = joined(event -> {
            for (Extension extension : List.of(A, B, A)) {
                for (PacketChannel<?> channel : List.of(PacketChannel.bedrock(extension, TextPacket.class), PacketChannel.java(extension, MinecraftPacket.class))) {
                    event.define(channel).bidirectional((message, direction) -> {
                        if (message.packet() instanceof TextPacket || message.packet() instanceof ClientboundSetHealthPacket || message.packet() instanceof ServerboundChatCommandPacket) {
                            calls.add(extension.description().id());
                            event.connection().network().sendPacket(extension, message.packet(), direction);
                            return MessageHandler.State.HANDLED;
                        }
                        return null;
                    }).register();
                }
            }
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.clientSends(TestMessages.text("hello"));
            connection.serverSends(new ClientboundSetHealthPacket(20, 20, 5));
            connection.session().sendDownstreamPacket(new ServerboundChatCommandPacket("help"));
            connection.settle();

            assertEquals(1, connection.clientReceived(TextPacket.class).size());
            assertEquals(1, connection.serverReceived(ServerboundChatCommandPacket.class).size());
            assertEquals(2, connection.translated.size());
            // The first a sends past the second a, so nobody else gets it
            assertEquals(List.of("a", "a", "a", "a"), calls);
        }
    }

    @Test
    void packetsCanBeCancelledAndSentLater() throws InterruptedException {
        try (FakeConnection connection = joined(event -> {
            for (Extension extension : List.of(A, B)) {
                event.define(PacketChannel.bedrock(extension, TextPacket.class)).serverbound(message -> {
                    calls.add(message.packet());
                    return MessageHandler.State.HANDLED;
                }).register();
            }
        })) {
            connection.clientSends(TestMessages.text("hello"));
            connection.settle();
            for (Extension extension : List.of(A, B)) {
                Thread.ofPlatform().start(() -> connection.session().network().sendPacket(extension, calls.getLast(), SERVERBOUND)).join();
                connection.settle();
            }

            assertEquals(2, calls.size());
            assertSame(calls.get(0), calls.get(1));
            assertEquals(1, connection.translated.size());
        }
    }

    /** The only packet from the client with a buffer, which is released once the packet has been handled. */
    /** Nothing else is read from the server until then. */
    @Test
    void theEndOfAPhaseCanBeSentLater() {
        try (FakeConnection connection = new FakeConnection().onDefine(A, State.LOGGED_IN, event ->
            event.define(PacketChannel.java(A, ClientboundFinishConfigurationPacket.class)).clientbound(message -> {
                call("held back");
                CompletableFuture.delayedExecutor(100, TimeUnit.MILLISECONDS).execute(() -> event.connection().network().sendPacket(A, message.packet(), CLIENTBOUND));
                return MessageHandler.State.HANDLED;
            }).register()
        ).connect().join()) { // Fails if the player doesn't get past the phase
            assertEquals(List.of("held back"), calls);
        }
    }

    @Test
    void unknownPacketsCanBeCancelledAndSentLater() {
        byte[] body = {1, 2, 3};
        List<UnknownPacket> held = new CopyOnWriteArrayList<>();
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, UnknownPacket.class)).serverbound(message -> {
                held.add(message.packet());
                return MessageHandler.State.HANDLED;
            }).register();
            event.define(RawPacketChannel.bedrock(B, UNKNOWN_ID, RawBody.class), RawBody::new).serverbound(message -> call(message.bytes())).register();
        })) {
            connection.clientSends(UNKNOWN_ID, body);
            connection.settle();
            connection.session().network().sendPacket(A, held.getFirst(), SERVERBOUND);
            connection.settle();

            assertEquals(List.of(), connection.log.errors);
            assertArrayEquals(body, (byte[]) calls.getFirst());
        }
    }

    @Test
    void onlyTheSentPacketSkipsHandlers() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, TextPacket.class)).bidirectional((message, direction) -> call(direction)).register()
        )) {
            Registries.BEDROCK_PACKET_TRANSLATORS.register(TextPacket.class, new PacketTranslator<TextPacket>() {
                @Override
                public void translate(GeyserSession session, TextPacket packet) {
                    session.sendUpstreamPacket(packet);
                }
            });
            connection.session().network().sendPacket(A, TestMessages.text("hello"), SERVERBOUND);
            connection.settle();
            assertEquals(List.of(CLIENTBOUND), calls);
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void handlersRunOnTheirThreads() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, TextPacket.class)).bidirectional((message, direction) -> call(Thread.currentThread())).register();
            event.define(PacketChannel.java(A, ClientboundSetHealthPacket.class)).clientbound(message -> call(Thread.currentThread())).register();
            event.define(PacketChannel.java(A, ServerboundChatCommandPacket.class)).serverbound(message -> call(Thread.currentThread())).register();
        })) {
            Network network = connection.session().network();
            network.sendPacket(B, TestMessages.text("hello"), CLIENTBOUND);
            assertEquals(List.of(Thread.currentThread()), calls);

            assertRunsOn(connection.bedrockThread(), network, TestMessages.text("hello"), SERVERBOUND);
            assertRunsOn(connection.session().getTickEventLoop(), network, new ClientboundSetHealthPacket(20, 20, 5), CLIENTBOUND);
            assertRunsOn(connection.javaThread(), network, new ServerboundChatCommandPacket("help"), SERVERBOUND);
        }
    }

    private void assertRunsOn(EventLoop thread, Network network, Object packet, MessageDirection direction) {
        calls.clear();
        network.sendPacket(B, packet, direction);
        thread.submit(() -> {
            assertTrue(thread.inEventLoop((Thread) calls.getFirst()));
            // Everything happens before the method returns if it is called on the right thread
            network.sendPacket(B, packet, direction);
            assertEquals(2, calls.size());
        }).syncUninterruptibly();
    }

    @Test
    void immediatePacketsDontWaitForTheNextBatch() {
        try (FakeConnection connection = joined(event -> {})) {
            // On the thread that sends the batches, so none can come in between
            connection.bedrockThread().submit(() -> {
                connection.session().network().sendPacket(A, TestMessages.text("batched"), CLIENTBOUND);
                connection.session().network().sendPacket(A, TestMessages.text("immediate"), CLIENTBOUND, PacketFlag.IMMEDIATE);
                assertEquals(List.of(TestMessages.text("immediate")), connection.clientReceived(TextPacket.class));
            }).syncUninterruptibly();
            connection.settle();
            assertEquals(2, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void packetsThatClientsShouldntSendAreWrittenInFull() {
        ScriptMessagePacket script = new ScriptMessagePacket(); // Rejected from clients
        script.setChannel("channel");
        script.setMessage("message");
        LabTablePacket labTable = new LabTablePacket();
        labTable.setType(LabTableType.START_REACTION);
        labTable.setPosition(Vector3i.from(1, 2, 3));
        labTable.setReactionType(LabTableReactionType.values()[1]);

        try (FakeConnection connection = joined(event -> {})) {
            for (BedrockPacket packet : List.of(script, labTable)) {
                connection.session().network().sendPacket(A, packet, CLIENTBOUND);
                connection.settle();
                assertTrue(FakeConnection.encode(packet).length > 0);
                assertArrayEquals(FakeConnection.encode(packet), receivedBytes(connection, packet.getClass()));
            }
        }
    }

    @Test
    void rawBedrockMessagesBecomeRealPackets() {
        TextPacket text = TestMessages.text("hello");
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(B, TextPacket.class)).bidirectional((message, direction) -> call(message.packet())).register()
        )) {
            RawPacketChannel channel = RawPacketChannel.bedrock(A, FakeConnection.id(TextPacket.class), RawBody.class);
            connection.session().network().send(channel, new RawBody(FakeConnection.encode(text)), CLIENTBOUND);
            connection.session().network().send(channel, new RawBody(FakeConnection.encode(text)), SERVERBOUND);
            connection.settle();

            assertArrayEquals(FakeConnection.encode(text), receivedBytes(connection, TextPacket.class));
            assertEquals(1, connection.translated.size());
            assertEquals(2, calls.size());
        }
    }

    @Test
    void rawBedrockMessagesGeyserCantReadAreSentAsWritten() {
        byte[] body = FakeConnection.encode(TestMessages.text("hello"));
        int textId = FakeConnection.id(TextPacket.class);
        try (FakeConnection connection = joined(event -> {})) {
            assertSentAsWritten(connection, UNKNOWN_ID, new byte[] {1, 2, 3});
            assertSentAsWritten(connection, textId, Arrays.copyOf(body, body.length + 1));
            assertSentAsWritten(connection, textId, Arrays.copyOf(body, body.length - 1));
            assertEquals(List.of(), connection.clientReceived(TextPacket.class));
        }
    }

    /** Geyser reads a block it doesn't know as null, and then can't write it. */
    @Test
    void rawPacketsWithUnknownBlocksAreSentAsWritten() {
        UpdateBlockPacket packet = new UpdateBlockPacket();
        packet.setBlockPosition(Vector3i.from(1, 2, 3));
        packet.setDefinition(() -> 123456);
        byte[] body = FakeConnection.encode(packet);
        try (FakeConnection connection = joined(event -> {})) {
            connection.session().getUpstream().getCodecHelper().setBlockDefinitions(SimpleDefinitionRegistry.<BlockDefinition>builder().build());
            connection.session().network().send(RawPacketChannel.bedrock(A, FakeConnection.id(UpdateBlockPacket.class), RawBody.class), new RawBody(body), CLIENTBOUND);
            connection.settle();
            assertArrayEquals(body, receivedBytes(connection, UnknownPacket.class));
        }
    }

    private static void assertSentAsWritten(FakeConnection connection, int packetId, byte[] body) {
        Network network = connection.session().network();
        RawPacketChannel channel = RawPacketChannel.bedrock(A, packetId, RawBody.class);
        network.send(channel, new RawBody(body), CLIENTBOUND);
        connection.settle();
        assertArrayEquals(body, receivedBytes(connection, UnknownPacket.class));

        assertThrows(NetworkDispatchException.class, () -> network.send(channel, new RawBody(body), SERVERBOUND));
    }

    @Test
    void rawJavaMessagesBecomeRealPackets() {
        ClientboundSetHealthPacket health = new ClientboundSetHealthPacket(20, 20, 5);
        ServerboundChatCommandPacket command = new ServerboundChatCommandPacket("help");
        try (FakeConnection connection = new FakeConnection().translate(ClientboundSetHealthPacket.class).connect()) {
            RawPacketChannel healthChannel = RawPacketChannel.java(A, ProtocolState.GAME, TestMessages.JAVA_GAME_PACKETS.getClientboundId(health), RawBody.class);
            RawPacketChannel commandChannel = RawPacketChannel.java(A, ProtocolState.GAME, TestMessages.JAVA_GAME_PACKETS.getServerboundId(command), RawBody.class);
            Network network = connection.session().network();
            assertThrows(NetworkDispatchException.class, () -> network.send(commandChannel, new RawBody(FakeConnection.encode(command)), SERVERBOUND));

            connection.join();
            network.send(healthChannel, new RawBody(FakeConnection.encode(health)), CLIENTBOUND);
            network.send(commandChannel, new RawBody(FakeConnection.encode(command)), SERVERBOUND);
            connection.settle();
            assertEquals(List.of(health), connection.translated);
            assertEquals(List.of(command), connection.serverReceived(ServerboundChatCommandPacket.class));

            RawBody empty = new RawBody(new byte[0]);
            assertThrows(NetworkDispatchException.class, () -> network.send(RawPacketChannel.java(A, ProtocolState.CONFIGURATION, 1, RawBody.class), empty, SERVERBOUND));
            assertThrows(NetworkDispatchException.class, () -> network.send(RawPacketChannel.java(A, ProtocolState.GAME, UNKNOWN_ID, RawBody.class), empty, SERVERBOUND));
        }
    }

    @Test
    void misuseIsRefused() {
        try (FakeConnection connection = joined(event -> {})) {
            Network network = connection.session().network();
            RawBody body = new RawBody(new byte[0]);
            assertThrows(IllegalArgumentException.class, () -> network.send(PacketChannel.bedrock(A, TextPacket.class), body, CLIENTBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.send(PacketChannel.bedrock(A, SetTimePacket.class), Message.Packet.of(TestMessages.text("hello")), CLIENTBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.send(NetworkChannel.of(A, "chat", RawBody.class), body, SERVERBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.sendPacket(A, "hello", CLIENTBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.sendPacket(A, null, CLIENTBOUND));

            assertNull(FakeConnection.CODEC.getPacketDefinition(AddVolumeEntityPacket.class));
            assertThrows(NetworkDispatchException.class, () -> network.sendPacket(A, new AddVolumeEntityPacket(), CLIENTBOUND));
            assertThrows(NetworkDispatchException.class, () -> network.sendPacket(A, new AddVolumeEntityPacket(), CLIENTBOUND, PacketFlag.IMMEDIATE));

            IllegalStateException failure = new IllegalStateException();
            Message.Packet broken = buffer -> {
                throw failure;
            };
            RawPacketChannel channel = RawPacketChannel.bedrock(A, UNKNOWN_ID, Message.Packet.class);
            assertSame(failure, assertThrows(NetworkDispatchException.class, () -> network.send(channel, broken, CLIENTBOUND)).getCause());
        }
    }

    private MessageHandler.State call(Object call) {
        calls.add(call);
        return null;
    }
}
