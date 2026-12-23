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
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.protocol.bedrock.packet.AnimatePacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.PacketFlag;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.event.GeyserEventBus;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;
import org.geysermc.geyser.extension.GeyserExtensionDescription;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.NetworkExceptionTest.XuidMessage;
import org.geysermc.geyser.network.message.ByteBufCodec;
import org.geysermc.geyser.network.message.ByteBufMessageBuffer;
import org.geysermc.geyser.registry.loader.ProviderRegistryLoader;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundKeepAlivePacket;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundCustomPayloadPacket;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.lang.reflect.Proxy;
import java.net.MalformedURLException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;

public class NetworkApiErgonomicsTest {
    private final NetworkChannel xuidChannel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("my_extension", "xuid")), XuidMessage.class);

    @Test
    void sendOnlyChannelEncodesWithoutHandlers() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkChannel channel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("my_extension", "number")), NumberMessage.class);

            // NumberMessage has two constructors, which only compiles without a bound on MessageFactory
            defineChannels(context, network, event -> event.define(channel, ByteBufCodec.INSTANCE, NumberMessage::new).register());
            network.send(channel, new NumberMessage(5), MessageDirection.SERVERBOUND);

            ArgumentCaptor<ServerboundCustomPayloadPacket> sent = ArgumentCaptor.forClass(ServerboundCustomPayloadPacket.class);
            Mockito.verify(session).sendDownstreamPacket(sent.capture());
            assertEquals("my_extension:number", sent.getValue().getChannel().asString());
            assertArrayEquals(new byte[] {0, 0, 0, 5}, sent.getValue().getData());
            // Incoming traffic on a send-only channel passes through untouched
            assertTrue(network.handleMessages(channel, List.of(new NumberMessage(5)), MessageDirection.CLIENTBOUND));
        });
    }

    @Test
    void packetChannelNeedsAHandler() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));
            NetworkChannel raw = new RawPacketChannelImpl(new IdentifierImpl(Key.key("x", "raw")), false, null, 1, Message.Packet.class);
            assertThrows(NetworkRegistrationException.class, () -> defineChannels(context, network, event -> event.define(raw, buffer -> (Message.Packet) out -> {}).register()));
            assertTrue(network.registeredChannels().isEmpty());
        });
    }

    @Test
    void pipelineCallsAccumulate() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));
            List<String> order = new ArrayList<>();

            defineChannels(context, network, event -> {
                event.define(this.xuidChannel, XuidMessage::new)
                        .clientbound(MessagePriority.FIRST, message -> {
                            order.add("first");
                            return MessageHandler.State.UNHANDLED;
                        })
                        .pipeline(pipeline -> pipeline.tag("first"))
                        .register();
                String name = event.define(this.xuidChannel, XuidMessage::new)
                        .clientbound(message -> {
                            order.add("tagged");
                            return MessageHandler.State.UNHANDLED;
                        })
                        .pipeline(pipeline -> pipeline.tag("tagged"))
                        .pipeline(pipeline -> pipeline.before("first"))
                        .register().name();
                assertEquals("my_extension:tagged", name, "a later pipeline() call must not drop the tag");
            });

            network.handleMessages(this.xuidChannel, List.of(new XuidMessage("abc")), MessageDirection.CLIENTBOUND);
            assertEquals(List.of("tagged", "first"), order, "a later pipeline() call must still apply its anchor");
        });
    }

    @Test
    void typedChannelReplacesAnImmutableJavaPacketWithoutCasts() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));
            PacketChannel<ClientboundKeepAlivePacket> channel = channel(extension("x"), "java", ClientboundKeepAlivePacket.class);

            defineChannels(context, network, event -> event.define(channel)
                    .clientbound(message -> message.replace(message.packet().withPingId(2L)))
                    .register());

            MinecraftPacket hooked = network.handleJavaPacket(new ClientboundKeepAlivePacket(1L), MessageDirection.CLIENTBOUND);
            assertEquals(new ClientboundKeepAlivePacket(2L), hooked);
        });
    }

    @Test
    void sendPacketNeedsNoChannel() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);
            Extension extension = extension("x");

            AnimatePacket packet = new AnimatePacket();
            network.sendPacket(extension, packet, MessageDirection.CLIENTBOUND);
            network.sendPacket(extension, packet, MessageDirection.CLIENTBOUND, PacketFlag.IMMEDIATE);

            Mockito.verify(session).sendUpstreamPacket(packet);
            Mockito.verify(session).sendUpstreamPacketImmediately(packet);
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> network.sendPacket(extension, "not a packet", MessageDirection.CLIENTBOUND));
            assertTrue(ex.getMessage().contains("java.lang.String"), "message should name the rejected type, but was: " + ex.getMessage());
        });
    }

    @Test
    void sendPacketSkipsTheSendersHandlers() {
        // Handlers loaded by the extension itself, and by another one, such as a library extension
        for (String loadedBy : List.of("x", "library")) {
            mockContext(context -> {
                GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));
                Extension x = extension("x");
                List<String> order = new ArrayList<>();

                defineChannels(context, network, event -> {
                    event.define(channel(x, "java", ClientboundKeepAlivePacket.class))
                            .clientbound(loadedBy(loadedBy, message -> {
                                order.add("x");
                                // Cancel and send it on: without skipping x this would recurse forever
                                network.sendPacket(x, message.packet(), MessageDirection.CLIENTBOUND);
                                return MessageHandler.State.HANDLED;
                            }))
                            .register();
                    event.define(channel(extension("y"), "java", ClientboundKeepAlivePacket.class))
                            .clientbound(MessagePriority.LAST, message -> {
                                order.add("y");
                                return MessageHandler.State.HANDLED; // so the test doesn't need translators
                            })
                            .register();
                });

                assertNull(network.handleJavaPacket(new ClientboundKeepAlivePacket(1L), MessageDirection.CLIENTBOUND));
                assertEquals(List.of("x", "y"), order, "handler loaded by " + loadedBy);
            });
        }
    }

    private static void defineChannels(GeyserMockContext context, GeyserNetwork network, Consumer<SessionDefineNetworkChannelsEvent> listener) {
        GeyserEventBus bus = context.mock(GeyserEventBus.class);
        Mockito.when(GeyserImpl.getInstance().getEventBus()).thenReturn(bus);
        Mockito.doAnswer(invocation -> {
            listener.accept(invocation.getArgument(0));
            return null;
        }).when(bus).fire(any());
        network.defineNetworkChannels(SessionDefineNetworkChannelsEvent.State.LOGGED_IN);
    }

    private static Extension extension(String id) {
        Extension extension = Mockito.mock(Extension.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(extension.description().id()).thenReturn(id);
        return extension;
    }

    // PacketChannel.java/bedrock(extension, type), through the real provider
    @SuppressWarnings("unchecked")
    private static <P> PacketChannel<P> channel(Extension extension, String platform, Class<P> type) {
        return (PacketChannel<P>) new ProviderRegistryLoader().load(new HashMap<>()).get(PacketChannel.class).create(extension, platform, type);
    }

    // The handler, as a class defined by the class loader of the given extension
    @SuppressWarnings("unchecked")
    private static <M extends Message<MessageBuffer>> MessageHandler.Sided<M> loadedBy(String extensionId, MessageHandler.Sided<M> handler) {
        try {
            GeyserExtensionDescription description = new GeyserExtensionDescription(extensionId, extensionId, "Main", 1, 0, 0, "1", List.of(), Map.of());
            ClassLoader loader = new GeyserExtensionClassLoader(null, NetworkApiErgonomicsTest.class.getClassLoader(), Path.of("."), description);
            return (MessageHandler.Sided<M>) Proxy.newProxyInstance(loader, new Class<?>[] {MessageHandler.Sided.class}, (proxy, method, args) -> method.invoke(handler, args));
        } catch (MalformedURLException e) {
            throw new AssertionError(e);
        }
    }

    public record NumberMessage(int number) implements Message<ByteBufMessageBuffer> {

        public NumberMessage(ByteBufMessageBuffer buffer) {
            this(buffer.buffer().readInt());
        }

        @Override
        public void encode(@NonNull ByteBufMessageBuffer buffer) {
            buffer.buffer().writeInt(this.number);
        }
    }
}
