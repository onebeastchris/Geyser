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

import io.netty.buffer.ByteBufUtil;
import net.kyori.adventure.key.Key;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler.State;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.geysermc.geyser.api.network.MessageDirection.CLIENTBOUND;
import static org.geysermc.geyser.api.network.MessageDirection.SERVERBOUND;
import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;

class PacketHandlingTest {
    private static final BedrockCodec CODEC = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);
    private static final int UNKNOWN_ID = 1000;

    private final GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
    private final BedrockServerSession upstream = Mockito.mock(BedrockServerSession.class);
    private final List<String> calls = new ArrayList<>();

    @Test
    void handlersOfAllMatchingChannelsShareOneOrder() {
        test(network -> {
            packets(network, "a", TextPacket.class).clientbound(message -> call("normal")).pipeline(pipeline -> pipeline.tag("text")).register();
            packets(network, "b", BedrockPacket.class).clientbound(MessagePriority.LAST, message -> call("last")).register();
            packets(network, "b", BedrockPacket.class).clientbound(message -> call("before")).pipeline(pipeline -> pipeline.before("a:text")).register();
            packets(network, "c", BedrockPacket.class).clientbound(MessagePriority.FIRST, message -> call("first")).register();

            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of("first", "before", "normal", "last"), calls);
        });
    }

    @Test
    void sendersDoNotSeeTheirOwnPackets() {
        test(network -> {
            packets(network, "a", TextPacket.class).clientbound(message -> {
                network.send(channel("a", TextPacket.class), message, CLIENTBOUND);
                return call("a", State.HANDLED);
            }).register();
            packets(network, "b", BedrockPacket.class).clientbound(MessagePriority.LAST, message -> call("b")).register();

            TextPacket packet = new TextPacket();
            assertNull(network.handleBedrockPacket(packet, CLIENTBOUND, null));
            assertEquals(List.of("b", "a"), calls);
            verify(upstream).sendPacket(packet);
        });
    }

    @Test
    void replacementsGoOn() {
        test(network -> {
            TextPacket replacement = new TextPacket();
            packets(network, "a", TextPacket.class).clientbound(message -> message.replace(replacement)).register();
            packets(network, "a", TextPacket.class).clientbound(message -> call(message.packet() == replacement ? "new" : "old")).register();

            assertSame(replacement, network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null));
            assertEquals(List.of("new"), calls);
        });
    }

    @Test
    void failingHandlersAreSkipped() {
        test(network -> {
            packets(network, "a", BedrockPacket.class).clientbound(message -> {
                throw new IllegalStateException();
            }).register();
            packets(network, "a", BedrockPacket.class).clientbound(message -> message.replace(new SetTimePacket())).register();
            packets(network, "a", BedrockPacket.class).clientbound(message -> call("next")).register();

            TextPacket packet = new TextPacket();
            assertSame(packet, network.handleBedrockPacket(packet, CLIENTBOUND, null));
            assertEquals(List.of("next"), calls);
        });
    }

    @Test
    void rawBedrockPacketsAreReadLittleEndian() {
        test(network -> {
            raw(network, idOf(SetEntityMotionPacket.class), buffer -> {
                calls.add(buffer.read(DataType.UNSIGNED_VAR_LONG) + " " + buffer.read(DataType.FLOAT));
                return out -> {};
            }).clientbound(message -> State.UNHANDLED).register();

            SetEntityMotionPacket packet = new SetEntityMotionPacket();
            packet.setRuntimeEntityId(300);
            packet.setMotion(Vector3f.from(1.5f, 0, 0));
            network.handleBedrockPacket(packet, CLIENTBOUND, null);
            network.handleBedrockPacket(packet, SERVERBOUND, null); // Nothing handles these, so they aren't even decoded
            assertEquals(List.of("300 1.5"), calls);
        });
    }

    @Test
    void unknownBedrockPacketsCanBeSent() {
        test(network -> {
            raw(network, idOf(SetTimePacket.class), buffer -> out -> {}).clientbound(message -> call("time")).register();

            Message.Packet message = buffer -> buffer.write(DataType.INT, 0x01020304);
            network.send(rawChannel(UNKNOWN_ID), message, CLIENTBOUND);

            ArgumentCaptor<BedrockPacket> sent = ArgumentCaptor.forClass(BedrockPacket.class);
            verify(upstream).sendPacket(sent.capture());
            UnknownPacket packet = (UnknownPacket) sent.getValue();
            assertEquals(UNKNOWN_ID, packet.getPacketId());
            assertEquals("04030201", ByteBufUtil.hexDump(packet.getPayload()));
            assertEquals(List.of(), calls);
        });
    }

    @Test
    void onlyPluginChannelsNeedNoHandler() {
        test(network -> {
            ExternalNetworkChannel channel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("plugin", "chat")), Message.Simple.class);
            MessageFactory<MessageBuffer, Message.Simple> factory = buffer -> null;
            new NetworkDefinitionBuilder<Message.Simple>(registration -> network.onRegister(channel, factory, registration)).register();

            Message.Simple message = buffer -> buffer.write(DataType.BYTE, (byte) 1);
            network.send(channel, message, SERVERBOUND);
            verify(session).sendDownstreamPacket(any(ServerboundCustomPayloadPacket.class), any(String.class));

            assertThrows(NetworkRegistrationException.class, () -> packets(network, "a", TextPacket.class).register());
        });
    }

    private void test(Consumer<GeyserNetwork> test) {
        BedrockCodecHelper helper = CODEC.createHelper();
        Mockito.when(session.getUpstream().getSession()).thenReturn(upstream);
        Mockito.when(session.getUpstream().getCodecHelper()).thenReturn(helper);
        Mockito.when(upstream.getCodec()).thenReturn(CODEC);
        mockContext(context -> {
            GeyserImpl geyser = GeyserImpl.getInstance();
            doAnswer(InvocationOnMock::callRealMethod).when(geyser).provider(eq(Message.PacketWrapped.class), any(Object.class));
            test.accept(new GeyserNetwork(session));
        });
    }

    private State call(String name) {
        return call(name, State.UNHANDLED);
    }

    private State call(String name, State state) {
        calls.add(name);
        return state;
    }

    private static int idOf(Class<? extends BedrockPacket> type) {
        return CODEC.getPacketDefinition(type).getId();
    }

    private static <P> Builder.Initial<Message.PacketWrapped<MessageBuffer, P>> packets(GeyserNetwork network, String extension, Class<P> type) {
        return new NetworkDefinitionBuilder<>(registration -> network.onRegister(channel(extension, type), buffer -> null, registration));
    }

    private static Builder.Initial<Message.Packet> raw(GeyserNetwork network, int id, MessageFactory<MessageBuffer, Message.Packet> factory) {
        return new NetworkDefinitionBuilder<>(registration -> network.onRegister(rawChannel(id), factory, registration));
    }

    private static PacketChannelImpl channel(String extension, Class<?> type) {
        return new PacketChannelImpl(new IdentifierImpl(Key.key(extension, "packet")), false, type);
    }

    private static RawPacketChannelImpl rawChannel(int id) {
        return new RawPacketChannelImpl(new IdentifierImpl(Key.key("raw", "packet")), false, null, id, Message.Packet.class);
    }
}
