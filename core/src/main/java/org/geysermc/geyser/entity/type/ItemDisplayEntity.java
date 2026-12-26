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

import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.type.DisplayModel;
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
        Item vanillaItem = custom ? similarItem(stack, item) : stack.asItem();
        CONTEXT.apply(propertyManager, context + 10 * DisplayModel.transform(vanillaItem));

        DisplayModel model = custom ? null : DisplayModel.of(session, stack.asItem(), context);
        setFlag(EntityFlag.ENCHANTED, model != null && hasGlint(stack)); // The client gives held items their own glint
        if (model != null) {
            showModel(model);
        } else {
            showItem(item, DisplayModel.hand(vanillaItem));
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

    /**
     * A vanilla item that the client holds like the custom one, with the display transforms that Java most likely uses for it.
     */
    private static Item similarItem(GeyserItemStack stack, ItemData item) {
        ItemDefinition definition = item.getDefinition();
        if (item.getBlockDefinition() != null || !definition.isComponentBased()) {
            return Items.STONE;
        }
        NbtMap components = definition.getComponentData().getCompound("components");
        NbtMap properties = components.getCompound("item_properties");
        if (components.containsKey("minecraft:block_placer") && !properties.containsKey("minecraft:icon")) {
            return stack.is(Items.PLAYER_HEAD) ? Items.PLAYER_HEAD : Items.STONE;
        }
        return properties.getBoolean("hand_equipped") ? Items.STICK : Items.PAPER;
    }
}
