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

import org.cloudburstmc.nbt.NbtList;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.geysermc.geyser.entity.attribute.GeyserAttributeType;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.inventory.PlayerInventory;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.JavaClickRules.Step;
import org.geysermc.geyser.session.cache.tags.BlockTag;
import org.geysermc.mcprotocollib.protocol.data.game.entity.EquipmentSlot;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Consumable;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentType;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponents;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Equippable;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.FoodProperties;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JavaClickRulesTest {
    @BeforeAll
    static void registries() {
        // Items and blocks register with a running Geyser
        GeyserMockContext.mockContext(() -> {
            GeyserItemStack.EMPTY.isEmpty();
            Blocks.AIR.javaId();
        });
        // A few of the states whose use Java's block interaction data says to consume
        BitSet interactive = new BitSet();
        interactive.set(Blocks.CHEST.defaultBlockState().javaId());
        interactive.set(Blocks.OAK_DOOR.defaultBlockState().javaId());
        interactive.set(Blocks.LEVER.defaultBlockState().javaId());
        BlockRegistries.INTERACTIVE.set(interactive);
        BlockRegistries.INTERACTIVE_MAY_BUILD.set(new BitSet());
    }

    @Test
    void sneakingSkipsTheBlockStepWhenEitherHandHoldsSomething() {
        Player player = new Player();
        when(player.session.isSneaking()).thenReturn(true);
        assertFalse(JavaClickRules.blockStepSkipped(player.session));

        player.offhand(stack(Items.DIRT));
        assertTrue(JavaClickRules.blockStepSkipped(player.session));
    }

    @Test
    void sneakingWithAnEmptyMainHandGoesOnPastAUsableBlock() {
        Player player = new Player();
        player.offhand(stack(Items.DIRT));
        BlockState chest = Blocks.CHEST.defaultBlockState();
        assertEquals(Step.STOPS, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, chest, Direction.UP));

        when(player.session.isSneaking()).thenReturn(true);
        assertEquals(Step.GOES_ON, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, chest, Direction.UP));
    }

    @Test
    void redstoneOreConsumesClicksThatPlaceNothing() {
        Player player = new Player();
        BlockState ore = Blocks.REDSTONE_ORE.defaultBlockState();
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.SNOWBALL), ore, Direction.UP));
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, ore, Direction.UP));
        // A block item is placed instead, which stops the click as well
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.TORCH), ore, Direction.UP));
        assertEquals(Step.STOPS, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, stack(Items.TORCH), ore, Direction.UP));
    }

    @Test
    void signsConsumeEveryClick() {
        Player player = new Player();
        BlockState sign = Blocks.OAK_SIGN.defaultBlockState();
        when(player.registries.is(eq(BlockTag.ALL_SIGNS), eq(Blocks.OAK_SIGN.javaId()))).thenReturn(true);
        when(player.session.getGameMode()).thenReturn(GameMode.ADVENTURE);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.STICK), sign, Direction.UP));
    }

    @Test
    void aFullPlayerGoesOnPastACake() {
        Player player = new Player();
        BlockState cake = Blocks.CAKE.defaultBlockState();
        player.food(20);
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.STICK), cake, Direction.UP));
        // An empty main hand is consumed anyway
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, cake, Direction.UP));

        player.food(10);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.STICK), cake, Direction.UP));
    }

    @Test
    void aReadyComposterConsumesCompostables() {
        Player player = new Player();
        BlockState composter = Blocks.COMPOSTER.defaultBlockState().withValue(Properties.LEVEL_COMPOSTER, 7);
        GeyserItemStack seeds = stack(Items.WHEAT_SEEDS, Map.of(DataComponentTypes.COMPOSTABLE, mock(Object.class)));
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.OFFHAND, seeds, composter, Direction.UP));
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.STICK), composter, Direction.UP));
    }

    @Test
    void adventureModeLeavesRedstoneComponentsAlone() {
        Player player = new Player();
        BlockState detector = Blocks.DAYLIGHT_DETECTOR.defaultBlockState();
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, detector, Direction.UP));
        when(player.session.getGameMode()).thenReturn(GameMode.ADVENTURE);
        assertEquals(Step.GOES_ON, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, detector, Direction.UP));
    }

    @Test
    void commandBlocksPassForPlayersThatCannotUseThem() {
        Player player = new Player();
        BlockState command = Blocks.COMMAND_BLOCK.defaultBlockState();
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, command, Direction.UP));
        when(player.session.canUseCommandBlocks()).thenReturn(true);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, command, Direction.UP));
    }

    @Test
    void itemsThatNeverPassOnABlock() {
        Player player = new Player();
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (Item item : List.of(Items.MINECART, Items.ARMOR_STAND, Items.END_CRYSTAL, Items.PAINTING, Items.FLINT_AND_STEEL, Items.BRUSH)) {
            assertEquals(Step.STOPS, JavaClickRules.itemUseOn(player.session, HandSlot.MAINHAND, stack(item), stone, Direction.UP), item.toString());
        }
        assertEquals(Step.GOES_ON, JavaClickRules.itemUseOn(player.session, HandSlot.MAINHAND, stack(Items.STICK), stone, Direction.UP));
    }

    @Test
    void aGlidingPlayerBoostsWithAFireworkInsteadOfLaunchingIt() {
        Player player = new Player();
        BlockState stone = Blocks.STONE.defaultBlockState();
        GeyserItemStack firework = stack(Items.FIREWORK_ROCKET);
        assertEquals(Step.STOPS, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, firework, stone, Direction.UP));

        when(player.entity.isGliding()).thenReturn(true);
        assertEquals(Step.GOES_ON, JavaClickRules.blockClick(player.session, HandSlot.MAINHAND, firework, stone, Direction.UP));
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, firework));
    }

    @Test
    void shearsStopOnlyAGrowingPlantTip() {
        Player player = new Player();
        GeyserItemStack shears = stack(Items.SHEARS);
        BlockState kelp = Blocks.KELP.defaultBlockState().withValue(Properties.AGE_25, 10);
        assertEquals(Step.STOPS, JavaClickRules.itemUseOn(player.session, HandSlot.MAINHAND, shears, kelp, Direction.UP));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUseOn(player.session, HandSlot.MAINHAND, shears, kelp.withValue(Properties.AGE_25, 25), Direction.UP));
    }

    @Test
    void toolsYieldToAnOffhandShield() {
        Player player = new Player();
        GeyserItemStack axe = stack(Items.IRON_AXE, Map.of(DataComponentTypes.BLOCK_TRANSFORMER, 1));
        player.offhand(stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class))));
        assertTrue(JavaClickRules.toolYieldsToShield(player.session, HandSlot.MAINHAND, axe));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUseOn(player.session, HandSlot.MAINHAND, axe, Blocks.OAK_LOG.defaultBlockState(), Direction.UP));

        when(player.session.isSneaking()).thenReturn(true);
        assertFalse(JavaClickRules.toolYieldsToShield(player.session, HandSlot.MAINHAND, axe));
    }

    @Test
    void foodFailsWhenFullOutsideCreative() {
        Player player = new Player();
        GeyserItemStack bread = stack(Items.BREAD, Map.of(DataComponentTypes.CONSUMABLE, mock(Consumable.class),
            DataComponentTypes.FOOD, new FoodProperties(5, 6f, false)));
        player.food(20);
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, bread));
        when(player.session.getGameMode()).thenReturn(GameMode.CREATIVE);
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, bread));
        when(player.session.getGameMode()).thenReturn(GameMode.SURVIVAL);
        player.food(19);
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, bread));
    }

    @Test
    void equippingTheSamePieceFails() {
        Player player = new Player();
        Equippable helmetSlot = Equippable.builder().slot(EquipmentSlot.HELMET).swappable(true).build();
        GeyserItemStack helmet = stack(Items.IRON_HELMET, Map.of(DataComponentTypes.EQUIPPABLE, helmetSlot));
        when(player.entity.isEquippableInSlot(any(), eq(EquipmentSlot.HELMET))).thenReturn(true);

        when(player.inventory.getEquipment()).thenReturn(Map.of(EquipmentSlot.HELMET, GeyserItemStack.EMPTY));
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, helmet));
        GeyserItemStack worn = stack(Items.IRON_HELMET, Map.of(DataComponentTypes.EQUIPPABLE, helmetSlot));
        when(worn.isSameItem(any())).thenReturn(true);
        when(player.inventory.getEquipment()).thenReturn(Map.of(EquipmentSlot.HELMET, worn));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, helmet));
    }

    @Test
    void javaOnlyUsesSucceed() {
        Player player = new Player();
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class)))));
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, stack(Items.IRON_SPEAR, Map.of(DataComponentTypes.KINETIC_WEAPON, mock(Object.class)))));
        NbtList<String> recipes = new NbtList<>(NbtType.STRING, List.of("minecraft:stick"));
        assertEquals(Step.STOPS, JavaClickRules.itemUse(player.session, stack(Items.KNOWLEDGE_BOOK, Map.of(DataComponentTypes.RECIPES, recipes))));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, stack(Items.KNOWLEDGE_BOOK)));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, stack(Items.CARROT_ON_A_STICK)));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, stack(Items.STICK)));
        assertEquals(Step.UNKNOWN, JavaClickRules.itemUse(player.session, stack(Items.BOW)));
    }

    @Test
    void bucketsAndBottlesStopAtBlocksThatJavaUses() {
        Player player = new Player();
        GeyserItemStack water = stack(Items.WATER_BUCKET);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, water, Blocks.REDSTONE_ORE.defaultBlockState(), Direction.UP));
        player.food(10);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, water, Blocks.CAKE.defaultBlockState(), Direction.UP));
        BlockState hive = Blocks.BEEHIVE.defaultBlockState();
        GeyserItemStack bottle = stack(Items.GLASS_BOTTLE);
        assertEquals(Step.STOPS, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, bottle, hive.withValue(Properties.LEVEL_HONEY, 5), Direction.UP));
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, bottle, hive.withValue(Properties.LEVEL_HONEY, 4), Direction.UP));
    }

    @Test
    void lilyPadsAndFrogspawnGoOnPastRedstoneOre() {
        Player player = new Player();
        BlockState ore = Blocks.REDSTONE_ORE.defaultBlockState();
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, stack(Items.LILY_PAD), ore, Direction.UP));
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.OFFHAND, stack(Items.FROGSPAWN), ore, Direction.UP));
    }

    @Test
    void bellsAndBookshelvesMayReactToAFirework() {
        Player player = new Player();
        GeyserItemStack firework = stack(Items.FIREWORK_ROCKET);
        assertEquals(Step.UNKNOWN, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, firework, Blocks.BELL.defaultBlockState(), Direction.NORTH));
        assertEquals(Step.UNKNOWN, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, firework, Blocks.CHISELED_BOOKSHELF.defaultBlockState(), Direction.NORTH));
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, firework, Blocks.STONE.defaultBlockState(), Direction.NORTH));
    }

    @Test
    void candleTagsOnBlocksWithoutALitPropertyDoNotFail() {
        Player player = new Player();
        BlockState stone = Blocks.STONE.defaultBlockState();
        when(player.registries.is(eq(BlockTag.CANDLES), eq(stone.block().javaId()))).thenReturn(true);
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, stone, Direction.UP));
        when(player.registries.is(eq(BlockTag.CANDLES), eq(stone.block().javaId()))).thenReturn(false);
        when(player.registries.is(eq(BlockTag.CANDLE_CAKES), eq(stone.block().javaId()))).thenReturn(true);
        player.food(20);
        assertEquals(Step.GOES_ON, JavaClickRules.blockStep(player.session, HandSlot.MAINHAND, GeyserItemStack.EMPTY, stone, Direction.UP));
    }

    @Test
    void anEmptyComponentPatchEqualsNone() {
        Player player = new Player();
        Equippable helmetSlot = Equippable.builder().slot(EquipmentSlot.HELMET).swappable(true).build();
        GeyserItemStack helmet = stack(Items.IRON_HELMET, Map.of(DataComponentTypes.EQUIPPABLE, helmetSlot));
        when(player.entity.isEquippableInSlot(any(), eq(EquipmentSlot.HELMET))).thenReturn(true);
        GeyserItemStack worn = stack(Items.IRON_HELMET, Map.of(DataComponentTypes.EQUIPPABLE, helmetSlot));
        when(worn.isSameItem(any())).thenReturn(true);
        when(worn.getComponents()).thenReturn(new DataComponents(new HashMap<>()));
        when(player.inventory.getEquipment()).thenReturn(Map.of(EquipmentSlot.HELMET, worn));
        assertEquals(Step.GOES_ON, JavaClickRules.itemUse(player.session, helmet));
    }

    @Test
    void itemsUsedOverTime() {
        Player player = new Player();
        Consumable eating = consumable(1.6f);
        Consumable instant = consumable(0f);
        assertTrue(JavaClickRules.usesOverTime(player.session, stack(Items.BREAD, Map.of(DataComponentTypes.CONSUMABLE, eating))));
        assertFalse(JavaClickRules.usesOverTime(player.session, stack(Items.BREAD, Map.of(DataComponentTypes.CONSUMABLE, instant))));
        assertTrue(JavaClickRules.usesOverTime(player.session, stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class)))));
        assertTrue(JavaClickRules.usesOverTime(player.session, stack(Items.BOW)));
        assertTrue(JavaClickRules.usesOverTime(player.session, stack(Items.CROSSBOW)));
        ItemStack arrow = mock(ItemStack.class);
        assertFalse(JavaClickRules.usesOverTime(player.session, stack(Items.CROSSBOW, Map.of(DataComponentTypes.CHARGED_PROJECTILES, List.of(arrow)))));
        assertFalse(JavaClickRules.usesOverTime(player.session, stack(Items.SNOWBALL)));
    }

    static Consumable consumable(float seconds) {
        Consumable consumable = mock(Consumable.class);
        when(consumable.consumeSeconds()).thenReturn(seconds);
        return consumable;
    }

    @Test
    void onlyOxidizedOrWaxedCopperIsScrapeable() {
        assertTrue(JavaClickRules.isScrapeable(Blocks.WAXED_COPPER_DOOR));
        assertTrue(JavaClickRules.isScrapeable(Blocks.EXPOSED_COPPER_DOOR));
        assertFalse(JavaClickRules.isScrapeable(Blocks.COPPER_DOOR));
        assertFalse(JavaClickRules.isScrapeable(Blocks.OAK_DOOR));
    }

    static GeyserItemStack stack(Item item) {
        return stack(item, Map.of());
    }

    static GeyserItemStack stack(Item item, Map<DataComponentType<?>, Object> components) {
        Map<DataComponentType<?>, Object> map = new HashMap<>(components);
        GeyserItemStack stack = mock(GeyserItemStack.class);
        when(stack.asItem()).thenReturn(item);
        when(stack.isEmpty()).thenReturn(false);
        when(stack.is(any(Item.class))).thenAnswer(invocation -> invocation.getArgument(0) == item);
        when(stack.has(any())).thenAnswer(invocation -> map.containsKey(invocation.<DataComponentType<?>>getArgument(0)));
        when(stack.getComponent(any())).thenAnswer(invocation -> map.get(invocation.<DataComponentType<?>>getArgument(0)));
        return stack;
    }

    private static final class Player {
        final GeyserSession session = mock(GeyserSession.class);
        final JavaRegistryProvider registries = mock(JavaRegistryProvider.class);
        final PlayerInventory inventory = mock(PlayerInventory.class);
        final SessionPlayerEntity entity = mock(SessionPlayerEntity.class);
        final Map<GeyserAttributeType, AttributeData> attributes = new HashMap<>();

        Player() {
            when(session.javaRegistries()).thenReturn(registries);
            when(session.getPlayerInventory()).thenReturn(inventory);
            when(session.getPlayerEntity()).thenReturn(entity);
            when(session.getWorldCache()).thenReturn(mock(WorldCache.class));
            when(session.getGameMode()).thenReturn(GameMode.SURVIVAL);
            when(entity.getAttributes()).thenReturn(attributes);
            when(inventory.getItemInHand()).thenReturn(GeyserItemStack.EMPTY);
            when(inventory.getOffhand()).thenReturn(GeyserItemStack.EMPTY);
        }

        void offhand(GeyserItemStack stack) {
            when(inventory.getOffhand()).thenReturn(stack);
        }

        void food(int level) {
            attributes.put(GeyserAttributeType.HUNGER, GeyserAttributeType.HUNGER.getAttribute(level));
        }
    }
}
