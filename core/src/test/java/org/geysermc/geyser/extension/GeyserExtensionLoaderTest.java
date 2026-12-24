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

package org.geysermc.geyser.extension;

import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import javax.tools.ToolProvider;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GeyserExtensionLoaderTest {
    private static final String SOURCE = """
        import org.geysermc.geyser.api.extension.Extension;
        import org.geysermc.geyser.api.network.*;
        import org.geysermc.geyser.api.network.message.Message;
        import org.cloudburstmc.protocol.bedrock.packet.TextPacket;

        public class Main implements Extension {
            public final NetworkChannel plugin = NetworkChannel.of(this, "channel", String.class);
            public final NetworkChannel packet = PacketChannel.bedrock(this, TextPacket.class);
            public final NetworkChannel raw = RawPacketChannel.bedrock(this, 9, Message.Packet.class);
        }
        """;

    @Test
    void networkChannelsCanBeCreatedInFields(@TempDir(cleanup = CleanupMode.NEVER) Path folder) throws Exception {
        Path source = Files.writeString(folder.resolve("Main.java"), SOURCE);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, "-proc:none", "-cp", System.getProperty("java.class.path"), "-d", folder.toString(), source.toString()));
        try (OutputStream file = Files.newOutputStream(Files.createDirectory(folder.resolve("extensions")).resolve("test.jar")); JarOutputStream jar = new JarOutputStream(file)) {
            jar.putNextEntry(new JarEntry("Main.class"));
            jar.write(Files.readAllBytes(folder.resolve("Main.class")));
            jar.putNextEntry(new JarEntry("extension.yml"));
            jar.write("id: test\nname: Test\nmain: Main\napi: 2.9.0\nversion: 1".getBytes());
        }

        try (FakeConnection connection = new FakeConnection()) {
            GeyserImpl geyser = GeyserImpl.getInstance();
            Mockito.doReturn(folder).when(geyser.getBootstrap()).getConfigFolder();
            Mockito.doCallRealMethod().when(geyser).geyserApiVersion();
            GeyserExtensionManager manager = new GeyserExtensionManager();
            Mockito.doReturn(manager).when(geyser).extensionManager();
            manager.init();

            assertEquals(List.of(), connection.log.errors);
            Extension extension = manager.extension("test");
            assertEquals("test:channel", extension.getClass().getField("plugin").get(extension).toString().replaceAll(".*(test:channel).*", "$1"));
        }
    }
}
