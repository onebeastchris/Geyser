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
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * Compares the dimensions and passenger seats of a Java entity with the Geyser entity that is fed the same metadata.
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
    /** Stands for the entity under test in a {@link Seating}. */
    private static final EntityType<?> SELF = null;

    /** A change to the entity under test; only applied to entities that are an instance of the type. */
    private record State(String name, Class<?> type, Consumer<Entity> change) {}

    /** The vehicle and the riders, in boarding order. */
    private record Seating(String name, EntityType<?> vehicle, List<EntityType<?>> riders) {}

    private static final List<State> STATES = states();
    private static final List<Seating> SEATINGS = List.of(
        seating("villager", SELF, EntityTypes.VILLAGER),
        seating("cow", SELF, EntityTypes.COW),
        seating("zombie", SELF, EntityTypes.ZOMBIE),
        seating("zombie, cow", SELF, EntityTypes.ZOMBIE, EntityTypes.COW),
        seating("cow, zombie", SELF, EntityTypes.COW, EntityTypes.ZOMBIE),
        seating("4 zombies", SELF, EntityTypes.ZOMBIE, EntityTypes.ZOMBIE, EntityTypes.ZOMBIE, EntityTypes.ZOMBIE),
        seating("oak boat", EntityTypes.OAK_BOAT, SELF),
        seating("oak boat behind a zombie", EntityTypes.OAK_BOAT, EntityTypes.ZOMBIE, SELF),
        seating("oak boat in front of a zombie", EntityTypes.OAK_BOAT, SELF, EntityTypes.ZOMBIE),
        seating("minecart", EntityTypes.MINECART, SELF),
        seating("camel behind a zombie", EntityTypes.CAMEL, EntityTypes.ZOMBIE, SELF),
        seating("cave spider", EntityTypes.CAVE_SPIDER, SELF),
        seating("ravager", EntityTypes.RAVAGER, SELF)
    );

    private final EntityType<?> entityType;

    public EntityAttachmentsTest(HolderGetter<TestEnvironmentDefinition<?>> testEnvironments, boolean required, EntityType<?> entityType) {
        super(testEnvironments, required, SETUP_TICKS);
        this.entityType = entityType;
    }

    private static Seating seating(String name, EntityType<?> vehicle, EntityType<?>... riders) {
        return new Seating(name, vehicle, Arrays.asList(riders));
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
            state("salmon small", Salmon.class, salmon -> invoke(Salmon.class, salmon, "setVariant", Salmon.Variant.SMALL)),
            state("salmon large", Salmon.class, salmon -> invoke(Salmon.class, salmon, "setVariant", Salmon.Variant.LARGE)),
            state("armor stand small", ArmorStand.class, stand -> invoke(ArmorStand.class, stand, "setSmall", true)),
            state("armor stand marker", ArmorStand.class, stand -> invoke(ArmorStand.class, stand, "setMarker", true)),
            state("sniffer digging", Sniffer.class, sniffer -> invoke(Sniffer.class, sniffer, "setState", Sniffer.State.DIGGING)),
            state("area effect cloud radius 1", AreaEffectCloud.class, cloud -> cloud.setRadius(1f)),
            state("interaction 2x3", Interaction.class, interaction -> {
                invoke(Interaction.class, interaction, "setWidth", 2f);
                invoke(Interaction.class, interaction, "setHeight", 3f);
            }),
            // Java derives the sitting camel's seat from its last pose change as well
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
                invoke(Shulker.class, shulker, "setRawPeekAmount", peek);
                while ((boolean) invoke(Shulker.class, shulker, "updatePeekAmount")) {
                    // Java moves the lid a step at a time
                }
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

    /** For private methods; Java's names are not obfuscated. */
    private static Object invoke(Class<?> owner, Entity target, String name, Object... arguments) {
        try {
            Method method = Arrays.stream(owner.getDeclaredMethods()).filter(candidate -> candidate.getName().equals(name)).findFirst().orElseThrow();
            method.setAccessible(true);
            return method.invoke(target, arguments);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static EntityTypeDefinition<?> definition(EntityType<?> type) {
        return BuiltInJavaRegistries.ENTITY_TYPE.getOrThrow(BuiltInRegistries.ENTITY_TYPE.getIdOrThrow(type));
    }

    @Override
    public void run(GameTestHelper helper) {
        // Fails when the type has no definition
        definition(entityType);

        Scenarios scenarios = new Scenarios(helper);
        try {
            scenarios.checkAll();
        } finally {
            scenarios.discard();
        }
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

    private final class Scenarios {
        private final GameTestHelper helper;
        private final GeyserSession session = mock(GeyserSession.class, RETURNS_DEEP_STUBS);
        private final ProtocolInfo<ClientGamePacketListener> protocol;
        private final List<Entity> created = new ArrayList<>();

        private Scenarios(GameTestHelper helper) {
            this.helper = helper;
            this.protocol = GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(helper.getLevel().registryAccess()));
        }

        private void checkAll() {
            Entity probe = create(entityType);
            for (State state : STATES) {
                if (state.type().isInstance(probe)) {
                    checkDimensions(state);
                    SEATINGS.forEach(seating -> checkSeating(state, seating));
                }
            }
        }

        private void discard() {
            created.forEach(Entity::discard);
        }

        private Entity create(EntityType<?> type) {
            Entity entity = type == EntityTypes.PLAYER
                ? helper.makeMockPlayer(GameType.SURVIVAL)
                : type.create(helper.getLevel(), EntitySpawnReason.COMMAND);
            entity.setYRot(0f); // random for new mobs, and Java turns the seats with it
            created.add(entity);
            return entity;
        }

        private Entity createSubject(State state) {
            Entity entity = create(entityType);
            state.change().accept(entity);
            return entity;
        }

        /**
         * A Geyser entity that only knows what the server would send for the Java entity.
         */
        private org.geysermc.geyser.entity.type.Entity mirror(Entity java) {
            EntityTypeDefinition<?> definition = definition(java.getType());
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

        private void checkDimensions(State state) {
            Entity java = createSubject(state);
            var geyser = mirror(java);
            String where = entityType + " [" + state.name() + "]";
            assertNear(where + " width", java.getBbWidth(), geyser.getDimensions().width());
            assertNear(where + " height", java.getBbHeight(), geyser.getDimensions().height());
        }

        private void checkSeating(State state, Seating seating) {
            Entity subject = createSubject(state);
            Entity vehicle = seating.vehicle() == SELF ? subject : create(seating.vehicle());
            for (EntityType<?> type : seating.riders()) {
                Entity rider = type == SELF ? subject : create(type);
                if (!rider.startRiding(vehicle, true, false)) {
                    break;
                }
            }

            var geyserVehicle = mirror(vehicle);
            geyserVehicle.setPassengerIds(IntList.of(vehicle.getPassengers().stream().mapToInt(Entity::getId).toArray()));
            for (Entity rider : vehicle.getPassengers()) {
                if (rider instanceof BlockAttachedEntity) {
                    continue; // snaps to the block grid
                }
                vehicle.positionRider(rider);
                Vec3 expected = rider.position().subtract(vehicle.position());
                var geyserRider = mirror(rider);
                Vector3f actual = geyserVehicle.getPassengerRidingPosition(geyserRider).sub(geyserRider.getVehicleAttachmentPoint(geyserVehicle));

                String where = entityType + " [" + state.name() + "] " + seating.name() + ", " + rider.getType() + " on " + vehicle.getType() + " at seat " + vehicle.getPassengers().indexOf(rider);
                assertNear(where + " x", expected.x, actual.getX());
                assertNear(where + " y", expected.y, actual.getY());
                assertNear(where + " z", expected.z, actual.getZ());
            }
        }

        private void assertNear(String what, double expected, float actual) {
            helper.assertTrue(Math.abs(expected - actual) <= TOLERANCE, what + ": Java " + expected + ", Geyser " + actual);
        }
    }
}
