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

import static net.minecraft.world.entity.EntityTypes.CAMEL;
import static net.minecraft.world.entity.EntityTypes.CAVE_SPIDER;
import static net.minecraft.world.entity.EntityTypes.COW;
import static net.minecraft.world.entity.EntityTypes.MINECART;
import static net.minecraft.world.entity.EntityTypes.OAK_BOAT;
import static net.minecraft.world.entity.EntityTypes.RAVAGER;
import static net.minecraft.world.entity.EntityTypes.VILLAGER;
import static net.minecraft.world.entity.EntityTypes.ZOMBIE;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInstance;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Interaction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.entity.animal.fish.Pufferfish;
import net.minecraft.world.entity.animal.fish.Salmon;
import net.minecraft.world.entity.animal.sniffer.Sniffer;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.Shulker;
import net.minecraft.world.entity.monster.cubemob.AbstractCubeMob;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.geyser.entity.EntityTypeDefinition;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.FallingBlockEntity;
import org.geysermc.geyser.entity.type.FishingHookEntity;
import org.geysermc.geyser.entity.type.player.PlayerEntity;
import org.geysermc.geyser.gametest.util.NetworkUtil;
import org.geysermc.geyser.registry.java.BuiltInJavaRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.java.entity.JavaSetEntityDataTranslator;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * Compares an entity's size and the seats of its riders on Java with a Geyser entity that gets the same metadata.
 */
public class EntityAttachmentsTest extends GeyserTestInstance {
    public static final MapCodec<EntityAttachmentsTest> MAP_CODEC = RecordCodecBuilder.mapCodec(instance ->
        commonFields(instance)
            .and(EntityType.CODEC.fieldOf("entity_type").forGetter(test -> test.entityType))
            .apply(instance, EntityAttachmentsTest::new)
    );

    private static final float TOLERANCE = 1e-4f;
    /** A new camel is still standing up for its first 52 ticks. */
    private static final int SETUP_TICKS = 60;

    /** Riders put on the entity under test, in boarding order. */
    private static final List<List<EntityType<?>>> RIDER_GROUPS = List.of(
        List.of(VILLAGER), List.of(COW), List.of(ZOMBIE), List.of(ZOMBIE, COW), List.of(COW, ZOMBIE), Collections.nCopies(4, ZOMBIE)
    );
    /** Vehicles the entity under test rides alone. */
    private static final List<EntityType<?>> VEHICLES = List.of(OAK_BOAT, MINECART, CAVE_SPIDER, RAVAGER);
    /** Vehicles the entity under test shares with a zombie, in front of it and behind it. */
    private static final List<EntityType<?>> TWO_SEATERS = List.of(OAK_BOAT, CAMEL);

    /** A change to the entity under test, for entities of the given type only. */
    private record State(String name, Class<?> type, Consumer<Entity> change) {}

    private static final List<State> STATES = states();

    private final EntityType<?> entityType;

    public EntityAttachmentsTest(HolderGetter<TestEnvironmentDefinition<?>> testEnvironments, boolean required, EntityType<?> entityType) {
        super(testEnvironments, required, SETUP_TICKS);
        this.entityType = entityType;
    }

    private static <T extends Entity> State state(String name, Class<T> type, Consumer<T> change) {
        return new State(name, type, entity -> {
            change.accept(type.cast(entity));
            entity.refreshDimensions();
        });
    }

    private static List<State> states() {
        // The default state is not refreshed: an interaction is 0x0 until a size value changes
        List<State> states = new ArrayList<>(List.of(
            new State("default", Entity.class, entity -> {}),
            state("baby", Mob.class, mob -> mob.setBaby(true)),
            state("phantom size 3", Phantom.class, phantom -> phantom.setPhantomSize(3)),
            state("salmon small", Salmon.class, salmon -> call(salmon, "setVariant", Salmon.Variant.SMALL)),
            state("salmon large", Salmon.class, salmon -> call(salmon, "setVariant", Salmon.Variant.LARGE)),
            state("armor stand small", ArmorStand.class, stand -> call(stand, "setSmall", true)),
            state("armor stand marker", ArmorStand.class, stand -> call(stand, "setMarker", true)),
            state("sniffer digging", Sniffer.class, sniffer -> call(sniffer, "setState", Sniffer.State.DIGGING)),
            state("area effect cloud radius 1", AreaEffectCloud.class, cloud -> cloud.setRadius(1f)),
            state("interaction 2x3", Interaction.class, interaction -> {
                call(interaction, "setWidth", 2f);
                call(interaction, "setHeight", 3f);
            }),
            // Java also takes the sitting camel's seat from its last pose change
            state("camel sitting at rest", Camel.class, camel -> {
                camel.setPose(Pose.SITTING);
                camel.resetLastPoseChangeTick(-1);
            })
        ));
        for (int size : new int[]{1, 2, 4}) {
            states.add(state("cube size " + size, AbstractCubeMob.class, cube -> cube.setSize(size, false)));
        }
        for (int puffState : new int[]{0, 1, 2}) {
            states.add(state("pufferfish puff " + puffState, Pufferfish.class, fish -> fish.setPuffState(puffState)));
        }
        for (int peek : new int[]{50, 100}) {
            states.add(state("shulker peek " + peek, Shulker.class, shulker -> {
                call(shulker, "setRawPeekAmount", peek);
                // Java opens the lid a step at a time
                while ((boolean) call(shulker, "updatePeekAmount")) {}
            }));
        }
        // Standing is the default state, and only camels sit (see above)
        for (Pose pose : EnumSet.complementOf(EnumSet.of(Pose.STANDING, Pose.SITTING))) {
            states.add(state("pose " + pose, LivingEntity.class, living -> living.setPose(pose)));
        }
        for (float scale : new float[]{0.5f, 2f}) {
            states.add(state("scale " + scale, LivingEntity.class, living -> living.getAttribute(Attributes.SCALE).setBaseValue(scale)));
            states.add(state("baby, scale " + scale, Mob.class, mob -> {
                mob.setBaby(true);
                mob.getAttribute(Attributes.SCALE).setBaseValue(scale);
            }));
        }
        return states;
    }

    /** Calls a private Java method by its name. */
    private static Object call(Entity target, String name, Object... arguments) {
        for (Class<?> owner = target.getClass(); owner != null; owner = owner.getSuperclass()) {
            for (Method method : owner.getDeclaredMethods()) {
                if (method.getName().equals(name)) {
                    try {
                        method.setAccessible(true);
                        return method.invoke(target, arguments);
                    } catch (ReflectiveOperationException exception) {
                        throw new IllegalStateException(exception);
                    }
                }
            }
        }
        throw new IllegalArgumentException("No method " + name + " on " + target.getClass());
    }

    @Override
    public void run(GameTestHelper helper) {
        new Run(helper).checkAll();
        helper.succeed();
    }

    @Override
    public MapCodec<? extends GameTestInstance> codec() {
        return MAP_CODEC;
    }

    @Override
    protected MutableComponent typeDescription() {
        return Component.literal("Geyser Entity Attachments Test for " + entityType);
    }

    /** One run of the test: the Java entities it spawns, and a session for their Geyser copies. */
    private final class Run {
        private final GameTestHelper helper;
        private final GeyserSession session = mock(GeyserSession.class, RETURNS_DEEP_STUBS);
        private final ProtocolInfo<ClientGamePacketListener> protocol;
        private final List<Entity> spawned = new ArrayList<>();

        private Run(GameTestHelper helper) {
            this.helper = helper;
            this.protocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(helper.getLevel().registryAccess()));
        }

        private void checkAll() {
            try {
                Entity probe = spawn(entityType);
                for (State state : STATES) {
                    if (state.type().isInstance(probe)) {
                        check(state);
                    }
                }
            } finally {
                spawned.forEach(Entity::discard);
            }
        }

        private void check(State state) {
            checkSize(state, subject(state));
            for (List<EntityType<?>> riders : RIDER_GROUPS) {
                checkSeats(state, subject(state), riders.stream().map(this::spawn).toList());
            }
            for (EntityType<?> vehicle : VEHICLES) {
                checkSeats(state, spawn(vehicle), List.of(subject(state)));
            }
            for (EntityType<?> vehicle : TWO_SEATERS) {
                checkSeats(state, spawn(vehicle), List.of(spawn(ZOMBIE), subject(state)));
                checkSeats(state, spawn(vehicle), List.of(subject(state), spawn(ZOMBIE)));
            }
        }

        private Entity spawn(EntityType<?> type) {
            Entity entity = type == EntityTypes.PLAYER
                ? helper.makeMockPlayer(GameType.SURVIVAL)
                : type.create(helper.getLevel(), EntitySpawnReason.COMMAND);
            entity.setYRot(0f); // random for new mobs, and Java turns the seats with it
            spawned.add(entity);
            return entity;
        }

        /** A new entity under test, in the given state. */
        private Entity subject(State state) {
            Entity entity = spawn(entityType);
            state.change().accept(entity);
            return entity;
        }

        private void checkSize(State state, Entity java) {
            var geyser = mirror(java);
            helper.assertTrue(near(java.getBbWidth(), geyser.getSize().width()) && near(java.getBbHeight(), geyser.getSize().height()),
                entityType + " [" + state.name() + "] size: Java " + java.getBbWidth() + "x" + java.getBbHeight()
                    + ", Geyser " + geyser.getSize().width() + "x" + geyser.getSize().height());
        }

        /** Boards the riders in order, then compares where Java and Geyser put each of them. */
        private void checkSeats(State state, Entity vehicle, List<Entity> riders) {
            for (Entity rider : riders) {
                if (!rider.startRiding(vehicle, true, false)) {
                    break; // the vehicle is full
                }
            }

            var geyserVehicle = mirror(vehicle);
            geyserVehicle.setPassengerIds(IntList.of(vehicle.getPassengers().stream().mapToInt(Entity::getId).toArray()));
            for (Entity rider : vehicle.getPassengers()) {
                if (rider instanceof BlockAttachedEntity) {
                    continue; // snaps to the block grid
                }
                vehicle.positionRider(rider);
                Vec3 java = rider.position().subtract(vehicle.position());
                var geyserRider = mirror(rider);
                Vector3f geyser = geyserVehicle.getRiderPosition(geyserRider).sub(geyserRider.getRidingOffset(geyserVehicle));
                helper.assertTrue(near(java.x, geyser.getX()) && near(java.y, geyser.getY()) && near(java.z, geyser.getZ()),
                    entityType + " [" + state.name() + "] " + rider.getType() + " in seat " + vehicle.getPassengers().indexOf(rider)
                        + " of " + vehicle.getType() + ": Java " + java + ", Geyser " + geyser);
            }
        }

        /**
         * A Geyser entity that only knows what the server would send for the Java entity.
         */
        private org.geysermc.geyser.entity.type.Entity mirror(Entity java) {
            EntityTypeDefinition<?> definition = BuiltInJavaRegistries.ENTITY_TYPE.getOrThrow(BuiltInRegistries.ENTITY_TYPE.getIdOrThrow(java.getType()));
            EntitySpawnContext context = new EntitySpawnContext(session, definition, java.getId(), java.getUUID());
            org.geysermc.geyser.entity.type.Entity entity;
            if (definition.factory() != null) {
                entity = definition.factory().create(context);
            } else if (java.getType() == EntityTypes.PLAYER) {
                entity = new PlayerEntity(context, "player", null);
            } else if (java.getType() == EntityTypes.FALLING_BLOCK) {
                entity = new FallingBlockEntity(context, 0);
            } else {
                entity = new FishingHookEntity(context, mock(PlayerEntity.class));
            }

            when(session.getEntityCache().getEntityByJavaId(java.getId())).thenReturn(entity);
            List<SynchedEntityData.DataValue<?>> values = java.getEntityData().getNonDefaultValues();
            if (values != null) {
                var packet = NetworkUtil.mojangToGeyserPacket(protocol, new ClientboundSetEntityDataPacket(java.getId(), values));
                new JavaSetEntityDataTranslator().translate(session, (org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundSetEntityDataPacket) packet);
            }
            if (java instanceof LivingEntity living) {
                ((org.geysermc.geyser.entity.type.LivingEntity) entity).setAttributeScale((float) living.getAttributeValue(Attributes.SCALE));
            }
            return entity;
        }

        private static boolean near(double java, float geyser) {
            return Math.abs(java - geyser) <= TOLERANCE;
        }
    }
}
