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

import org.geysermc.mcprotocollib.protocol.data.game.inventory.ContainerType;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;

class VirtualInventoryHolderTest {
    @Test
    void integratedPackPrefixIsRemoved() {
        assertEquals("Shop", VirtualInventoryHolder.title("§z§4§rShop", ContainerType.GENERIC_9X4));
    }

    @Test
    void shortTitleIsKept() {
        assertEquals("Shop", VirtualInventoryHolder.title("Shop", null));
    }

    @Test
    void longTitleIsCutAtTheByteLimitWithoutSplittingCharacters() {
        // "é" is 2 bytes; 129 of them are 258 bytes, so 128 fit
        String title = VirtualInventoryHolder.title("é".repeat(129), ContainerType.GENERIC_9X3);
        assertEquals("é".repeat(128), title);
        assertEquals(256, title.getBytes(StandardCharsets.UTF_8).length);

        // A 4-byte emoji that would straddle the limit is dropped whole
        String emoji = VirtualInventoryHolder.title("a".repeat(254) + "\uD83D\uDE00", null);
        assertEquals("a".repeat(254), emoji);
    }
}
