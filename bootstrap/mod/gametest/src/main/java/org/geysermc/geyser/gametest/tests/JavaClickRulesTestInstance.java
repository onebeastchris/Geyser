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

package org.geysermc.geyser.gametest.tests;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.RedstoneSide;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.geysermc.geyser.gametest.util.ClickSetup;
import org.geysermc.geyser.gametest.util.ClientSide;
import org.geysermc.geyser.gametest.util.GameTestSession;
import org.geysermc.geyser.gametest.util.PredictionTally;
import org.geysermc.geyser.gametest.util.PredictionTally.KnownMismatch;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.JavaClickRules;
import org.geysermc.geyser.session.cache.JavaClickRules.Step;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;

import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Checks {@link JavaClickRules} against the Java client's right click on a block (MultiPlayerGameMode#performUseItemOn)
 * and in the air (MultiPlayerGameMode#useItem), run on the server's level as client-side code.
 */
public class JavaClickRulesTestInstance extends GeyserTestInstance {
    public static final MapCodec<JavaClickRulesTestInstance> MAP_CODEC = RecordCodecBuilder.mapCodec(instance ->
        commonFields(instance).apply(instance, JavaClickRulesTestInstance::new));
    private static final long TICK_BUDGET_NANOS = 40_000_000L;
    private static final List<GameType> GAME_TYPES = List.of(GameType.SURVIVAL, GameType.CREATIVE, GameType.ADVENTURE);
    private static final int FULL = 20;
    private static final int HUNGRY = 10;
    /**
     * Block state properties JavaClickRules branches on, whose other values are tested besides the default state.
     */
    private static final Set<String> BRANCHING_PROPERTIES = Set.of("lit", "charges", "level", "honey_level", "has_book",
        "has_record", "berries", "age", "bites", "eye");
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;

    /**
     * Disagreements where Geyser is wrong, until JavaClickRules is fixed.
     */
    private static final List<KnownMismatch> KNOWN_MISMATCHES = List.of(
        // WeatheringCopperGolemStatueBlock#useItemOn (the unwaxed statues): an axe turns an unaffected statue back into a
        // copper golem, and honeycomb passes to HoneycombItem#useOn. JavaClickRules treats them like waxed statues.
        new KnownMismatch("block(Step|Click)", "minecraft:copper_golem_statue", "minecraft:iron_axe",
            "an axe consumes the click on an unaffected statue"),
        new KnownMismatch("block(Step|Click)", "minecraft:(exposed_|weathered_|oxidized_)?copper_golem_statue", "minecraft:honeycomb",
            "an unwaxed statue passes honeycomb on"),
        // LightBlock#useWithoutItem consumes every main hand click; JavaClickRules lets a firework rocket go on. Only
        // reachable when the light block can be targeted at all, which LightBlock#getShape allows only while holding a light.
        new KnownMismatch("block(Step|Click)", "minecraft:light", "minecraft:firework_rocket",
            "a light block consumes main hand clicks")
    );

    public JavaClickRulesTestInstance(HolderGetter<TestEnvironmentDefinition<?>> testEnvironments, boolean required) {
        super(testEnvironments, required, 20 * 60 * 20);
    }

    @Override
    public void run(GameTestHelper helper) {
        Checker checker = new Checker(helper);
        Iterator<BlockState> states = statesToTest(helper.getLevel()).iterator();
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0]) {
                return;
            }
            long end = System.nanoTime() + TICK_BUDGET_NANOS;
            while (states.hasNext() && System.nanoTime() < end) {
                checker.checkBlock(states.next());
            }
            if (states.hasNext()) {
                return;
            }
            done[0] = true;
            checker.checkItemUses();
            String failure = checker.tally.report("JavaClickRules");
            if (failure == null) {
                helper.succeed();
            } else {
                helper.fail(failure);
            }
        });
    }

    private static List<BlockState> statesToTest(ServerLevel level) {
        List<BlockState> states = new ObjectArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            if (!block.isEnabled(level.enabledFeatures())) {
                continue;
            }
            BlockState defaultState = block.defaultBlockState();
            states.add(defaultState);
            for (Property<?> property : block.getStateDefinition().getProperties()) {
                if (!BRANCHING_PROPERTIES.contains(property.getName())) {
                    continue;
                }
                for (Comparable<?> value : property.getPossibleValues()) {
                    if (!value.equals(defaultState.getValue(property))) {
                        states.add(withValue(defaultState, property, value));
                    }
                }
            }
        }
        states.add(Blocks.REDSTONE_WIRE.defaultBlockState()
            .setValue(BlockStateProperties.NORTH_REDSTONE, RedstoneSide.SIDE)
            .setValue(BlockStateProperties.EAST_REDSTONE, RedstoneSide.SIDE)
            .setValue(BlockStateProperties.SOUTH_REDSTONE, RedstoneSide.SIDE)
            .setValue(BlockStateProperties.WEST_REDSTONE, RedstoneSide.SIDE));
        return states;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState withValue(BlockState state, Property property, Comparable value) {
        return state.setValue(property, value);
    }

    private static List<ItemStack> itemsToTest() {
        return List.of(ItemStack.EMPTY, new ItemStack(Items.DIRT), new ItemStack(Items.TORCH), new ItemStack(Items.STICK),
            new ItemStack(Items.WHEAT), new ItemStack(Items.BONE_MEAL), new ItemStack(Items.GLASS_BOTTLE),
            PotionContents.createItemStack(Items.POTION, Potions.WATER), new ItemStack(Items.GLOWSTONE),
            new ItemStack(Items.FLINT_AND_STEEL), new ItemStack(Items.FIRE_CHARGE), new ItemStack(Items.SHEARS),
            new ItemStack(Items.IRON_AXE), new ItemStack(Items.IRON_HOE), new ItemStack(Items.IRON_SHOVEL),
            new ItemStack(Items.HONEYCOMB), new ItemStack(Items.FIREWORK_ROCKET), new ItemStack(Items.SNOWBALL),
            new ItemStack(Items.ENDER_PEARL), new ItemStack(Items.BUCKET), new ItemStack(Items.WATER_BUCKET),
            new ItemStack(Items.APPLE), new ItemStack(Items.COOKED_BEEF), new ItemStack(Items.GOLDEN_APPLE),
            new ItemStack(Items.SHIELD), new ItemStack(Items.IRON_SWORD), new ItemStack(Items.COMPASS),
            new ItemStack(Items.FILLED_MAP), new ItemStack(Items.MUSIC_DISC_13), new ItemStack(Items.BOOK),
            new ItemStack(Items.WRITABLE_BOOK), new ItemStack(Items.CANDLE), new ItemStack(Items.OAK_SIGN),
            new ItemStack(Items.OAK_HANGING_SIGN), new ItemStack(Items.LEAD), new ItemStack(Items.PIG_SPAWN_EGG),
            new ItemStack(Items.MINECART), new ItemStack(Items.OAK_BOAT), new ItemStack(Items.ENDER_EYE),
            new ItemStack(Items.LILY_PAD), new ItemStack(Items.IRON_CHESTPLATE), new ItemStack(Items.NAME_TAG));
    }

    private static final class Checker {
        private final GameTestHelper helper;
        private final ServerLevel level;
        private final GeyserSession session;
        private final PredictionTally tally = new PredictionTally(KNOWN_MISMATCHES);
        private final List<ItemStack> items = itemsToTest();
        private final BlockPos pos;

        private Checker(GameTestHelper helper) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.session = GameTestSession.create(level.getServer());
            this.pos = helper.absolutePos(new BlockPos(0, 3, 0));
        }

        private void checkBlock(BlockState state) {
            String subject = state.toString();
            List<Direction> faces = state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                ? List.of(Direction.UP, state.getValue(BlockStateProperties.HORIZONTAL_FACING)) : List.of(Direction.UP);
            boolean foodMatters = state.is(Blocks.CAKE) || state.is(BlockTags.CANDLE_CAKES);
            for (ItemStack item : items) {
                boolean anyFood = foodMatters || item.has(DataComponents.FOOD);
                for (GameType gameType : GAME_TYPES) {
                    for (boolean sneaking : new boolean[] {false, true}) {
                        for (int food : anyFood ? new int[] {FULL, HUNGRY} : new int[] {FULL}) {
                            for (ItemStack other : otherHandItems(state, item)) {
                                for (Direction face : faces) {
                                    checkClick(subject, state, new ClickSetup(gameType, item, other, sneaking, food), InteractionHand.MAIN_HAND, face);
                                    checkClick(subject, state, new ClickSetup(gameType, other, item, sneaking, food), InteractionHand.OFF_HAND, face);
                                }
                            }
                        }
                    }
                }
            }
            clear();
        }

        /**
         * What the hand that isn't clicking holds: nothing, an item that makes sneaking skip the block, a shield that a
         * tool yields to, or glowstone for a respawn anchor.
         */
        private static List<ItemStack> otherHandItems(BlockState state, ItemStack item) {
            List<ItemStack> others = new ObjectArrayList<>();
            others.add(ItemStack.EMPTY);
            others.add(new ItemStack(Items.STICK));
            if (item.has(DataComponents.TOOL)) {
                others.add(new ItemStack(Items.SHIELD));
            }
            if (state.is(Blocks.RESPAWN_ANCHOR)) {
                others.add(new ItemStack(Items.GLOWSTONE));
            }
            return others;
        }

        private void checkClick(String subject, BlockState state, ClickSetup setup, InteractionHand hand, Direction face) {
            try {
                compareClick(subject, state, setup, hand, face);
            } catch (RuntimeException exception) {
                tally.skip(subject + " with " + ClickSetup.describe(setup.item(hand)), exception);
            }
        }

        private void compareClick(String subject, BlockState state, ClickSetup setup, InteractionHand hand, Direction face) {
            reset(state);
            Player player = setup.javaPlayer(helper);
            player.snapTo(Vec3.atCenterOf(pos).add(0, 1.5, 0), 0, 90);
            BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false);

            // MultiPlayerGameMode#performUseItemOn: the block step is skipped when sneaking with an item in either hand
            boolean blockSkipped = player.isSecondaryUseActive() && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty());
            boolean blockStops = !blockSkipped && ClientSide.run(() -> {
                InteractionResult result = state.useItemOn(player.getItemInHand(hand), level, player, hand, hit);
                if (result.consumesAction()) {
                    return true;
                }
                return result instanceof InteractionResult.TryEmptyHandInteraction && hand == InteractionHand.MAIN_HAND
                    && state.useWithoutItem(level, player, hit).consumesAction();
            });
            Boolean useOnStops = blockStops ? null : ClientSide.run(() -> {
                ItemStack stack = player.getItemInHand(hand);
                if (stack.isEmpty() || player.getCooldowns().isOnCooldown(stack)) {
                    return false;
                }
                // Minecraft#startUseItem stops on a failed use as well as a successful one
                InteractionResult result = stack.useOn(new UseOnContext(player, hand, hit));
                return result instanceof InteractionResult.Success || result instanceof InteractionResult.Fail;
            });

            setup.applyTo(session, helper);
            HandSlot handSlot = hand == InteractionHand.MAIN_HAND ? HandSlot.MAINHAND : HandSlot.OFFHAND;
            GeyserItemStack item = session.getPlayerInventory().getItemInHand(hand == InteractionHand.MAIN_HAND ? Hand.MAIN_HAND : Hand.OFF_HAND);
            org.geysermc.geyser.level.block.type.BlockState geyserState = org.geysermc.geyser.level.block.type.BlockState.of(Block.getId(state));
            org.geysermc.geyser.level.physics.Direction geyserFace = org.geysermc.geyser.level.physics.Direction.valueOf(face.name());

            String itemName = ClickSetup.describe(setup.item(hand));
            Supplier<String> context = () -> subject + " hand=" + hand + " face=" + face + " " + setup;
            tally.compare("blockStep", subject(state), itemName,
                name(JavaClickRules.blockStep(session, handSlot, item, geyserState, geyserFace)), name(blockStops), context);
            if (useOnStops != null) {
                tally.compare("itemUseOn", subject(state), itemName,
                    name(JavaClickRules.itemUseOn(session, handSlot, item, geyserState, geyserFace)), name(useOnStops), context);
            }
            tally.compare("blockClick", subject(state), itemName,
                name(JavaClickRules.blockClick(session, handSlot, item, geyserState, geyserFace)),
                name(blockStops || Boolean.TRUE.equals(useOnStops)), context);
        }

        /**
         * MultiPlayerGameMode#useItem for every item, looking at the sky.
         */
        private void checkItemUses() {
            List<ItemStack> stacks = new ObjectArrayList<>(items);
            for (Item item : BuiltInRegistries.ITEM) {
                if (item != Items.AIR && item.isEnabled(level.enabledFeatures())) {
                    stacks.add(new ItemStack(item));
                }
            }
            for (ItemStack stack : stacks) {
                String itemName = ClickSetup.describe(stack);
                for (GameType gameType : GAME_TYPES) {
                    for (boolean sneaking : new boolean[] {false, true}) {
                        for (int food : new int[] {FULL, HUNGRY}) {
                            for (InteractionHand hand : InteractionHand.values()) {
                                ClickSetup setup = hand == InteractionHand.MAIN_HAND
                                    ? new ClickSetup(gameType, stack, ItemStack.EMPTY, sneaking, food)
                                    : new ClickSetup(gameType, ItemStack.EMPTY, stack, sneaking, food);
                                setup.applyTo(session, helper);
                                GeyserItemStack item = hand == InteractionHand.MAIN_HAND
                                    ? session.getPlayerInventory().getItemInHand() : session.getPlayerInventory().getOffhand();
                                String geyser = name(JavaClickRules.itemUse(session, item));
                                if (geyser == null) {
                                    // Not modelled; don't run items that may search the world (eyes of ender) for nothing
                                    tally.compare("itemUse", "air", itemName, null, "", () -> "");
                                    continue;
                                }
                                try {
                                    tally.compare("itemUse", "air", itemName, geyser, name(javaUse(setup, hand)),
                                        () -> "hand=" + hand + " " + setup);
                                } catch (RuntimeException exception) {
                                    tally.skip("use of " + itemName, exception);
                                }
                            }
                        }
                    }
                }
            }
        }

        private boolean javaUse(ClickSetup setup, InteractionHand hand) {
            Player player = setup.javaPlayer(helper);
            BlockPos above = pos.above(10);
            player.snapTo(Vec3.atCenterOf(above), 0, -90);
            try {
                return ClientSide.run(() -> {
                    ItemStack stack = player.getItemInHand(hand);
                    if (stack.isEmpty() || player.getCooldowns().isOnCooldown(stack)) {
                        return false;
                    }
                    // Minecraft#startUseItem stops only on a successful use
                    return stack.use(level, player, hand) instanceof InteractionResult.Success;
                });
            } finally {
                discardEntities(new AABB(above).inflate(4));
            }
        }

        private void reset(BlockState state) {
            clear();
            level.setBlock(pos.below(), Blocks.STONE.defaultBlockState(), FLAGS);
            level.setBlock(pos, state, FLAGS);
        }

        private void clear() {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
            for (Direction direction : Direction.values()) {
                BlockPos neighbour = pos.relative(direction);
                if (direction != Direction.DOWN && !level.getBlockState(neighbour).isAir()) {
                    level.setBlock(neighbour, Blocks.AIR.defaultBlockState(), FLAGS);
                }
            }
            discardEntities(new AABB(pos).inflate(3));
        }

        private void discardEntities(AABB area) {
            level.getEntities((Entity) null, area, entity -> !(entity instanceof Player)).forEach(Entity::discard);
        }

        private static String subject(BlockState state) {
            return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        }

        private static String name(boolean stops) {
            return stops ? Step.STOPS.name() : Step.GOES_ON.name();
        }

        private static String name(Step step) {
            return step == Step.UNKNOWN ? null : step.name();
        }
    }

    @Override
    public MapCodec<JavaClickRulesTestInstance> codec() {
        return MAP_CODEC;
    }

    @Override
    protected MutableComponent typeDescription() {
        return Component.literal("Geyser Java click rules test");
    }
}
