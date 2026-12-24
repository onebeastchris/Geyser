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
import org.cloudburstmc.protocol.bedrock.packet.TransferPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDisconnectEvent;
import org.geysermc.geyser.api.network.AuthType;
import org.geysermc.geyser.api.network.Network;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.geyser.network.channel.TestMessages.Note;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.ServerboundChatCommandPacket;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.geysermc.geyser.api.network.MessageDirection.CLIENTBOUND;
import static org.geysermc.geyser.api.network.MessageDirection.SERVERBOUND;
import static org.geysermc.geyser.network.bedrock.FakeConnection.classOf;
import static org.geysermc.geyser.network.bedrock.FakeConnection.extension;
import static org.geysermc.geyser.network.channel.TestConnection.joined;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PluginMessageTest {
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final List<Thread> threads = new CopyOnWriteArrayList<>();

    @Test
    void messagesFromTheServerReachTheirChannel() {
        try (FakeConnection connection = joined(event -> {
            event.define(chat(), Note::new).clientbound(this::see).register();
            event.define(NetworkChannel.of("test", "other", Note.class), Note::new).clientbound(message -> see(new Note("wrong"))).register();
        })) {
            connection.serverSends(payload("test:chat", "hello"));
            connection.serverSends(payload("test:unregistered", "hello"));
            connection.settle();

            assertEquals(List.of("hello"), seen);
            assertTrue(connection.session().getTickEventLoop().inEventLoop(threads.getFirst()));
            assertEquals(List.of(), connection.log.messages);
        }
    }

    @Test
    void changesReachHandlersWithOtherTypes() {
        try (FakeConnection connection = joined(event -> {
            event.define(chat(), Note::new).bidirectional((message, direction) -> {
                message.text += "!";
                return MessageHandler.State.MODIFIED;
            }).register();
            event.define(chat(), Note::new).bidirectional((message, direction) -> see(message)).register();
            event.define(NetworkChannel.of("test", "chat", OtherNote.class), OtherNote::new).bidirectional((message, direction) -> see(message.note)).register();
        })) {
            connection.serverSends(payload("test:chat", "hello"));
            connection.settle();
            assertEquals(List.of("hello!", "hello!"), seen);
        }
    }

    @Test
    void changesThatCantBeEncodedDontReachOtherHandlers() {
        try (FakeConnection connection = joined(event -> {
            event.define(chat(), Note::new).clientbound(message -> {
                message.text = null;
                return MessageHandler.State.MODIFIED;
            }).register();
            event.define(chat(), Note::new).clientbound(this::see).register();
        })) {
            connection.serverSends(payload("test:chat", "hello"));
            connection.settle();
            assertEquals(List.of("hello"), seen);
            assertEquals(1, connection.log.errors.size());
        }
    }

    @Test
    void floodgateChannelsStayWithGeyser() {
        try (FakeConnection connection = joined(event -> {
            event.define(NetworkChannel.of("floodgate", "transfer", Note.class), Note::new).clientbound(this::see).register();
            event.define(chat(), Note::new).clientbound(this::see).register();
        })) {
            Mockito.when(connection.session().getGeyser().config().java().authType()).thenReturn(AuthType.FLOODGATE);
            connection.serverSends(payload("floodgate:transfer", "for Geyser"));
            connection.serverSends(payload("test:chat", "for the extension"));
            connection.settle();
            assertEquals(List.of("for the extension"), seen);
            assertEquals(1, connection.clientReceived(TransferPacket.class).size());
        }
    }

    @Test
    void messagesAreSentAsCustomPayload() {
        try (FakeConnection connection = joined(event -> event.define(chat(), Note::new).register())) {
            connection.session().network().send(chat(), new Note("hello"), SERVERBOUND);
            connection.settle();

            ServerboundCustomPayloadPacket sent = connection.serverReceived(ServerboundCustomPayloadPacket.class).getFirst();
            assertEquals("test:chat", sent.getChannel().asString());
            assertArrayEquals(payload("test:chat", "hello").getData(), sent.getData());
        }
    }

    @Test
    void sentMessagesPassTheHandlersAfterTheSender() {
        try (FakeConnection connection = joined(event -> {
            for (String extension : List.of("a", "b")) {
                MessageHandler.Sided<Note> handler = message -> {
                    seen.add(extension + " " + message.text);
                    threads.add(Thread.currentThread());
                    return message.text.equals("stop") ? MessageHandler.State.HANDLED : null;
                };
                event.define(NetworkChannel.of(extension("a"), "chat", Note.class), Note::new).serverbound(classOf(extension, MessageHandler.Sided.class, handler)).register();
            }
            event.define(PacketChannel.java(extension("b"), ServerboundCustomPayloadPacket.class)).serverbound(message -> see(new Note("packet"))).register();
        })) {
            NetworkChannel channel = NetworkChannel.of(extension("a"), "chat", Note.class);
            connection.session().network().send(channel, new Note("hello"), SERVERBOUND);
            connection.session().network().send(channel, new Note("stop"), SERVERBOUND);
            connection.settle();

            assertEquals(List.of("b hello", "b stop"), seen.stream().filter(call -> call.startsWith("b")).toList());
            assertTrue(seen.contains("packet"));
            assertEquals(3, seen.size());
            assertTrue(connection.javaThread().inEventLoop(threads.getFirst()));
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    @Test
    void messagesAndPacketsArriveInTheOrderTheyWereSent() throws Exception {
        try (FakeConnection connection = joined(event -> event.define(chat(), Note::new).register())) {
            for (EventLoop thread : List.of(connection.javaThread(), connection.bedrockThread())) {
                connection.serverReceived.clear();
                CountDownLatch sent = new CountDownLatch(1);
                connection.session().getTickEventLoop().submit(() -> sent.await(10, TimeUnit.SECONDS)); // Busy
                thread.submit(() -> {
                    connection.session().network().send(chat(), new Note("first"), SERVERBOUND);
                    connection.session().network().sendPacket(extension("a"), new ServerboundChatCommandPacket("second"), SERVERBOUND);
                }).sync();
                sent.countDown();
                connection.settle();
                assertEquals(List.of(ServerboundCustomPayloadPacket.class, ServerboundChatCommandPacket.class), connection.serverReceived.stream().map(Object::getClass).toList());
            }
        }
    }

    @Test
    void messagesCanBeSentWhenThePlayerLeaves() throws Exception {
        try (FakeConnection connection = joined(event -> event.define(chat(), Note::new).register())) {
            CountDownLatch left = new CountDownLatch(1);
            connection.session().getGeyser().eventBus().subscribe(extension("a"), SessionDisconnectEvent.class, event -> {
                event.connection().network().send(chat(), new Note("bye"), SERVERBOUND);
                left.countDown();
            });
            connection.bedrockSession().getPeer().getChannel().close();
            assertTrue(left.await(10, TimeUnit.SECONDS));
            connection.settle();
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    @Test
    void sentMessagesBelongToTheExtensionOfTheirCode() {
        NetworkChannel shared = NetworkChannel.of("plugin", "chat", Message.Simple.class);
        MessageFactory<MessageBuffer, Message.Simple> factory = Note::new;
        try (FakeConnection connection = joined(event -> {
            for (String extension : List.of("a", "b")) {
                MessageHandler.Sided<Message.Simple> handler = message -> see(new Note(extension));
                event.define(shared, factory).serverbound(classOf(extension, MessageHandler.Sided.class, handler)).register();
            }
        })) {
            Message.Simple messageOfB = classOf("b", Message.Simple.class, new Note("hello"));
            connection.session().network().send(shared, messageOfB, SERVERBOUND);
            connection.settle();
            assertEquals(List.of(), seen); // a's handler comes before b's
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    @Test
    void sentMessagesCanHaveAClassOfAnotherExtension() {
        NetworkChannel plugin = NetworkChannel.of("plugin", "chat", Message.Simple.class);
        MessageFactory<MessageBuffer, Message.Simple> factory = Note::new;
        try (FakeConnection connection = joined(event -> {
            MessageHandler.Sided<Message.Simple> handler = message -> see(new Note("b"));
            event.define(plugin, factory).serverbound(classOf("b", MessageHandler.Sided.class, handler)).register();
        })) {
            Message.Simple message = classOf("library", Message.Simple.class, new Note("hello"));
            connection.session().network().send(plugin, message, SERVERBOUND);
            connection.settle();
            assertEquals(List.of(), seen);
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    @Test
    void sentMessagesSkipThePacketHandlersOfTheSender() {
        try (FakeConnection connection = joined(event -> {
            event.define(NetworkChannel.of(extension("a"), "chat", Note.class), Note::new).register();
            event.define(PacketChannel.java(extension("a"), ServerboundCustomPayloadPacket.class)).serverbound(message -> see(new Note("packet"))).register();
        })) {
            connection.session().network().send(NetworkChannel.of(extension("a"), "chat", Note.class), new Note("hello"), SERVERBOUND);
            connection.settle();
            assertEquals(List.of(), seen);
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    /** Geyser only turns custom payloads of the server into plugin messages. */
    @Test
    void customPayloadsToTheServerArentPluginMessages() {
        try (FakeConnection connection = joined(event -> event.define(chat(), Note::new).serverbound(this::see).register())) {
            ServerboundCustomPayloadPacket packet = new ServerboundCustomPayloadPacket(MinecraftKey.key("test:chat"), new byte[] {2, 'h', 'i'});
            connection.session().sendDownstreamPacket(packet);
            connection.session().network().sendPacket(extension("b"), packet, SERVERBOUND);
            connection.settle();
            assertEquals(List.of(), seen);
            assertEquals(List.of(packet, packet), connection.serverReceived(ServerboundCustomPayloadPacket.class));
        }
    }

    @Test
    void messagesFromTheServerCanBeSentOn() {
        try (FakeConnection connection = joined(event -> {
            event.define(chat(), Note::new).clientbound(classOf("a", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) message -> {
                see(message);
                event.connection().network().sendPacket(extension("a"), payload("test:chat", message.text + "!"), CLIENTBOUND);
                return MessageHandler.State.HANDLED;
            })).register();
            event.define(chat(), Note::new).clientbound(classOf("b", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) this::see)).register();
        })) {
            connection.serverSends(payload("test:chat", "hello"));
            connection.settle();
            assertEquals(List.of("hello", "hello!"), seen);
        }
    }

    /** One extension holds back the message and the other one its packet, and each of them sends it again. */
    @Test
    void resendingAMessageAndItsPacketEnds() {
        NetworkChannel channelOfA = NetworkChannel.of(extension("a"), "chat", Note.class);
        NetworkChannel channelOfB = NetworkChannel.of("a", "chat", Note.class);
        try (FakeConnection connection = joined(event -> {
            Network network = event.connection().network();
            event.define(channelOfB, Note::new).clientbound(classOf("b", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) message ->
                resend("b", () -> network.sendPacket(extension("b"), payload("a:chat", "hello"), CLIENTBOUND))
            )).serverbound(classOf("b", MessageHandler.Sided.class, (MessageHandler.Sided<Note>) message ->
                resend("b", () -> network.send(channelOfB, message, SERVERBOUND))
            )).register();
            event.define(PacketChannel.java(extension("a"), ClientboundCustomPayloadPacket.class)).clientbound(message ->
                resend("a", () -> network.sendPacket(extension("a"), message.packet(), CLIENTBOUND))).register();
            event.define(PacketChannel.java(extension("a"), ServerboundCustomPayloadPacket.class)).serverbound(message ->
                resend("a", () -> network.send(channelOfA, new Note("hello"), SERVERBOUND))).register();
        })) {
            connection.serverSends(payload("a:chat", "hello"));
            connection.settle();
            assertEquals(List.of("a", "b"), seen);

            seen.clear();
            connection.session().network().send(channelOfB, new Note("hello"), SERVERBOUND);
            connection.settle();
            assertEquals(List.of("a"), seen);
            assertEquals(1, connection.serverReceived(ServerboundCustomPayloadPacket.class).size());
        }
    }

    private MessageHandler.State resend(String extension, Runnable send) {
        seen.add(extension);
        if (seen.size() < 10) { // Would go on forever otherwise
            send.run();
        }
        return MessageHandler.State.HANDLED;
    }

    @Test
    void misuseIsRefused() {
        try (FakeConnection connection = joined(event -> event.define(chat(), Note::new).register())) {
            Network network = connection.session().network();
            assertThrows(IllegalArgumentException.class, () -> network.send(chat(), new Note("hello"), CLIENTBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.send(chat(), new OtherNote(new Note("hello")), SERVERBOUND));
            assertThrows(IllegalArgumentException.class, () -> network.send(NetworkChannel.of("test", "unregistered", Note.class), new Note("hello"), SERVERBOUND));

            RuntimeException failure = new RuntimeException("can't write this");
            Note broken = new Note("hello") {
                @Override
                public void encode(MessageBuffer buffer) {
                    throw failure;
                }
            };
            assertSame(failure, assertThrows(NetworkDispatchException.class, () -> network.send(chat(), broken, SERVERBOUND)).getCause());
        }
    }

    @Test
    void channelsAreAnnouncedToTheServer() {
        try (FakeConnection connection = joined(event -> {
            event.define(PacketChannel.java(extension("a"), ServerboundCustomPayloadPacket.class)).serverbound(message -> null).register();
            event.define(chat(), Note::new).register();
            event.define(chat(), Note::new).register();
            event.define(NetworkChannel.of("test", "other", Note.class), Note::new).register();
        })) {
            // Called when the player enters the world, which needs more registries than the fake connection has
            connection.session().network().announcePluginChannels();
            connection.settle();

            ServerboundCustomPayloadPacket register = connection.serverReceived(ServerboundCustomPayloadPacket.class).getFirst();
            assertEquals(MinecraftKey.key("register"), register.getChannel());
            assertEquals("test:chat\0test:other", new String(register.getData(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void nothingIsAnnouncedWithoutPluginChannels() {
        try (FakeConnection connection = joined(event ->
            event.define(PacketChannel.java(extension("a"), ServerboundCustomPayloadPacket.class)).serverbound(message -> null).register()
        )) {
            connection.session().network().announcePluginChannels();
            connection.settle();
            assertEquals(List.of(), connection.serverReceived(ServerboundCustomPayloadPacket.class));
        }
    }

    private static NetworkChannel chat() {
        return NetworkChannel.of("test", "chat", Note.class);
    }

    private static ClientboundCustomPayloadPacket payload(String channel, String text) {
        MessageBuffer buffer = ByteBufCodec.BIG_ENDIAN.createBuffer();
        new Note(text).encode(buffer);
        return new ClientboundCustomPayloadPacket(MinecraftKey.key(channel), buffer.serialize());
    }

    private MessageHandler.State see(Note note) {
        seen.add(note.text);
        threads.add(Thread.currentThread());
        return null;
    }

    private record OtherNote(Note note) implements Message.Simple {
        private OtherNote(MessageBuffer buffer) {
            this(new Note(buffer));
        }

        @Override
        public void encode(MessageBuffer buffer) {
            note.encode(buffer);
        }
    }
}
