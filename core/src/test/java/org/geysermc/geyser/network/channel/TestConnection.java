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

package org.geysermc.geyser.network.channel;

import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.TextPacket;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent;
import org.geysermc.geyser.api.event.bedrock.SessionDefineNetworkChannelsEvent.State;
import org.geysermc.geyser.network.bedrock.FakeConnection;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.player.ClientboundSetHealthPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Shortcuts for {@link FakeConnection}. */
final class TestConnection {
    /**
     * Joins and only then registers channels, so handlers don't get what Geyser itself sends while joining. That is
     * removed from the connection as well.
     */
    static FakeConnection joined(Consumer<SessionDefineNetworkChannelsEvent> listener) {
        List<SessionDefineNetworkChannelsEvent> events = new ArrayList<>();
        FakeConnection connection = new FakeConnection().onDefine(FakeConnection.extension("a"), State.LOGGED_IN, events::add)
            .translate(TextPacket.class, ClientboundSetHealthPacket.class).connect().join();
        connection.clientReceived.clear();
        connection.clientReceivedBytes.clear();
        connection.serverReceived.clear();
        connection.log.messages.clear();
        connection.log.errors.clear();
        listener.accept(events.getFirst());
        return connection;
    }

    /** The bytes of the last packet of this class that the client has received. */
    static byte[] receivedBytes(FakeConnection connection, Class<? extends BedrockPacket> packet) {
        int index = connection.clientReceived.lastIndexOf(connection.clientReceived(packet).getLast());
        return connection.clientReceivedBytes.get(index);
    }

    private TestConnection() {
    }
}
