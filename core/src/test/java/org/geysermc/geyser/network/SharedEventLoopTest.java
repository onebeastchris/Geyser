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

import io.netty.channel.DefaultEventLoop;
import net.kyori.adventure.key.Key;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageBuffer;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.scoreboard.network.util.EmptyGeyserLogger;
import org.geysermc.geyser.session.DownstreamSession;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.session.ClientNetworkSession;
import org.geysermc.mcprotocollib.protocol.MinecraftProtocol;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundKeepAlivePacket;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The local connections of several players share an event loop, which ends for good when a task on it throws.
 */
public class SharedEventLoopTest {
    private static final ServerboundKeepAlivePacket PACKET = new ServerboundKeepAlivePacket(1L);

    private final DefaultEventLoop eventLoop = new DefaultEventLoop();
    private final GeyserImpl geyser = Mockito.mock(GeyserImpl.class);

    @BeforeEach
    void setUp() throws Exception {
        Mockito.when(this.geyser.getLogger()).thenReturn(new EmptyGeyserLogger());
        // Static mocks only apply to the thread that creates them
        this.eventLoop.submit(() -> Mockito.mockStatic(GeyserImpl.class).when(GeyserImpl::getInstance).thenReturn(this.geyser)).sync();
    }

    @AfterEach
    void tearDown() {
        this.eventLoop.shutdownGracefully(0, 0, TimeUnit.SECONDS);
    }

    @Test
    void failingHandlerDoesNotDisconnectOtherPlayers() throws Exception {
        ClientNetworkSession connection = this.sendWithFailingHandler(new IllegalStateException("bug in a handler"));
        Mockito.verify(connection).send(PACKET); // The handler is skipped
    }

    @Test
    void endlessResendingDoesNotDisconnectOtherPlayers() throws Exception {
        this.sendWithFailingHandler(new StackOverflowError());
    }

    private ClientNetworkSession sendWithFailingHandler(Throwable failure) throws Exception {
        ClientNetworkSession connection = Mockito.mock(ClientNetworkSession.class, Mockito.RETURNS_DEEP_STUBS);
        GeyserSession session = this.session(connection);
        PacketChannelImpl channel = new PacketChannelImpl(new IdentifierImpl(Key.key("my_extension", "keep_alive")), true, ServerboundKeepAlivePacket.class);
        new NetworkDefinitionBuilder<Message.PacketWrapped<MessageBuffer, Object>>(registration -> session.getNetwork().onRegister(channel, buffer -> null, registration))
                .serverbound(message -> {
                    throw sneaky(failure);
                })
                .register();

        ClientNetworkSession otherConnection = Mockito.mock(ClientNetworkSession.class, Mockito.RETURNS_DEEP_STUBS);
        GeyserSession otherSession = this.session(otherConnection);

        session.sendDownstreamPacket(PACKET);
        this.eventLoop.submit(() -> {}).sync();
        assertFalse(this.eventLoop.isShuttingDown(), "the event loop of both players should keep running");

        otherSession.sendDownstreamPacket(PACKET);
        this.eventLoop.submit(() -> {}).sync();
        Mockito.verify(otherConnection).send(PACKET);
        return connection;
    }

    private GeyserSession session(ClientNetworkSession connection) throws Exception {
        Mockito.when(connection.getChannel().eventLoop()).thenReturn(this.eventLoop);
        MinecraftProtocol protocol = Mockito.mock(MinecraftProtocol.class);
        Mockito.when(protocol.getOutboundState()).thenReturn(ProtocolState.GAME);

        GeyserSession session = Mockito.mock(GeyserSession.class);
        Mockito.doCallRealMethod().when(session).sendDownstreamPacket(Mockito.any(Packet.class));
        GeyserNetwork network = new GeyserNetwork(session);
        Mockito.when(session.getNetwork()).thenReturn(network);
        set(session, "geyser", this.geyser);
        set(session, "protocol", protocol);
        set(session, "downstream", new DownstreamSession(session, connection));
        return session;
    }

    private static void set(GeyserSession session, String name, Object value) throws Exception {
        Field field = GeyserSession.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(session, value);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneaky(Throwable throwable) throws T {
        throw (T) throwable;
    }
}
