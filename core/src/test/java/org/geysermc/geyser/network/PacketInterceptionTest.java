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

import net.kyori.adventure.key.Key;
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.network.message.BedrockPacketMessage;
import org.geysermc.geyser.network.message.JavaPacketMessage;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import io.netty.channel.EventLoop;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundKeepAlivePacket;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class PacketInterceptionTest {

    @Test
    void bedrockPacketInvokesEachMatchingChannelOnce() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));

            AtomicInteger first = register(network, bedrockChannel("first"), MessageHandler.State.UNHANDLED);
            AtomicInteger second = register(network, bedrockChannel("second"), MessageHandler.State.UNHANDLED);
            AtomicInteger java = register(network, new PacketChannelImpl(id("java"), true, AnimatePacket.class));

            assertNotNull(network.handleBedrockPacket(new AnimatePacket(), MessageDirection.SERVERBOUND));
            assertEquals(1, first.get());
            assertEquals(1, second.get());
            assertEquals(0, java.get(), "Java packet channels must not see Bedrock packets");
        });
    }

    @Test
    void handledBedrockPacketIsNotForwarded() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));

            AtomicInteger first = register(network, bedrockChannel("first"), MessageHandler.State.HANDLED);
            AtomicInteger second = register(network, bedrockChannel("second"), MessageHandler.State.UNHANDLED);

            assertNull(network.handleBedrockPacket(new AnimatePacket(), MessageDirection.SERVERBOUND));
            assertEquals(1, first.get());
            assertEquals(0, second.get(), "Channels after a HANDLED result should not run");
        });
    }

    @Test
    void typedJavaPacketMatchesWithoutProtocolState() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(gameStateSession());

            AtomicInteger java = register(network, new PacketChannelImpl(id("java"), true, ServerboundKeepAlivePacket.class));
            AtomicInteger bedrock = register(network, new PacketChannelImpl(id("bedrock"), false, ServerboundKeepAlivePacket.class));

            assertNotNull(network.handleJavaPacket(new ServerboundKeepAlivePacket(1L), MessageDirection.SERVERBOUND));
            assertEquals(1, java.get());
            assertEquals(0, bedrock.get(), "Bedrock packet channels must not see Java packets");
        });
    }

    @Test
    void rawJavaPacketOnlyMatchesInItsProtocolState() {
        mockContext(context -> {
            // Deep stubs report packet ID 0 for every class, so both raw channels match by ID alone
            GeyserNetwork network = new GeyserNetwork(gameStateSession());

            AtomicInteger game = register(network, new RawPacketChannelImpl(id("game"), true, ProtocolState.GAME, 0, Message.Packet.class));
            AtomicInteger config = register(network, new RawPacketChannelImpl(id("config"), true, ProtocolState.CONFIGURATION, 0, Message.Packet.class));

            assertNotNull(network.handleJavaPacket(new ServerboundKeepAlivePacket(1L), MessageDirection.SERVERBOUND));
            assertEquals(1, game.get());
            assertEquals(0, config.get(), "Raw channels for another protocol state must not run");
        });
    }

    @Test
    void extensionsShareOnePipelineAndAnchorAcrossIt() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));
            List<String> order = new ArrayList<>();

            // y registers first, anchored after x's handler, which isn't registered yet
            String yName = new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(extensionChannel("y"), buffer -> null, registration))
                    .serverbound(message -> {
                        order.add("y");
                        return MessageHandler.State.UNHANDLED;
                    })
                    .pipeline(pipeline -> pipeline.after("x:audit"))
                    .register().name();
            String xName = new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(extensionChannel("x"), buffer -> null, registration))
                    .serverbound(message -> {
                        order.add("x");
                        return MessageHandler.State.UNHANDLED;
                    })
                    .pipeline(pipeline -> pipeline.tag("audit"))
                    .register().name();

            assertNotNull(network.handleBedrockPacket(new AnimatePacket(), MessageDirection.SERVERBOUND));
            assertEquals(List.of("x", "y"), order);
            assertEquals("x:audit", xName);
            assertEquals("y:AnimatePacket#0", yName);
        });
    }

    @Test
    void packetChannelEqualityAccountsForEditionAndPacketId() {
        assertNotEquals(new PacketChannelImpl(id("a"), true, AnimatePacket.class), new PacketChannelImpl(id("a"), false, AnimatePacket.class));
        assertNotEquals(new RawPacketChannelImpl(id("a"), false, null, 1, Message.Packet.class), new RawPacketChannelImpl(id("a"), false, null, 2, Message.Packet.class));
        assertNotEquals(new RawPacketChannelImpl(id("a"), true, ProtocolState.GAME, 1, Message.Packet.class), new RawPacketChannelImpl(id("a"), true, ProtocolState.CONFIGURATION, 1, Message.Packet.class));
        assertEquals(new RawPacketChannelImpl(id("a"), false, null, 1, Message.Packet.class), new RawPacketChannelImpl(id("a"), false, null, 1, Message.Packet.class));
    }

    @Test
    void replacedJavaPacketReachesLaterHandlersAndGeyser() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(gameStateSession());
            PacketChannelImpl channel = new PacketChannelImpl(id("java"), true, ServerboundKeepAlivePacket.class);
            ServerboundKeepAlivePacket replacement = new ServerboundKeepAlivePacket(2L);
            List<Object> seen = new ArrayList<>();

            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .serverbound(MessagePriority.FIRST, message -> replaceWith(replacement))
                    .register();
            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .serverbound(message -> {
                        seen.add(((JavaPacketMessage<?>) (Object) message).packet());
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            assertSame(replacement, network.handleJavaPacket(new ServerboundKeepAlivePacket(1L), MessageDirection.SERVERBOUND));
            assertEquals(List.of(replacement), seen);
        });
    }

    @Test
    void replacementOfTheWrongTypeIsIgnored() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(gameStateSession());
            NetworkExceptionTest.CapturingLogger logger = NetworkExceptionTest.capture(context);
            MessageHandler.State wrong = replaceWith(new ClientboundKeepAlivePacket(3L));
            register(network, new PacketChannelImpl(id("java"), true, ServerboundKeepAlivePacket.class), wrong);
            register(network, new RawPacketChannelImpl(id("raw"), true, ProtocolState.GAME, 0, Message.Packet.class), wrong);
            register(network, new PacketChannelImpl(id("object"), true, Object.class), replaceWith(new AnimatePacket()));

            ServerboundKeepAlivePacket original = new ServerboundKeepAlivePacket(1L);
            assertSame(original, network.handleJavaPacket(original, MessageDirection.SERVERBOUND));
            assertEquals(3, logger.errors.size());
        });
    }

    @Test
    void modifiedRawMessageIsReportedAndTheOriginalContinues() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(gameStateSession());
            NetworkExceptionTest.CapturingLogger logger = NetworkExceptionTest.capture(context);
            register(network, new RawPacketChannelImpl(id("raw"), true, ProtocolState.GAME, 0, Message.Packet.class), MessageHandler.State.MODIFIED);

            ServerboundKeepAlivePacket packet = new ServerboundKeepAlivePacket(1L);
            assertSame(packet, network.handleJavaPacket(packet, MessageDirection.SERVERBOUND));
            assertEquals(1, logger.errors.size(), "the lost change must not go unnoticed");
        });
    }

    @Test
    void resentPacketSkipsEarlierPipelinesToo() {
        mockContext(context -> {
            GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
            GeyserNetwork network = new GeyserNetwork(session);
            BedrockPacketHandler handler = Mockito.mock(BedrockPacketHandler.class);
            BedrockServerSession upstream = session.getUpstream().getSession();
            Mockito.when(upstream.getPacketHandler()).thenReturn(handler);
            Mockito.when(handler.handlePacket(ArgumentMatchers.any())).thenAnswer(invocation -> {
                network.handleBedrockPacket(invocation.getArgument(0), MessageDirection.SERVERBOUND);
                return null;
            });

            // Boar-style: a catch-all channel is a pipeline of its own, ahead of the one for the exact class
            List<String> order = new ArrayList<>();
            registerNamed(network, new PacketChannelImpl(new IdentifierImpl(Key.key("boar", "bedrock_packet")), false, BedrockPacket.class), MessagePriority.NORMAL, order, "catch-all");
            PacketChannelImpl channel = extensionChannel("x");
            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .serverbound(message -> {
                        order.add("x");
                        network.send(channel, (Message<MessageBuffer>) message, MessageDirection.SERVERBOUND);
                        return MessageHandler.State.HANDLED;
                    })
                    .register();
            registerNamed(network, extensionChannel("y"), MessagePriority.LAST, order, "y");

            network.handleBedrockPacket(new AnimatePacket(), MessageDirection.SERVERBOUND);
            assertEquals(List.of("catch-all", "x", "y"), order);
        });
    }

    @Test
    void serverboundJavaSendKeepsItsSenderAcrossThreads() {
        mockContext(context -> {
            GeyserSession session = gameStateSession();
            GeyserNetwork network = new GeyserNetwork(session);
            EventLoop loop = Mockito.mock(EventLoop.class);
            Mockito.when(session.getDownstream().getSession().getChannel().eventLoop()).thenReturn(loop);
            Mockito.doAnswer(invocation -> network.handleJavaPacket(invocation.getArgument(0), MessageDirection.SERVERBOUND))
                    .when(session).sendDownstreamPacket(ArgumentMatchers.any(ServerboundKeepAlivePacket.class));

            PacketChannelImpl channel = new PacketChannelImpl(new IdentifierImpl(Key.key("x", "java")), true, ServerboundKeepAlivePacket.class);
            AtomicInteger own = register(network, channel, MessageHandler.State.HANDLED);
            network.send(channel, new JavaPacketMessage<>(new ServerboundKeepAlivePacket(1L)), MessageDirection.SERVERBOUND);

            ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
            Mockito.verify(loop).execute(task.capture());
            task.getValue().run();
            Mockito.verify(session).sendDownstreamPacket(ArgumentMatchers.any(ServerboundKeepAlivePacket.class));
            assertEquals(0, own.get(), "the sender's own handler would cancel the packet again");
        });
    }

    @Test
    void sendFromHandlerSkipsTheSendersHandlersAndThoseBefore() {
        mockContext(context -> {
            GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
            GeyserNetwork network = new GeyserNetwork(session);
            // Serverbound Bedrock sends are handled as if the client sent them, which runs the hooks again
            BedrockPacketHandler handler = Mockito.mock(BedrockPacketHandler.class);
            BedrockServerSession upstream = session.getUpstream().getSession();
            Mockito.when(upstream.getPacketHandler()).thenReturn(handler);
            List<AnimatePacket> reachedGeyser = new ArrayList<>();
            Mockito.when(handler.handlePacket(ArgumentMatchers.any())).thenAnswer(invocation -> {
                AnimatePacket hooked = (AnimatePacket) network.handleBedrockPacket(invocation.getArgument(0), MessageDirection.SERVERBOUND);
                if (hooked != null) {
                    reachedGeyser.add(hooked);
                }
                return null;
            });

            List<String> order = new ArrayList<>();
            PacketChannelImpl channel = extensionChannel("x");
            registerNamed(network, extensionChannel("w"), MessagePriority.FIRST, order, "w");
            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .serverbound(message -> {
                        order.add("x");
                        // Cancel and send it on: without skipping x this would recurse forever
                        network.send(channel, (Message<MessageBuffer>) message, MessageDirection.SERVERBOUND);
                        return MessageHandler.State.HANDLED;
                    })
                    .register();
            registerNamed(network, extensionChannel("y"), MessagePriority.LAST, order, "y");

            AnimatePacket packet = new AnimatePacket();
            network.send(extensionChannel("z"), new BedrockPacketMessage<>(packet), MessageDirection.SERVERBOUND);

            assertEquals(List.of("w", "x", "y"), order, "the resend should only reach handlers after x");
            assertEquals(List.of(packet), reachedGeyser);
        });
    }

    @Test
    void sentPacketEchoedByGeyserStillReachesTheSender() {
        mockContext(context -> {
            GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
            GeyserNetwork network = new GeyserNetwork(session);
            // Some translators send the client's packet object straight back
            Mockito.when(session.getUpstream().getSession().getPacketHandler().handlePacket(ArgumentMatchers.any())).thenAnswer(invocation -> {
                network.handleBedrockPacket(invocation.getArgument(0), MessageDirection.CLIENTBOUND);
                return null;
            });
            AtomicInteger clientbound = new AtomicInteger();
            PacketChannelImpl channel = extensionChannel("x");
            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .clientbound(message -> {
                        clientbound.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            network.send(channel, new BedrockPacketMessage<>(new AnimatePacket()), MessageDirection.SERVERBOUND);
            assertEquals(1, clientbound.get());
        });
    }

    @Test
    void clientboundJavaSendRunsTheHooks() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(gameStateSession());
            AtomicInteger seen = new AtomicInteger();
            PacketChannelImpl channel = new PacketChannelImpl(new IdentifierImpl(Key.key("y", "java")), true, ClientboundKeepAlivePacket.class);
            new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                    .clientbound(message -> {
                        seen.incrementAndGet();
                        return MessageHandler.State.HANDLED; // so the test doesn't need translators
                    })
                    .register();

            PacketChannelImpl sender = new PacketChannelImpl(new IdentifierImpl(Key.key("x", "java")), true, ClientboundKeepAlivePacket.class);
            network.send(sender, new JavaPacketMessage<>(new ClientboundKeepAlivePacket(1L)), MessageDirection.CLIENTBOUND);
            assertEquals(1, seen.get());
        });
    }

    private static void registerNamed(GeyserNetwork network, PacketChannelImpl channel, MessagePriority priority, List<String> order, String name) {
        new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> null, registration))
                .serverbound(priority, message -> {
                    order.add(name);
                    return MessageHandler.State.UNHANDLED;
                })
                .register();
    }

    // What PacketChannel.bedrock(extension, AnimatePacket.class) builds; the namespace stands in for the extension
    private static PacketChannelImpl extensionChannel(String extensionId) {
        return new PacketChannelImpl(new IdentifierImpl(Key.key(extensionId, "bedrock_packet")), false, AnimatePacket.class);
    }

    private static PacketChannelImpl bedrockChannel(String name) {
        return new PacketChannelImpl(id(name), false, AnimatePacket.class);
    }

    private static IdentifierImpl id(String name) {
        return new IdentifierImpl(Key.key("geyser_test", name));
    }

    private static GeyserSession gameStateSession() {
        GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(session.getDownstream().getSession().getPacketProtocol().getOutboundState())
                .thenReturn(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME);
        return session;
    }

    private static MessageHandler.State replaceWith(Object packet) {
        return Message.Packet.of(packet).replace(packet);
    }

    private static AtomicInteger register(GeyserNetwork network, PacketChannelImpl channel) {
        return register(network, channel, MessageHandler.State.UNHANDLED);
    }

    private static AtomicInteger register(GeyserNetwork network, PacketChannelImpl channel, MessageHandler.State result) {
        AtomicInteger count = new AtomicInteger();
        new NetworkDefinitionBuilder<Message<MessageBuffer>>(registration -> network.onRegister(channel, buffer -> (Message.Packet) out -> {}, registration))
                .serverbound(message -> {
                    count.incrementAndGet();
                    return result;
                })
                .register();
        return count;
    }
}
