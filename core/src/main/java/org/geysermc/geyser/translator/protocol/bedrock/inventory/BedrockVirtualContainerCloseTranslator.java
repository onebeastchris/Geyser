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

package org.geysermc.geyser.translator.protocol.bedrock.inventory;

import org.cloudburstmc.protocol.bedrock.packet.VirtualContainerClosePacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.inventory.Inventory;
import org.geysermc.geyser.inventory.InventoryHolder;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.Translator;
import org.geysermc.geyser.util.InventoryUtils;

import java.util.concurrent.TimeUnit;

/**
 * The client reports the end of a virtual container session: the player closed it, it answers our close request,
 * or it refused to open it. Until we confirm, the client won't open any other container.
 */
@Translator(packet = VirtualContainerClosePacket.class)
public class BedrockVirtualContainerCloseTranslator extends PacketTranslator<VirtualContainerClosePacket> {

    @Override
    public void translate(GeyserSession session, VirtualContainerClosePacket packet) {
        GeyserImpl.getInstance().getLogger().debug(session, packet.toString());

        long sessionId = packet.getSessionId();
        // Clients only send CLOSED; a stale or repeated close (e.g. the answer to a request for a refused open) is ignored
        if (packet.getKind() != VirtualContainerClosePacket.Kind.CLOSED || sessionId != session.getOpenVirtualContainerSessionId()) {
            return;
        }

        VirtualContainerClosePacket confirm = new VirtualContainerClosePacket();
        confirm.setSessionId(sessionId);
        confirm.setKind(VirtualContainerClosePacket.Kind.CONFIRMED);
        confirm.setCause(VirtualContainerClosePacket.Cause.UNKNOWN);
        session.sendUpstreamPacket(confirm);

        session.setOpenVirtualContainerSessionId(0);
        // A virtual container screen also closes while the sleep flag is set
        session.getPlayerInventory().restoreSleepFlag(session);
        session.setClosingInventory(false);
        session.setPendingOrCurrentBedrockInventoryId(-1);

        InventoryHolder<? extends Inventory> holder = session.getInventoryHolder();
        if (holder == null) {
            // We must wait until current inventory is closed to ensure the form displays
            // and is not immediately closed by the client
            session.getFormCache().resendAfterContainerClose();
            return;
        }

        if (holder.inventory().getVirtualContainerSessionId() != sessionId) {
            // We asked the client to close it to open the current one
            InventoryUtils.openPendingInventory(session);
            return;
        }

        holder.inventory().setDisplayed(false);
        switch (packet.getCause()) {
            case USER_BUSY, CLIENT_NOT_READY -> {
                // The client refused to open it for now (another screen is open or still loading); the Java server expects it open
                if (holder.containerOpenAttempts() < 7) {
                    holder.incrementContainerOpenAttempts();
                    holder.pending(true);
                    session.scheduleInEventLoop(() -> {
                        if (session.getInventoryHolder() == holder && holder.pending()) {
                            InventoryUtils.openPendingInventory(session);
                        }
                    }, 150, TimeUnit.MILLISECONDS);
                    return;
                }
                GeyserImpl.getInstance().getLogger().warning(session.bedrockUsername() + " exceeded 7 attempts to open a virtual container!");
            }
            case INVALID_CONTENTS, UI_CREATION_FAILED ->
                GeyserImpl.getInstance().getLogger().debug(session, "Client could not show virtual container: " + packet.getCause());
            default -> {
                // The player closed it
            }
        }

        InventoryUtils.sendJavaContainerClose(holder);
        InventoryUtils.closeInventory(session, holder, false);
    }
}
