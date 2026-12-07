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

import io.netty.buffer.Unpooled;
import net.kyori.adventure.key.Key;
import org.checkerframework.checker.nullness.qual.NonNull;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageCodec;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.message.ByteBufCodec;
import org.geysermc.geyser.network.message.ByteBufMessageBuffer;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundKeepAlivePacket;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class MessageDispatchTest {
    private static final String XUID_CHANNEL_ID = "geyser_test:xuid";
    private static final int CUSTOM_BEDROCK_PACKET_ID = 1000;

    private final NetworkChannel xuidChannel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("geyser_test", "xuid")), XuidMessage.class);
    private final NetworkChannel customBedrockChannel = new RawPacketChannelImpl(new IdentifierImpl(Key.key("geyser_test", "bedrock_raw_packet_1000")),
            false, CUSTOM_BEDROCK_PACKET_ID, MutableXuidMessage.class);

    @Test
    void handlersInvokedOncePerIncomingPayload() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));

            AtomicInteger decodeCount = new AtomicInteger();
            AtomicInteger handlerOneCount = new AtomicInteger();
            AtomicInteger handlerTwoCount = new AtomicInteger();

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, buffer -> {
                decodeCount.incrementAndGet();
                return new XuidMessage(buffer);
            }, registration))
                    .clientbound(message -> {
                        handlerOneCount.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, buffer -> {
                decodeCount.incrementAndGet();
                return new XuidMessage(buffer);
            }, registration))
                    .clientbound(message -> {
                        handlerTwoCount.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            assertFalse(network.handlePluginMessage(XUID_CHANNEL_ID, encode(ByteBufCodec.INSTANCE, new XuidMessage("test-xuid"))));

            assertEquals(1, decodeCount.get(), "Payload should be decoded exactly once per channel, not once per definition");
            assertEquals(1, handlerOneCount.get(), "Handler one should be invoked exactly once per incoming payload");
            assertEquals(1, handlerTwoCount.get(), "Handler two should be invoked exactly once per incoming payload");
        });
    }

    @Test
    void handlerMutationsFlowThroughLaterHandlers() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));

            NetworkChannel mutableChannel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("geyser_test", "mutable_xuid")), MutableXuidMessage.class);
            AtomicReference<String> seenLast = new AtomicReference<>();

            new NetworkDefinitionBuilder<MutableXuidMessage>(registration -> network.onRegister(mutableChannel, MutableXuidMessage::new, registration))
                    .clientbound(message -> {
                        assertEquals("xuid-test", message.xuid());
                        message.xuid("xuid-test-1");
                        return MessageHandler.State.MODIFIED;
                    })
                    .register();

            new NetworkDefinitionBuilder<MutableXuidMessage>(registration -> network.onRegister(mutableChannel, MutableXuidMessage::new, registration))
                    .clientbound(message -> {
                        seenLast.set(message.xuid());
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            network.handlePluginMessage("geyser_test:mutable_xuid", encode(ByteBufCodec.INSTANCE, new MutableXuidMessage("xuid-test")));

            assertEquals("xuid-test-1", seenLast.get(), "Handlers should observe modifications from earlier handlers");
        });
    }

    @Test
    void handledStopsLaterHandlers() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            AtomicInteger laterCalls = new AtomicInteger();

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> MessageHandler.State.HANDLED)
                    .register();
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        laterCalls.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            assertTrue(network.handlePluginMessage(XUID_CHANNEL_ID, encode(ByteBufCodec.INSTANCE, new XuidMessage("test-xuid"))));
            assertEquals(0, laterCalls.get());
        });
    }

    @Test
    void throwingHandlerIsLoggedAndSkipped() {
        mockContext(context -> {
            List<NetworkTestSessions.LoggedError> errors = new ArrayList<>();
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.recordingErrors(context, errors));
            RuntimeException failure = new RuntimeException("boom from extension code");
            AtomicInteger laterCalls = new AtomicInteger();

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        throw failure;
                    })
                    .register();
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        laterCalls.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            assertFalse(network.handlePluginMessage(XUID_CHANNEL_ID, encode(ByteBufCodec.INSTANCE, new XuidMessage("test-xuid"))));

            assertEquals(1, laterCalls.get(), "The other handlers should still run");
            assertEquals(1, errors.size());
            assertSame(failure, errors.get(0).error(), "The original cause must be logged");
            String message = errors.get(0).message();
            assertTrue(message.contains(XUID_CHANNEL_ID) && message.contains("clientbound") && message.contains("responsible party: 'geyser_test'"),
                    "The log should name the channel, direction and owner, but was: " + message);
        });
    }

    @Test
    void undecodablePayloadIsLoggedAndSkipped() {
        mockContext(context -> {
            List<NetworkTestSessions.LoggedError> errors = new ArrayList<>();
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.recordingErrors(context, errors));

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> MessageHandler.State.HANDLED)
                    .register();

            // A string length far beyond the payload must fail before allocating
            assertFalse(network.handlePluginMessage(XUID_CHANNEL_ID, new byte[] {(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0x07}));
            assertEquals(1, errors.size());
            assertTrue(errors.get(0).message().contains(XUID_CHANNEL_ID), "The log should name the channel, but was: " + errors.get(0).message());
        });
    }

    @Test
    void sendOnlyRegistrationAndUnregister() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));

            SessionDefineNetworkChannelsEvent.Registration sendOnly =
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration)).register();
            assertTrue(network.registeredChannels().contains(this.xuidChannel));
            assertTrue(network.pluginMessageChannels().contains(XUID_CHANNEL_ID), "Registered plugin message channels are announced to the server");
            assertFalse(network.handlePluginMessage(XUID_CHANNEL_ID, encode(ByteBufCodec.INSTANCE, new XuidMessage("test-xuid"))));

            sendOnly.unregister();
            sendOnly.unregister();
            assertTrue(network.registeredChannels().isEmpty());
            assertTrue(network.pluginMessageChannels().isEmpty());
        });
    }

    @Test
    void unknownBedrockPacketReachesRawChannelAndIsReencoded() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));

            new NetworkDefinitionBuilder<MutableXuidMessage>(registration -> network.onRegister(this.customBedrockChannel, MutableXuidMessage::new, registration))
                    .clientbound(message -> {
                        assertEquals("before", message.xuid());
                        message.xuid("after");
                        return MessageHandler.State.MODIFIED;
                    })
                    .register();

            BedrockPacket result = network.handleBedrockPacket(unknownPacket(CUSTOM_BEDROCK_PACKET_ID, new MutableXuidMessage("before")), MessageDirection.CLIENTBOUND);

            UnknownPacket replaced = assertInstanceOf(UnknownPacket.class, result);
            assertEquals(CUSTOM_BEDROCK_PACKET_ID, replaced.getPacketId());
            ByteBufMessageBuffer payload = new ByteBufMessageBuffer(ByteBufCodec.INSTANCE_LE, replaced.getPayload());
            assertEquals("after", new MutableXuidMessage(payload).xuid());
        });
    }

    @Test
    void handledCancelsPackets() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));

            new NetworkDefinitionBuilder<MutableXuidMessage>(registration -> network.onRegister(this.customBedrockChannel, MutableXuidMessage::new, registration))
                    .serverbound(message -> MessageHandler.State.HANDLED)
                    .register();

            // Typed channels match subclasses, so this one sees every Bedrock packet
            PacketChannel<BedrockPacket> everyPacket = new PacketChannelImpl<>(new IdentifierImpl(Key.key("geyser_test", "bedrock_packet_all")), false, BedrockPacket.class);
            new PacketDefinitionBuilder<BedrockPacket>(registration -> network.onRegisterPacket(everyPacket, registration))
                    .serverbound(packet -> packet instanceof TextPacket ? null : packet)
                    .register();

            assertNull(network.handleBedrockPacket(new TextPacket(), MessageDirection.SERVERBOUND));
            assertNull(network.handleBedrockPacket(unknownPacket(CUSTOM_BEDROCK_PACKET_ID, new MutableXuidMessage("x")), MessageDirection.SERVERBOUND));

            UnknownPacket otherId = unknownPacket(CUSTOM_BEDROCK_PACKET_ID + 1, new MutableXuidMessage("x"));
            assertSame(otherId, network.handleBedrockPacket(otherId, MessageDirection.SERVERBOUND), "Packets nobody cancelled pass unchanged");
        });
    }

    @Test
    void modifiedMessageWithoutContentIsNotACancel() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            NetworkChannel emptyChannel = new RawPacketChannelImpl(new IdentifierImpl(Key.key("geyser_test", "bedrock_raw_packet_1000")),
                    false, CUSTOM_BEDROCK_PACKET_ID, EmptyMessage.class);

            new NetworkDefinitionBuilder<EmptyMessage>(registration -> network.onRegister(emptyChannel, buffer -> new EmptyMessage(), registration))
                    .clientbound(message -> MessageHandler.State.MODIFIED)
                    .register();

            BedrockPacket result = network.handleBedrockPacket(unknownPacket(CUSTOM_BEDROCK_PACKET_ID, new EmptyMessage()), MessageDirection.CLIENTBOUND);
            UnknownPacket replaced = assertInstanceOf(UnknownPacket.class, result, "An empty encoding must still be sent");
            assertEquals(0, replaced.getPayload().readableBytes());
        });
    }

    @Test
    void javaPacketChannelCancelsPackets() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            PacketChannel<ServerboundKeepAlivePacket> keepAlive = new PacketChannelImpl<>(new IdentifierImpl(Key.key("geyser_test", "java_packet_keep_alive")), true,
                    ServerboundKeepAlivePacket.class);

            new PacketDefinitionBuilder<ServerboundKeepAlivePacket>(registration -> network.onRegisterPacket(keepAlive, registration))
                    .serverbound(packet -> packet.getPingId() == 1 ? null : packet)
                    .register();

            assertNull(network.handleJavaPacket(new ServerboundKeepAlivePacket(1), MessageDirection.SERVERBOUND));
            ServerboundKeepAlivePacket other = new ServerboundKeepAlivePacket(2);
            assertSame(other, network.handleJavaPacket(other, MessageDirection.SERVERBOUND));
            // Only serverbound handlers were registered
            ServerboundKeepAlivePacket clientbound = new ServerboundKeepAlivePacket(1);
            assertSame(clientbound, network.handleJavaPacket(clientbound, MessageDirection.CLIENTBOUND));
        });
    }

    @Test
    void packetHandlersCanReplacePackets() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            PacketChannel<TextPacket> text = new PacketChannelImpl<>(new IdentifierImpl(Key.key("geyser_test", "bedrock_packet_text")), false, TextPacket.class);

            TextPacket replacement = new TextPacket();
            new PacketDefinitionBuilder<TextPacket>(registration -> network.onRegisterPacket(text, registration))
                    .clientbound(MessagePriority.EARLY, packet -> replacement)
                    .register();
            List<TextPacket> seen = new ArrayList<>();
            new PacketDefinitionBuilder<TextPacket>(registration -> network.onRegisterPacket(text, registration))
                    .clientbound(MessagePriority.LATE, packet -> {
                        seen.add(packet);
                        return packet;
                    })
                    .register();

            assertSame(replacement, network.handleBedrockPacket(new TextPacket(), MessageDirection.CLIENTBOUND));
            assertEquals(List.of(replacement), seen, "Later handlers see the replacement");
        });
    }

    @Test
    void packetChannelsCannotBeDefinedWithMessages() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            PacketChannel<TextPacket> text = new PacketChannelImpl<>(new IdentifierImpl(Key.key("geyser_test", "bedrock_packet_text")), false, TextPacket.class);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(text, XuidMessage::new, registration)).register());
            assertTrue(ex.getMessage().contains("packet(channel)"), "message should point to packet(channel), but was: " + ex.getMessage());
        });
    }

    @Test
    void emptyNetworkPassesPacketsThrough() {
        mockContext(context -> {
            GeyserNetwork network = new GeyserNetwork(NetworkTestSessions.failOnError(context));
            TextPacket packet = new TextPacket();
            assertSame(packet, network.handleBedrockPacket(packet, MessageDirection.CLIENTBOUND));
            assertFalse(network.handlePluginMessage(XUID_CHANNEL_ID, new byte[0]));
        });
    }

    private static UnknownPacket unknownPacket(int id, Message<MessageBuffer> message) {
        UnknownPacket packet = new UnknownPacket();
        packet.setPacketId(id);
        packet.setPayload(Unpooled.wrappedBuffer(encode(ByteBufCodec.INSTANCE_LE, message)));
        return packet;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static byte[] encode(MessageCodec<ByteBufMessageBuffer> codec, Message<MessageBuffer> message) {
        ByteBufMessageBuffer buffer = new ByteBufMessageBuffer(codec, Unpooled.buffer());
        ((Message) message).encode(buffer);
        return buffer.serialize();
    }

    public record EmptyMessage() implements Message.Simple {

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
        }
    }

    public record XuidMessage(String xuid) implements Message.Simple {

        public XuidMessage(MessageBuffer buffer) {
            this(buffer.read(DataType.STRING));
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.STRING, this.xuid);
        }
    }

    public static final class MutableXuidMessage implements Message.Simple {
        private String xuid;

        public MutableXuidMessage(String xuid) {
            this.xuid = xuid;
        }

        public MutableXuidMessage(MessageBuffer buffer) {
            this(buffer.read(DataType.STRING));
        }

        public String xuid() {
            return this.xuid;
        }

        public void xuid(String xuid) {
            this.xuid = xuid;
        }

        @Override
        public void encode(@NonNull MessageBuffer buffer) {
            buffer.write(DataType.STRING, this.xuid);
        }
    }
}
