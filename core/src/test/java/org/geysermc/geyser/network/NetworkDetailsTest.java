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

package org.geysermc.geyser.network;

import io.netty.buffer.ByteBuf;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.protocol.bedrock.packet.*;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.*;
import org.geysermc.geyser.api.network.message.*;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.geysermc.geyser.api.network.MessageDirection.CLIENTBOUND;
import static org.geysermc.geyser.api.network.MessageDirection.SERVERBOUND;
import static org.geysermc.geyser.api.network.message.MessageHandler.State.HANDLED;
import static org.geysermc.geyser.api.network.message.MessageHandler.State.MODIFIED;
import static org.geysermc.geyser.api.network.message.MessageHandler.State.UNHANDLED;
import static org.junit.jupiter.api.Assertions.*;

/** Corner cases of handler order, sending and plugin messages. Black box: only uses the public API, {@link FakeConnection} and classes that exist without the networking API. */
@Timeout(60)
class NetworkDetailsTest {
    private final Extension a = FakeConnection.extension("a");
    private final Extension b = FakeConnection.extension("b");
    private final Extension c = FakeConnection.extension("c");
    private final List<Object> seen = Collections.synchronizedList(new ArrayList<>());
    private FakeConnection connection;

    @BeforeEach
    void setUp() {
        connection = new FakeConnection().translate(TextPacket.class, EmoteListPacket.class, ScriptMessagePacket.class, MovePlayerPacket.class,
                ClientboundKeepAlivePacket.class, ClientboundSetHealthPacket.class);
    }

    @AfterEach
    void tearDown() {
        connection.close();
    }

    /** Movement of mobs, minecarts and projectiles waits in this list for the end of the tick. */
    @Test
    void packetsQueuedForTheEndOfTheTickPassHandlers() throws Exception {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).clientbound(m -> note(m.packet().getMessage().toString(), UNHANDLED)).register());
        play();
        var tick = org.geysermc.geyser.session.GeyserSession.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        connection.session().getTickEventLoop().submit(() -> {
            connection.session().getQueuedImmediatelyPackets().add(text("moved"));
            return tick.invoke(connection.session());
        }).get();
        connection.settle();
        assertEquals(List.of("moved"), clientTexts(), "the test setup has to deliver it");
        assertEquals(List.of("moved"), seen);
    }

    @Test
    void sentPluginMessagesPassServerboundHandlersOfOthers() {
        define(a, e -> e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).register());
        define(b, e -> e.define(NetworkChannel.of("some", "channel", Note.class), Note::new)
                .serverbound(FakeConnection.classOf("b", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) m -> note(m.text(), HANDLED))).register());
        play();
        connection.session().network().send(NetworkChannel.of("some", "channel", Note.class), new Note("hi"), SERVERBOUND);
        connection.settle();
        assertEquals(List.of("hi"), seen);
        assertEquals(List.of(), connection.serverReceived(ServerboundCustomPayloadPacket.class));
    }

    @Test
    void changedPluginMessagesReachHandlersWithAnotherType() {
        define(a, e -> e.define(NetworkChannel.of("some", "channel", Editable.class), Editable::new).clientbound(m -> {
            m.text = "changed";
            return MODIFIED;
        }).register());
        define(b, e -> e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).clientbound(m -> note(m.text(), UNHANDLED)).register());
        play();
        connection.serverSends(payload("some:channel", "hi"));
        connection.settle();
        assertEquals(List.of("changed"), seen);
    }

    @Test
    void handlersAfterTheSameTargetKeepRegistrationOrder() {
        sameTarget(MessagePriority.NORMAL, MessagePriority.NORMAL);
    }

    @Test
    void handlersAfterTheSameTargetKeepPriorityOrder() {
        sameTarget(MessagePriority.FIRST, MessagePriority.LAST);
    }

    private void sameTarget(MessagePriority first, MessagePriority second) {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("target")).clientbound(m -> note("target", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.after("target")).clientbound(first, m -> note("first", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.after("target")).clientbound(second, m -> note("second", UNHANDLED)).register();
        });
        playAndSendDown();
        assertEquals(List.of("target", "first", "second"), seen);
    }

    @Test
    void sentPluginMessagesSkipTheSendersPacketHandlers() {
        define(a, e -> {
            e.define(NetworkChannel.of(a, "own", Note.class), Note::new).register();
            e.define(java(a, ServerboundCustomPayloadPacket.class)).serverbound(m -> note("own handler", UNHANDLED)).register();
        });
        play();
        connection.session().network().send(NetworkChannel.of(a, "own", Note.class), new Note("hi"), SERVERBOUND);
        connection.settle();
        assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        assertEquals(List.of(), seen);
    }

    @Test
    void failuresWhileHandlingASentServerboundPacketEndTheConnection() {
        failingTranslator();
        play();
        connection.session().network().sendPacket(a, text("x"), SERVERBOUND);
        connection.settle();
        boolean sent = connection.kicked();
        connection.close();
        setUp();
        failingTranslator();
        play();
        connection.clientSends(text("x"));
        connection.settle();
        assertEquals(connection.kicked(), sent, "sent by an extension (actual) and by the client (expected) should end alike");
    }

    private static void failingTranslator() {
        org.geysermc.geyser.registry.Registries.BEDROCK_PACKET_TRANSLATORS.register(TextPacket.class, new org.geysermc.geyser.translator.protocol.PacketTranslator<TextPacket>() {
            @Override
            public void translate(org.geysermc.geyser.session.GeyserSession session, TextPacket packet) {
                throw new StackOverflowError("not caught by the translator registry");
            }
        });
    }

    @Test
    void rejectedChangesToRawMessagesDontReachLaterHandlers() {
        MessageHandler.State[] results = {MODIFIED, UNHANDLED};
        define(a, e -> {
            for (MessageHandler.State result : results) {
                e.define(rawBedrock(a, TextPacket.class), Bytes::new).clientbound(m -> {
                    note(m.data()[0] == 99, UNHANDLED);
                    m.data()[0] = 99;
                    return result;
                }).register();
            }
        });
        playAndSendDown();
        assertEquals(List.of(false, false), seen);
        assertEquals(List.of("x"), clientTexts());
    }

    static final class Editable implements Message.Simple {
        private String text;

        Editable(MessageBuffer buffer) {
            this.text = buffer.read(DataType.STRING);
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.STRING, text);
        }
    }

    // ---- Helpers

    private void define(Extension extension, Consumer<SessionDefineNetworkChannelsEvent> listener) {
        connection.onDefine(extension, State.LOGGED_IN, listener);
    }

    /** Joins, and forgets what the login itself caused. */
    private void play() {
        connection.connect();
        connection.join();
        if (!seen.contains("done")) {
            seen.clear();
        }
        connection.translated.clear();
        connection.clientReceived.clear();
        connection.serverReceived.clear();
    }

    private void playAndSendDown() {
        play();
        connection.session().sendUpstreamPacket(text("x"));
        connection.settle();
    }

    private MessageHandler.State note(Object value, MessageHandler.State result) {
        seen.add(value);
        return result;
    }

    private static <P> PacketChannel<P> bedrock(Extension extension, Class<P> type) {
        return PacketChannel.bedrock(extension, type);
    }

    private static <P> PacketChannel<P> java(Extension extension, Class<P> type) {
        return PacketChannel.java(extension, type);
    }

    private static RawPacketChannel rawBedrock(Extension extension, Class<? extends BedrockPacket> type) {
        return RawPacketChannel.bedrock(extension, id(type), Bytes.class);
    }

    private static int id(Class<? extends BedrockPacket> type) {
        return FakeConnection.id(type);
    }

    private static int javaId(org.geysermc.mcprotocollib.network.packet.Packet packet) {
        return org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec.CODEC.getCodec(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME).getClientboundId(packet);
    }

    // With the protocol library's own serialiser, which Geyser replaces for some packets
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static byte[] fullEncode(BedrockPacket packet) {
        ByteBuf buffer = io.netty.buffer.Unpooled.buffer();
        var codec = ORIGINAL;
        ((org.cloudburstmc.protocol.bedrock.codec.BedrockPacketSerializer) codec.getPacketDefinition(packet.getClass()).getSerializer()).serialize(buffer, codec.createHelper(), packet);
        return io.netty.buffer.ByteBufUtil.getBytes(buffer);
    }

    private static final org.cloudburstmc.protocol.bedrock.codec.BedrockCodec ORIGINAL = original();

    private static org.cloudburstmc.protocol.bedrock.codec.BedrockCodec original() {
        int version = FakeConnection.CODEC.getProtocolVersion();
        try {
            return (org.cloudburstmc.protocol.bedrock.codec.BedrockCodec) Class.forName("org.cloudburstmc.protocol.bedrock.codec.v" + version + ".Bedrock_v" + version).getField("CODEC").get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static TextPacket text(String message) {
        TextPacket packet = new TextPacket();
        packet.setType(TextPacket.Type.RAW);
        packet.setSourceName("");
        packet.setXuid("");
        packet.setMessage(message);
        return packet;
    }

    private static ClientboundSetHealthPacket health(int food) {
        return new ClientboundSetHealthPacket(1, food, 1);
    }

    private static ServerboundChatCommandPacket command(String command) {
        return new ServerboundChatCommandPacket(command);
    }

    private static ScriptMessagePacket script(String message) {
        ScriptMessagePacket packet = new ScriptMessagePacket();
        packet.setChannel("test:channel");
        packet.setMessage(message);
        return packet;
    }

    private static EmoteListPacket emotes() {
        EmoteListPacket packet = new EmoteListPacket();
        packet.setRuntimeEntityId(1);
        packet.getPieceIds().add(new UUID(2, 3));
        return packet;
    }

    private static MovePlayerPacket movePlayer() {
        MovePlayerPacket packet = new MovePlayerPacket();
        packet.setRuntimeEntityId(1);
        packet.setPosition(org.cloudburstmc.math.vector.Vector3f.from(1, 2, 3));
        packet.setRotation(org.cloudburstmc.math.vector.Vector3f.from(4, 5, 6));
        packet.setMode(MovePlayerPacket.Mode.NORMAL);
        packet.setTick(7);
        return packet;
    }

    private static ClientboundCustomPayloadPacket payload(String channel, String text) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return new ClientboundCustomPayloadPacket(net.kyori.adventure.key.Key.key(channel), concat(new byte[] {(byte) bytes.length}, bytes));
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = java.util.Arrays.copyOf(first, first.length + second.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private List<String> clientTexts() {
        return connection.clientReceived(TextPacket.class).stream().map(TextPacket::getMessage).map(Object::toString).toList();
    }

    private List<String> translatedTexts() {
        return connection.translated.stream().filter(TextPacket.class::isInstance).map(p -> ((TextPacket) p).getMessage().toString()).toList();
    }

    private List<ServerboundChatCommandPacket> commands() {
        return connection.serverReceived(ServerboundChatCommandPacket.class);
    }

    static final class NamedHandler implements MessageHandler.Sided<Message.PacketWrapped<MessageBuffer, TextPacket>> {
        @Override
        public MessageHandler.State handle(Message.PacketWrapped<MessageBuffer, TextPacket> message) {
            return UNHANDLED;
        }
    }

    record Bytes(byte[] data) implements Message.Packet {
        Bytes(MessageBuffer buffer) {
            this(buffer.serialize());
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            for (byte b : data) {
                buffer.write(DataType.BYTE, b);
            }
        }
    }

    record Time(int time) implements Message.Packet {
        Time(MessageBuffer buffer) {
            this(buffer.read(DataType.VAR_INT));
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.VAR_INT, time);
        }
    }

    record Ping(long id) implements Message.Packet {
        Ping(MessageBuffer buffer) {
            this(buffer.read(DataType.LONG));
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.LONG, id);
        }
    }

    record Failing(RuntimeException exception) implements Message.Packet {
        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            throw exception;
        }
    }

    record Note(String text) implements Message.Simple {
        Note(MessageBuffer buffer) {
            this(buffer.read(DataType.STRING));
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.STRING, text);
        }
    }

    record OtherNote() implements Message.Simple {
        @Override
        public void encode(@NonNull MessageBuffer buffer) {
        }
    }
}
