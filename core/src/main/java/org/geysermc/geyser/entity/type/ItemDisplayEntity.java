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

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.type.DisplayModel;
import org.geysermc.geyser.registry.type.ItemDisplay;
import org.geysermc.geyser.registry.type.ItemDisplay.Hand;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.ItemEnchantments;

public class ItemDisplayEntity extends HeldDisplayEntity {
    /**
     * The id of the Java display context, plus 10 times {@link DisplayModel#transform}.
     */
    public static final IntProperty CONTEXT = integer("context");

    /**
     * Player heads with a skin are custom blocks, whose model is in the middle of the block.
     */
    private static final ItemDisplay CUSTOM_HEAD = new ItemDisplay(Hand.BLOCK, null);
    private static final BlockDisplayPose CUSTOM_HEAD_POSE = new BlockDisplayPose(0, 0, Vector3f.from(0, -0.25f, 0));

    /**
     * Java turns a statue upside down as an item, and its display transforms turn it back in most contexts.
     */
    private static final BlockDisplayPose GOLEM_STATUE_POSE = new BlockDisplayPose(180, 180, Vector3f.from(0, 0.5f, 0));

    private EntityMetadata<ItemStack, ?> item;
    private int context;

    public ItemDisplayEntity(EntitySpawnContext context) {
        super(context);
    }

    public void setItem(EntityMetadata<ItemStack, ?> metadata) {
        this.item = metadata;
        GeyserItemStack stack = GeyserItemStack.from(session, metadata.getValue());
        ItemData item = ItemTranslator.translateToBedrock(session, stack);
        ItemMapping mapping = stack.asItem().toBedrockDefinition(stack.getAllComponents(), session.getItemMappings());
        boolean custom = !item.getDefinition().equals(mapping.getBedrockDefinition())
            || BlockRegistries.CUSTOM_BLOCK_ITEM_OVERRIDES.get().containsKey(stack.asItem().javaIdentifier().toString());
        ItemDisplay display = custom ? customDisplay(stack, item) : mapping.getDisplay();
        CONTEXT.apply(propertyManager, context + 10 * DisplayModel.transform(custom ? similarItem(display) : stack.asItem()));

        DisplayModel model = custom ? null : DisplayModel.of(session, stack.asItem(), context, hasGlint(stack));
        if (model != null) {
            showModel(model);
        } else if (display.state() != null) {
            showItem(item, display.hand(), BlockDisplayPose.of(session, BlockState.of(display.state())));
        } else if (display.hand() == Hand.GOLEM_STATUE) {
            showItem(item, display.hand(), GOLEM_STATUE_POSE);
        } else {
            showItem(item, display.hand(), display == CUSTOM_HEAD ? CUSTOM_HEAD_POSE : BlockDisplayPose.NONE);
        }
    }

    private static boolean hasGlint(GeyserItemStack stack) {
        Boolean glint = stack.getComponent(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE);
        ItemEnchantments enchantments = stack.getComponent(DataComponentTypes.ENCHANTMENTS);
        return glint != null ? glint : enchantments != null && !enchantments.getEnchantments().isEmpty();
    }

    public void setContext(ByteEntityMetadata metadata) {
        context = metadata.getPrimitiveValue();
        if (item != null) {
            setItem(item); // Java shows some items as an icon, but only in some contexts
        }
    }

    private static ItemDisplay customDisplay(GeyserItemStack stack, ItemData item) {
        ItemDefinition definition = item.getDefinition();
        if (item.getBlockDefinition() != null || !definition.isComponentBased()) {
            return ItemDisplay.BLOCK;
        }
        NbtMap components = definition.getComponentData().getCompound("components");
        NbtMap properties = components.getCompound("item_properties");
        if (components.containsKey("minecraft:block_placer") && !properties.containsKey("minecraft:icon")) {
            return stack.is(Items.PLAYER_HEAD) ? CUSTOM_HEAD : ItemDisplay.BLOCK;
        }
        return properties.getBoolean("hand_equipped") ? ItemDisplay.TOOL : ItemDisplay.ICON;
    }

    /**
     * A vanilla item with the display transforms that Java most likely uses for a custom one.
     */
    private static Item similarItem(ItemDisplay display) {
        if (display == CUSTOM_HEAD) {
            return Items.PLAYER_HEAD;
        }
        return switch (display.hand()) {
            case FLAT -> Items.PAPER;
            case HANDHELD -> Items.STICK;
            default -> Items.STONE;
        };
    }
}
