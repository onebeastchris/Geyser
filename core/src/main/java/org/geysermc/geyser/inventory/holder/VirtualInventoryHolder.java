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


package org.geysermc.geyser.inventory.holder;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.cloudburstmc.protocol.bedrock.packet.VirtualContainerClosePacket;
import org.cloudburstmc.protocol.bedrock.packet.VirtualContainerOpenPacket;
import org.geysermc.geyser.inventory.Container;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.inventory.InventoryTranslator;

import java.nio.charset.StandardCharsets;

/**
 * Shows generic containers as Bedrock virtual containers (26.70+): one packet with the full contents, no fake block.
 * The client keeps the session until we confirm its close, see BedrockVirtualContainerCloseTranslator.
 */
public class VirtualInventoryHolder extends InventoryHolder {
    /**
     * Bedrock rejects longer titles (in UTF-8 bytes).
     */
    private static final int MAX_TITLE_BYTES = 256;

    public static boolean isSupported(GeyserSession session) {
        return GameProtocol.is26_70orHigher(session.protocolVersion());
    }

    @Override
    public boolean canReuseContainer(GeyserSession session, Container container, Container previous) {
        // Type, size and title already match; only a container that is a virtual container can be kept open
        return previous.getVirtualContainerSessionId() != 0;
    }

    @Override
    public boolean prepareInventory(GeyserSession session, Container container) {
        return true;
    }

    @Override
    public void openInventory(GeyserSession session, Container container) {
        // A new id for every open: the client rejects ids it has seen before
        long sessionId = session.nextVirtualContainerSessionId();
        container.setVirtualContainerSessionId(sessionId);
        session.setOpenVirtualContainerSessionId(sessionId);

        VirtualContainerOpenPacket packet = new VirtualContainerOpenPacket();
        packet.setContainerId(container.getBedrockId());
        packet.setSessionId(sessionId);
        packet.setTitle(title(container.getTitle(), container.getContainerType()));
        int size = container.getSize() - InventoryTranslator.PLAYER_INVENTORY_SIZE;
        for (int i = 0; i < size; i++) {
            packet.getSlots().add(container.getItem(i).getItemData(session));
        }
        session.sendUpstreamPacket(packet);
    }

    @Override
    public void closeInventory(GeyserSession session, Container container, ContainerType containerType) {
        long sessionId = container.getVirtualContainerSessionId();
        // Only ask once, and only while the client still holds this session; it answers with a close of its own
        if (sessionId == 0 || sessionId != session.getOpenVirtualContainerSessionId() || !container.isDisplayed()) {
            return;
        }

        VirtualContainerClosePacket packet = new VirtualContainerClosePacket();
        packet.setSessionId(sessionId);
        packet.setKind(VirtualContainerClosePacket.Kind.REQUEST);
        packet.setCause(VirtualContainerClosePacket.Cause.SERVER_REQUESTED);
        session.sendUpstreamPacket(packet);
    }

    static String title(String title, org.geysermc.mcprotocollib.protocol.data.game.inventory.@Nullable ContainerType javaType) {
        // The integrated pack prefix only matters for chest screens; virtual containers size themselves
        String prefix = Container.getIntegratedPackTitlePrefix(javaType);
        if (!prefix.isEmpty() && title.startsWith(prefix)) {
            title = title.substring(prefix.length());
        }

        if (title.getBytes(StandardCharsets.UTF_8).length <= MAX_TITLE_BYTES) {
            return title;
        }
        StringBuilder builder = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < title.length(); ) {
            int codePoint = title.codePointAt(i);
            int length = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + length > MAX_TITLE_BYTES) {
                break;
            }
            builder.appendCodePoint(codePoint);
            bytes += length;
            i += Character.charCount(codePoint);
        }
        return builder.toString();
    }
}
