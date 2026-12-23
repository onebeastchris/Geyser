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

/** Black box: only uses the public API, {@link FakeConnection} and classes that exist without the networking API. */
@Timeout(60)
class NetworkAcceptanceTest {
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

    // ---- Typed packets

    @Test
    void bedrockHandlersSeeBothDirections() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> note(d + " " + m.packet().getMessage(), UNHANDLED)).register());
        play();
        connection.clientSends(text("up"));
        connection.session().sendUpstreamPacket(text("down"));
        connection.settle();
        assertEquals(Set.of("SERVERBOUND up", "CLIENTBOUND down"), Set.copyOf(seen));
        assertEquals(List.of("up"), translatedTexts());
        assertEquals(List.of("down"), clientTexts());
    }

    @Test
    void javaHandlersSeeBothDirections() {
        define(a, e -> {
            e.define(java(a, ClientboundSetHealthPacket.class)).clientbound(m -> note(m.packet().getFood(), UNHANDLED)).register();
            e.define(java(a, ServerboundChatCommandPacket.class)).serverbound(m -> note(m.packet().getCommand(), UNHANDLED)).register();
        });
        play();
        connection.serverSends(health(1));
        connection.session().sendDownstreamPacket(command("up"));
        connection.settle();
        assertEquals(Set.of(1, "up"), Set.copyOf(seen));
        assertEquals(List.of(health(1)), connection.translated);
        assertEquals(List.of(command("up")), commands());
    }

    @Test
    void handledStopsPacketsInAllFourFlows() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> HANDLED).register();
            e.define(java(a, ClientboundSetHealthPacket.class)).clientbound(m -> HANDLED).register();
            e.define(java(a, ServerboundChatCommandPacket.class)).serverbound(m -> HANDLED).register();
        });
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).bidirectional((m, d) -> note(m, UNHANDLED)).register();
            e.define(bedrock(b, BedrockPacket.class)).bidirectional((m, d) -> m.packet() instanceof TextPacket ? note(m, UNHANDLED) : UNHANDLED).register();
        });
        play();
        connection.clientSends(text("up"));
        connection.session().sendUpstreamPacket(text("down"));
        connection.session().sendUpstreamPacketImmediately(text("down now"));
        connection.serverSends(health(1));
        connection.session().sendDownstreamPacket(command("up"));
        connection.settle();
        assertEquals(List.of(), seen);
        assertEquals(List.of(), connection.translated);
        assertEquals(List.of(), clientTexts());
        assertEquals(List.of(), commands());
    }

    @Test
    void modifiedBedrockPacketsArePassedOnBothWays() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> {
            m.packet().setMessage(m.packet().getMessage() + "!");
            return MODIFIED;
        }).register());
        play();
        connection.clientSends(text("up"));
        connection.session().sendUpstreamPacket(text("down"));
        connection.settle();
        assertEquals(List.of("up!"), translatedTexts());
        assertEquals(List.of("down!"), clientTexts());
    }

    @Test
    void replacedPacketsReachLaterHandlersAndTheOtherSide() {
        define(a, e -> {
            e.define(java(a, ClientboundSetHealthPacket.class)).clientbound(m -> m.replace(m.packet().withFood(m.packet().getFood() + 1))).register();
            e.define(java(a, ServerboundChatCommandPacket.class)).serverbound(m -> m.replace(command("new"))).register();
            e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> m.replace(text("new " + d))).register();
        });
        define(b, e -> {
            e.define(java(b, ClientboundSetHealthPacket.class)).clientbound(m -> note(m.packet().getFood(), m.replace(m.packet().withFood(m.packet().getFood() + 1)))).register();
            e.define(java(b, org.geysermc.mcprotocollib.network.packet.Packet.class)).clientbound(m -> m.packet() instanceof ClientboundSetHealthPacket h ? note("super " + h.getFood(), UNHANDLED) : UNHANDLED).register();
        });
        play();
        connection.serverSends(health(5));
        connection.session().sendDownstreamPacket(command("old"));
        connection.session().sendUpstreamPacket(text("old"));
        connection.clientSends(text("old"));
        connection.settle();
        assertEquals(List.of(6, "super 7"), seen);
        assertTrue(connection.translated.contains(health(7)) && !connection.translated.contains(health(5)));
        assertEquals(List.of(command("new")), commands());
        assertEquals(List.of("new CLIENTBOUND"), clientTexts());
        assertEquals(List.of("new SERVERBOUND"), translatedTexts());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void invalidReplacementsAreFailures() {
        define(a, e -> {
            ((Builder.Initial) e.define(bedrock(a, TextPacket.class))).clientbound((MessageHandler.Sided) m -> ((Message.PacketWrapped) m).replace(new SetTimePacket())).register();
            ((Builder.Initial) e.define(java(a, Object.class))).serverbound((MessageHandler.Sided) m -> ((Message.PacketWrapped) m).replace(text("wrong edition"))).register();
        });
        define(b, e -> e.define(bedrock(b, TextPacket.class)).clientbound(m -> note(m.packet().getMessage(), UNHANDLED)).register());
        play();
        connection.log.messages.clear();
        connection.session().sendUpstreamPacket(text("kept"));
        connection.session().sendDownstreamPacket(command("kept"));
        connection.settle();
        assertEquals(List.of("kept"), seen);
        assertEquals(List.of("kept"), clientTexts());
        assertEquals(List.of(command("kept")), commands());
        assertFalse(connection.log.messages.isEmpty());
    }

    @Test
    void superclassChannelsMatch() {
        define(a, e -> e.define(bedrock(a, BedrockPacket.class)).clientbound(m -> m.packet() instanceof TextPacket || m.packet() instanceof SetTimePacket ? note(m.packet().getClass(), UNHANDLED) : UNHANDLED).register());
        play();
        connection.session().sendUpstreamPacket(text("x"));
        connection.session().sendUpstreamPacket(new SetTimePacket());
        connection.settle();
        assertEquals(List.of(TextPacket.class, SetTimePacket.class), seen);
    }

    @Test
    void failingHandlersAreLoggedAndSkipped() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("broken")).clientbound(m -> { throw new NoSuchMethodError("boom"); }).register());
        define(b, e -> e.define(bedrock(b, TextPacket.class)).clientbound(m -> note(m.packet().getMessage(), null)).register());
        play();
        connection.log.messages.clear();
        connection.log.errors.clear();
        for (int i = 0; i < 3; i++) {
            connection.session().sendUpstreamPacket(text("x" + i));
        }
        connection.settle();
        assertEquals(List.of("x0", "x1", "x2"), seen);
        assertEquals(List.of("x0", "x1", "x2"), clientTexts());
        assertEquals(1, connection.log.messages.size(), "repeats must not flood the log: " + connection.log.messages);
        assertTrue(connection.log.messages.getFirst().contains("a:broken"), connection.log.messages.getFirst());
        Throwable error = connection.log.errors.getFirst();
        assertTrue(error instanceof NoSuchMethodError || error.getCause() instanceof NoSuchMethodError);
    }

    // ---- Order and names

    @Test
    void priorityThenRegistrationOrder() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).clientbound(MessagePriority.LAST, m -> note("last", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).clientbound(m -> note("normal a", UNHANDLED)).register();
        });
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).clientbound(m -> note("normal b", UNHANDLED)).register();
            e.define(bedrock(b, TextPacket.class)).bidirectional(MessagePriority.FIRST, (m, d) -> note("first", UNHANDLED)).register();
        });
        playAndSendDown();
        assertEquals(List.of("first", "normal a", "normal b", "last"), seen);
    }

    @Test
    void sidedPrioritiesAreSeparate() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).clientbound(MessagePriority.FIRST, m -> note("a down", UNHANDLED))
                .serverbound(MessagePriority.LAST, m -> note("a up", UNHANDLED)).register());
        define(b, e -> e.define(bedrock(b, TextPacket.class)).bidirectional((m, d) -> note("b", UNHANDLED)).register());
        playAndSendDown();
        assertEquals(List.of("a down", "b"), seen);
        seen.clear();
        connection.clientSends(text("x"));
        connection.settle();
        assertEquals(List.of("b", "a up"), seen);
    }

    @Test
    void anchorsResolveAcrossExtensionsAndChains() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("one").before("b:two")).clientbound(MessagePriority.LAST, m -> note("one", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("four").after("b:*")).clientbound(MessagePriority.FIRST, m -> note("four", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.before("one")).clientbound(m -> note("zero", UNHANDLED)).register();
        });
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).pipeline(p -> p.tag("three").after("two")).clientbound(MessagePriority.FIRST, m -> note("three", UNHANDLED)).register();
            e.define(bedrock(b, TextPacket.class)).pipeline(p -> p.tag("two")).clientbound(m -> note("two", UNHANDLED)).register();
        });
        playAndSendDown();
        assertEquals(List.of("zero", "one", "two", "three", "four"), seen);
    }

    @Test
    void unresolvedAnchorsAndLoopsFallBackToPriority() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("x").before("y")).clientbound(m -> note("x", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("y").before("x")).clientbound(MessagePriority.LAST, m -> note("y", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.after("missing:thing")).clientbound(MessagePriority.FIRST, m -> note("early", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).clientbound(MessagePriority.LATE, m -> note("late", UNHANDLED)).register();
        });
        playAndSendDown();
        assertEquals(List.of("early", "x", "late", "y"), seen);
    }

    @Test
    void lateRegistrationsJoinThePipeline() {
        connection.onDefine(a, State.CREATED, e -> e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.after("b:late")).clientbound(m -> note("created", UNHANDLED)).register());
        connection.onDefine(b, State.LOGGED_IN, e -> {
            // The pipeline has been used by now
            connection.session().sendUpstreamPacket(text("before"));
            e.define(bedrock(b, TextPacket.class)).pipeline(p -> p.tag("late")).clientbound(m -> note("late", UNHANDLED)).register();
            e.define(bedrock(b, BedrockPacket.class)).clientbound(m -> m.packet() instanceof TextPacket ? note("super", UNHANDLED) : UNHANDLED).register();
        });
        connection.connect().join();
        seen.clear();
        connection.session().sendUpstreamPacket(text("after"));
        connection.settle();
        assertEquals(List.of("late", "created", "super"), seen);
    }

    @Test
    void namesAreTaggedOrGenerated() {
        List<String> names = new ArrayList<>();
        define(a, e -> {
            names.add(e.define(bedrock(a, TextPacket.class)).pipeline(p -> p.tag("filter")).clientbound(m -> UNHANDLED).register().name());
            names.add(e.define(bedrock(a, TextPacket.class)).clientbound(m -> UNHANDLED).register().name());
            names.add(e.define(bedrock(a, TextPacket.class)).clientbound(m -> UNHANDLED).register().name());
            names.add(e.define(bedrock(a, TextPacket.class)).clientbound(new NamedHandler()).register().name());
        });
        define(b, e -> names.add(e.define(bedrock(b, TextPacket.class)).pipeline(p -> p.tag("filter")).clientbound(m -> UNHANDLED).register().name()));
        play();
        assertEquals(List.of("a:filter", "a:TextPacket#0", "a:TextPacket#1", "a:NamedHandler#0", "b:filter"), names);
    }

    @Test
    void misuseOfTheBuilderIsRejected() {
        define(a, e -> {
            PacketChannel<TextPacket> channel = bedrock(a, TextPacket.class);
            e.define(channel).pipeline(p -> p.tag("t")).clientbound(m -> UNHANDLED).register();
            rejected(() -> e.define(channel).pipeline(p -> p.tag("t")).clientbound(m -> UNHANDLED).register());
            for (String tag : List.of("", " ", "a:b", "x#1")) {
                rejected(() -> e.define(channel).pipeline(p -> p.tag(tag)).clientbound(m -> UNHANDLED).register());
            }
            rejected(() -> e.define(channel).register());
            rejected(() -> {
                Builder.Initial<?> builder = e.define(channel);
                builder.clientbound(m -> UNHANDLED);
                builder.bidirectional((m, d) -> UNHANDLED);
                builder.register();
            });
            Builder<?> once = e.define(channel).clientbound(m -> UNHANDLED);
            once.register();
            rejected(once::register);
            seen.add("done");
        });
        play();
        assertEquals(List.of("done"), seen);
    }

    private static void rejected(Runnable registration) {
        assertThrows(NetworkRegistrationException.class, registration::run);
    }

    // ---- Raw packets

    @Test
    void rawBedrockHandlersGetTheBody() {
        define(a, e -> {
            e.define(rawBedrock(a, SetTimePacket.class), Bytes::new).clientbound(m -> note(m, UNHANDLED)).register();
            e.define(rawBedrock(a, SetTimePacket.class), Bytes::new).clientbound(m -> note(m, UNHANDLED)).register();
            e.define(RawPacketChannel.bedrock(b, id(SetTimePacket.class), Time.class), Time::new).clientbound(m -> note(m, UNHANDLED)).register();
            e.define(rawBedrock(a, SetHealthPacket.class), Bytes::new).clientbound(m -> note("wrong", UNHANDLED)).register();
        });
        play();
        SetTimePacket time = new SetTimePacket();
        time.setTime(1234);
        connection.session().sendUpstreamPacket(time);
        connection.settle();
        assertEquals(3, seen.size());
        assertArrayEquals(FakeConnection.encode(time), ((Bytes) seen.get(0)).data());
        assertSame(seen.get(0), seen.get(1), "decoded once per message type");
        assertEquals(new Time(1234), seen.get(2));
        assertEquals(List.of(time), connection.clientReceived(SetTimePacket.class));
    }

    @Test
    void rawJavaChannelsOnlyMatchTheirState() {
        int id = javaId(new ClientboundKeepAlivePacket(0));
        define(a, e -> {
            for (ProtocolState state : List.of(ProtocolState.GAME, ProtocolState.CONFIGURATION, ProtocolState.LOGIN)) {
                RawPacketChannel channel = RawPacketChannel.java(a, state, id, Ping.class);
                assertTrue(channel.isJava() && channel.isPacket());
                e.define(channel, Ping::new).clientbound(m -> connection.session().network().javaState().inbound() == ProtocolState.GAME ? note(state + " " + m, UNHANDLED) : UNHANDLED).register();
            }
        });
        play();
        connection.serverSends(new ClientboundKeepAlivePacket(77));
        connection.settle();
        assertEquals(List.of("GAME Ping[id=77]"), seen);
        assertEquals(List.of(new ClientboundKeepAlivePacket(77)), connection.translated);
    }

    @Test
    void rawHandledStopsAndRawModifiedIsAFailure() {
        define(a, e -> {
            e.define(rawBedrock(a, SetTimePacket.class), Bytes::new).clientbound(m -> HANDLED).register();
            e.define(rawBedrock(a, TextPacket.class), Bytes::new).clientbound(m -> MODIFIED).register();
        });
        play();
        connection.log.messages.clear();
        connection.session().sendUpstreamPacket(new SetTimePacket());
        connection.session().sendUpstreamPacket(text("kept"));
        connection.settle();
        assertEquals(List.of(), connection.clientReceived(SetTimePacket.class));
        assertEquals(List.of("kept"), clientTexts());
        assertEquals(1, connection.log.messages.size(), connection.log.messages.toString());
    }

    @Test
    void undecodableRawMessagesSkipTheHandler() {
        define(a, e -> {
            e.define(rawBedrock(a, SetTimePacket.class), (MessageBuffer buffer) -> { buffer.read(DataType.LONG); buffer.read(DataType.LONG); return new Bytes(new byte[0]); }).clientbound(m -> note("a", HANDLED)).register();
            e.define(RawPacketChannel.bedrock(b, id(SetTimePacket.class), Time.class), Time::new).clientbound(m -> note("b", UNHANDLED)).register();
        });
        play();
        connection.log.messages.clear();
        connection.session().sendUpstreamPacket(new SetTimePacket());
        connection.settle();
        assertEquals(List.of("b"), seen);
        assertEquals(1, connection.clientReceived(SetTimePacket.class).size());
        assertEquals(1, connection.log.messages.size(), connection.log.messages.toString());
    }

    @Test
    void rawBedrockSendIsDecodedForTypedHandlers() {
        define(b, e -> e.define(bedrock(b, TextPacket.class)).bidirectional((m, d) -> note(d + " " + m.packet().getMessage(), UNHANDLED)).register());
        play();
        Network network = connection.session().network();
        network.send(rawBedrock(a, TextPacket.class), new Bytes(FakeConnection.encode(text("down"))), CLIENTBOUND);
        network.send(rawBedrock(a, TextPacket.class), new Bytes(FakeConnection.encode(text("up"))), SERVERBOUND);
        connection.settle();
        assertEquals(Set.of("CLIENTBOUND down", "SERVERBOUND up"), Set.copyOf(seen));
        assertEquals(List.of("down"), clientTexts());
        assertEquals(List.of("up"), translatedTexts());
    }

    @Test
    void undecodableRawBedrockIsSentAsWritten() {
        play();
        Network network = connection.session().network();
        byte[] unknown = {1, 2, 3};
        byte[] trailing = concat(FakeConnection.encode(text("x")), new byte[] {9});
        byte[] garbage = {-1, -1};
        network.send(RawPacketChannel.bedrock(a, 1000, Bytes.class), new Bytes(unknown), CLIENTBOUND);
        network.send(rawBedrock(a, TextPacket.class), new Bytes(trailing), CLIENTBOUND);
        network.send(rawBedrock(a, TextPacket.class), new Bytes(garbage), CLIENTBOUND);
        connection.settle();
        List<byte[]> last = connection.clientReceivedBytes.subList(connection.clientReceivedBytes.size() - 3, connection.clientReceivedBytes.size());
        assertArrayEquals(unknown, last.get(0));
        assertArrayEquals(trailing, last.get(1));
        assertArrayEquals(garbage, last.get(2));
        assertThrows(RuntimeException.class, () -> network.send(rawBedrock(a, TextPacket.class), new Bytes(garbage), SERVERBOUND));
        assertFalse(connection.kicked());
    }

    @Test
    void rawJavaSendWorksInTheRightStateOnly() {
        connection.connect();
        int up = org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec.CODEC.getCodec(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME).getServerboundId(command("x"));
        RawPacketChannel serverbound = RawPacketChannel.java(a, ProtocolState.GAME, up, Bytes.class);
        assertThrows(NetworkDispatchException.class, () -> connection.session().network().send(serverbound, new Bytes(FakeConnection.encode(command("x"))), SERVERBOUND));
        connection.join();
        Network network = connection.session().network();
        network.send(serverbound, new Bytes(FakeConnection.encode(command("raw"))), SERVERBOUND);
        network.send(RawPacketChannel.java(a, ProtocolState.GAME, javaId(health(0)), Bytes.class), new Bytes(FakeConnection.encode(health(3))), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of(command("raw")), commands());
        assertEquals(List.of(health(3)), connection.translated);
        assertThrows(NetworkDispatchException.class, () -> network.send(RawPacketChannel.java(a, ProtocolState.LOGIN, 0, Bytes.class), new Bytes(new byte[0]), SERVERBOUND));
    }

    @Test
    void unknownJavaPacketIdsThrowToTheSender() {
        play();
        Network network = connection.session().network();
        for (MessageDirection direction : MessageDirection.values()) {
            assertThrows(NetworkDispatchException.class, () -> network.send(RawPacketChannel.java(a, ProtocolState.GAME, 9999, Bytes.class), new Bytes(new byte[0]), direction));
        }
    }

    @Test
    void sendMistakesThrowToTheSender() {
        define(a, e -> e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).register());
        play();
        Network network = connection.session().network();
        assertThrows(IllegalArgumentException.class, () -> network.sendPacket(a, "no packet", CLIENTBOUND));
        assertThrows(NetworkRegistrationException.class, () -> network.send(bedrock(a, TextPacket.class), new Bytes(new byte[0]), CLIENTBOUND));
        RuntimeException boom = new IllegalStateException("boom");
        NetworkDispatchException e = assertThrows(NetworkDispatchException.class, () -> network.send(rawBedrock(a, TextPacket.class), new Failing(boom), CLIENTBOUND));
        assertSame(boom, e.getCause());
        assertThrows(IllegalArgumentException.class, () -> network.send(NetworkChannel.of("some", "channel", Note.class), new Note("x"), CLIENTBOUND));
        assertThrows(IllegalArgumentException.class, () -> network.send(NetworkChannel.of("other", "channel", Note.class), new Note("x"), SERVERBOUND));
        assertThrows(IllegalArgumentException.class, () -> network.send(NetworkChannel.of("some", "channel", Note.class), new OtherNote(), SERVERBOUND));
    }

    // ---- Who sees sent packets

    @Test
    void sentPacketsOnlyPassHandlersAfterTheSenders() {
        define(b, e -> e.define(bedrock(b, TextPacket.class)).clientbound(MessagePriority.FIRST, m -> note("b first", UNHANDLED)).register());
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).clientbound(MessagePriority.EARLY, m -> note("a early", UNHANDLED)).register();
            e.define(bedrock(a, TextPacket.class)).clientbound(m -> note("a", UNHANDLED)).register();
        });
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).clientbound(m -> note("b", UNHANDLED)).register();
            e.define(bedrock(b, BedrockPacket.class)).clientbound(m -> m.packet() instanceof TextPacket ? note("b super", UNHANDLED) : UNHANDLED).register();
        });
        play();
        connection.session().network().sendPacket(a, text("1"), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of("b", "b super"), seen);
        seen.clear();
        connection.session().network().send(bedrock(b, TextPacket.class), Message.Packet.of(text("2")), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of(), seen);
        connection.session().network().sendPacket(c, text("3"), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of("b first", "a early", "a", "b", "b super"), seen);
        assertEquals(List.of("1", "2", "3"), clientTexts());
    }

    @Test
    void onlyHandlersForThatDirectionCount() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).serverbound(MessagePriority.LAST, m -> UNHANDLED).register());
        define(b, e -> e.define(bedrock(b, TextPacket.class)).clientbound(m -> note("b", UNHANDLED)).register());
        play();
        connection.session().network().sendPacket(a, text("x"), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of("b"), seen);
    }

    @Test
    void cancelAndSendAgainFromTheHandler() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> {
                note("a", null);
                connection.session().network().sendPacket(a, text(m.packet().getMessage() + "!"), d);
                return HANDLED;
            }).register();
            e.define(java(a, ClientboundSetHealthPacket.class)).clientbound(m -> {
                connection.session().network().sendPacket(a, m.packet().withFood(9), CLIENTBOUND);
                return HANDLED;
            }).register();
            e.define(java(a, ServerboundChatCommandPacket.class)).serverbound(m -> {
                connection.session().network().sendPacket(a, command("again"), SERVERBOUND);
                return HANDLED;
            }).register();
        });
        play();
        connection.session().sendUpstreamPacket(text("down"));
        connection.clientSends(text("up"));
        connection.serverSends(health(1));
        connection.session().sendDownstreamPacket(command("once"));
        connection.settle();
        assertEquals(List.of("a", "a"), seen);
        assertEquals(List.of("down!"), clientTexts());
        assertEquals(List.of("up!"), translatedTexts());
        assertTrue(connection.translated.contains(health(9)) && !connection.translated.contains(health(1)));
        assertEquals(List.of(command("again")), commands());
    }

    @Test
    void sendTheSamePacketAgainLaterFromAnotherThread() throws Exception {
        List<TextPacket> held = Collections.synchronizedList(new ArrayList<>());
        define(a, e -> e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> {
            held.add(m.packet());
            return HANDLED;
        }).register());
        play();
        connection.session().sendUpstreamPacket(text("down"));
        connection.settle();
        connection.clientSends(text("up"));
        connection.settle();
        assertEquals(2, held.size());
        Thread thread = new Thread(() -> {
            connection.session().network().sendPacket(a, held.get(0), CLIENTBOUND);
            connection.session().network().sendPacket(a, held.get(1), SERVERBOUND);
        });
        thread.start();
        thread.join();
        connection.settle();
        assertEquals(2, held.size());
        assertEquals(List.of("down"), clientTexts());
        assertEquals(List.of("up"), translatedTexts());
    }

    @Test
    void extensionsResendingEachOthersPacketsEnds() {
        AtomicInteger runs = new AtomicInteger();
        for (Extension extension : List.of(a, b)) {
            define(extension, e -> e.define(bedrock(extension, TextPacket.class)).clientbound(m -> {
                if (runs.incrementAndGet() > 50) {
                    return UNHANDLED;
                }
                connection.session().network().sendPacket(extension, m.packet(), CLIENTBOUND);
                return HANDLED;
            }).register());
        }
        // On the superclass too, so it moves between pipelines
        define(a, e -> e.define(bedrock(a, BedrockPacket.class)).clientbound(m -> {
            if (!(m.packet() instanceof TextPacket) || runs.incrementAndGet() > 50) {
                return UNHANDLED;
            }
            connection.session().network().sendPacket(a, m.packet(), CLIENTBOUND);
            return HANDLED;
        }).register());
        play();
        connection.session().sendUpstreamPacket(text("x"));
        connection.settle();
        assertTrue(runs.get() <= 3, "ran " + runs);
        assertEquals(List.of("x"), clientTexts());
    }

    @Test
    void packetsSentAsAConsequencePassEveryHandler() {
        // The translator echoes the very same object back to the client
        org.geysermc.geyser.registry.Registries.BEDROCK_PACKET_TRANSLATORS.register(TextPacket.class, new org.geysermc.geyser.translator.protocol.PacketTranslator<TextPacket>() {
            @Override
            public void translate(org.geysermc.geyser.session.GeyserSession session, TextPacket packet) {
                session.sendUpstreamPacket(packet);
            }
        });
        define(a, e -> e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> note(d, UNHANDLED)).register());
        play();
        connection.session().network().sendPacket(a, text("echo"), SERVERBOUND);
        connection.settle();
        assertEquals(List.of(CLIENTBOUND), seen);
        assertEquals(List.of("echo"), clientTexts());
    }

    @Test
    void handlersRunOnTheDocumentedThreads() {
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).serverbound(m -> note("bedrock up " + connection.bedrockThread().inEventLoop(), UNHANDLED))
                    .clientbound(m -> note("bedrock down " + Thread.currentThread().getName(), UNHANDLED)).register();
            e.define(java(b, ClientboundSetHealthPacket.class)).clientbound(m -> note("java down " + connection.session().getTickEventLoop().inEventLoop(), UNHANDLED)).register();
            e.define(java(b, ServerboundChatCommandPacket.class)).serverbound(m -> note("java up " + connection.javaThread().inEventLoop(), UNHANDLED)).register();
        });
        play();
        Network network = connection.session().network();
        network.sendPacket(a, text("x"), SERVERBOUND);
        network.sendPacket(a, text("x"), CLIENTBOUND);
        network.sendPacket(a, health(1), CLIENTBOUND);
        network.sendPacket(a, command("x"), SERVERBOUND);
        connection.settle();
        Set<Object> expected = Set.of("bedrock up true", "bedrock down " + Thread.currentThread().getName(), "java down true", "java up true");
        assertEquals(expected, Set.copyOf(seen));
        seen.clear();
        connection.clientSends(text("x"));
        connection.serverSends(health(1));
        connection.session().sendDownstreamPacket(command("x"));
        connection.settle();
        assertEquals(Set.of("bedrock up true", "java down true", "java up true"), Set.copyOf(seen));
    }

    @Test
    void immediatePacketsOvertakeQueuedOnes() throws Exception {
        play();
        Network network = connection.session().network();
        connection.bedrockThread().submit(() -> {
            network.sendPacket(a, text("queued"), CLIENTBOUND);
            network.sendPacket(a, text("now"), CLIENTBOUND, PacketFlag.IMMEDIATE);
        }).get();
        connection.settle();
        assertEquals(List.of("now", "queued"), clientTexts());
    }

    @Test
    void packetsWithDisabledSerialisersReachTheClientInFull() {
        define(b, e -> e.define(rawBedrock(b, EmoteListPacket.class), Bytes::new).clientbound(m -> note(m.data().length, UNHANDLED)).register());
        play();
        for (BedrockPacket packet : List.of(script("hello"), movePlayer(), emotes())) {
            connection.session().network().sendPacket(a, packet, CLIENTBOUND);
            connection.settle();
            assertArrayEquals(fullEncode(packet), connection.clientReceivedBytes.getLast(), packet.getClass().getSimpleName());
        }
        assertEquals(List.of(fullEncode(emotes()).length), seen);
    }

    // ---- Plugin messages

    @Test
    void pluginMessagesFromTheServer() {
        MessageHandler.Sided<Note> handler = m -> note(m.text() + " " + connection.session().getTickEventLoop().inEventLoop(), UNHANDLED);
        List<String> names = new ArrayList<>();
        define(a, e -> {
            names.add(e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).clientbound(handler).register().name());
            names.add(e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).clientbound(FakeConnection.classOf("owner", MessageHandler.Sided.class, handler)).pipeline(p -> p.tag("mine")).register().name());
            names.add(e.define(NetworkChannel.of(a, "own", Note.class), Note::new).clientbound(handler).register().name());
        });
        play();
        connection.serverSends(payload("some:channel", "hi"));
        connection.serverSends(payload("not:registered", "nobody"));
        connection.serverSends(payload("a:own", "own"));
        connection.settle();
        assertEquals(List.of("hi true", "hi true", "own true"), seen);
        assertEquals(List.of("some:Note#0", "owner:mine", "a:Note#0"), names);
        assertFalse(connection.kicked());
    }

    @Test
    void pluginMessagesToTheServer() {
        define(a, e -> e.define(NetworkChannel.of("some", "channel", Note.class), Note::new).register());
        play();
        connection.session().network().send(NetworkChannel.of("some", "channel", Note.class), new Note("hi"), SERVERBOUND);
        connection.settle();
        ServerboundCustomPayloadPacket sent = connection.serverReceived(ServerboundCustomPayloadPacket.class).getLast();
        assertEquals("some:channel", sent.getChannel().asString());
        assertArrayEquals(new byte[] {2, 'h', 'i'}, sent.getData());
    }

    // ---- Life cycle

    @Test
    void definesOncePerStateInOrder() {
        connection.onDefine(a, e -> seen.add(e.state() + " " + e.connection().network().javaState().outbound()));
        connection.connect();
        assertEquals(List.of("CREATED HANDSHAKE"), seen);
        connection.join();
        assertEquals(List.of("CREATED HANDSHAKE", "AUTHENTICATED HANDSHAKE", "LOGGED_IN CONFIGURATION"), seen);
        assertEquals(ProtocolState.GAME, connection.session().network().javaState().inbound());
        assertEquals(ProtocolState.GAME, connection.session().network().javaState().outbound());
    }

    @Test
    void registeredChannelsAreDistinct() {
        define(a, e -> {
            e.define(bedrock(a, TextPacket.class)).clientbound(m -> UNHANDLED).register();
            e.define(NetworkChannel.of("x", "y", Note.class), Note::new).register();
        });
        define(b, e -> {
            e.define(bedrock(b, TextPacket.class)).clientbound(m -> UNHANDLED).register();
            e.define(NetworkChannel.of("x", "y", Note.class), Note::new).register();
        });
        play();
        assertEquals(2, connection.session().network().registeredChannels().size());
        assertEquals(1, connection.session().network().registeredChannels().stream().filter(NetworkChannel::isPacket).count());
    }

    @Test
    void nothingRunsAfterDisconnect() {
        define(a, e -> e.define(bedrock(a, TextPacket.class)).bidirectional((m, d) -> note(d, UNHANDLED)).register());
        play();
        connection.session().disconnect("bye");
        connection.settle();
        seen.clear();
        connection.session().sendUpstreamPacket(text("x"));
        connection.session().network().sendPacket(b, text("x"), CLIENTBOUND);
        connection.settle();
        assertEquals(List.of(), seen);
    }

    // ---- Packets Geyser rejects or doesn't read

    @Test
    void rejectedPacketsKickWithoutAnExactHandler() {
        define(a, e -> {
            e.define(bedrock(a, BedrockPacket.class)).serverbound(m -> m.packet() instanceof ScriptMessagePacket ? note("super", UNHANDLED) : UNHANDLED).register();
            e.define(bedrock(a, ScriptMessagePacket.class)).clientbound(m -> UNHANDLED).register();
        });
        play();
        connection.clientSends(id(ScriptMessagePacket.class), fullEncode(script("x")));
        connection.settle();
        assertTrue(connection.kicked());
        assertEquals(List.of(), seen);
    }

    @Test
    void exactHandlersMakeGeyserAcceptAndReadPackets() {
        define(a, e -> {
            e.define(bedrock(a, ScriptMessagePacket.class)).serverbound(m -> note(m.packet().getMessage(), UNHANDLED)).register();
            e.define(bedrock(a, EmoteListPacket.class)).bidirectional((m, d) -> note(m.packet().getPieceIds().size(), UNHANDLED)).register();
            e.define(RawPacketChannel.bedrock(a, id(MovePlayerPacket.class), Bytes.class), Bytes::new).serverbound(m -> note(m.data().length, UNHANDLED)).register();
        });
        play();
        connection.clientSends(id(ScriptMessagePacket.class), fullEncode(script("hello")));
        connection.clientSends(id(EmoteListPacket.class), fullEncode(emotes()));
        connection.clientSends(id(MovePlayerPacket.class), fullEncode(movePlayer()));
        connection.settle();
        assertFalse(connection.kicked(), connection.log.messages.toString());
        assertEquals(List.of("hello", 1, fullEncode(movePlayer()).length), seen, connection.log.messages.toString());
    }

    @Test
    void ignoredPacketsStayEmptyWithoutAnExactHandler() {
        define(a, e -> e.define(bedrock(a, BedrockPacket.class)).serverbound(m -> m.packet() instanceof EmoteListPacket list ? note(list.getPieceIds().size(), UNHANDLED) : UNHANDLED).register());
        play();
        connection.clientSends(id(EmoteListPacket.class), fullEncode(emotes()));
        connection.settle();
        assertEquals(List.of(0), seen);
        assertFalse(connection.kicked());
    }

    @Test
    void handlersDontWidenWhatIsAcceptedBeforeLogin() {
        connection.onDefine(a, State.CREATED, e -> e.define(bedrock(a, ScriptMessagePacket.class)).serverbound(m -> note("early", UNHANDLED)).register());
        connection.connect();
        connection.clientSends(id(ScriptMessagePacket.class), fullEncode(script("x")));
        connection.settle();
        assertTrue(connection.kicked());
        assertEquals(List.of(), seen);
    }

    @Test
    void packetsOnlyServersSendAreAlwaysRejected() {
        define(a, e -> e.define(bedrock(a, InventorySlotPacket.class)).serverbound(m -> note("x", UNHANDLED)).register());
        play();
        connection.clientSends(id(InventorySlotPacket.class), new byte[] {1});
        connection.settle();
        assertTrue(connection.kicked());
        assertEquals(List.of(), seen);
    }

    // ---- Codecs

    @Test
    void codecsRoundTrip() {
        play();
        for (boolean little : new boolean[] {false, true}) {
            MessageCodec<MessageBuffer.Wrapped<ByteBuf>> codec = little ? MessageCodec.provided(ByteBuf.class, MessageCodec.EncoderOptions.LITTLE_ENDIAN) : MessageCodec.provided(ByteBuf.class);
            MessageBuffer.Wrapped<ByteBuf> buffer = codec.createBuffer();
            buffer.write(DataType.INT, 1);
            assertEquals(little ? 1 : 0, buffer.buffer().getByte(0));
            assertEquals(1, buffer.read(DataType.INT));
            UUID uuid = UUID.randomUUID();
            codec.writeShort(buffer, (short) -2);
            codec.writeFloat(buffer, 1.5f);
            codec.writeDouble(buffer, -2.5);
            codec.writeLong(buffer, Long.MIN_VALUE);
            codec.writeVarInt(buffer, -300);
            codec.writeUnsignedVarInt(buffer, 300);
            codec.writeVarLong(buffer, -3_000_000_000L);
            codec.writeUnsignedVarLong(buffer, 3_000_000_000L);
            codec.writeString(buffer, "grüße");
            codec.writeUuid(buffer, uuid);
            codec.writeBoolean(buffer, true);
            codec.writeByte(buffer, (byte) 7);
            codec.writeString(buffer, "toolong");
            MessageBuffer.Wrapped<ByteBuf> copy = codec.createBuffer(buffer.serialize());
            assertEquals((short) -2, codec.readShort(copy));
            assertEquals(1.5f, codec.readFloat(copy));
            assertEquals(-2.5, codec.readDouble(copy));
            assertEquals(Long.MIN_VALUE, codec.readLong(copy));
            assertEquals(-300, codec.readVarInt(copy));
            assertEquals(300, codec.readUnsignedVarInt(copy));
            assertEquals(-3_000_000_000L, codec.readVarLong(copy));
            assertEquals(3_000_000_000L, codec.readUnsignedVarLong(copy));
            assertEquals("grüße", codec.readString(copy));
            assertEquals(uuid, codec.readUuid(copy));
            assertTrue(codec.readBoolean(copy));
            assertEquals((byte) 7, codec.readByte(copy));
            assertThrows(RuntimeException.class, () -> codec.readString(copy, 3));
            assertThrows(RuntimeException.class, () -> codec.readString(codec.createBuffer(new byte[] {100, 1})));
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
