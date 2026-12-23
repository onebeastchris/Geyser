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

package org.geysermc.geyser.network.bedrock;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec_v3;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.cloudburstmc.protocol.common.util.VarInts;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.configuration.GeyserConfig;
import org.geysermc.geyser.event.GeyserEventBus;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.GeyserNetwork;
import org.geysermc.geyser.network.PacketChannelImpl;
import org.geysermc.geyser.network.RawPacketChannelImpl;
import org.geysermc.geyser.network.message.BedrockPacketMessage;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.Translator;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Sends packets as the client does, through the packet codec, the peer and the handler that kicks on exceptions.
 */
@SuppressWarnings("deprecation")
class ClientPacketDecodingTest {
    private static final BedrockCodec CODEC = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);

    private static final List<Class<? extends BedrockPacket>> UNUSED = List.of(
            LabTablePacket.class, CodeBuilderSourcePacket.class, CreatePhotoPacket.class, NpcRequestPacket.class,
            PhotoInfoRequestPacket.class, CraftingEventPacket.class, ClientCacheBlobStatusPacket.class, SubClientLoginPacket.class,
            SubChunkRequestPacket.class, GameTestRequestPacket.class, DebugInfoPacket.class, EditorNetworkPacket.class, ScriptMessagePacket.class);
    private static final List<Class<? extends BedrockPacket>> SERVER_AUTHORITATIVE = List.of(MovePlayerPacket.class, MoveEntityAbsolutePacket.class);
    // Rejected by the protocol library, as only servers send them
    private static final List<Class<? extends BedrockPacket>> CLIENTBOUND_ONLY = List.of(
            PhotoTransferPacket.class, ClientCheatAbilityPacket.class, InventoryContentPacket.class, InventorySlotPacket.class);

    @Test
    void rejectedPacketsKickWithoutAHandlerForExactlyThem() {
        mockContext(context -> {
            for (boolean loggedIn : new boolean[] {true, false}) {
                for (int subClient = 0; subClient <= 1; subClient++) {
                    for (Class<? extends BedrockPacket> type : UNUSED) {
                        assertKicked(loggedIn, subClient, type, "Client tried to send unused packet " + type.getSimpleName() + "!");
                    }
                    for (Class<? extends BedrockPacket> type : SERVER_AUTHORITATIVE) {
                        assertKicked(loggedIn, subClient, type, "Client cannot send " + type.getSimpleName() + " in server-auth movement environment!");
                    }
                }
            }
        });
    }

    private static void assertKicked(boolean loggedIn, int subClient, Class<? extends BedrockPacket> type, String reason) {
        Client client = new Client(loggedIn);
        // None of these ask for the packet from the client
        List<Object> seen = new ArrayList<>();
        client.serverbound(typed(BedrockPacket.class), seen);
        client.serverbound(raw(TextPacket.class), seen);
        client.define(typed(type), builder -> builder.clientbound(message -> MessageHandler.State.UNHANDLED).register());

        client.send(subClient, type, new byte[] {1});

        assertInstanceOf(IllegalPacketException.class, client.error, type.getSimpleName());
        assertEquals(reason, client.error.getMessage());
        Mockito.verify(client.session).disconnect("Invalid packet received!");
        Mockito.verify(client.session).forciblyCloseUpstream();
        assertEquals(List.of(), seen);
        assertEquals(List.of(0), client.subClients, "no session may open for the packet");
    }

    @Test
    void clientboundOnlyPacketsKickEvenWithAHandler() {
        mockContext(context -> {
            for (Class<? extends BedrockPacket> type : CLIENTBOUND_ONLY) {
                Client client = new Client(true);
                List<Object> seen = new ArrayList<>();
                client.serverbound(typed(type), seen);
                client.send(0, type, new byte[] {1});

                assertInstanceOf(IllegalArgumentException.class, client.error);
                Mockito.verify(client.session).disconnect("An internal error occurred!");
                Mockito.verify(client.session).forciblyCloseUpstream();
                assertEquals(List.of(), seen);
            }
        });
    }

    @Test
    void handlersGetTheirPacketInFull() {
        mockContext(context -> {
            for (BedrockPacket packet : List.of(scriptMessage(), movePlayer(), emoteList())) {
                Client client = new Client(true);
                byte[] payload = client.encode(packet);
                List<Object> seen = new ArrayList<>();
                client.serverbound(typed(packet.getClass()), seen);
                client.send(0, packet.getClass(), payload);
                assertEquals(List.of(packet), seen);
                client.assertUntouched();

                client = new Client(true);
                List<Object> bytes = new ArrayList<>();
                client.serverbound(raw(packet.getClass()), bytes);
                client.send(0, packet.getClass(), payload);
                assertArrayEquals(payload, (byte[]) bytes.getFirst());
                client.assertUntouched();
            }
        });
    }

    @Test
    void ignoredPacketsStayEmptyWithoutAHandlerForExactlyThem() {
        mockContext(context -> {
            Client client = new Client(true);
            List<Object> seen = new ArrayList<>();
            client.serverbound(typed(BedrockPacket.class), seen);
            client.send(0, EmoteListPacket.class, client.encode(emoteList()));
            assertEquals(List.of(new EmoteListPacket()), seen);
            client.assertUntouched();
        });
    }

    @Test
    void malformedPacketWithAHandlerKicks() {
        mockContext(context -> {
            Client client = new Client(true);
            List<Object> seen = new ArrayList<>();
            client.serverbound(typed(ScriptMessagePacket.class), seen);
            client.send(0, ScriptMessagePacket.class, new byte[] {100, 1});

            assertEquals(List.of(), seen);
            Mockito.verify(client.session).disconnect("An internal error occurred!");
            Mockito.verify(client.session).forciblyCloseUpstream();
        });
    }

    @Test
    void handlersDoNotApplyBeforeLogin() {
        mockContext(context -> {
            Client client = new Client(false);
            List<Object> seen = new ArrayList<>();
            client.serverbound(typed(ScriptMessagePacket.class), seen);
            client.send(0, ScriptMessagePacket.class, client.encode(scriptMessage()));

            assertEquals(List.of(), seen);
            Mockito.verify(client.session).disconnect("Invalid packet received!");
            Mockito.verify(client.session).forciblyCloseUpstream();
        });
    }

    @Test
    void geyserDoesNotTranslateRejectedPackets() throws Exception {
        ClassLoader loader = Translator.class.getClassLoader();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(loader.getResourceAsStream(Translator.class.getName())))) {
            for (String name : reader.lines().toList()) {
                Class<?> packet = Class.forName(name, false, loader).getAnnotation(Translator.class).packet();
                assertFalse(UNUSED.contains(packet) || SERVER_AUTHORITATIVE.contains(packet), name + " would run for a packet that only an extension asked for");
            }
        }
    }

    private static ScriptMessagePacket scriptMessage() {
        ScriptMessagePacket packet = new ScriptMessagePacket();
        packet.setChannel("test:channel");
        packet.setMessage("hello");
        return packet;
    }

    private static MovePlayerPacket movePlayer() {
        MovePlayerPacket packet = new MovePlayerPacket();
        packet.setRuntimeEntityId(1);
        packet.setPosition(Vector3f.from(1, 2, 3));
        packet.setRotation(Vector3f.from(4, 5, 6));
        packet.setMode(MovePlayerPacket.Mode.NORMAL);
        packet.setTick(7);
        return packet;
    }

    private static EmoteListPacket emoteList() {
        EmoteListPacket packet = new EmoteListPacket();
        packet.setRuntimeEntityId(1);
        packet.getPieceIds().add(new UUID(2, 3));
        return packet;
    }

    private static PacketChannelImpl typed(Class<? extends BedrockPacket> type) {
        return new PacketChannelImpl(new IdentifierImpl(Key.key("x", "typed")), false, type);
    }

    private static PacketChannelImpl raw(Class<? extends BedrockPacket> type) {
        return new RawPacketChannelImpl(new IdentifierImpl(Key.key("x", "raw")), false, null, CODEC.getPacketDefinition(type).getId(), Message.Packet.class);
    }

    private static final class Client {
        private final GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
        private final GeyserNetwork network = new GeyserNetwork(session);
        private final EmbeddedChannel channel = new EmbeddedChannel();
        private final List<Integer> subClients = new ArrayList<>();
        private Throwable error;

        Client(boolean loggedIn) {
            GeyserImpl geyser = GeyserImpl.getInstance();
            GeyserConfig.AdvancedConfig advanced = geyser.config().advanced();
            GeyserConfig.AdvancedBedrockConfig bedrock = Mockito.mock(GeyserConfig.AdvancedBedrockConfig.class);
            Mockito.when(advanced.bedrock()).thenReturn(bedrock);

            channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
            GeyserBedrockPeer peer = new GeyserBedrockPeer(channel, (bedrockPeer, subClient) -> {
                subClients.add(subClient);
                BedrockServerSession bedrockSession = new BedrockServerSession(bedrockPeer, subClient);
                bedrockSession.setPacketHandler(loggedIn ? new UpstreamPacketHandler(geyser, session) : new LoginPacketHandler(geyser, session));
                Mockito.when(session.getUpstream().getSession()).thenReturn(bedrockSession);
                return bedrockSession;
            });
            InvalidPacketHandler errors = new InvalidPacketHandler();
            errors.setSession(session);
            channel.pipeline().addLast(new BedrockPacketCodec_v3(), peer, new ChannelInboundHandlerAdapter() {
                @Override
                public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
                    error = cause;
                    while (error.getCause() != null) {
                        error = error.getCause();
                    }
                    ctx.fireExceptionCaught(cause);
                }
            }, errors);
            peer.setCodec(CODEC);

            Mockito.when(session.getNetwork()).thenReturn(network);
            Mockito.when(session.getUpstream().getCodecHelper()).thenReturn(peer.getCodecHelper());
            channel.pipeline().fireChannelActive();
        }

        byte[] encode(BedrockPacket packet) {
            ByteBuf buffer = Unpooled.buffer();
            CODEC.tryEncode(CODEC.createHelper(), buffer, packet);
            byte[] payload = new byte[buffer.readableBytes()];
            buffer.readBytes(payload);
            return payload;
        }

        void send(int subClient, Class<? extends BedrockPacket> type, byte[] payload) {
            ByteBuf buffer = Unpooled.buffer();
            VarInts.writeUnsignedInt(buffer, CODEC.getPacketDefinition(type).getId() | subClient << 12);
            buffer.writeBytes(payload);
            channel.writeInbound(buffer);
        }

        void serverbound(PacketChannelImpl packetChannel, List<Object> seen) {
            this.define(packetChannel, builder -> builder.serverbound(message -> {
                seen.add((Object) message instanceof BedrockPacketMessage<?> typed ? typed.packet() : ((Bytes) (Object) message).data());
                return MessageHandler.State.UNHANDLED;
            }).register());
        }

        void define(PacketChannelImpl packetChannel, Function<SessionDefineNetworkChannelsEvent.Builder.Initial<Message<MessageBuffer>>, ?> registration) {
            GeyserEventBus eventBus = Mockito.mock(GeyserEventBus.class);
            Mockito.when(GeyserImpl.getInstance().getEventBus()).thenReturn(eventBus);
            Mockito.when(eventBus.fire(Mockito.any())).thenAnswer(invocation -> {
                SessionDefineNetworkChannelsEvent event = invocation.getArgument(0);
                registration.apply(event.define(packetChannel, buffer -> new Bytes(buffer.serialize())));
                return null;
            });
            network.defineNetworkChannels(SessionDefineNetworkChannelsEvent.State.CREATED);
        }

        // Neither kicked by Geyser nor passed on to the Java server or the client
        void assertUntouched() {
            assertNull(error);
            assertTrue(channel.isOpen());
            Mockito.verify(session, Mockito.never()).disconnect(Mockito.anyString());
            Mockito.verify(session, Mockito.never()).sendDownstreamPacket(Mockito.any());
            Mockito.verify(session, Mockito.never()).sendUpstreamPacket(Mockito.any());
        }
    }

    private record Bytes(byte[] data) implements Message.Packet {
        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            for (byte b : data) {
                buffer.write(DataType.BYTE, b);
            }
        }
    }
}
