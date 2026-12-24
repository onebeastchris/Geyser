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

import io.netty.channel.ChannelDuplexHandler;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.codec.compat.BedrockCompat;
import org.cloudburstmc.protocol.bedrock.data.auth.AuthType;
import org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload;
import org.cloudburstmc.protocol.bedrock.netty.codec.batch.BedrockBatchDecoder;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.EmoteListPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.SubClientLoginPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests which packets Geyser rejects or leaves empty, and how extensions change that. */
class ClientPacketDecoderTest {
    private static final Extension A = extension("a");

    private final List<Object> seen = new CopyOnWriteArrayList<>();

    /** Until the client has told its version, Geyser only knows the few packets for that. */
    @Test
    void theFirstPacketOfAClientIsRead() throws Exception {
        try (FakeConnection connection = new FakeConnection().connect()) {
            BedrockPeer peer = connection.bedrockSession().getPeer();
            peer.getChannel().pipeline().addFirst(BedrockBatchDecoder.NAME, new ChannelDuplexHandler()); // Compression is added before it
            peer.getChannel().eventLoop().submit(() -> peer.setCodec(BedrockCompat.CODEC)).sync();
            RequestNetworkSettingsPacket request = new RequestNetworkSettingsPacket();
            request.setProtocolVersion(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);
            connection.clientSends(request);
            connection.settle();
            assertFalse(connection.kicked());
            assertEquals(GameProtocol.DEFAULT_BEDROCK_PROTOCOL, peer.getCodec().getProtocolVersion());
        }
    }

    @Test
    void rejectedPacketsKickWithoutAnExactHandler() {
        List<Consumer<SessionDefineNetworkChannelsEvent>> listeners = List.of(
            event -> {},
            event -> event.define(PacketChannel.bedrock(A, BedrockPacket.class)).serverbound(message -> see(message.packet())).register(),
            event -> event.define(PacketChannel.bedrock(A, ScriptMessagePacket.class)).clientbound(message -> see(message.packet())).register()
        );
        for (Consumer<SessionDefineNetworkChannelsEvent> listener : listeners) {
            try (FakeConnection connection = connect(listener)) {
                connection.clientSends(script());
                connection.settle();
                assertTrue(connection.kicked());
                assertTrue(connection.log.messages.contains("Illegal packet from Player"), connection.log.messages.toString());
                assertFalse(seen.stream().anyMatch(ScriptMessagePacket.class::isInstance));
            }
        }
    }

    @Test
    void rejectedPacketsReachExactHandlersInFull() {
        try (FakeConnection connection = connect(event -> {
            event.define(PacketChannel.bedrock(A, ScriptMessagePacket.class)).serverbound(message -> see(message.packet())).register();
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).serverbound(message -> see(message.packet())).register();
        })) {
            connection.clientSends(script());
            connection.settle();
            assertFalse(connection.kicked());
            assertEquals(List.of(script(), script()), seen);
        }
    }

    @Test
    void rejectedPacketsReachRawHandlersInFull() {
        try (FakeConnection connection = connect(event ->
            event.define(RawPacketChannel.bedrock(A, FakeConnection.id(ScriptMessagePacket.class), Raw.class), Raw::new).bidirectional((message, direction) -> see(message.bytes)).register()
        )) {
            connection.clientSends(script());
            connection.settle();
            assertFalse(connection.kicked());
            assertArrayEquals(FakeConnection.encode(script()), (byte[]) seen.getFirst());
        }
    }

    @Test
    void handlersDontCountBeforeTheLogin() {
        try (FakeConnection connection = new FakeConnection().onDefine(A, State.CREATED, event ->
            event.define(PacketChannel.bedrock(A, ScriptMessagePacket.class)).serverbound(message -> see(message.packet())).register()
        ).connect()) {
            connection.clientSends(script());
            connection.settle();
            assertTrue(connection.kicked());
            assertEquals(List.of(), seen);
        }
    }

    @Test
    void packetsGeyserDoesntReadAreFullForExactHandlersOnly() {
        EmoteListPacket emotes = new EmoteListPacket();
        emotes.setRuntimeEntityId(1);
        emotes.getPieceIds().add(new UUID(1, 2));
        AtomicReference<SessionDefineNetworkChannelsEvent> lateEvent = new AtomicReference<>();
        try (FakeConnection connection = connect(event -> {
            lateEvent.set(event);
            event.define(PacketChannel.bedrock(A, BedrockPacket.class)).serverbound(message -> see(message.packet())).register();
        })) {
            connection.clientSends(emotes);
            connection.settle();
            assertEquals(List.of(new EmoteListPacket()), seen);

            seen.clear();
            lateEvent.get().define(PacketChannel.bedrock(A, EmoteListPacket.class)).serverbound(message -> null).register();
            connection.clientSends(emotes);
            connection.settle();
            assertEquals(List.of(emotes), seen);
        }
    }

    @Test
    void packetsOnlyServersSendAreAlwaysRejected() {
        try (FakeConnection connection = connect(event ->
            event.define(PacketChannel.bedrock(A, SetTimePacket.class)).serverbound(message -> see(message.packet())).register()
        )) {
            connection.clientSends(new SetTimePacket());
            connection.settle();
            assertTrue(connection.kicked());
            assertEquals(List.of(), seen);
        }
    }

    @Test
    void noSessionOpensForSubClients() {
        SubClientLoginPacket login = new SubClientLoginPacket();
        login.setAuthPayload(new CertificateChainPayload(List.of("chain"), AuthType.SELF_SIGNED));
        login.setClientJwt("jwt");
        int secondClient = 1 << 12; // As the target, in the header of the packet
        for (boolean handled : new boolean[] {false, true}) {
            try (FakeConnection connection = connect(event -> {
                if (handled) {
                    event.define(PacketChannel.bedrock(A, SubClientLoginPacket.class)).serverbound(message -> see(message.packet())).register();
                }
            })) {
                GeyserSession session = connection.session();
                connection.clientSends(FakeConnection.id(SubClientLoginPacket.class) | secondClient, FakeConnection.encode(login));
                connection.settle();
                assertSame(session, connection.session());
                assertEquals(!handled, connection.kicked());

                assertEquals(List.of(), seen);

                if (handled) {
                    // From the first client, it is a packet like any other
                    connection.clientSends(login);
                    connection.settle();
                    assertEquals(1, seen.size());
                }
            }
        }
    }

    private static ScriptMessagePacket script() {
        ScriptMessagePacket script = new ScriptMessagePacket();
        script.setChannel("channel");
        script.setMessage("message");
        return script;
    }

    private static FakeConnection connect(Consumer<SessionDefineNetworkChannelsEvent> listener) {
        return new FakeConnection().onDefine(A, State.LOGGED_IN, listener).translate(ScriptMessagePacket.class, EmoteListPacket.class).connect().join();
    }

    private MessageHandler.State see(Object message) {
        seen.add(message);
        return null;
    }

    private record Raw(byte[] bytes) implements Message.Packet {
        private Raw(MessageBuffer buffer) {
            this(buffer.serialize());
        }

        @Override
        public void encode(MessageBuffer buffer) {
        }
    }
}
