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

import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerType;
import org.geysermc.geyser.inventory.Container;
import org.geysermc.geyser.session.GeyserSession;

/**
 * Uses the block the player interacted with if possible. Otherwise, uses a virtual container on clients that support them,
 * and a fake block on older clients.
 */
public class CompatibleInventoryHolder extends InventoryHolder {
    private final BlockInventoryHolder blockHolder;
    private final VirtualInventoryHolder virtualHolder = new VirtualInventoryHolder();

    public CompatibleInventoryHolder(BlockInventoryHolder blockHolder) {
        this.blockHolder = blockHolder;
    }

    public static boolean usesVirtualContainer(GeyserSession session, Container container) {
        return !container.isUsingRealBlock() && VirtualInventoryHolder.isSupported(session);
    }

    @Override
    public boolean canReuseContainer(GeyserSession session, Container container, Container previous) {
        if (usesVirtualContainer(session, previous)) {
            return virtualHolder.canReuseContainer(session, container, previous);
        }
        return blockHolder.canReuseContainer(session, container, previous);
    }

    @Override
    public boolean prepareInventory(GeyserSession session, Container container) {
        if (blockHolder.canUseRealBlock(session, container)) {
            return true;
        }
        if (VirtualInventoryHolder.isSupported(session)) {
            return virtualHolder.prepareInventory(session, container);
        }
        return blockHolder.prepareInventory(session, container);
    }

    @Override
    public void openInventory(GeyserSession session, Container container) {
        if (usesVirtualContainer(session, container)) {
            virtualHolder.openInventory(session, container);
        } else {
            blockHolder.openInventory(session, container);
        }
    }

    @Override
    public void closeInventory(GeyserSession session, Container container, ContainerType containerType) {
        if (usesVirtualContainer(session, container)) {
            virtualHolder.closeInventory(session, container, containerType);
        } else {
            blockHolder.closeInventory(session, container, containerType);
        }
    }
}
