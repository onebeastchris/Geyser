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
import io.netty.buffer.Unpooled;
import io.netty.channel.EventLoop;
import net.kyori.adventure.key.Key;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodecHelper;
import org.cloudburstmc.protocol.bedrock.codec.compat.BedrockCompat;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.cloudburstmc.protocol.bedrock.packet.ContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.ModalFormRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.RequestNetworkSettingsPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.cloudburstmc.protocol.common.PacketSignal;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.Builder;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageFactory;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessageHandler.State;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;
import org.geysermc.geyser.extension.GeyserExtensionDescription;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.bedrock.BedrockContainerCloseTranslator;
import org.geysermc.mcprotocollib.network.packet.PacketRegistry;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundPlayerCombatEndPacket;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class PacketHandlingTest {
    private static final BedrockCodec CODEC = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);
    private static final int UNKNOWN_ID = 1000;

    private static final NetworkChannel PLUGIN_CHANNEL = new ExternalNetworkChannel(new IdentifierImpl(Key.key("plugin", "chat")), Message.Simple.class);

    private final GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
    private final BedrockServerSession upstream = Mockito.mock(BedrockServerSession.class, Mockito.RETURNS_DEEP_STUBS);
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
    void sendersDoNotSeeWhatOthersMakeOfTheirPackets() {
        test(network -> {
            packets(network, "a", SetTimePacket.class).clientbound(message -> call("a")).register();
            packets(network, "b", BedrockPacket.class).clientbound(message -> message.packet() instanceof TextPacket ? message.replace(new SetTimePacket()) : State.UNHANDLED).register();
            packets(network, "c", SetTimePacket.class).clientbound(message -> call("c")).register();

            network.send(channel("a", TextPacket.class), Message.Packet.of(new TextPacket()), CLIENTBOUND);
            assertEquals(List.of("c"), calls);
            verify(upstream).sendPacket(any(SetTimePacket.class));
        });
    }

    @Test
    void extensionsCannotAnswerEachOtherForever() {
        test(network -> {
            packets(network, "a", SetTimePacket.class).clientbound(message -> {
                network.send(channel("a", TextPacket.class), Message.Packet.of(new TextPacket()), CLIENTBOUND);
                return call("a", State.HANDLED);
            }).register();
            packets(network, "b", TextPacket.class).clientbound(message -> {
                network.send(channel("b", SetTimePacket.class), Message.Packet.of(new SetTimePacket()), CLIENTBOUND);
                return call("b", State.HANDLED);
            }).register();

            for (int i = 1; i <= 2; i++) {
                assertNull(network.handleBedrockPacket(new SetTimePacket(), CLIENTBOUND, null));
                assertEquals(2 * i, calls.size());
                verify(upstream, times(i)).sendPacket(any(SetTimePacket.class));
            }
        });
    }

    @Test
    void extensionsCannotAnswerEachOtherForeverAcrossThreads() {
        Queue<Runnable> sessionThread = sessionThread();
        test(network -> {
            java(network, "a", ClientboundCustomPayloadPacket.class).clientbound(message -> {
                network.send(javaChannel("a", ClientboundPlayerCombatEndPacket.class), Message.Packet.of(new ClientboundPlayerCombatEndPacket(1)), CLIENTBOUND);
                return call("a", State.HANDLED);
            }).register();
            java(network, "b", ClientboundPlayerCombatEndPacket.class).clientbound(message -> {
                network.send(javaChannel("b", ClientboundCustomPayloadPacket.class), Message.Packet.of(payload("chat")), CLIENTBOUND);
                return call("b", State.HANDLED);
            }).register();

            network.handleJavaPacket(payload("chat"), CLIENTBOUND, null);
            run(sessionThread);
            assertEquals(List.of("a", "b"), calls);
        });
    }

    @Test
    void extensionsCannotLoopThroughTranslators() {
        Queue<Runnable> sessionThread = sessionThread();
        Mockito.when(session.getInventoryHolder()).thenReturn(null);
        Mockito.when(upstream.getPeer().getChannel().eventLoop().inEventLoop()).thenReturn(true);
        test(network -> {
            BedrockPacketHandler translators = Mockito.mock(BedrockPacketHandler.class);
            Mockito.when(upstream.getPacketHandler()).thenReturn(translators);
            Mockito.when(translators.handle(any(ContainerClosePacket.class))).thenAnswer(invocation -> {
                Registries.BEDROCK_PACKET_TRANSLATORS.translate(ContainerClosePacket.class, invocation.getArgument(0), session, false);
                return PacketSignal.HANDLED;
            });
            Registries.BEDROCK_PACKET_TRANSLATORS.register(ContainerClosePacket.class, new BedrockContainerCloseTranslator());
            doAnswer(invocation -> network.handleBedrockPacket(invocation.getArgument(0), CLIENTBOUND, null)).when(session).sendUpstreamPacket(any());

            packets(network, "a", ContainerClosePacket.class).clientbound(message -> {
                network.send(channel("a", ContainerClosePacket.class), Message.Packet.of(new ContainerClosePacket()), SERVERBOUND);
                return call("a");
            }).register();

            network.handleBedrockPacket(new ContainerClosePacket(), CLIENTBOUND, null);
            run(sessionThread);
            assertEquals(List.of("a"), calls);
            verify(session).sendUpstreamPacket(any());
        });
    }

    @Test
    void pluginMessagesCanBeHeldBackAndSentAgain() {
        doAnswer(invocation -> {
            invocation.<Runnable>getArgument(0).run();
            return null;
        }).when(session).ensureInEventLoop(any());
        test(network -> {
            plugin(network, extension("a", PluginHandler.class, "a", calls, State.HANDLED));
            plugin(network, extension("b", PluginHandler.class, "b", calls, State.UNHANDLED));
            java(network, "c", ClientboundCustomPayloadPacket.class).clientbound(message -> call("c")).register();

            network.handleCustomPayload("plugin:chat", new byte[0], null);
            assertEquals(List.of("a"), calls);

            network.send(javaChannel("a", ClientboundCustomPayloadPacket.class), Message.Packet.of(payload("chat")), CLIENTBOUND);
            assertEquals(List.of("a", "b"), calls);
        });
    }

    @Test
    void pluginMessagesAreSentInTheNameOfTheirExtension() {
        test(network -> {
            plugin(network, extension("a", PluginHandler.class, "a", calls, State.UNHANDLED));
            plugin(network, extension("b", PluginHandler.class, "b", calls, State.UNHANDLED));

            Message.Simple note = extension("b", Note.class);
            network.send(PLUGIN_CHANNEL, note, SERVERBOUND);
            verify(session).sendDownstreamPacket(any(ServerboundCustomPayloadPacket.class), eq("b"));
        });
    }

    @Test
    void pluginMessagesCanHaveAClassOfAnotherExtension() {
        test(network -> {
            plugin(network, extension("b", PluginHandler.class, "b", calls, State.UNHANDLED));

            Message.Simple note = extension("library", Note.class);
            network.send(PLUGIN_CHANNEL, note, SERVERBOUND);
            verify(session).sendDownstreamPacket(any(ServerboundCustomPayloadPacket.class), eq("b"));
        });
    }

    @Test
    void replacementsThatTheClientDoesNotHaveAreIgnored() {
        test(network -> {
            packets(network, "a", BedrockPacket.class).clientbound(message -> message.replace(Mockito.mock(BedrockPacket.class))).register();
            packets(network, "b", TextPacket.class).clientbound(message -> call("b")).register();

            TextPacket packet = new TextPacket();
            assertSame(packet, network.handleBedrockPacket(packet, CLIENTBOUND, null));
            assertEquals(List.of("b"), calls);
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
    void replacementsOfAnotherClassPassTheirOwnHandlers() {
        test(network -> {
            SetTimePacket replacement = new SetTimePacket();
            packets(network, "a", BedrockPacket.class).clientbound(message -> message.packet() == replacement ? call("twice") : message.replace(replacement)).register();
            packets(network, "a", TextPacket.class).clientbound(message -> call("text")).register();
            packets(network, "a", SetTimePacket.class).clientbound(message -> call("time")).register();

            assertSame(replacement, network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null));
            assertEquals(List.of("time"), calls);
        });
    }

    @Test
    void failingHandlersAreSkipped() {
        test(network -> {
            packets(network, "a", BedrockPacket.class).clientbound(message -> {
                throw new IllegalStateException();
            }).register();
            packets(network, "a", Object.class).clientbound(message -> message.replace(new ClientboundPlayerCombatEndPacket(0))).register();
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
    void modifiedRawPacketsAreReadBack() {
        test(network -> {
            raw(network, idOf(SetTimePacket.class), buffer -> {
                int time = buffer.read(DataType.VAR_INT);
                return out -> out.write(DataType.VAR_INT, time + 1);
            }).clientbound(message -> State.MODIFIED).register();
            packets(network, "a", SetTimePacket.class).clientbound(message -> call("time " + message.packet().getTime())).register();

            SetTimePacket packet = new SetTimePacket();
            packet.setTime(5);
            assertEquals(6, ((SetTimePacket) network.handleBedrockPacket(packet, CLIENTBOUND, null)).getTime());
            assertEquals(List.of("time 6"), calls);
        });
    }

    @Test
    void rawPacketsCanBeModifiedBeforeTheLogin() {
        test(network -> {
            BedrockCodecHelper shared = BedrockCompat.CODEC.createHelper();
            Mockito.when(session.getUpstream().getCodecHelper()).thenReturn(shared);
            Mockito.when(session.getUpstream().getSession().getCodec()).thenReturn(BedrockCompat.CODEC);
            raw(network, idOf(RequestNetworkSettingsPacket.class), buffer -> {
                int version = Integer.reverseBytes(buffer.read(DataType.INT));
                return out -> out.write(DataType.INT, Integer.reverseBytes(version + 1));
            }).serverbound(message -> State.MODIFIED).register();

            RequestNetworkSettingsPacket packet = new RequestNetworkSettingsPacket();
            packet.setProtocolVersion(5);
            assertEquals(6, ((RequestNetworkSettingsPacket) network.handleBedrockPacket(packet, SERVERBOUND, null)).getProtocolVersion());
        });
    }

    @Test
    void rawChannelsIgnorePacketsOfOtherStates() {
        test(network -> {
            MinecraftProtocol protocol = Mockito.mock(MinecraftProtocol.class);
            PacketRegistry packets = MinecraftCodec.CODEC.getCodec(org.geysermc.mcprotocollib.protocol.data.ProtocolState.CONFIGURATION);
            Mockito.when(protocol.getInboundState()).thenReturn(org.geysermc.mcprotocollib.protocol.data.ProtocolState.CONFIGURATION);
            Mockito.when(protocol.getInboundPacketRegistry()).thenReturn(packets);
            Mockito.when(session.getDownstream().getSession().getPacketProtocol()).thenReturn(protocol);

            RawPacketChannelImpl channel = new RawPacketChannelImpl(new IdentifierImpl(Key.key("raw", "packet")), true, ProtocolState.CONFIGURATION, 0, Message.Packet.class);
            new NetworkDefinitionBuilder<Message.Packet>(registration -> network.onRegister(channel, buffer -> out -> {}, registration)).clientbound(message -> call("raw")).register();
            java(network, "a", ClientboundPlayerCombatEndPacket.class).clientbound(message -> call("a")).register();

            network.handleJavaPacket(new ClientboundPlayerCombatEndPacket(0), CLIENTBOUND, null);
            assertEquals(List.of("a"), calls);
        });
    }

    @Test
    void unknownBedrockPacketsFromTheClientAreHandled() {
        test(network -> {
            raw(network, UNKNOWN_ID, buffer -> {
                calls.add("read " + buffer.read(DataType.INT));
                return out -> {};
            }).serverbound(message -> call("handled", State.HANDLED)).register();

            UnknownPacket packet = new UnknownPacket();
            packet.setPacketId(UNKNOWN_ID);
            packet.setPayload(Unpooled.buffer().writeIntLE(42));
            assertNull(network.handleBedrockPacket(packet, SERVERBOUND, null));
            assertEquals(List.of("read 42", "handled"), calls);

            packet.setPacketId(UNKNOWN_ID + 1);
            assertSame(packet, network.handleBedrockPacket(packet, SERVERBOUND, null));
        });
    }

    @Test
    void rawPacketsThatClientsCannotSendAreSentInFull() {
        test(network -> {
            Message.Packet motion = buffer -> {
                buffer.write(DataType.UNSIGNED_VAR_LONG, 300L);
                for (float axis : new float[]{1.5f, 0, 0}) {
                    buffer.write(DataType.FLOAT, axis);
                }
                buffer.write(DataType.UNSIGNED_VAR_LONG, 0L);
            };
            network.send(rawChannel(idOf(SetEntityMotionPacket.class)), motion, CLIENTBOUND);

            ArgumentCaptor<BedrockPacket> sent = ArgumentCaptor.forClass(BedrockPacket.class);
            verify(upstream).sendPacket(sent.capture());
            assertEquals(Vector3f.from(1.5f, 0, 0), ((SetEntityMotionPacket) sent.getValue()).getMotion());
        });
    }

    @Test
    void packetsThatTheClientDoesNotHaveAreNotSent() {
        test(network -> assertThrows(NetworkDispatchException.class, () ->
            network.send(channel("a", BedrockPacket.class), Message.Packet.of(Mockito.mock(BedrockPacket.class)), CLIENTBOUND)));
    }

    @Test
    void largeRawPacketsCanBeSent() {
        test(network -> {
            String form = "x".repeat(40_000); // More than clients may send
            Message.Packet message = buffer -> {
                buffer.write(DataType.VAR_INT, 1);
                buffer.write(DataType.STRING, form);
            };
            network.send(rawChannel(idOf(ModalFormRequestPacket.class)), message, CLIENTBOUND);

            ArgumentCaptor<BedrockPacket> sent = ArgumentCaptor.forClass(BedrockPacket.class);
            verify(upstream).sendPacket(sent.capture());
            assertEquals(form, ((ModalFormRequestPacket) sent.getValue()).getFormData());
        });
    }

    @Test
    void packetsForGeyserAreHandledOnTheNetworkThread() {
        test(network -> {
            EventLoop eventLoop = Mockito.mock(EventLoop.class);
            Mockito.when(upstream.getPeer().getChannel().eventLoop()).thenReturn(eventLoop);
            packets(network, "b", TextPacket.class).serverbound(message -> call("b")).register();

            network.send(channel("a", TextPacket.class), Message.Packet.of(new TextPacket()), SERVERBOUND);
            assertEquals(List.of(), calls);

            ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
            verify(eventLoop).execute(task.capture());
            task.getValue().run();
            assertEquals(List.of("b"), calls);
        });
    }

    @Test
    void worksBeforeAndAfterTheJavaConnection() {
        test(network -> {
            Mockito.when(session.getDownstream()).thenReturn(null);
            assertEquals(ProtocolState.HANDSHAKE, network.javaState().inbound());
            assertEquals(ProtocolState.HANDSHAKE, network.javaState().outbound());

            PacketChannelImpl channel = new PacketChannelImpl(new IdentifierImpl(Key.key("a", "packet")), true, MinecraftPacket.class);
            new NetworkDefinitionBuilder<Message.PacketWrapped<MessageBuffer, MinecraftPacket>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .clientbound(message -> call("java")).register();
            network.handleJavaPacket(new ClientboundPlayerCombatEndPacket(0), CLIENTBOUND, null);

            Mockito.when(session.isClosed()).thenReturn(true);
            network.handleJavaPacket(new ClientboundPlayerCombatEndPacket(0), CLIENTBOUND, null);
            assertEquals(List.of("java"), calls);
        });
    }

    @Test
    void anchorsToHandlersWithAMissingAnchorStillWork() {
        test(network -> {
            packets(network, "a", BedrockPacket.class).clientbound(message -> call("audit")).pipeline(pipeline -> pipeline.tag("audit").after("missing:filter")).register();
            packets(network, "a", BedrockPacket.class).clientbound(message -> call("stats")).pipeline(pipeline -> pipeline.before("audit")).register();

            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of("stats", "audit"), calls);
        });
    }

    @Test
    void anchorsToHandlersInALoopStillWork() {
        test(network -> {
            packets(network, "log", TextPacket.class).clientbound(message -> call("log")).pipeline(pipeline -> pipeline.after("a:*")).register();
            packets(network, "a", TextPacket.class).clientbound(message -> call("a")).pipeline(pipeline -> pipeline.before("b:*")).register();
            packets(network, "b", TextPacket.class).clientbound(message -> call("b")).pipeline(pipeline -> pipeline.before("a:*")).register();

            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of("b", "a", "log"), calls);
        });
    }

    @Test
    void handlersCanBePlacedBetweenOthers() {
        test(network -> {
            packets(network, "c", TextPacket.class).clientbound(MessagePriority.FIRST, message -> call("between")).pipeline(pipeline -> pipeline.after("a:one").before("b:two")).register();
            packets(network, "c", TextPacket.class).clientbound(MessagePriority.FIRST, message -> call("only after")).pipeline(pipeline -> pipeline.after("b:two").before("missing:*")).register();
            packets(network, "c", TextPacket.class).clientbound(message -> call("contradiction")).pipeline(pipeline -> pipeline.after("b:two").before("a:one")).register();
            packets(network, "a", TextPacket.class).clientbound(message -> call("one")).pipeline(pipeline -> pipeline.tag("one")).register();
            // Agrees with the first one, so this isn't a loop
            packets(network, "b", TextPacket.class).clientbound(message -> call("two")).pipeline(pipeline -> pipeline.tag("two").after("c:TextPacket#0")).register();

            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of("contradiction", "one", "between", "two", "only after"), calls);
        });
    }

    @Test
    void anchorsStandForAllHandlersWithThatTag() {
        test(network -> {
            packets(network, "b", TextPacket.class).clientbound(message -> call("after")).pipeline(pipeline -> pipeline.after("a:filter")).register();
            packets(network, "b", TextPacket.class).clientbound(message -> call("before")).pipeline(pipeline -> pipeline.before("a:filter")).register();
            packets(network, "a", TextPacket.class).clientbound(message -> call("text")).pipeline(pipeline -> pipeline.tag("filter")).register();
            packets(network, "a", BedrockPacket.class).clientbound(message -> call("all")).pipeline(pipeline -> pipeline.tag("filter").after("c:last")).register();
            packets(network, "c", TextPacket.class).clientbound(MessagePriority.LAST, message -> call("last")).pipeline(pipeline -> pipeline.tag("last")).register();

            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of("before", "text", "last", "all", "after"), calls);
        });
    }

    @Test
    void nothingHappensOnceThePlayerHasLeft() {
        test(network -> {
            packets(network, "a", TextPacket.class).clientbound(message -> call("a")).register();
            Mockito.when(session.getUpstream().isClosed()).thenReturn(true);
            Mockito.when(upstream.getCodec()).thenThrow(NullPointerException.class); // As Netty has removed it

            network.send(channel("b", TextPacket.class), Message.Packet.of(new TextPacket()), CLIENTBOUND);
            network.send(rawChannel(UNKNOWN_ID), (Message.Packet) buffer -> {}, CLIENTBOUND);
            network.handleBedrockPacket(new TextPacket(), CLIENTBOUND, null);
            assertEquals(List.of(), calls);
            verify(upstream, never()).sendPacket(any());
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

    // Tasks for the session's thread wait until run is called
    private Queue<Runnable> sessionThread() {
        Queue<Runnable> tasks = new ArrayDeque<>();
        EventLoop thread = Mockito.mock(EventLoop.class);
        doAnswer(invocation -> tasks.add(invocation.getArgument(0))).when(thread).execute(any());
        try {
            Field field = GeyserSession.class.getDeclaredField("tickEventLoop");
            field.setAccessible(true);
            field.set(session, thread);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        Mockito.when(session.getTickEventLoop()).thenReturn(thread);
        doAnswer(InvocationOnMock::callRealMethod).when(session).ensureInEventLoop(any());
        doAnswer(InvocationOnMock::callRealMethod).when(session).executeInEventLoop(any());
        return tasks;
    }

    private static void run(Queue<Runnable> tasks) {
        for (int i = 0; i < 10 && !tasks.isEmpty(); i++) {
            tasks.remove().run();
        }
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

    private static <P> Builder.Initial<Message.PacketWrapped<MessageBuffer, P>> java(GeyserNetwork network, String extension, Class<P> type) {
        return new NetworkDefinitionBuilder<>(registration -> network.onRegister(javaChannel(extension, type), buffer -> null, registration));
    }

    private static PacketChannelImpl javaChannel(String extension, Class<?> type) {
        return new PacketChannelImpl(new IdentifierImpl(Key.key(extension, "packet")), true, type);
    }

    private static void plugin(GeyserNetwork network, MessageHandler.Sided<Message.Simple> handler) {
        new NetworkDefinitionBuilder<Message.Simple>(registration -> network.onRegister(PLUGIN_CHANNEL, buffer -> new Note(), registration)).clientbound(handler).register();
    }

    private static ClientboundCustomPayloadPacket payload(String channel) {
        return new ClientboundCustomPayloadPacket(Key.key("plugin", channel), new byte[0]);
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

    /**
     * Creates an object whose class belongs to the extension, as the class loader says whose code something is.
     */
    @SuppressWarnings("unchecked")
    private static <T> T extension(String id, Class<? extends T> type, Object... arguments) {
        try (InputStream code = type.getResourceAsStream(type.getSimpleName() + ".class")) {
            Constructor<?> constructor = new ExtensionClasses(id).define(type.getName(), code.readAllBytes()).getDeclaredConstructors()[0];
            constructor.setAccessible(true);
            return (T) constructor.newInstance(arguments);
        } catch (IOException | ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static class ExtensionClasses extends GeyserExtensionClassLoader {
        ExtensionClasses(String id) throws IOException {
            super(null, PacketHandlingTest.class.getClassLoader(), Path.of("."), new GeyserExtensionDescription(id, id, "", 1, 1, 0, "1", List.of(), Map.of()));
        }

        Class<?> define(String name, byte[] code) {
            return defineClass(name, code, 0, code.length);
        }
    }
}

// Not nested, so that extensions can have their own copy
record PluginHandler(String name, List<String> calls, State state) implements MessageHandler.Sided<Message.Simple> {
    @Override
    public State handle(Message.Simple message) {
        calls.add(name);
        return state;
    }
}

record Note() implements Message.Simple {
    @Override
    public void encode(MessageBuffer buffer) {
    }
}
