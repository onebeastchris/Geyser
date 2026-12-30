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

package org.geysermc.geyser.registry.populator;

import org.cloudburstmc.protocol.bedrock.data.BlockPropertyData;
import org.geysermc.geyser.api.block.custom.CustomBlockData;
import org.geysermc.geyser.level.block.GeyserCustomBlockComponents;
import org.geysermc.geyser.level.block.GeyserCustomBlockData;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ItemRegistryPopulatorTest {

    /**
     * The client only knows the item of a block under 255 minus the id of the block.
     */
    @Test
    void customBlockItemsHaveTheIdOfTheirBlock() {
        CustomBlockData block = new GeyserCustomBlockData.Builder().name("test").components(new GeyserCustomBlockComponents.Builder().build()).build();
        CustomBlockRegistryPopulator.BLOCK_ID.set(CustomBlockRegistryPopulator.START_OFFSET + 3);
        BlockPropertyData sent = CustomBlockRegistryPopulator.generateBlockPropertyData(block, GameProtocol.DEFAULT_BEDROCK_PROTOCOL);

        assertEquals(10003, sent.getProperties().getCompound("vanilla_block_data").getInt("block_id"));
        assertEquals(-9748, ItemRegistryPopulator.blockItemId(List.of(sent), block.identifier()));
    }
}
