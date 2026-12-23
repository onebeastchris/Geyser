/*
 * Copyright (c) 2025-2026 GeyserMC. http://geysermc.org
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
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkDispatchException;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.api.network.message.MessagePriority;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.scoreboard.network.util.EmptyGeyserLogger;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NetworkExceptionTest {
    private final NetworkChannel xuidChannel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("my_extension", "xuid")), XuidMessage.class);

    @Test
    void registeringWithoutAnyHandlerThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                            .register()
            );

            assertNull(ex.source(), "no channel was involved yet, so blame should be unattributed");
            assertTrue(ex.getMessage().contains("clientbound") && ex.getMessage().contains("serverbound") && ex.getMessage().contains("bidirectional"), "the message should tell the user what to call instead, but was: " + ex.getMessage());
            assertTrue(ex.getMessage().startsWith("[Geyser Network API]"), "messages should be tagged so log readers can grep them, but was: " + ex.getMessage());
        });
    }

    @Test
    void mixingBidirectionalAndSidedThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            // The public Sided/Bidirectional interfaces prevent chaining both, but a misbehaving
            // implementation could still reach the underlying builder and set both fields. Validate
            // the safety net through the impl directly.
            NetworkDefinitionBuilder<XuidMessage> builder = new NetworkDefinitionBuilder<>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration));
            builder.bidirectional((message, direction) -> MessageHandler.State.UNHANDLED);
            builder.clientbound(message -> MessageHandler.State.UNHANDLED);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, builder::register);

            assertTrue(ex.getMessage().contains("bidirectional") && ex.getMessage().contains("clientbound"), "message should name both conflicting kinds, but was: " + ex.getMessage());
        });
    }

    @Test
    void doubleRegisterThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkDefinitionBuilder<XuidMessage> builder = new NetworkDefinitionBuilder<>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration));
            builder.clientbound(message -> MessageHandler.State.UNHANDLED).register();

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, builder::register);
            assertTrue(ex.getMessage().contains("already"), "message should make the duplicate call obvious, but was: " + ex.getMessage());
        });
    }

    @Test
    void blankPipelineTagThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                            .clientbound(message -> MessageHandler.State.UNHANDLED)
                            .pipeline(pipeline -> pipeline.tag("   "))
                            .register()
            );

            assertTrue(ex.getMessage().contains("blank"), "message should explain the blank tag rule, but was: " + ex.getMessage());
        });
    }

    @Test
    void rawJavaSendInWrongProtocolStateBlamesExtension() {
        mockContext(context -> {
            GeyserSession session = Mockito.mock(GeyserSession.class, Mockito.RETURNS_DEEP_STUBS);
            Mockito.when(session.getDownstream().getSession().getPacketProtocol().getOutboundState())
                    .thenReturn(org.geysermc.mcprotocollib.protocol.data.ProtocolState.GAME);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkChannel javaPacketChannel = new RawPacketChannelImpl(
                    new IdentifierImpl(Key.key("my_extension", "java_raw_packet_configuration_2")),
                    true,
                    ProtocolState.CONFIGURATION,
                    2,
                    Message.Packet.class
            );

            Message.Packet packet = buffer -> {};
            NetworkDispatchException ex = assertThrows(NetworkDispatchException.class, () ->
                    network.send(javaPacketChannel, packet, MessageDirection.SERVERBOUND));

            assertEquals("my_extension", ex.source(), "the channel's namespace should be attributed");
            assertTrue(ex.getMessage().contains("CONFIGURATION") && ex.getMessage().contains("GAME"), "message should name both states, but was: " + ex.getMessage());
            assertTrue(ex.getMessage().contains("my_extension:java_raw_packet_configuration_2"), "message should include the channel identifier so logs are actionable, but was: " + ex.getMessage());
        });
    }

    @Test
    void missingPipelineAnchorFallsBackToPriority() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            AtomicInteger calls = new AtomicInteger();
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        calls.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .pipeline(pipeline -> pipeline.before("other_extension:does-not-exist"))
                    .register();

            network.handleMessages(this.xuidChannel, List.of(new XuidMessage("test-xuid")), MessageDirection.CLIENTBOUND);
            assertEquals(1, calls.get(), "a handler anchored to a missing handler should still run, placed by priority");
        });
    }

    @Test
    void duplicateTagThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> MessageHandler.State.UNHANDLED)
                    .pipeline(pipeline -> pipeline.tag("filter"))
                    .register();

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                            .clientbound(message -> MessageHandler.State.UNHANDLED)
                            .pipeline(pipeline -> pipeline.tag("filter"))
                            .register());

            assertEquals("my_extension", ex.source());
            assertTrue(ex.getMessage().contains("my_extension:filter"), "message should name the duplicate handler, but was: " + ex.getMessage());
        });
    }

    @Test
    void handlerExceptionIsLoggedWithBlameAndDispatchContinues() {
        mockContext(context -> {
            CapturingLogger logger = capture(context);
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));

            RuntimeException handlerFailure = new RuntimeException("boom from extension code");
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(MessagePriority.FIRST, message -> {
                        throw handlerFailure;
                    })
                    .register();
            AtomicInteger later = new AtomicInteger();
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        later.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            assertTrue(network.handleMessages(this.xuidChannel, List.of(new XuidMessage("test-xuid")), MessageDirection.CLIENTBOUND),
                    "a throwing handler must not cancel the message");
            assertTrue(network.handleMessages(this.xuidChannel, List.of(new XuidMessage("test-xuid")), MessageDirection.CLIENTBOUND));
            assertEquals(2, later.get(), "handlers after the throwing one still run");

            assertEquals(1, logger.errors.size(), "the first failure is logged in full, repeats only in debug, but got: " + logger.errors);
            assertSame(handlerFailure, logger.causes.get(0), "original cause must be preserved for stack-trace forensics");
            String error = logger.errors.get(0);
            assertTrue(error.contains("(source: 'my_extension')"), "blame should be the extension, but was: " + error);
            assertTrue(error.contains("RuntimeException"), "message should call out the thrown exception type, but was: " + error);
            assertTrue(error.contains("my_extension:xuid"), "message should include the channel identifier, but was: " + error);
            assertTrue(error.contains("clientbound"), "message should name the direction, but was: " + error);
            assertEquals(1, logger.debugs.size());
        });
    }

    @Test
    void undecodableMessageSkipsTheHandler() {
        mockContext(context -> {
            CapturingLogger logger = capture(context);
            GeyserNetwork network = new GeyserNetwork(context.mock(GeyserSession.class));

            AtomicInteger calls = new AtomicInteger();
            new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                    .clientbound(message -> {
                        calls.incrementAndGet();
                        return MessageHandler.State.UNHANDLED;
                    })
                    .register();

            // A string length prefix claiming far more bytes than follow
            network.handleCustomPayload("my_extension:xuid", new byte[] {(byte) 0xFF, 0x01});

            assertEquals(0, calls.get(), "a message that can't be decoded is not handed to the handler");
            assertEquals(1, logger.errors.size());
            assertTrue(logger.errors.get(0).contains("The data is malformed"), "malformed input should not be blamed on the handler alone, but was: " + logger.errors.get(0));
        });
    }

    static CapturingLogger capture(GeyserMockContext context) {
        CapturingLogger logger = new CapturingLogger();
        Mockito.when(context.mockOrSpy(GeyserImpl.class).getLogger()).thenReturn(logger);
        return logger;
    }

    static class CapturingLogger extends EmptyGeyserLogger {
        final List<String> errors = new ArrayList<>();
        final List<Throwable> causes = new ArrayList<>();
        final List<String> debugs = new ArrayList<>();

        @Override
        public void error(String message, Throwable error) {
            this.errors.add(message);
            this.causes.add(error);
        }

        @Override
        public void debug(String message) {
            this.debugs.add(message);
        }
    }

    @Test
    void unattributedExceptionsOmitBlameSuffix() {
        NetworkRegistrationException ex = new NetworkRegistrationException(null, "anonymous failure");
        assertTrue(ex.getMessage().startsWith("[Geyser Network API] anonymous failure"));
        assertFalse(ex.getMessage().contains("(source:"), "no source means no blame suffix");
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
}
