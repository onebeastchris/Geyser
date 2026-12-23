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
package org.geysermc.geyser.network.bedrock;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultEventLoopGroup;
import io.netty.channel.EventLoop;
import io.netty.channel.local.LocalAddress;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalServerChannel;
import io.netty.handler.codec.ByteToMessageDecoder;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.BedrockServerSession;
import org.cloudburstmc.protocol.bedrock.PacketDirection;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec;
import org.cloudburstmc.protocol.bedrock.netty.codec.packet.BedrockPacketCodec_v3;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.common.util.VarInts;
import org.geysermc.api.Geyser;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.GeyserResources;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.AuthType;
import org.geysermc.geyser.api.network.RemoteServer;
import org.geysermc.geyser.event.GeyserEventBus;
import org.geysermc.geyser.extension.GeyserExtensionClassLoader;
import org.geysermc.geyser.extension.GeyserExtensionDescription;
import org.geysermc.geyser.network.GeyserServerInitializer;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.registry.populator.DataComponentRegistryPopulator;
import org.geysermc.geyser.registry.java.BuiltInJavaRegistries;
import org.geysermc.geyser.scoreboard.network.util.EmptyGeyserLogger;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.SessionManager;
import org.geysermc.geyser.session.auth.AuthData;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.geysermc.geyser.text.GeyserLocale;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaCustomPayloadTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaLoginFinishedTranslator;
import org.geysermc.mcprotocollib.auth.GameProfile;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.network.packet.PacketRegistry;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftCodec;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftPacket;
import org.geysermc.mcprotocollib.protocol.data.ProtocolState;
import org.geysermc.mcprotocollib.protocol.packet.configuration.clientbound.ClientboundFinishConfigurationPacket;
import org.geysermc.mcprotocollib.protocol.packet.configuration.serverbound.ServerboundFinishConfigurationPacket;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundCustomPayloadPacket;
import org.geysermc.mcprotocollib.protocol.packet.handshake.serverbound.ClientIntentionPacket;
import org.geysermc.mcprotocollib.protocol.packet.login.clientbound.ClientboundLoginFinishedPacket;
import org.geysermc.mcprotocollib.protocol.packet.login.serverbound.ServerboundHelloPacket;
import org.geysermc.mcprotocollib.protocol.packet.login.serverbound.ServerboundLoginAcknowledgedPacket;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * A real {@link GeyserSession} between a fake Bedrock client and a fake Java server, all in this JVM. Both sides talk
 * to Geyser in bytes over in-memory Netty channels, each on its own thread, just as in production.
 * <p>
 * Usage: create it, {@link #onDefine} your channels, {@link #connect()}, then {@link #join()} to get past the login.
 * Call {@link #settle()} before looking at results, as most things happen on other threads.
 */
public final class FakeConnection implements AutoCloseable {
    public static final BedrockCodec CODEC = GameProtocol.getBedrockCodec(GameProtocol.DEFAULT_BEDROCK_PROTOCOL);

    /** The packets that reached Geyser's own translators, of the types given to {@link #translate}. */
    public final List<Object> translated = new CopyOnWriteArrayList<>();
    public final List<BedrockPacket> clientReceived = new CopyOnWriteArrayList<>();
    /** The same packets as bytes, without the packet ID. */
    public final List<byte[]> clientReceivedBytes = new CopyOnWriteArrayList<>();
    public final List<Packet> serverReceived = new CopyOnWriteArrayList<>();
    public final RecordingLogger log = new RecordingLogger();

    private final DefaultEventLoopGroup bedrockGroup = new DefaultEventLoopGroup(1);
    private final DefaultEventLoopGroup serverGroup = new DefaultEventLoopGroup(1);
    private final GeyserEventBus eventBus = new GeyserEventBus();
    // Not separate subscribers, which the event bus calls in no particular order
    private final List<Consumer<SessionDefineNetworkChannelsEvent>> listeners = new CopyOnWriteArrayList<>();
    private final GeyserImpl geyser = Mockito.mock(GeyserImpl.class, Mockito.RETURNS_DEEP_STUBS);
    private final LocalAddress javaAddress = new LocalAddress("java-" + UUID.randomUUID());
    private final FakeJavaServer server = new FakeJavaServer();
    private final CountDownLatch joined = new CountDownLatch(1);
    private Initializer initializer;
    private Channel client;
    private GeyserSession session;
    private volatile AssertionError listenerFailure;

    public FakeConnection() {
        Mockito.doReturn(log).when(geyser).getLogger();
        Mockito.doReturn(eventBus).when(geyser).eventBus();
        Mockito.doReturn(eventBus).when(geyser).getEventBus();
        Mockito.doReturn(new SessionManager()).when(geyser).getSessionManager();
        Mockito.doReturn(null).when(geyser).getSkinUploader();
        Mockito.doAnswer(call -> GeyserResources.DEFAULT.getResourceOrNull(call.getArgument(0))).when(geyser.getBootstrap()).getResourceOrNull(Mockito.anyString());
        Mockito.doAnswer(call -> GeyserResources.DEFAULT.getResourceOrThrow(call.getArgument(0))).when(geyser.getBootstrap()).getResourceOrThrow(Mockito.anyString());
        Mockito.doReturn(Path.of(System.getProperty("java.io.tmpdir"))).when(geyser.getBootstrap()).getConfigFolder();
        Mockito.doReturn(javaAddress).when(geyser.getBootstrap()).getSocketAddress();
        Mockito.doAnswer(InvocationOnMock::callRealMethod).when(geyser).provider(Mockito.any(), Mockito.any(Object[].class));
        RemoteServer remoteServer = Mockito.mock(RemoteServer.class);
        Mockito.when(remoteServer.address()).thenReturn("127.0.0.1");
        Mockito.when(remoteServer.authType()).thenReturn(AuthType.ONLINE);
        Mockito.doReturn(remoteServer).when(geyser).defaultRemoteServer();
        Mockito.when(geyser.config().java().authType()).thenReturn(AuthType.ONLINE);
        // Real statics instead of Mockito's, which only apply to the thread that set them
        setStatic(GeyserImpl.class, "instance", geyser);
        setStatic(Geyser.class, "api", geyser);
        eventBus.subscribe(extension("test"), SessionDefineNetworkChannelsEvent.class, event -> listeners.forEach(listener -> listener.accept(event)));

        loadRegistries();
        Registries.JAVA_PACKET_TRANSLATORS.register(ClientboundLoginFinishedPacket.class, new JavaLoginFinishedTranslator());
        Registries.JAVA_PACKET_TRANSLATORS.register(ClientboundCustomPayloadPacket.class, new JavaCustomPayloadTranslator());
    }

    // The few that creating a session needs, as loading all of them takes long
    private void loadRegistries() {
        if (Registries.WAYPOINT_STYLE_MAPPINGS.loaded()) {
            return;
        }
        DataComponentRegistryPopulator.load(GeyserResources.DEFAULT);
        GeyserLocale.init(geyser.getBootstrap());
        BuiltInJavaRegistries.bootstrap();
        Registries.BLOCK_ENTITIES.load();
        Registries.WAYPOINT_STYLE_MAPPINGS.load();
    }

    /** An extension with this ID. */
    public static Extension extension(String id) {
        Extension extension = Mockito.mock(Extension.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(extension.description().id()).thenReturn(id);
        return extension;
    }

    /** The given lambda, but as a class of the given extension, loaded by its class loader like the ones in its jar. */
    @SuppressWarnings("unchecked")
    public static <T> T classOf(String extensionId, Class<? super T> type, T lambda) {
        try {
            GeyserExtensionDescription description = new GeyserExtensionDescription(extensionId, extensionId, "Main", 2, 13, 0, "1", List.of(), Map.of());
            ClassLoader loader = new GeyserExtensionClassLoader(null, FakeConnection.class.getClassLoader(), Path.of("."), description);
            InvocationHandler handler = (proxy, method, args) -> method.isDefault() ? InvocationHandler.invokeDefault(proxy, method, args) : call(method, lambda, args);
            return (T) Proxy.newProxyInstance(loader, new Class<?>[] {type}, handler);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static Object call(Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * Listens to the event of every state, as the given extension. Listeners run in the order they are added. If one
     * fails, so does the test.
     */
    public FakeConnection onDefine(Extension extension, Consumer<SessionDefineNetworkChannelsEvent> listener) {
        listeners.add(event -> {
            try {
                listener.accept(event);
            } catch (Throwable t) {
                listenerFailure = new AssertionError("The listener of " + extension.description().id() + " failed", t);
            }
        });
        return this;
    }

    /** {@link #onDefine} for one state only. */
    public FakeConnection onDefine(Extension extension, SessionDefineNetworkChannelsEvent.State state, Consumer<SessionDefineNetworkChannelsEvent> listener) {
        return onDefine(extension, event -> {
            if (event.state() == state) {
                listener.accept(event);
            }
        });
    }

    /** Replaces Geyser's own handling of these packets, Bedrock or Java, with recording them in {@link #translated}. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public FakeConnection translate(Class<?>... packets) {
        for (Class packet : packets) {
            PacketTranslator<Object> translator = new PacketTranslator<>() {
                @Override
                public void translate(GeyserSession session, Object packet) {
                    translated.add(packet);
                }
            };
            if (BedrockPacket.class.isAssignableFrom(packet)) {
                Registries.BEDROCK_PACKET_TRANSLATORS.register(packet, (PacketTranslator) translator);
            } else {
                Registries.JAVA_PACKET_TRANSLATORS.register(packet, (PacketTranslator) translator);
            }
        }
        return this;
    }

    /** Connects the Bedrock client. Nothing is sent yet and there is no Java connection. */
    public FakeConnection connect() {
        initializer = new Initializer();
        LocalAddress address = new LocalAddress("bedrock-" + UUID.randomUUID());
        new ServerBootstrap().group(bedrockGroup).channel(LocalServerChannel.class).childHandler(new ChannelInitializer<>() {
            @Override
            protected void initChannel(Channel channel) throws Exception {
                initializer.attach(channel);
            }
        }).bind(address).syncUninterruptibly();
        client = new Bootstrap().group(serverGroup).channel(LocalChannel.class).handler(new ChannelInboundHandlerAdapter())
                .connect(address).syncUninterruptibly().channel();
        settle();
        if (session == null) {
            throw new AssertionError("Geyser did not create a session: " + log.messages, log.errors.isEmpty() ? null : log.errors.getFirst());
        }
        return this;
    }

    /** Completes the Bedrock login, then joins the Java server up to the game state. */
    public FakeConnection join() {
        BedrockClientData clientData = Mockito.mock(BedrockClientData.class, Mockito.RETURNS_DEEP_STUBS);
        Mockito.when(clientData.getLanguageCode()).thenReturn("en_US");
        session.setClientData(clientData);
        session.setAuthData(new AuthData("Player", new UUID(1, 2), "1234", 0, "none"));
        bedrockSession().setPacketHandler(new UpstreamPacketHandler(geyser, session));
        new ServerBootstrap().group(serverGroup).channel(LocalServerChannel.class).childHandler(server).bind(javaAddress).syncUninterruptibly();
        session.authenticate("Player");
        await(joined, "joining the Java server");
        settle();
        return this;
    }

    public GeyserSession session() {
        return session;
    }

    public BedrockServerSession bedrockSession() {
        return session.getUpstream().getSession();
    }

    /** The thread that reads the client's packets. */
    public EventLoop bedrockThread() {
        return bedrockSession().getPeer().getChannel().eventLoop();
    }

    /** The thread that sends packets to the Java server. */
    public EventLoop javaThread() {
        return session.getDownstream().getSession().getChannel().eventLoop();
    }

    /** The bytes of a packet, without its ID. */
    public static byte[] encode(BedrockPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        CODEC.tryEncode(CODEC.createHelper(), buffer, packet);
        return ByteBufUtil.getBytes(buffer);
    }

    public static int id(Class<? extends BedrockPacket> packet) {
        return CODEC.getPacketDefinition(packet).getId();
    }

    /** The bytes of a packet, without its ID. */
    public static byte[] encode(MinecraftPacket packet) {
        ByteBuf buffer = Unpooled.buffer();
        packet.serialize(buffer);
        return ByteBufUtil.getBytes(buffer);
    }

    public void clientSends(BedrockPacket packet) {
        clientSends(id(packet.getClass()), encode(packet));
    }

    public void clientSends(int packetId, byte[] body) {
        ByteBuf buffer = Unpooled.buffer();
        VarInts.writeUnsignedInt(buffer, packetId);
        client.writeAndFlush(ByteBufUtil.getBytes(buffer.writeBytes(body))).syncUninterruptibly();
    }

    /** From the Java server, in the state it is in. */
    public void serverSends(MinecraftPacket packet) {
        server.send(packet);
    }

    /** Whether Geyser has closed the client's connection. */
    public boolean kicked() {
        return !client.isOpen();
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> serverReceived(Class<T> type) {
        return (List<T>) serverReceived.stream().filter(type::isInstance).toList();
    }

    @SuppressWarnings("unchecked")
    public <T> List<T> clientReceived(Class<T> type) {
        return (List<T>) clientReceived.stream().filter(type::isInstance).toList();
    }

    /** Waits until everything sent so far has arrived. */
    public void settle() {
        for (int round = 0; round < 4; round++) {
            await(serverGroup.next());
            if (session != null) {
                if (bedrockThread() instanceof EventLoop loop && !loop.isShuttingDown()) {
                    loop.execute(() -> flush(bedrockSession().getPeer()));
                }
                await(session.getTickEventLoop());
                if (session.getDownstream() != null && session.getDownstream().getSession().getChannel() != null) {
                    await(javaThread());
                }
            }
            await(bedrockGroup.next());
        }
    }

    private static void await(EventLoop loop) {
        CountDownLatch latch = new CountDownLatch(1);
        loop.execute(latch::countDown);
        await(latch, "a thread");
    }

    private static void await(CountDownLatch latch, String what) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for " + what);
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    // Packets to the client are otherwise sent in batches, a few milliseconds later
    private static void flush(BedrockPeer peer) {
        try {
            Method method = BedrockPeer.class.getDeclaredMethod("flushPacketQueue");
            method.setAccessible(true);
            method.invoke(peer);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void setStatic(Class<?> type, String name, Object value) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public void close() {
        try {
            if (session != null && !session.isClosed()) {
                session.disconnect("test over");
            }
            if (client != null) {
                client.close().syncUninterruptibly();
                settle();
            }
        } finally {
            bedrockGroup.shutdownGracefully(0, 100, TimeUnit.MILLISECONDS);
            serverGroup.shutdownGracefully(0, 100, TimeUnit.MILLISECONDS);
            if (initializer != null) {
                initializer.getEventLoopGroup().shutdownGracefully(0, 100, TimeUnit.MILLISECONDS);
            }
            setStatic(GeyserImpl.class, "instance", null);
        }
        if (listenerFailure != null) {
            throw listenerFailure;
        }
    }

    private final class Initializer extends GeyserServerInitializer {
        private Initializer() {
            super(FakeConnection.this.geyser, "Player thread");
        }

        // What initChannel does for real connections, without RakNet, encryption and batches
        private void attach(Channel channel) throws Exception {
            channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND);
            BedrockPeer peer = createPeer(channel);
            channel.pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    if (msg instanceof BedrockPacketWrapper wrapper) {
                        ByteBuf bytes = wrapper.getPacketBuffer().slice();
                        VarInts.readUnsignedInt(bytes); // The packet ID
                        clientReceivedBytes.add(ByteBufUtil.getBytes(bytes));
                    }
                    ctx.write(msg, promise);
                }
            });
            // The client writes byte arrays, as Netty may merge buffers and nothing here splits packets
            channel.pipeline().addLast(new ChannelInboundHandlerAdapter() {
                @Override
                public void channelRead(ChannelHandlerContext ctx, Object msg) {
                    ctx.fireChannelRead(Unpooled.wrappedBuffer((byte[]) msg));
                }
            });
            channel.pipeline().addLast(BedrockPacketCodec.NAME, new BedrockPacketCodec_v3());
            channel.pipeline().addLast(new ChannelOutboundHandlerAdapter() {
                @Override
                public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                    if (msg instanceof BedrockPacketWrapper wrapper) {
                        clientReceived.add(wrapper.getPacket());
                    }
                    ctx.write(msg, promise);
                }
            });
            channel.pipeline().addLast(BedrockPeer.NAME, peer);
            postInitChannel(channel);
            ((GeyserBedrockPeer) peer).setProxiedAddress(new InetSocketAddress("127.0.0.1", 1));
            peer.setCodec(CODEC);
        }

        @Override
        public BedrockServerSession createSession0(BedrockPeer peer, int subClientId) {
            return super.createSession0(peer, subClientId);
        }

        @Override
        public void initSession(BedrockServerSession bedrockServerSession) {
            super.initSession(bedrockServerSession);
            session = ((LoggingPacketHandler) bedrockServerSession.getPacketHandler()).session;
        }
    }

    private final class FakeJavaServer extends ChannelInitializer<Channel> {
        private volatile Channel channel;
        private volatile ProtocolState state = ProtocolState.HANDSHAKE;

        @Override
        protected void initChannel(Channel channel) {
            this.channel = channel;
            channel.pipeline().addLast(new ByteToMessageDecoder() {
                @Override
                protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
                    in.markReaderIndex();
                    int length = VarInts.readUnsignedInt(in);
                    if (in.readableBytes() < length) {
                        in.resetReaderIndex();
                        return;
                    }
                    ByteBuf frame = in.readSlice(length);
                    receive(registry().createServerboundPacket(VarInts.readUnsignedInt(frame), frame));
                }
            });
        }

        private PacketRegistry registry() {
            return MinecraftCodec.CODEC.getCodec(state);
        }

        private void receive(Packet packet) {
            serverReceived.add(packet);
            if (packet instanceof ClientIntentionPacket) {
                state = ProtocolState.LOGIN;
            } else if (packet instanceof ServerboundHelloPacket) {
                send(new ClientboundLoginFinishedPacket(new GameProfile(new UUID(3, 4), "Player"), new UUID(5, 6)));
            } else if (packet instanceof ServerboundLoginAcknowledgedPacket) {
                state = ProtocolState.CONFIGURATION;
                send(new ClientboundFinishConfigurationPacket());
            } else if (packet instanceof ServerboundFinishConfigurationPacket) {
                state = ProtocolState.GAME;
                joined.countDown();
            }
        }

        private void send(MinecraftPacket packet) {
            ByteBuf body = Unpooled.buffer();
            VarInts.writeUnsignedInt(body, registry().getClientboundId(packet));
            packet.serialize(body);
            ByteBuf frame = Unpooled.buffer();
            VarInts.writeUnsignedInt(frame, body.readableBytes());
            channel.writeAndFlush(frame.writeBytes(body)).syncUninterruptibly();
        }
    }

    /** Keeps everything logged at warning level or above. */
    public static final class RecordingLogger extends EmptyGeyserLogger implements GeyserLogger {
        public final List<String> messages = new CopyOnWriteArrayList<>();
        public final List<Throwable> errors = new CopyOnWriteArrayList<>();

        @Override
        public void severe(String message) {
            messages.add(message);
        }

        @Override
        public void severe(String message, Throwable error) {
            error(message, error);
        }

        @Override
        public void error(String message) {
            messages.add(message);
        }

        @Override
        public void error(String message, Throwable error) {
            messages.add(message);
            errors.add(error);
        }

        @Override
        public void warning(String message) {
            messages.add(message);
        }
    }
}
