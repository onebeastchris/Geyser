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

import io.netty.buffer.ByteBuf;
import io.netty.util.concurrent.SingleThreadEventExecutor;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.SoundEvent;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheBlobStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.CodeBuilderSourcePacket;
import org.cloudburstmc.protocol.bedrock.packet.CraftingEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.CreatePhotoPacket;
import org.cloudburstmc.protocol.bedrock.packet.DebugInfoPacket;
import org.cloudburstmc.protocol.bedrock.packet.EditorNetworkPacket;
import org.cloudburstmc.protocol.bedrock.packet.GameTestRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.LabTablePacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelSoundEventPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityAbsolutePacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.NpcRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.PhotoInfoRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.SubChunkRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.SubClientLoginPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.Note;
import org.geysermc.geyser.network.channel.TestMessages.RawBody;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.auth.AuthData;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.geysermc.geyser.api.network.MessageDirection.CLIENTBOUND;
import static org.geysermc.geyser.api.network.MessageDirection.SERVERBOUND;
import static org.geysermc.geyser.network.bedrock.FakeConnection.classOf;
import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.geysermc.geyser.network.channel.TestConnection.joined;
import static org.geysermc.geyser.network.channel.TestConnection.receivedBytes;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rules of the networking API that the tests of the single classes don't cover. */
@SuppressWarnings("deprecation")
class ChannelBehaviourTest {
    private static final Extension A = extension("a");
    private static final Extension B = extension("b");

    private final List<Object> seen = new CopyOnWriteArrayList<>();

    @Test
    void everyPacketGeyserHasNoUseForKicks() {
        for (Class<? extends BedrockPacket> packet : List.of(MovePlayerPacket.class, MoveEntityAbsolutePacket.class, LabTablePacket.class,
            CodeBuilderSourcePacket.class, CreatePhotoPacket.class, NpcRequestPacket.class, PhotoInfoRequestPacket.class, CraftingEventPacket.class,
            ClientCacheBlobStatusPacket.class, SubClientLoginPacket.class, SubChunkRequestPacket.class, GameTestRequestPacket.class,
            DebugInfoPacket.class, EditorNetworkPacket.class, ScriptMessagePacket.class)) {
            try (FakeConnection connection = joined(event -> {})) {
                connection.clientSends(FakeConnection.id(packet), new byte[] {1});
                connection.settle();
                assertTrue(connection.kicked(), packet.getSimpleName());
                assertEquals(List.of("Illegal packet from Player"), connection.log.messages, packet.getSimpleName());
            }
        }
    }

    @Test
    void malformedPacketsKickDespiteAHandler() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(A, ScriptMessagePacket.class)).serverbound(message -> see(message.packet())).register()
        )) {
            connection.clientSends(FakeConnection.id(ScriptMessagePacket.class), new byte[] {100, 1}); // A string that is longer than the packet
            connection.settle();
            assertTrue(connection.kicked());
            assertEquals(List.of(), seen);
        }
    }

    /** Geyser skips the item in this packet, so it can't be written for a raw handler. */
    @Test
    void rawHandlersForTheOtherDirectionDontNeedTheBytes() {
        MobEquipmentPacket packet = new MobEquipmentPacket();
        packet.setItem(ItemData.AIR);
        try (FakeConnection connection = joined(event ->
            event.define(RawPacketChannel.bedrock(A, FakeConnection.id(MobEquipmentPacket.class), RawBody.class), RawBody::new).clientbound(this::see).register()
        ).translate(MobEquipmentPacket.class)) {
            connection.clientSends(packet);
            connection.settle();
            assertFalse(connection.kicked(), connection.log.errors.toString());
            assertEquals(1, connection.translated.size());
            assertEquals(List.of(), seen);
        }
    }

    @Test
    void handlersOnlySeePacketsOfTheirEdition() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.bedrock(A, Object.class)).bidirectional((message, direction) -> see("Bedrock " + (message.packet() instanceof BedrockPacket))).register();
            event.define(PacketChannel.java(A, Object.class)).bidirectional((message, direction) -> see("Java " + !(message.packet() instanceof BedrockPacket))).register();
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            connection.serverSends(new ClientboundSetHealthPacket(20, 20, 5));
            connection.settle();
            assertEquals(Set.of("Bedrock true", "Java true"), Set.copyOf(seen));
        }
    }

    @Test
    void pluginMessagesAreDecodedOncePerType() {
        AtomicInteger decoded = new AtomicInteger();
        try (FakeConnection connection = joined(event -> {
            for (int i = 0; i < 2; i++) {
                event.define(NetworkChannel.of("test", "chat", Note.class), buffer -> {
                    decoded.incrementAndGet();
                    return new Note(buffer);
                }).clientbound(this::see).register();
                event.define(NetworkChannel.of("test", "chat", BigNote.class), buffer -> {
                    decoded.incrementAndGet();
                    return new BigNote(buffer);
                }).clientbound(this::see).register();
            }
        })) {
            connection.serverSends(new ClientboundCustomPayloadPacket(MinecraftKey.key("test:chat"), new byte[] {2, 'h', 'i'}));
            connection.settle();
            assertEquals(2, decoded.get());
            assertSame(seen.get(0), seen.get(2));
            assertSame(seen.get(1), seen.get(3));
        }
    }

    @Test
    void pluginChannelsUseTheCodecTheyAreDefinedWith() {
        NetworkChannel channel = NetworkChannel.of("test", "number", Number.class);
        byte[] littleEndian = {5, 0, 0, 0};
        try (FakeConnection connection = joined(event ->
            event.define(channel, MessageCodec.provided(ByteBuf.class, MessageCodec.EncoderOptions.LITTLE_ENDIAN), Number::new).clientbound(this::see).register()
        )) {
            connection.serverSends(new ClientboundCustomPayloadPacket(MinecraftKey.key("test:number"), littleEndian));
            connection.session().network().send(channel, new Number(5), SERVERBOUND);
            connection.settle();
            assertEquals(List.of(new Number(5)), seen);
            assertArrayEquals(littleEndian, connection.serverReceived(ServerboundCustomPayloadPacket.class).getFirst().getData());
        }
    }

    /** Even if the code of the handler is from another one, such as a library for extensions. */
    @Test
    void packetChannelsBelongToTheExtensionTheyWereMadeFor() {
        MessageHandler.Sided<Message.PacketWrapped<MessageBuffer, TextPacket>> handler = message -> {
            see(message);
            return MessageHandler.State.HANDLED;
        };
        try (FakeConnection connection = joined(event -> assertEquals("a:TextPacket#0",
            event.define(PacketChannel.bedrock(A, TextPacket.class)).clientbound(classOf("library", MessageHandler.Sided.class, handler)).register().name())
        )) {
            connection.session().network().sendPacket(A, TestMessages.text("hello"), CLIENTBOUND);
            connection.settle();
            assertEquals(List.of(), seen);
            assertEquals(1, connection.clientReceived(TextPacket.class).size());
        }
    }

    @Test
    void pipelineCallsAddUp() {
        try (FakeConnection connection = joined(event -> {
            PacketChannel<TextPacket> channel = PacketChannel.bedrock(A, TextPacket.class);
            event.define(channel).clientbound(MessagePriority.FIRST, message -> see("first")).pipeline(pipeline -> pipeline.tag("first")).register();
            assertEquals("a:tagged", event.define(channel).clientbound(message -> see("tagged"))
                .pipeline(pipeline -> pipeline.tag("tagged")).pipeline(pipeline -> pipeline.before("first")).register().name());
        })) {
            connection.session().sendUpstreamPacket(TestMessages.text("hello"));
            assertEquals(List.of("tagged", "first"), seen);
        }
    }

    @Test
    void rawMessagesOfPacketsGeyserDoesntReadReachTypedHandlersInFull() {
        SetEntityMotionPacket motion = motion();
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.bedrock(B, SetEntityMotionPacket.class)).bidirectional((message, direction) -> see(message.packet())).register()
        )) {
            RawPacketChannel channel = RawPacketChannel.bedrock(A, FakeConnection.id(SetEntityMotionPacket.class), RawBody.class);
            for (MessageDirection direction : MessageDirection.values()) {
                connection.session().network().send(channel, new RawBody(FakeConnection.encode(motion)), direction);
            }
            connection.settle();
            assertEquals(List.of(motion, motion), seen);
            assertArrayEquals(FakeConnection.encode(motion), receivedBytes(connection, SetEntityMotionPacket.class));
        }
    }

    @Test
    void unknownPacketsPassRawHandlersOnTheWayToTheClient() {
        byte[] body = {1, 2, 3};
        try (FakeConnection connection = joined(event ->
            event.define(RawPacketChannel.bedrock(B, 1000, RawBody.class), RawBody::new).clientbound(message -> see(message.bytes())).register()
        )) {
            connection.session().network().send(RawPacketChannel.bedrock(A, 1000, RawBody.class), new RawBody(body), CLIENTBOUND);
            connection.settle();
            assertArrayEquals(body, (byte[]) seen.getFirst());
            assertArrayEquals(body, receivedBytes(connection, UnknownPacket.class));
        }
    }

    /** Such as entity data that only a newer version has, which Geyser reads without an error but can't write again. */
    @Test
    void rawPacketsGeyserWouldChangeAreSentAsWritten() {
        SetEntityDataPacket packet = new SetEntityDataPacket();
        packet.setRuntimeEntityId(1);
        packet.getMetadata().put(EntityDataTypes.PLAYER_FLAGS, (byte) 5);
        String known = HexFormat.of().formatHex(FakeConnection.encode(packet));
        byte[] body = HexFormat.of().parseHex(known.replaceFirst("1a", "fa07")); // From key 26 to 1018
        assertEquals(known.length() / 2 + 1, body.length, known);
        try (FakeConnection connection = joined(event -> {})) {
            connection.session().network().send(RawPacketChannel.bedrock(A, FakeConnection.id(SetEntityDataPacket.class), RawBody.class), new RawBody(body), CLIENTBOUND);
            connection.settle();
            assertArrayEquals(body, connection.clientReceivedBytes.getLast());
        }
    }

    /** Geyser reads a sound it doesn't know as null, which it can't write again. */
    @Test
    void rawHandlersGetTheBytesOfTheClient() {
        LevelSoundEventPacket packet = new LevelSoundEventPacket();
        packet.setSound(SoundEvent.EXPLODE);
        packet.setPosition(Vector3f.ZERO);
        packet.setIdentifier("");
        String name = SoundEvent.EXPLODE.getSerializeName();
        byte[] body = new String(FakeConnection.encode(packet), StandardCharsets.ISO_8859_1).replace(name, "?".repeat(name.length())).getBytes(StandardCharsets.ISO_8859_1);
        try (FakeConnection connection = joined(event ->
            event.define(RawPacketChannel.bedrock(A, FakeConnection.id(LevelSoundEventPacket.class), RawBody.class), RawBody::new).serverbound(message -> see(message.bytes())).register()
        )) {
            connection.clientSends(FakeConnection.id(LevelSoundEventPacket.class), body);
            connection.settle();
            assertArrayEquals(body, (byte[]) seen.getFirst());
            assertFalse(connection.kicked(), connection.log.errors.toString());
        }
    }

    @Test
    void rawBedrockChannelsCanGiveLibraryPackets() {
        SetEntityMotionPacket motion = motion();
        RawPacketChannel channel = RawPacketChannel.bedrock(A, FakeConnection.id(SetEntityMotionPacket.class), Message.Packet.class);
        try (FakeConnection connection = joined(event ->
            event.define(channel, Message.Packet.<MessageBuffer, SetEntityMotionPacket>of(SetEntityMotionPacket::new)).bidirectional((message, direction) -> see(message.packet())).register()
        )) {
            connection.session().sendUpstreamPacket(motion);
            connection.clientSends(motion);
            connection.settle();
            assertEquals(List.of(motion, motion), seen);
            assertNotSame(motion, seen.getFirst()); // Only a copy, as changes don't count on raw channels
        }
    }

    @Test
    void rawJavaChannelsCanGiveLibraryPackets() {
        ClientboundSetHealthPacket health = new ClientboundSetHealthPacket(20, 20, 5);
        RawPacketChannel channel = RawPacketChannel.java(A, ProtocolState.GAME, TestMessages.JAVA_GAME_PACKETS.getClientboundId(health), Message.Packet.class);
        try (FakeConnection connection = joined(event ->
            event.define(channel, MessageCodec.provided(ByteBuf.class), Message.Packet.<MessageBuffer.Wrapped<ByteBuf>, ByteBuf, ClientboundSetHealthPacket>of(MessageBuffer.Wrapped::buffer, ClientboundSetHealthPacket::new))
                .clientbound(message -> see(message.packet())).register()
        )) {
            connection.serverSends(health);
            connection.settle();
            assertEquals(List.of(health), seen);
        }
    }

    /** In two steps, the next batch could get in between. */
    @Test
    void immediatePacketsFromOtherThreadsAreSentInOneStep() {
        try (FakeConnection connection = joined(event -> {})) {
            SingleThreadEventExecutor thread = (SingleThreadEventExecutor) connection.bedrockThread();
            CountDownLatch busy = new CountDownLatch(1);
            CountDownLatch sent = new CountDownLatch(1);
            thread.execute(() -> {
                busy.countDown();
                assertDoesNotThrow(() -> sent.await(10, TimeUnit.SECONDS));
            });
            assertDoesNotThrow(() -> busy.await(10, TimeUnit.SECONDS));
            int waiting = thread.pendingTasks();
            connection.session().sendUpstreamPacketImmediately(TestMessages.text("hello"));
            int tasks = thread.pendingTasks() - waiting;
            sent.countDown();
            assertEquals(1, tasks);
        }
    }

    @Test
    void packetsDontReachHandlersOnceTheServerIsGone() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.java(A, ServerboundChatCommandPacket.class)).serverbound(message -> see(message.packet())).register()
        )) {
            connection.javaThread().submit(() -> {
                Thread.startVirtualThread(() -> connection.session().sendDownstreamPacket(new ServerboundChatCommandPacket("help"))).join();
                connection.session().getDownstream().getSession().getChannel().close(); // While the packet waits for this thread
                return null;
            }).syncUninterruptibly();
            connection.settle();
            assertEquals(List.of(), seen);
        }
    }

    @Test
    void sessionsThatHaveEndedDontConnectToTheServer() {
        try (FakeConnection connection = new FakeConnection().onDefine(A, State.AUTHENTICATED, event -> {
            see(event.state());
            ((GeyserSession) event.connection()).disconnect("bye");
        }).connect()) {
            BedrockClientData clientData = Mockito.mock(BedrockClientData.class, Mockito.RETURNS_DEEP_STUBS);
            Mockito.when(clientData.getLanguageCode()).thenReturn("en_US");
            connection.session().setClientData(clientData);
            connection.session().setAuthData(new AuthData("Player", new UUID(1, 2), "1234", 0, "none"));
            connection.session().authenticate("Player");
            connection.settle();
            assertEquals(List.of(State.AUTHENTICATED), seen);
            assertNull(connection.session().getDownstream());
            assertNull(connection.session().getTickThread());
        }
    }

    @Test
    void rawJavaMessagesThatCantBeSentNameTheirSender() {
        int healthId = TestMessages.JAVA_GAME_PACKETS.getClientboundId(new ClientboundSetHealthPacket(20, 20, 5));
        try (FakeConnection connection = joined(event -> {})) {
            Network network = connection.session().network();
            // The connection is in another state than the first one, and the body is too short for the second one
            for (ProtocolState state : List.of(ProtocolState.CONFIGURATION, ProtocolState.GAME)) {
                RawPacketChannel channel = RawPacketChannel.java(A, state, healthId, RawBody.class);
                NetworkDispatchException error = assertThrows(NetworkDispatchException.class, () -> network.send(channel, new RawBody(new byte[1]), CLIENTBOUND));
                assertEquals("a", error.source());
                assertTrue(error.getMessage().contains(channel.identifier().toString()), error.getMessage());
            }
        }
    }

    /** Geyser itself doesn't read this packet if it comes from the client. */
    private static SetEntityMotionPacket motion() {
        SetEntityMotionPacket motion = new SetEntityMotionPacket();
        motion.setRuntimeEntityId(42);
        motion.setMotion(Vector3f.from(0.5f, -1.25f, 3));
        motion.setTick(7);
        return motion;
    }

    private MessageHandler.State see(Object message) {
        seen.add(message);
        return null;
    }

    private static final class BigNote extends Note {
        private BigNote(MessageBuffer buffer) {
            super(buffer);
        }
    }

    private record Number(int value) implements Message<MessageBuffer.Wrapped<ByteBuf>> {
        private Number(MessageBuffer.Wrapped<ByteBuf> buffer) {
            this(buffer.read(DataType.INT));
        }

        @Override
        public void encode(MessageBuffer.Wrapped<ByteBuf> buffer) {
            buffer.write(DataType.INT, value);
        }
    }
}
