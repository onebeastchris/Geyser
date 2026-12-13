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

package org.geysermc.geyser.session.cache;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.geysermc.geyser.entity.attribute.GeyserAttributeType;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.inventory.item.Potion;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.enchantment.EnchantmentComponent;
import org.geysermc.geyser.item.type.BlockItem;
import org.geysermc.geyser.item.type.BoatItem;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.item.type.SpawnEggItem;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.block.type.DoorBlock;
import org.geysermc.geyser.level.block.type.TrapDoorBlock;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.tags.BlockTag;
import org.geysermc.geyser.session.cache.tags.ItemTag;
import org.geysermc.geyser.util.BlockUtils;
import org.geysermc.geyser.util.ItemUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.AdventureModePredicate;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Consumable;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponents;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Equippable;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.FoodProperties;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.PotionContents;

import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * What a Java client decides, client-side, for each step of a right click (MultiPlayerGameMode#performUseItemOn,
 * MultiPlayerGameMode#useItem and Minecraft#startUseItem). Each step either stops the click or goes on to the next step.
 * Steps that depend on data Geyser doesn't have are {@link Step#UNKNOWN}.
 */
public final class JavaClickRules {
    public enum Step {
        STOPS,
        GOES_ON,
        UNKNOWN
    }

    /**
     * Items whose Java use on a block never passes: it either works or fails (MinecartItem, ArmorStandItem,
     * EndCrystalItem, HangingEntityItem, BrushItem, FlintAndSteelItem, FireChargeItem#useOn).
     */
    private static final Set<Item> USE_ON_NEVER_PASSES = Set.of(Items.MINECART, Items.CHEST_MINECART, Items.FURNACE_MINECART,
        Items.TNT_MINECART, Items.HOPPER_MINECART, Items.COMMAND_BLOCK_MINECART, Items.ARMOR_STAND, Items.END_CRYSTAL,
        Items.PAINTING, Items.ITEM_FRAME, Items.GLOW_ITEM_FRAME, Items.BRUSH, Items.FLINT_AND_STEEL, Items.FIRE_CHARGE);

    /**
     * Items whose Java class replaces Item#use, so their components don't decide the use.
     */
    private static final Set<Item> OWN_USE = Set.of(Items.GLASS_BOTTLE, Items.BOW, Items.CROSSBOW, Items.EGG, Items.BLUE_EGG,
        Items.BROWN_EGG, Items.MAP, Items.ENDER_EYE, Items.ENDER_PEARL, Items.EXPERIENCE_BOTTLE, Items.FIREWORK_ROCKET,
        Items.FISHING_ROD, Items.CARROT_ON_A_STICK, Items.WARPED_FUNGUS_ON_A_STICK, Items.GOAT_HORN, Items.KNOWLEDGE_BOOK,
        Items.SPLASH_POTION, Items.LINGERING_POTION, Items.LILY_PAD, Items.FROGSPAWN, Items.SNOWBALL, Items.SPYGLASS,
        Items.TRIDENT, Items.WIND_CHARGE, Items.WRITABLE_BOOK, Items.WRITTEN_BOOK, Items.BUCKET, Items.WATER_BUCKET,
        Items.LAVA_BUCKET, Items.PUFFERFISH_BUCKET, Items.SALMON_BUCKET, Items.COD_BUCKET, Items.TROPICAL_FISH_BUCKET,
        Items.AXOLOTL_BUCKET, Items.TADPOLE_BUCKET, Items.SULFUR_CUBE_BUCKET);

    /**
     * Items whose Java use always succeeds (thrown items, fishing rod, empty map, books, spyglass).
     */
    private static final Set<Item> USE_ALWAYS_SUCCEEDS = Set.of(Items.EGG, Items.BLUE_EGG, Items.BROWN_EGG, Items.ENDER_PEARL,
        Items.EXPERIENCE_BOTTLE, Items.SPLASH_POTION, Items.LINGERING_POTION, Items.SNOWBALL, Items.WIND_CHARGE,
        Items.FISHING_ROD, Items.MAP, Items.SPYGLASS, Items.WRITABLE_BOOK, Items.WRITTEN_BOOK);

    private JavaClickRules() {
    }

    /**
     * Sneaking skips the block step when either hand holds something.
     */
    public static boolean blockStepSkipped(GeyserSession session) {
        return session.isSneaking()
            && (!session.getPlayerInventory().getItemInHand().isEmpty() || !session.getPlayerInventory().getOffhand().isEmpty());
    }

    public static boolean mayBuild(GeyserSession session) {
        return session.getGameMode() == GameMode.SURVIVAL || session.getGameMode() == GameMode.CREATIVE;
    }

    /**
     * Player#canEat: the player isn't hungry only when the food bar is full, and creative and spectator players are
     * invulnerable. Unlike Bedrock, the difficulty doesn't matter.
     */
    public static boolean canEat(GeyserSession session, boolean alwaysEdible) {
        if (alwaysEdible || session.getGameMode() == GameMode.CREATIVE || session.getGameMode() == GameMode.SPECTATOR) {
            return true;
        }
        AttributeData food = session.getPlayerEntity().getAttributes().get(GeyserAttributeType.HUNGER);
        return food == null || food.getValue() < GeyserAttributeType.HUNGER.getMaximum();
    }

    /**
     * Clicking a block with one hand: the block step, then the item's use on the block.
     */
    public static Step blockClick(GeyserSession session, HandSlot hand, GeyserItemStack item, BlockState state, Direction face) {
        Step block = blockStep(session, hand, item, state, face);
        if (block == Step.STOPS) {
            return Step.STOPS;
        }
        Step use = itemUseOn(session, hand, item, state, face);
        if (use == Step.STOPS) {
            return Step.STOPS;
        }
        return block == Step.GOES_ON && use == Step.GOES_ON ? Step.GOES_ON : Step.UNKNOWN;
    }

    /**
     * The block's own reaction to a click with an item in the given hand (BlockState#useItemOn), and for the main hand,
     * without an item (BlockState#useWithoutItem) when the item doesn't matter to the block.
     */
    public static Step blockStep(GeyserSession session, HandSlot hand, GeyserItemStack item, BlockState state, Direction face) {
        if (blockStepSkipped(session)) {
            return Step.GOES_ON;
        }
        boolean main = hand == HandSlot.MAINHAND;
        Block block = state.block();

        if (block.is(session, BlockTag.ALL_SIGNS)) {
            // A sign consumes every click client-side, even where the server won't edit it (adventure mode, waxed).
            // A hanging sign may pass to let another hanging sign hang below it.
            return block.is(session, BlockTag.ALL_HANGING_SIGNS) && item.is(session, ItemTag.HANGING_SIGNS) ? Step.UNKNOWN : Step.STOPS;
        }
        if (block == Blocks.REDSTONE_ORE || block == Blocks.DEEPSLATE_REDSTONE_ORE) {
            // Redstone ore consumes every click, except one with a block item that can be placed, which then is placed.
            // Lily pads and frogspawn are block items too, so they go on to their use.
            return item.asItem() instanceof BlockItem ? Step.GOES_ON : Step.STOPS;
        }
        if (block.is(session, BlockTag.COPPER_GOLEM_STATUES)) {
            boolean waxed = block.javaIdentifier().value().startsWith("waxed_");
            if (item.is(session, ItemTag.AXES)) {
                // An axe turns an unaffected, unwaxed statue back into a golem; otherwise it scrapes or unwaxes
                return block == Blocks.COPPER_GOLEM_STATUE ? Step.STOPS : Step.GOES_ON;
            }
            // Honeycomb waxes an unwaxed statue in its own use; anything else changes the statue's pose
            return !waxed && item.is(Items.HONEYCOMB) ? Step.GOES_ON : Step.STOPS;
        }
        if (block == Blocks.COMPOSTER) {
            int level = state.getValue(Properties.LEVEL_COMPOSTER);
            if (level < 8 && item.has(DataComponentTypes.COMPOSTABLE)) {
                // Even when full; the composter then just doesn't change
                return Step.STOPS;
            }
            return main && level == 8 ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.CAKE) {
            if (item.is(session, ItemTag.CANDLES) && state.getValue(Properties.BITES) == 0) {
                return Step.STOPS;
            }
            // Client-side, a cake is eaten when the player can eat, and it consumes the click of an empty main hand
            return main && (item.isEmpty() || canEat(session, false)) ? Step.STOPS : Step.GOES_ON;
        }
        if (block.is(session, BlockTag.CANDLE_CAKES)) {
            if (item.is(Items.FLINT_AND_STEEL) || item.is(Items.FIRE_CHARGE)) {
                return Step.GOES_ON;
            }
            if (item.isEmpty() && Boolean.TRUE.equals(state.getValueNullable(Properties.LIT))) {
                // Only hitting the candle puts it out
                return Step.UNKNOWN;
            }
            return main && canEat(session, false) ? Step.STOPS : Step.GOES_ON;
        }
        if (block.is(session, BlockTag.CANDLES)) {
            return item.isEmpty() && mayBuild(session) && Boolean.TRUE.equals(state.getValueNullable(Properties.LIT)) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.REDSTONE_WIRE) {
            if (!main || !mayBuild(session)) {
                return Step.GOES_ON;
            }
            // A dot turns into a cross and back; other wires pass. A cross that its neighbours connect on all sides
            // stays a cross and passes as well, which this does not check.
            return isRedstoneDotOrCross(state) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.DAYLIGHT_DETECTOR || BlockRegistries.INTERACTIVE_MAY_BUILD.get().get(state.javaId())) {
            return main && mayBuild(session) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.COMMAND_BLOCK || block == Blocks.CHAIN_COMMAND_BLOCK || block == Blocks.REPEATING_COMMAND_BLOCK
            || block == Blocks.STRUCTURE_BLOCK || block == Blocks.JIGSAW || block == Blocks.TEST_BLOCK || block == Blocks.TEST_INSTANCE_BLOCK) {
            return main && session.canUseCommandBlocks() ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.RESPAWN_ANCHOR) {
            boolean chargeable = state.getValue(Properties.RESPAWN_ANCHOR_CHARGES) < 4;
            if (chargeable && item.is(Items.GLOWSTONE)) {
                return Step.STOPS;
            }
            if (main && chargeable && session.getPlayerInventory().getOffhand().is(Items.GLOWSTONE)) {
                // Leaves the charging to the offhand
                return Step.GOES_ON;
            }
            return main && state.getValue(Properties.RESPAWN_ANCHOR_CHARGES) > 0 ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.JUKEBOX) {
            if (state.getValue(Properties.HAS_RECORD)) {
                return main ? Step.STOPS : Step.GOES_ON;
            }
            return item.has(DataComponentTypes.JUKEBOX_PLAYABLE) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.LECTERN) {
            if (state.getValue(Properties.HAS_BOOK)) {
                return main ? Step.STOPS : Step.GOES_ON;
            }
            if (item.is(session, ItemTag.LECTERN_BOOKS)) {
                return Step.STOPS;
            }
            // An empty main hand passes; anything else held in the main hand is consumed by the empty lectern
            return main && !item.isEmpty() ? Step.STOPS : Step.GOES_ON;
        }
        if (block.is(session, BlockTag.WOODEN_SHELVES)) {
            if (!main || item.isEmpty()) {
                // Client-side, a shelf passes an empty main hand; the server swaps it anyway
                return Step.GOES_ON;
            }
            // A slot is hit only on the front
            return face == state.getValue(Properties.HORIZONTAL_FACING) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.CAVE_VINES || block == Blocks.CAVE_VINES_PLANT) {
            return main && state.getValue(Properties.BERRIES) ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.SWEET_BERRY_BUSH) {
            int age = state.getValue(Properties.AGE_3);
            if (age < 3 && item.is(Items.BONE_MEAL)) {
                return Step.GOES_ON;
            }
            return main && age > 1 ? Step.STOPS : Step.GOES_ON;
        }
        if (block == Blocks.BEEHIVE || block == Blocks.BEE_NEST) {
            // Client-side only a glass bottle takes honey; shears pass and are left to the server
            return state.getValue(Properties.LEVEL_HONEY) >= 5 && item.is(Items.GLASS_BOTTLE) ? Step.STOPS : Step.GOES_ON;
        }
        if (block instanceof DoorBlock || block instanceof TrapDoorBlock) {
            // Iron doors and trapdoors pass
            return main && BlockRegistries.INTERACTIVE.get().get(state.javaId()) ? Step.STOPS : Step.GOES_ON;
        }
        if (block.is(session, BlockTag.CONVERTIBLE_TO_MUD)) {
            // Soil blocks don't react to any item; tools and water bottles act in the item's use
            return Step.GOES_ON;
        }
        if (BlockRegistries.INTERACTIVE.get().get(state.javaId())) {
            return main ? Step.STOPS : Step.UNKNOWN;
        }
        if (item.is(Items.FIREWORK_ROCKET) && block != Blocks.BELL && block != Blocks.CHISELED_BOOKSHELF && block != Blocks.LIGHT) {
            // No block reacts to a firework rocket, other than the blocks above that react to any item. A bell rings
            // when hit on its side, a chiseled bookshelf hands out the book in the clicked slot, and a light changes its level.
            return Step.GOES_ON;
        }
        return Step.UNKNOWN;
    }

    /**
     * The item's use on a block (ItemStack#useOn), skipped for an empty hand or an item on cooldown.
     */
    public static Step itemUseOn(GeyserSession session, HandSlot hand, GeyserItemStack item, BlockState state, Direction face) {
        if (item.isEmpty() || session.getWorldCache().hasCooldown(item)) {
            return Step.GOES_ON;
        }
        if (!mayBuild(session) && !canPlaceOn(session, item, state)) {
            return Step.GOES_ON;
        }
        Item javaItem = item.asItem();
        Block block = state.block();
        if (javaItem == Items.LILY_PAD || javaItem == Items.FROGSPAWN) {
            // Placed by looking at water, in the item's use
            return Step.GOES_ON;
        }
        if (javaItem instanceof BlockItem || javaItem instanceof SpawnEggItem || USE_ON_NEVER_PASSES.contains(javaItem)
            || item.is(session, ItemTag.CUSHIONS)) {
            return Step.STOPS;
        }
        if (javaItem == Items.FIREWORK_ROCKET) {
            // A gliding player boosts with the item's use instead
            return session.getPlayerEntity().isGliding() ? Step.GOES_ON : Step.STOPS;
        }
        if (javaItem == Items.FILLED_MAP) {
            return block.is(session, BlockTag.BANNERS) ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.COMPASS) {
            return block == Blocks.LODESTONE ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.ENDER_EYE) {
            return block == Blocks.END_PORTAL_FRAME && !state.getValue(Properties.EYE) ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.SHEARS) {
            // Shears stop a growing plant's tip from growing
            return isGrowingPlantHead(block) && state.getValue(Properties.AGE_25) < 25 ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.HONEYCOMB) {
            return isWaxable(state) ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.POTION || javaItem == Items.SPLASH_POTION || javaItem == Items.LINGERING_POTION) {
            // A water bottle turns soil into mud, except from below
            PotionContents contents = item.getComponent(DataComponentTypes.POTION_CONTENTS);
            boolean water = contents != null && Potion.getByJavaId(contents.getPotionId()) == Potion.WATER;
            return water && face != Direction.DOWN && block.is(session, BlockTag.CONVERTIBLE_TO_MUD) ? Step.STOPS : Step.GOES_ON;
        }
        if (javaItem == Items.BONE_MEAL || javaItem == Items.LEAD || javaItem == Items.DEBUG_STICK) {
            return Step.UNKNOWN;
        }
        if (item.has(DataComponentTypes.BLOCK_TRANSFORMER)) {
            if (toolYieldsToShield(session, hand, item)) {
                return Step.GOES_ON;
            }
            if (BlockRegistries.INTERACTIVE.get().get(state.javaId())) {
                // Of the blocks with their own use, tools only change copper ones: an axe scrapes off oxidation and wax
                return item.is(session, ItemTag.AXES) && isScrapeable(block) ? Step.STOPS : Step.GOES_ON;
            }
            return Step.UNKNOWN;
        }
        return Step.GOES_ON;
    }

    /**
     * The item's use (ItemStack#use), which a Java client tries for each hand whose block or entity click went on.
     */
    public static Step itemUse(GeyserSession session, GeyserItemStack item) {
        if (item.isEmpty() || session.getWorldCache().hasCooldown(item)) {
            return Step.GOES_ON;
        }
        Item javaItem = item.asItem();
        if (OWN_USE.contains(javaItem) || javaItem instanceof BoatItem || javaItem instanceof SpawnEggItem
            || item.is(session, ItemTag.BUNDLES)) {
            if (USE_ALWAYS_SUCCEEDS.contains(javaItem)) {
                return Step.STOPS;
            }
            if (javaItem == Items.KNOWLEDGE_BOOK) {
                // Fails without recipes
                NbtList<?> recipes = item.getComponent(DataComponentTypes.RECIPES);
                return recipes == null || recipes.isEmpty() ? Step.GOES_ON : Step.STOPS;
            }
            if (javaItem == Items.CARROT_ON_A_STICK || javaItem == Items.WARPED_FUNGUS_ON_A_STICK) {
                // Only the server boosts the ridden mob; the client passes
                return Step.GOES_ON;
            }
            if (javaItem == Items.FIREWORK_ROCKET) {
                return session.getPlayerEntity().isGliding() ? Step.STOPS : Step.GOES_ON;
            }
            return Step.UNKNOWN;
        }

        // Item#use
        Consumable consumable = item.getComponent(DataComponentTypes.CONSUMABLE);
        if (consumable != null) {
            FoodProperties food = item.getComponent(DataComponentTypes.FOOD);
            return food == null || canEat(session, food.isCanAlwaysEat()) ? Step.STOPS : Step.GOES_ON;
        }
        Equippable equippable = item.getComponent(DataComponentTypes.EQUIPPABLE);
        if (equippable != null && equippable.swappable()) {
            if (!session.getPlayerEntity().isEquippableInSlot(item, equippable.slot())) {
                return Step.GOES_ON;
            }
            GeyserItemStack worn = session.getPlayerInventory().getEquipment().get(equippable.slot());
            if (worn == null) {
                return Step.UNKNOWN;
            }
            boolean bound = ItemUtils.hasEffect(session.javaRegistries(), worn, EnchantmentComponent.PREVENT_ARMOR_CHANGE)
                && session.getGameMode() != GameMode.CREATIVE;
            // Equipping fails on the same item with the same components
            boolean same = !worn.isEmpty() && worn.isSameItem(item) && Objects.equals(componentPatch(worn), componentPatch(item));
            return bound || same ? Step.GOES_ON : Step.STOPS;
        }
        if (item.has(DataComponentTypes.BLOCKS_ATTACKS) || item.has(DataComponentTypes.KINETIC_WEAPON)) {
            return Step.STOPS;
        }
        return Step.GOES_ON;
    }

    private static @Nullable DataComponents componentPatch(GeyserItemStack item) {
        DataComponents components = item.getComponents();
        return components == null || components.getDataComponents().isEmpty() ? null : components;
    }

    /**
     * Whether a Java client's use of this item may start using it over time (eating, drawing, blocking), which only ends
     * when the use button is released.
     */
    public static boolean usesOverTime(GeyserSession session, GeyserItemStack item) {
        Consumable consumable = item.getComponent(DataComponentTypes.CONSUMABLE);
        if (consumable != null) {
            return consumable.consumeSeconds() > 0;
        }
        if (item.is(Items.CROSSBOW)) {
            // A charged crossbow shoots right away
            List<?> charged = item.getComponent(DataComponentTypes.CHARGED_PROJECTILES);
            return charged == null || charged.isEmpty();
        }
        return item.has(DataComponentTypes.BLOCKS_ATTACKS) || item.has(DataComponentTypes.KINETIC_WEAPON)
            || item.is(Items.BOW) || item.is(Items.TRIDENT) || item.is(Items.SPYGLASS) || item.is(Items.GOAT_HORN)
            || item.is(Items.BRUSH) || item.is(session, ItemTag.BUNDLES);
    }

    /**
     * A tool in the main hand leaves the block alone when the offhand holds a shield to raise, unless sneaking.
     */
    public static boolean toolYieldsToShield(GeyserSession session, HandSlot hand, GeyserItemStack item) {
        return hand == HandSlot.MAINHAND && item.has(DataComponentTypes.BLOCK_TRANSFORMER) && !session.isSneaking()
            && session.getPlayerInventory().getOffhand().has(DataComponentTypes.BLOCKS_ATTACKS);
    }

    private static boolean canPlaceOn(GeyserSession session, GeyserItemStack item, BlockState state) {
        AdventureModePredicate canPlaceOn = item.getComponent(DataComponentTypes.CAN_PLACE_ON);
        if (canPlaceOn == null) {
            return false;
        }
        for (AdventureModePredicate.BlockPredicate predicate : canPlaceOn.getPredicates()) {
            if (BlockUtils.blockMatchesPredicate(session, state, predicate)) {
                return true;
            }
        }
        return false;
    }

    /**
     * GrowingPlantHeadBlock: the growing tips of kelp, weeping vines, twisting vines and cave vines.
     */
    private static boolean isGrowingPlantHead(Block block) {
        return block == Blocks.KELP || block == Blocks.WEEPING_VINES || block == Blocks.TWISTING_VINES || block == Blocks.CAVE_VINES;
    }

    /**
     * HoneycombItem#WAXABLES pairs every waxable block with its "waxed_" variant, which has the same properties.
     */
    static boolean isWaxable(BlockState state) {
        String name = state.toString();
        if (!name.startsWith("minecraft:") || name.startsWith("minecraft:waxed_")) {
            return false;
        }
        return BlockRegistries.JAVA_BLOCK_STATE_IDENTIFIER_TO_ID.get().containsKey("minecraft:waxed_" + name.substring("minecraft:".length()));
    }

    /**
     * An axe removes wax (HoneycombItem#WAX_OFF_BY_BLOCK) or one oxidation stage (WeatheringCopper#getPrevious).
     */
    static boolean isScrapeable(Block block) {
        String path = block.javaIdentifier().value();
        return path.startsWith("waxed_") || path.startsWith("exposed_") || path.startsWith("weathered_") || path.startsWith("oxidized_");
    }

    private static boolean isRedstoneDotOrCross(BlockState state) {
        String north = state.getValue(Properties.NORTH_REDSTONE);
        String east = state.getValue(Properties.EAST_REDSTONE);
        String south = state.getValue(Properties.SOUTH_REDSTONE);
        String west = state.getValue(Properties.WEST_REDSTONE);
        boolean dot = north.equals("none") && east.equals("none") && south.equals("none") && west.equals("none");
        boolean cross = !north.equals("none") && !east.equals("none") && !south.equals("none") && !west.equals("none");
        return dot || cross;
    }
}
