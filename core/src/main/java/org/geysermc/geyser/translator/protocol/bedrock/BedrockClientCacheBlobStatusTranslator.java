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

package org.geysermc.geyser.translator.protocol.bedrock;

import org.cloudburstmc.protocol.bedrock.packet.ClientCacheBlobStatusPacket;
import org.cloudburstmc.protocol.bedrock.packet.ClientCacheMissResponsePacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.Translator;

/**
 * The chunk blobs the client is missing, and those it has.
 */
@Translator(packet = ClientCacheBlobStatusPacket.class)
public class BedrockClientCacheBlobStatusTranslator extends PacketTranslator<ClientCacheBlobStatusPacket> {

    @Override
    public void translate(GeyserSession session, ClientCacheBlobStatusPacket packet) {
        if (!session.getChunkBlobCache().isEnabled()) {
            // Only a session that gets cached chunks has a use for this packet; for others it stays illegal, as in CodecProcessor
            session.getGeyser().getLogger().error("Illegal packet from " + session.bedrockUsername() + ": "
                + packet.getClass().getSimpleName() + " without the chunk cache enabled");
            session.disconnect("Invalid packet received!");
            session.forciblyCloseUpstream();
            return;
        }
        ClientCacheMissResponsePacket response = session.getChunkBlobCache().onBlobStatus(packet.getAcks(), packet.getNaks());
        if (response != null) {
            session.sendUpstreamPacket(response);
        }
    }
}
