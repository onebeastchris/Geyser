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

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.equine.AbstractChestedHorse;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.gametest.util.ClickSetup;
import org.geysermc.geyser.gametest.util.ClientSide;
import org.geysermc.geyser.gametest.util.GameTestSession;
import org.geysermc.geyser.gametest.util.NetworkUtil;
import org.geysermc.geyser.gametest.util.PredictionTally;
import org.geysermc.geyser.gametest.util.PredictionTally.KnownMismatch;
import org.geysermc.geyser.registry.Registries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;

import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Checks Geyser's prediction of a Java client's entity click (Entity#predictInteractionHand and each hand's
 * Entity#interactAt/#interact) against Player#interactOn and the hand loop of Minecraft#startUseItem, run on the
 * server's level as client-side code.
 */
public class EntityInteractionTestInstance extends GeyserTestInstance {
    public static final MapCodec<EntityInteractionTestInstance> MAP_CODEC = RecordCodecBuilder.mapCodec(instance ->
        commonFields(instance).apply(instance, EntityInteractionTestInstance::new));
    private static final long TICK_BUDGET_NANOS = 40_000_000L;
    private static final List<GameType> GAME_TYPES = List.of(GameType.SURVIVAL, GameType.CREATIVE, GameType.ADVENTURE);

    /**
     * Disagreements where Geyser is wrong, until its entity interactions are fixed.
     */
    private static final List<KnownMismatch> KNOWN_MISMATCHES = List.of(
        // Minecraft#startUseItem tries the main hand item's use (MultiPlayerGameMode#useItem) before the offhand's entity
        // click, and a successful use ends the click. Entity#predictInteractionHand only looks at the entity clicks.
        new KnownMismatch("predictInteractionHand after main item use", ".*", ".*",
            "Entity#predictInteractionHand ignores the main hand item's use"),
        // SkeletonHorse#canUseSlot allows every slot, so even an untamed or baby skeleton horse takes a saddle
        // (Equippable#equipOnTarget). SkeletonHorseEntity inherits AbstractHorseEntity#canUseSlot, which needs a tamed adult.
        new KnownMismatch("interact", "minecraft:skeleton_horse.*", "minecraft:saddle.*",
            "SkeletonHorseEntity doesn't override canUseSlot"),
        new KnownMismatch("predictInteractionHand", "minecraft:skeleton_horse.*", ".*minecraft:saddle.*",
            "SkeletonHorseEntity doesn't override canUseSlot")
    );

    public EntityInteractionTestInstance(HolderGetter<TestEnvironmentDefinition<?>> testEnvironments, boolean required) {
        super(testEnvironments, required, 20 * 60 * 20);
    }

    @Override
    public void run(GameTestHelper helper) {
        Checker checker = new Checker(helper);
        Iterator<Variant> variants = variants(helper).iterator();
        boolean[] done = new boolean[1];
        helper.onEachTick(() -> {
            if (done[0]) {
                return;
            }
            long end = System.nanoTime() + TICK_BUDGET_NANOS;
            while (variants.hasNext() && System.nanoTime() < end) {
                checker.check(variants.next());
            }
            if (variants.hasNext()) {
                return;
            }
            done[0] = true;
            String failure = checker.tally.report("EntityInteraction");
            if (failure == null) {
                helper.succeed();
            } else {
                helper.fail(failure);
            }
        });
    }

    private record Variant(String name, EntityType<?> type, BiConsumer<Entity, Player> setup) {
        @Override
        public String toString() {
            return BuiltInRegistries.ENTITY_TYPE.getKey(type) + (name.isEmpty() ? "" : "[" + name + "]");
        }
    }

    /**
     * Every entity type, plus the states its interactions branch on: baby, tamed by the player or someone else,
     * saddled, with a chest, sheared.
     */
    private static List<Variant> variants(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        List<Variant> variants = new ObjectArrayList<>();
        for (EntityType<?> type : BuiltInRegistries.ENTITY_TYPE) {
            if (!type.isEnabled(level.enabledFeatures())) {
                continue;
            }
            Entity sample = type.create(level, EntitySpawnReason.COMMAND);
            if (sample == null) {
                continue;
            }
            variants.add(new Variant("", type, (_, _) -> {}));
            if (sample instanceof AgeableMob) {
                variants.add(new Variant("baby", type, (entity, _) -> ((AgeableMob) entity).setBaby(true)));
            }
            if (sample instanceof TamableAnimal) {
                variants.add(new Variant("tamed", type, (entity, player) -> ((TamableAnimal) entity).tame(player)));
                variants.add(new Variant("tamed_by_other", type, (entity, _) -> {
                    ((TamableAnimal) entity).setTame(true, false);
                    ((TamableAnimal) entity).setOwnerReference(EntityReference.of(UUID.randomUUID()));
                }));
            }
            if (sample instanceof AbstractHorse) {
                variants.add(new Variant("tamed", type, (entity, player) -> tameHorse(entity, player)));
            }
            if (sample instanceof AbstractChestedHorse) {
                variants.add(new Variant("tamed_chested", type, (entity, player) -> {
                    tameHorse(entity, player);
                    ((AbstractChestedHorse) entity).setChest(true);
                }));
            }
            if (sample instanceof LivingEntity living && living.isEquippableInSlot(new ItemStack(Items.SADDLE), EquipmentSlot.SADDLE)) {
                variants.add(new Variant("saddled", type, (entity, player) -> {
                    if (entity instanceof AbstractHorse) {
                        tameHorse(entity, player);
                    }
                    ((LivingEntity) entity).setItemSlot(EquipmentSlot.SADDLE, new ItemStack(Items.SADDLE));
                }));
            }
            if (sample instanceof Sheep) {
                variants.add(new Variant("sheared", type, (entity, _) -> ((Sheep) entity).setSheared(true)));
            }
            sample.discard();
        }
        return variants;
    }

    private static void tameHorse(Entity entity, Player player) {
        ((AbstractHorse) entity).setTamed(true);
        ((AbstractHorse) entity).setOwner(player);
    }

    private static List<ItemStack> itemsToTest() {
        ItemStack nameTag = new ItemStack(Items.NAME_TAG);
        nameTag.set(DataComponents.CUSTOM_NAME, Component.literal("Name"));
        return List.of(ItemStack.EMPTY, new ItemStack(Items.WHEAT), new ItemStack(Items.WHEAT_SEEDS), new ItemStack(Items.BUCKET),
            new ItemStack(Items.WATER_BUCKET), new ItemStack(Items.SHEARS), new ItemStack(Items.SADDLE), new ItemStack(Items.LEAD),
            nameTag, new ItemStack(Items.NAME_TAG), new ItemStack(Items.DYE.red()), new ItemStack(Items.PIG_SPAWN_EGG),
            new ItemStack(Items.COOKED_BEEF), new ItemStack(Items.GOLDEN_APPLE), new ItemStack(Items.GOLDEN_CARROT),
            new ItemStack(Items.COD), new ItemStack(Items.BONE), new ItemStack(Items.GLASS_BOTTLE), new ItemStack(Items.BOWL),
            new ItemStack(Items.IRON_INGOT), new ItemStack(Items.CHEST), new ItemStack(Items.IRON_HORSE_ARMOR),
            new ItemStack(Items.CARPET.white()), new ItemStack(Items.CARROT_ON_A_STICK), new ItemStack(Items.SNOWBALL),
            new ItemStack(Items.STICK), new ItemStack(Items.BRUSH), new ItemStack(Items.DIRT), new ItemStack(Items.POPPY));
    }

    /**
     * What the offhand holds while the main hand holds each item.
     */
    private static List<ItemStack> offhandItems() {
        return List.of(ItemStack.EMPTY, new ItemStack(Items.WHEAT), new ItemStack(Items.LEAD), new ItemStack(Items.SHEARS),
            new ItemStack(Items.SADDLE));
    }

    private static final class Checker {
        private static final Method PREDICT_INTERACTION_HAND;

        static {
            try {
                PREDICT_INTERACTION_HAND = org.geysermc.geyser.entity.type.Entity.class.getDeclaredMethod("predictInteractionHand");
                PREDICT_INTERACTION_HAND.setAccessible(true);
            } catch (NoSuchMethodException exception) {
                throw new IllegalStateException(exception);
            }
        }

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final GeyserSession session;
        private final ProtocolInfo<ClientGamePacketListener> protocol;
        private final PredictionTally tally = new PredictionTally(KNOWN_MISMATCHES);
        private final List<ItemStack> items = itemsToTest();
        private final List<ItemStack> offhandItems = offhandItems();
        private final Vec3 pos;

        private Checker(GameTestHelper helper) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.session = GameTestSession.create(level.getServer());
            this.protocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(level.registryAccess()));
            this.pos = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(0, 3, 0)));
        }

        private void check(Variant variant) {
            String subject = variant.toString();
            org.geysermc.geyser.entity.type.Entity geyserEntity = null;
            try {
                Entity sample = spawn(variant);
                geyserEntity = translate(sample);
                sample.discard();
                if (geyserEntity == null) {
                    tally.skip(subject, "Geyser doesn't spawn it");
                    return;
                }
                for (ItemStack main : items) {
                    for (ItemStack off : offhandItems) {
                        boolean anyFood = main.has(DataComponents.FOOD);
                        for (GameType gameType : GAME_TYPES) {
                            for (boolean sneaking : new boolean[] {false, true}) {
                                for (int food : anyFood ? new int[] {20, 10} : new int[] {20}) {
                                    checkClick(variant, geyserEntity, new ClickSetup(gameType, main, off, sneaking, food));
                                }
                            }
                        }
                    }
                    // The item in the offhand only
                    for (GameType gameType : GAME_TYPES) {
                        for (boolean sneaking : new boolean[] {false, true}) {
                            checkClick(variant, geyserEntity, new ClickSetup(gameType, ItemStack.EMPTY, main, sneaking, 20));
                        }
                    }
                }
            } catch (RuntimeException exception) {
                tally.skip(subject, exception);
            } finally {
                if (geyserEntity != null) {
                    session.getEntityCache().removeEntity(geyserEntity);
                }
                level.getEntities((Entity) null, new AABB(pos, pos).inflate(6), entity -> !(entity instanceof Player)).forEach(Entity::discard);
            }
        }

        private Entity spawn(Variant variant) {
            Player owner = new ClickSetup(GameType.SURVIVAL, ItemStack.EMPTY, ItemStack.EMPTY, false, 20).javaPlayer(helper);
            Entity entity = variant.type().create(level, EntitySpawnReason.COMMAND);
            entity.snapTo(pos);
            entity.setNoGravity(true);
            variant.setup().accept(entity, owner);
            level.addFreshEntity(entity);
            return entity;
        }

        /**
         * What a Java client gets told about the entity when it starts tracking it, sent through Geyser's translators.
         */
        private org.geysermc.geyser.entity.type.@Nullable Entity translate(Entity entity) {
            translate(new ClientboundAddEntityPacket(entity.getId(), entity.getUUID(), entity.getX(), entity.getY(), entity.getZ(),
                entity.getXRot(), entity.getYRot(), entity.getType(), 0, Vec3.ZERO, entity.getYHeadRot()));
            List<SynchedEntityData.DataValue<?>> data = entity.getEntityData().getNonDefaultValues();
            if (data != null) {
                translate(new ClientboundSetEntityDataPacket(entity.getId(), data));
            }
            if (entity instanceof LivingEntity living) {
                List<Pair<EquipmentSlot, ItemStack>> equipment = new ObjectArrayList<>();
                for (EquipmentSlot slot : EquipmentSlot.VALUES) {
                    if (!living.getItemBySlot(slot).isEmpty()) {
                        equipment.add(Pair.of(slot, living.getItemBySlot(slot)));
                    }
                }
                if (!equipment.isEmpty()) {
                    translate(new ClientboundSetEquipmentPacket(entity.getId(), equipment));
                }
            }
            return session.getEntityCache().getEntityByJavaId(entity.getId());
        }

        @SuppressWarnings("unchecked")
        private void translate(net.minecraft.network.protocol.Packet<?> mojang) {
            Packet packet = NetworkUtil.mojangToGeyserPacket(protocol, mojang);
            ((PacketTranslator<Packet>) Registries.JAVA_PACKET_TRANSLATORS.get(packet.getClass())).translate(session, packet);
        }

        private void checkClick(Variant variant, org.geysermc.geyser.entity.type.Entity geyserEntity, ClickSetup setup) {
            try {
                compareClick(variant, geyserEntity, setup);
            } catch (RuntimeException exception) {
                tally.skip(variant + " with " + ClickSetup.describe(setup.mainHand()) + " + " + ClickSetup.describe(setup.offhand()), exception);
            }
        }

        private void compareClick(Variant variant, org.geysermc.geyser.entity.type.Entity geyserEntity, ClickSetup setup) {
            String subject = variant.toString();
            boolean main = javaInteracts(variant, setup, InteractionHand.MAIN_HAND);
            boolean off = javaInteracts(variant, setup, InteractionHand.OFF_HAND);

            setup.applyTo(session, helper);
            Supplier<String> context = () -> subject + " " + setup;
            String mainItem = ClickSetup.describe(setup.mainHand());
            String offItem = ClickSetup.describe(setup.offhand());
            tally.compare("interact", subject, mainItem + " main", geyserInteracts(geyserEntity, Hand.MAIN_HAND), String.valueOf(main), context);
            tally.compare("interact", subject, offItem + " off", geyserInteracts(geyserEntity, Hand.OFF_HAND), String.valueOf(off), context);

            // Minecraft#startUseItem: for each hand, the entity click, then the item's use; the first success ends it.
            // A main hand item that's used stops the offhand's entity click; that's counted on its own.
            boolean mainUseFirst = !main && off && !setup.mainHand().isEmpty() && javaUses(setup);
            String javaHand = main ? "MAIN_HAND" : off && !mainUseFirst ? "OFF_HAND" : "none";
            Hand predicted = predictInteractionHand(geyserEntity);
            tally.compare(mainUseFirst ? "predictInteractionHand after main item use" : "predictInteractionHand", subject,
                mainItem + " + " + offItem, predicted == null ? "none" : predicted.name(), javaHand, context);
        }

        private boolean javaInteracts(Variant variant, ClickSetup setup, InteractionHand hand) {
            Entity entity = spawn(variant);
            try {
                Player player = setup.javaPlayer(helper);
                player.snapTo(entity.position().add(0, 0, 2), 180, 0);
                Vec3 location = new Vec3(0, entity.getBbHeight() / 2, 0);
                // MultiPlayerGameMode#interact; Minecraft#startUseItem stops only on a success
                return ClientSide.run(() -> player.interactOn(entity, hand, location)) instanceof InteractionResult.Success;
            } finally {
                entity.discard();
            }
        }

        private boolean javaUses(ClickSetup setup) {
            Player player = setup.javaPlayer(helper);
            player.snapTo(pos.add(0, 0, 2), 180, -90);
            return ClientSide.run(() -> {
                ItemStack stack = player.getMainHandItem();
                return !player.getCooldowns().isOnCooldown(stack)
                    && stack.use(level, player, InteractionHand.MAIN_HAND) instanceof InteractionResult.Success;
            });
        }

        private String geyserInteracts(org.geysermc.geyser.entity.type.Entity entity, Hand hand) {
            session.setPredictingInteraction(true);
            try {
                return String.valueOf(entity.interactAt(hand).consumesAction() || entity.interact(hand).consumesAction());
            } finally {
                session.setPredictingInteraction(false);
            }
        }

        private static @Nullable Hand predictInteractionHand(org.geysermc.geyser.entity.type.Entity entity) {
            try {
                return (Hand) PREDICT_INTERACTION_HAND.invoke(entity);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }

    @Override
    public MapCodec<EntityInteractionTestInstance> codec() {
        return MAP_CODEC;
    }

    @Override
    protected MutableComponent typeDescription() {
        return Component.literal("Geyser entity interaction prediction test");
    }
}
