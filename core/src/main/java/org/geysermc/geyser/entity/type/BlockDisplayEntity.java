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

package org.geysermc.geyser.entity.type;

import com.google.common.collect.Iterables;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.registry.mappings.BuiltInMappings;
import org.geysermc.geyser.registry.type.DisplayModel;
import org.geysermc.geyser.registry.type.GeyserBedrockBlock;
import org.geysermc.geyser.registry.type.ItemDisplay.Hand;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.registry.type.ItemMappings;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;

import java.util.Collection;
import java.util.Set;

public class BlockDisplayEntity extends HeldDisplayEntity {
    /**
     * Blocks that Java doesn't draw either.
     */
    private static final Set<Block> INVISIBLE = Set.of(Blocks.AIR, Blocks.CAVE_AIR, Blocks.VOID_AIR, Blocks.BARRIER, Blocks.LIGHT,
        Blocks.STRUCTURE_VOID, Blocks.MOVING_PISTON, Blocks.WATER, Blocks.LAVA, Blocks.BUBBLE_COLUMN);

    public BlockDisplayEntity(EntitySpawnContext context) {
        super(context);
    }

    public void setBlockState(IntEntityMetadata metadata) {
        BlockState state = BlockState.of(metadata.getPrimitiveValue());
        if (INVISIBLE.contains(state.block())) {
            showItem(ItemData.AIR, Hand.BLOCK, BlockDisplayPose.NONE);
            return;
        }

        GeyserBedrockBlock block = session.getBlockMappings().getBedrockBlock(state);
        String name = block.getState().getString("name");
        boolean custom = !name.startsWith("minecraft:");
        DisplayModel model = custom && !BuiltInMappings.isBuiltIn(name) ? null : DisplayModel.of(session, state);
        if (model != null) {
            showModel(model);
            return;
        }
        if (custom) {
            showCustomBlock(state, name, block);
            return;
        }

        // What's left looks the same in all states or is drawn in code, so the client can hold the item
        ItemMapping mapping = session.getItemMappings().getMapping(state.block().asItem());
        showItem(ItemData.builder()
            .definition(mapping.getBedrockDefinition())
            .damage(mapping.getBedrockData())
            .count(1)
            .blockDefinition(mapping.getBedrockBlockDefinition())
            .build(), mapping.getDisplay().hand(), BlockDisplayPose.of(session, state));
    }

    /**
     * The client keeps the first model it makes of an item and uses it for all states of the block. Crossbows can be loaded
     * with an item, so it makes another model for each of those. It does that for all items, which allows a model per state.
     */
    private void showCustomBlock(BlockState state, String name, GeyserBedrockBlock block) {
        ItemMappings mappings = session.getItemMappings();
        Collection<ItemDefinition> items = mappings.getItemDefinitions().values();
        String loadedItem = Iterables.get(items, state.javaId() % items.size()).getIdentifier();
        showItem(ItemData.builder()
            .definition(mappings.getDefinition(name))
            .count(1)
            .blockDefinition(block)
            .tag(NbtMap.builder()
                .putCompound("chargedItem", NbtMap.builder().putString("Name", loadedItem).putByte("Count", (byte) 1).build())
                .build())
            .build(), Hand.BLOCK, BlockDisplayPose.NONE);
    }
}
