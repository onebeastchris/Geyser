/*
 * Copyright (c) 2025-2026 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.network;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.PacketSerializeException;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.network.message.BedrockPacketMessage;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class RawPacketCodecTest {
    private static final BedrockCodec CODEC = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);

    @Test
    void rawBedrockPacketRoundTripsByteIdentical() {
        mockContext(context -> {
            GeyserSession session = bedrockSession();
            GeyserNetwork network = new GeyserNetwork(session);

            // Geyser doesn't decode the client's SetEntityMotion, so this also covers its patched serializer
            int id = CODEC.getPacketDefinition(SetEntityMotionPacket.class).getId();
            RawPacketChannelImpl channel = new RawPacketChannelImpl(id("motion"), false, null, id, Motion.class);
            List<Motion> received = register(network, channel, Motion::new);

            SetEntityMotionPacket packet = new SetEntityMotionPacket();
            packet.setRuntimeEntityId(42);
            packet.setMotion(Vector3f.from(0.5f, -1.25f, 3f));
            packet.setTick(7);
            byte[] wire = serialize(session, packet);

            assertNotNull(network.handleBedrockPacket(packet, MessageDirection.CLIENTBOUND));
            Motion motion = received.getFirst();
            assertEquals(42, motion.runtimeEntityId);
            assertEquals(0.5f, motion.x, "Bedrock fields are little-endian");
            assertEquals(-1.25f, motion.y);
            assertEquals(3f, motion.z);

            // Sent as the real packet, so typed channels and Geyser see it
            BedrockPacket sent = sendClientbound(network, session, channel, motion);
            assertEquals(packet, sent);
            assertArrayEquals(wire, serialize(session, sent));
        });
    }

    @Test
    void rawBedrockSendThatCannotBeDecodedKeepsItsBytes() {
        mockContext(context -> {
            GeyserSession session = bedrockSession();
            GeyserNetwork network = new GeyserNetwork(session);
            int motion = CODEC.getPacketDefinition(SetEntityMotionPacket.class).getId();

            byte[] tooShort = {42, 0, 0};
            byte[] tooLong = new byte[1 + 3 * Float.BYTES + 1 + 2];
            tooLong[tooLong.length - 1] = 7;
            assertUnknown(motion, tooShort, sendClientbound(network, session, rawChannel(motion), new Bytes(tooShort)));
            assertUnknown(motion, tooLong, sendClientbound(network, session, rawChannel(motion), new Bytes(tooLong)));
            assertUnknown(1000, tooShort, sendClientbound(network, session, rawChannel(1000), new Bytes(tooShort)));

            // Nothing passes it on to a client, so the sender has to know
            assertThrows(PacketSerializeException.class, () -> network.send(rawChannel(motion), new Bytes(tooShort), MessageDirection.SERVERBOUND));
        });
    }

    @Test
    void rawBedrockPacketDecodesIntoLibraryPacketInFull() {
        mockContext(context -> {
            GeyserSession session = bedrockSession();
            GeyserNetwork network = new GeyserNetwork(session);

            int id = CODEC.getPacketDefinition(SetEntityMotionPacket.class).getId();
            List<BedrockPacketMessage<SetEntityMotionPacket>> received = register(network,
                    new RawPacketChannelImpl(id("motion"), false, null, id, Message.Packet.class),
                    buffer -> new BedrockPacketMessage<>(new SetEntityMotionPacket()));

            SetEntityMotionPacket packet = new SetEntityMotionPacket();
            packet.setRuntimeEntityId(42);
            packet.setMotion(Vector3f.from(0.5f, -1.25f, 3f));
            packet.setTick(7);

            network.handleBedrockPacket(packet, MessageDirection.CLIENTBOUND);
            // Geyser's own decoder skips everything in this packet; extensions get the codec's
            assertEquals(packet, received.getFirst().packet());
        });
    }

    @Test
    void unknownBedrockPacketReachesRawChannels() {
        mockContext(context -> {
            GeyserSession session = bedrockSession();
            GeyserNetwork network = new GeyserNetwork(session);

            List<Bytes> other = register(network, new RawPacketChannelImpl(id("other"), false, null, 1, Bytes.class), Bytes::new);
            List<Bytes> custom = register(network, new RawPacketChannelImpl(id("custom"), false, null, 4000, Bytes.class), Bytes::new);

            UnknownPacket packet = new UnknownPacket();
            packet.setPacketId(4000);
            packet.setPayload(Unpooled.wrappedBuffer(new byte[] {1, 2, 3}));

            assertNotNull(network.handleBedrockPacket(packet, MessageDirection.SERVERBOUND));
            assertTrue(other.isEmpty());
            assertArrayEquals(new byte[] {1, 2, 3}, custom.getFirst().data);

            // Sent by an extension, which also looks for that extension's own handlers
            Mockito.doAnswer(invocation -> network.handleBedrockPacket(invocation.getArgument(0), MessageDirection.CLIENTBOUND))
                    .when(session).sendUpstreamPacket(ArgumentMatchers.any());
            network.send(new RawPacketChannelImpl(new IdentifierImpl(Key.key("other_extension", "custom")), false, null, 4000, Bytes.class),
                    new Bytes(new byte[] {4, 5}), MessageDirection.CLIENTBOUND);
            assertArrayEquals(new byte[] {4, 5}, custom.getLast().data);
        });
    }

    @Test
    void rawChannelsOnlyReadDirectionsTheyHandle() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(bedrockSession());
            int id = CODEC.getPacketDefinition(MobEquipmentPacket.class).getId();
            new NetworkDefinitionBuilder<Message.Packet>(registration -> network.onRegister(rawChannel(id), Bytes::new, registration))
                    .clientbound(message -> MessageHandler.State.UNHANDLED)
                    .register();

            // Geyser doesn't read the item the client sends, and the codec can't write the packet without it
            MobEquipmentPacket packet = new MobEquipmentPacket();
            assertSame(packet, network.handleBedrockPacket(packet, MessageDirection.SERVERBOUND));
        });
    }

    @Test
    void rawJavaSendBeforeDownstreamExists() {
        mockContext(context -> {
            GeyserSession session = Mockito.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            assertEquals(ProtocolState.HANDSHAKE, network.javaState().inbound());
            assertEquals(ProtocolState.HANDSHAKE, network.javaState().outbound());

            RawPacketChannelImpl channel = new RawPacketChannelImpl(id("java"), true, ProtocolState.HANDSHAKE, 0, Bytes.class);
            assertThrows(NetworkDispatchException.class, () -> network.send(channel, new Bytes(new byte[0]), MessageDirection.SERVERBOUND));

            // Packets for Geyser itself still work, and pass the raw channel by
            assertTrue(register(network, channel, Bytes::new).isEmpty());
            ClientboundKeepAlivePacket packet = new ClientboundKeepAlivePacket(1L);
            assertSame(packet, network.handleJavaPacket(packet, MessageDirection.CLIENTBOUND));
        });
    }

    @Test
    void rawJavaSendThatIsNoPacketThrowsToTheSender() {
        mockContext(context -> {
            MinecraftProtocol protocol = new MinecraftProtocol("test");
            protocol.setInboundState(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME);
            protocol.setOutboundState(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME);
            GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
            Mockito.when(session.getDownstream().getSession().getPacketProtocol()).thenReturn(protocol);
            GeyserNetwork network = new GeyserNetwork(session);

            for (MessageDirection direction : MessageDirection.values()) {
                RawPacketChannelImpl unknownId = new RawPacketChannelImpl(id("java"), true, ProtocolState.GAME, 9999, Bytes.class);
                NetworkDispatchException exception = assertThrows(NetworkDispatchException.class, () -> network.send(unknownId, new Bytes(new byte[0]), direction));
                assertEquals("geyser_test", exception.source());
                assertInstanceOf(IllegalArgumentException.class, exception.getCause());
            }

            int health = protocol.getInboundPacketRegistry().getClientboundId(ClientboundSetHealthPacket.class);
            RawPacketChannelImpl tooShort = new RawPacketChannelImpl(id("java"), true, ProtocolState.GAME, health, Bytes.class);
            assertThrows(NetworkDispatchException.class, () -> network.send(tooShort, new Bytes(new byte[1]), MessageDirection.CLIENTBOUND));
        });
    }

    private static GeyserSession bedrockSession() {
        GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(session.getUpstream().getSession().getCodec()).thenReturn(CODEC);
        Mockito.when(session.getUpstream().getCodecHelper()).thenReturn(CODEC.createHelper());
        return session;
    }

    @SuppressWarnings("unchecked")
    private static byte[] serialize(GeyserSession session, BedrockPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        CODEC.tryEncode(session.getUpstream().getCodecHelper(), buffer, packet);
        return ByteBufUtil.getBytes(buffer);
    }

    private static BedrockPacket sendClientbound(GeyserNetwork network, GeyserSession session, RawPacketChannelImpl channel, Message.Packet message) {
        Mockito.clearInvocations(session);
        network.send(channel, message, MessageDirection.CLIENTBOUND);
        ArgumentCaptor<BedrockPacket> sent = ArgumentCaptor.forClass(BedrockPacket.class);
        Mockito.verify(session).sendUpstreamPacket(sent.capture());
        return sent.getValue();
    }

    private static void assertUnknown(int id, byte[] payload, BedrockPacket packet) {
        UnknownPacket unknown = assertInstanceOf(UnknownPacket.class, packet);
        assertEquals(id, unknown.getPacketId());
        assertArrayEquals(payload, ByteBufUtil.getBytes(unknown.getPayload()));
    }

    private static RawPacketChannelImpl rawChannel(int packetId) {
        return new RawPacketChannelImpl(id("raw"), false, null, packetId, Bytes.class);
    }

    private static IdentifierImpl id(String name) {
        return new IdentifierImpl(Key.key("geyser_test", name));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <M> List<M> register(GeyserNetwork network, RawPacketChannelImpl channel, Function<MessageBuffer, Object> factory) {
        List<M> received = new ArrayList<>();
        new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, (MessageFactory) buffer -> (Message) factory.apply(buffer), registration))
                .bidirectional((message, direction) -> {
                    received.add((M) message);
                    return MessageHandler.State.UNHANDLED;
                })
                .register();
        return received;
    }

    // The whole packet body, as an extension forwarding unknown packets would keep it
    private static final class Bytes implements Message.Packet {
        private final byte[] data;

        Bytes(MessageBuffer buffer) {
            this(buffer.serialize());
        }

        Bytes(byte[] data) {
            this.data = data;
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            for (byte b : this.data) {
                buffer.write(DataType.BYTE, b);
            }
        }
    }

    private static final class Motion implements Message.Packet {
        private final long runtimeEntityId;
        private final float x;
        private final float y;
        private final float z;
        private final long tick;

        Motion(MessageBuffer buffer) {
            this.runtimeEntityId = buffer.read(DataType.UNSIGNED_VAR_LONG);
            this.x = buffer.read(DataType.FLOAT);
            this.y = buffer.read(DataType.FLOAT);
            this.z = buffer.read(DataType.FLOAT);
            this.tick = buffer.read(DataType.UNSIGNED_VAR_LONG);
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.UNSIGNED_VAR_LONG, this.runtimeEntityId);
            buffer.write(DataType.FLOAT, this.x);
            buffer.write(DataType.FLOAT, this.y);
            buffer.write(DataType.FLOAT, this.z);
            buffer.write(DataType.UNSIGNED_VAR_LONG, this.tick);
        }
    }
}
