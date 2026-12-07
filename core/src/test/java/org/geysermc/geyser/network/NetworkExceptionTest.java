/*
 * Copyright (c) 2025 GeyserMC. http://geysermc.org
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
import org.geysermc.geyser.api.network.NetworkChannel;
import org.geysermc.geyser.api.network.NetworkRegistrationException;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.message.DataType;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.api.network.message.MessageHandler;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.network.message.ByteBufCodec;
import org.geysermc.geyser.network.message.ByteBufMessageBuffer;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class NetworkExceptionTest {
    private final NetworkChannel xuidChannel = new ExternalNetworkChannel(new IdentifierImpl(Key.key("my_extension", "xuid")), XuidMessage.class);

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
    void rawJavaPacketChannelWithoutProtocolStateBlamesExtension() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            // Build a Java packet channel directly so we don't have to spin up the provider registry.
            NetworkChannel javaPacketChannel = new RawPacketChannelImpl(
                    new IdentifierImpl(Key.key("my_extension", "java_raw_packet_2")),
                    true,
                    2,
                    XuidMessage.class
            );

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(javaPacketChannel, XuidMessage::new, registration))
                            .clientbound(message -> MessageHandler.State.UNHANDLED)
                            .register()
            );

            assertEquals("my_extension", ex.source(), "the channel's namespace should be attributed");
            assertTrue(ex.getMessage().contains("protocolState"), "message should tell the user exactly which builder call to add, but was: " + ex.getMessage());
            assertTrue(ex.getMessage().contains("my_extension:java_raw_packet_2"), "message should include the channel identifier so logs are actionable, but was: " + ex.getMessage());
            assertTrue(ex.getMessage().contains("responsible party: 'my_extension'"), "the blame suffix should name the responsible party, but was: " + ex.getMessage());
        });
    }

    @Test
    void missingPipelineAnchorThrowsAndNamesTheAnchor() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(this.xuidChannel, XuidMessage::new, registration))
                            .clientbound(message -> MessageHandler.State.UNHANDLED)
                            .pipeline(pipeline -> pipeline.before("does-not-exist"))
                            .register()
            );

            assertEquals("my_extension", ex.source());
            assertTrue(ex.getMessage().contains("does-not-exist"), "message should name the missing anchor tag, but was: " + ex.getMessage());
            assertTrue(ex.getMessage().contains("before"), "message should name whether before or after was used, but was: " + ex.getMessage());
        });
    }

    @Test
    void bedrockPacketChannelWithProtocolStateThrows() {
        mockContext(context -> {
            GeyserSession session = context.mock(GeyserSession.class);
            GeyserNetwork network = new GeyserNetwork(session);

            NetworkChannel bedrockPacketChannel = new RawPacketChannelImpl(new IdentifierImpl(Key.key("my_extension", "bedrock_raw_packet_1000")), false, 1000, XuidMessage.class);

            NetworkRegistrationException ex = assertThrows(NetworkRegistrationException.class, () ->
                    new NetworkDefinitionBuilder<XuidMessage>(registration -> network.onRegister(bedrockPacketChannel, XuidMessage::new, registration))
                            .protocolState(ProtocolState.GAME)
                            .clientbound(message -> MessageHandler.State.UNHANDLED)
                            .register()
            );

            assertEquals("my_extension", ex.source());
            assertTrue(ex.getMessage().contains("protocolState"), "message should name the builder call to remove, but was: " + ex.getMessage());
        });
    }

    @Test
    void boundedStringRejectsLongerStrings() {
        ByteBufMessageBuffer written = ByteBufCodec.INSTANCE.createBuffer();
        DataType.string(16).write(ByteBufCodec.INSTANCE, written, "geyser");
        byte[] bytes = written.serialize();

        assertEquals("geyser", DataType.string(6).read(ByteBufCodec.INSTANCE, ByteBufCodec.INSTANCE.createBuffer(bytes)));
        assertThrows(IllegalArgumentException.class, () -> DataType.string(5).read(ByteBufCodec.INSTANCE, ByteBufCodec.INSTANCE.createBuffer(bytes)));
    }

    @Test
    void unattributedExceptionsOmitBlameSuffix() {
        NetworkRegistrationException ex = new NetworkRegistrationException(null, "anonymous failure");
        assertTrue(ex.getMessage().startsWith("[Geyser Network API] anonymous failure"));
        assertFalse(ex.getMessage().contains("responsible party"), "no source means no blame suffix");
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
