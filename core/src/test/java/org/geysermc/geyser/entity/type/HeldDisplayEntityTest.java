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

import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityProperties;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.MoveEntityAbsolutePacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.geysermc.geyser.GeyserBootstrap;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomBlocksEvent;
import org.geysermc.geyser.configuration.GeyserConfig;
import org.geysermc.geyser.entity.BedrockEntityDefinition;
import org.geysermc.geyser.entity.BedrockEntityDefinitions;
import org.geysermc.geyser.entity.CustomBedrockEntityDefinition;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.properties.GeyserEntityProperties;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.impl.entity.HitboxImpl;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.registry.mappings.BuiltInMappings;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.registry.type.DisplayModel;
import org.geysermc.geyser.registry.type.GeyserBedrockBlock;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.EntityUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.Pose;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.FloatEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.type.EntityType;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.mockContextScoreboard;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class HeldDisplayEntityTest {
    private static final ItemData STICK = ItemData.builder().definition(new SimpleItemDefinition("minecraft:stick", 1, false)).count(1).build();

    /**
     * The client smooths and clamps the rotation of a mob, so the pack has to get it instead.
     */
    @Test
    void rotationIsLeftToThePack() {
        spawn((context, display) -> {
            AddEntityPacket packet = next(context, AddEntityPacket.class);
            assertEquals(Vector2f.ZERO, packet.getRotation());
            assertEquals(90, property(packet.getProperties(), "yaw"));
            assertEquals(45, property(packet.getProperties(), "pitch"));

            display.moveAbsolute(display.position(), 120, 45, false, false);
            assertEquals(120, property(next(context, SetEntityDataPacket.class).getProperties(), "yaw"));
            assertNull(next(context, MoveEntityAbsolutePacket.class));
        });
    }

    /**
     * Java starts over for every delay it receives, even an unchanged one, but not for a new transformation alone.
     */
    @Test
    void onlyADelayRestartsTheInterpolation() {
        spawn((context, display) -> {
            display.setInterpolationDelay(new IntEntityMetadata(8, MetadataTypes.INT, 2));
            display.setTranslation(new ObjectEntityMetadata<>(11, MetadataTypes.VECTOR3, Vector3f.from(1, 2, 3)));
            display.updateBedrockMetadata();
            EntityProperties first = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(17, property(first, "start"));
            assertEquals(1, property(first, "revision"));
            assertEquals(3, property(first, "translation_z"));

            display.setInterpolationDelay(new IntEntityMetadata(8, MetadataTypes.INT, 2));
            display.updateBedrockMetadata();
            EntityProperties second = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(18, property(second, "start"));
            assertNull(property(second, "revision"));

            display.setTranslation(new ObjectEntityMetadata<>(11, MetadataTypes.VECTOR3, Vector3f.ZERO));
            display.updateBedrockMetadata();
            EntityProperties third = next(context, SetEntityDataPacket.class).getProperties();
            assertNull(property(third, "start"));
            assertEquals(2, property(third, "revision"));
        });
    }

    /**
     * The client moves over 3 ticks by itself, so 10 ticks need 8 even steps, and nothing is sent once the display is there.
     */
    @Test
    void longTeleportsAreSentInSteps() {
        spawn((context, display) -> {
            display.setTeleportDuration(new IntEntityMetadata(10, MetadataTypes.INT, 10));
            display.moveAbsolute(Vector3f.from(8, 0, 0), 90, 45, false, false);
            for (int i = 0; i < 20; i++) {
                display.tick();
            }

            List<Float> x = new ArrayList<>();
            MoveEntityAbsolutePacket packet;
            while ((packet = next(context, MoveEntityAbsolutePacket.class)) != null) {
                x.add(packet.getPosition().getX());
            }
            assertEquals(List.of(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f), x);
        });
    }

    /**
     * Showing the same thing again and a new interpolation duration must not restart a running interpolation in the pack.
     */
    @Test
    void onlyNewValuesCountAsAChange() {
        spawn((context, display) -> {
            display.showModel(DisplayModel.NONE);
            display.updateBedrockMetadata();
            assertEquals(1, property(next(context, SetEntityDataPacket.class).getProperties(), "revision"));

            display.showModel(DisplayModel.NONE);
            display.updateBedrockMetadata();
            assertNull(next(context, SetEntityDataPacket.class));

            display.setInterpolationDuration(new IntEntityMetadata(9, MetadataTypes.INT, 20));
            display.updateBedrockMetadata();
            EntityProperties properties = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(20, property(properties, "duration"));
            assertNull(property(properties, "revision"));
        });
    }

    /**
     * The pack only reads the model and its parts again if the revision changes.
     */
    @Test
    void aModelIsSentWithItsParts() {
        spawn((context, display) -> {
            display.showModel(new DisplayModel(7, 0, 0, 0, 0xFFFFFF, 0, 5));
            display.updateBedrockMetadata();
            EntityProperties properties = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(7, property(properties, "model"));
            assertEquals(5, property(properties, "hand"));
            assertEquals(1, property(properties, "revision"));
        });
    }

    @Test
    void noViewRangeHidesTheDisplay() {
        spawn((context, display) -> {
            display.setViewDistance(new FloatEntityMetadata(17, MetadataTypes.FLOAT, 0));
            display.updateBedrockMetadata();
            SetEntityDataPacket packet = next(context, SetEntityDataPacket.class);
            assertEquals(0f, packet.getMetadata().get(EntityDataTypes.SCALE));
            assertEquals(1, property(packet.getProperties(), "revision")); // The first update always has one
        });
    }

    /**
     * The client only ignores the box of the entity if the list has a hitbox, and moves that to the entity plus the pivot.
     */
    @Test
    void displaysCantBeTargeted() {
        spawn((context, display) -> {
            NbtMap hitboxes = next(context, AddEntityPacket.class).getMetadata().get(EntityDataTypes.HITBOX);
            assertEquals(-5_000, hitboxes.getList("Hitboxes", NbtType.COMPOUND).getFirst().getFloat("PivotY"));
            assertEquals(List.of(), HitboxImpl.fromMetaData(hitboxes));
        });
    }

    /**
     * The width of the entity is the size of its shadow, which Java doesn't draw for invisible displays.
     */
    @Test
    void onlyVisibleDisplaysHaveAShadow() {
        spawn((context, display) -> {
            display.setShadowRadius(new FloatEntityMetadata(18, MetadataTypes.FLOAT, Float.NaN));
            assertEquals(0, display.getBoundingBoxWidth());

            display.setShadowRadius(new FloatEntityMetadata(18, MetadataTypes.FLOAT, 1.5f));
            display.setPose(Pose.SNEAKING);
            assertEquals(2, display.getBoundingBoxWidth());

            display.setInvisible(true);
            assertEquals(0, display.getBoundingBoxWidth());
            assertEquals(0f, next(context, AddEntityPacket.class).getMetadata().get(EntityDataTypes.WIDTH));
        });
    }

    @Test
    void valuesStayInTheRangeOfTheProperties() {
        spawn((context, display) -> {
            display.setTranslation(new ObjectEntityMetadata<>(11, MetadataTypes.VECTOR3, Vector3f.from(Float.NaN, 1e30f, Float.NEGATIVE_INFINITY)));
            display.updateBedrockMetadata();
            EntityProperties properties = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(0, property(properties, "translation_x"));
            assertEquals(1_000_000, property(properties, "translation_y"));
            assertEquals(-1_000_000, property(properties, "translation_z"));
        });
    }

    @Test
    void brightnessIsOneProperty() {
        spawn((context, display) -> {
            display.setBrightness(new IntEntityMetadata(16, MetadataTypes.INT, 7 << 4 | 2 << 20));
            display.updateBedrockMetadata();
            assertEquals(1 + 7 + 16 * 2, property(next(context, SetEntityDataPacket.class).getProperties(), "light"));

            display.setBrightness(new IntEntityMetadata(16, MetadataTypes.INT, -1));
            display.updateBedrockMetadata();
            assertEquals(0, property(next(context, SetEntityDataPacket.class).getProperties(), "light"));
        });
    }

    /**
     * Java doesn't interpolate over more than 64 blocks.
     */
    @Test
    void farTeleportsAreNotSentInSteps() {
        spawn((context, display) -> {
            display.setTeleportDuration(new IntEntityMetadata(10, MetadataTypes.INT, 10));
            display.moveAbsolute(Vector3f.from(4, 0, 0), 90, 45, false, false);
            display.tick();
            display.moveAbsolute(Vector3f.from(100, 0, 0), 90, 45, false, true);
            display.tick();

            assertEquals(1f / 2, next(context, MoveEntityAbsolutePacket.class).getPosition().getX());
            MoveEntityAbsolutePacket packet = next(context, MoveEntityAbsolutePacket.class);
            assertEquals(100, packet.getPosition().getX());
            assertTrue(packet.isTeleported());
            assertNull(next(context, MoveEntityAbsolutePacket.class));
        });
    }

    @Test
    void displaysRideOnTopOfMobs() {
        spawn((context, display) -> {
            LivingEntity mob = mock(LivingEntity.class);
            when(mob.getEntityType()).thenReturn(EntityType.PIG);
            when(mob.getBoundingBoxHeight()).thenReturn(0.9f);
            EntityUtils.updateRiderRotationLock(display, mob, true);
            EntityUtils.updateMountOffset(display, mob, true, true, 0, 1);
            display.updateBedrockMetadata();
            var metadata = next(context, SetEntityDataPacket.class).getMetadata();
            assertEquals(Vector3f.from(0, 0.9f, 0), metadata.get(EntityDataTypes.SEAT_OFFSET));
            assertEquals(true, metadata.get(EntityDataTypes.SEAT_HAS_ROTATION));
        });
    }

    /**
     * The client only has two kinds of light for held items, and none of it matters for models.
     */
    @Test
    void onlyBrightHeldItemsUseTheLitEntity() {
        spawn((context, display) -> {
            assertEquals("geysermc:item_display", next(context, AddEntityPacket.class).getIdentifier());
            assertNull(respawnAfter(context, display, 15));
            display.showItem(STICK, 1);
            assertEquals("geysermc:item_display_lit", respawnAfter(context, display, 8).getIdentifier());
            assertEquals("geysermc:item_display", respawnAfter(context, display, 7).getIdentifier());
            assertEquals("geysermc:item_display_lit", respawnAfter(context, display, 15).getIdentifier());

            // The client would tell the server that its player got off
            when(context.session().getPlayerEntity().getVehicle()).thenReturn(display);
            assertNull(respawnAfter(context, display, 0));
            when(context.session().getPlayerEntity().getVehicle()).thenReturn(null);
            display.setPassengers(List.of());
            assertEquals("geysermc:item_display", next(context, AddEntityPacket.class).getIdentifier());
            assertEquals("geysermc:item_display_lit", respawnAfter(context, display, 15).getIdentifier());
            display.showModel(new DisplayModel(1, 0, 0, 0, 0xFFFFFF, 0, 0));
            assertEquals("geysermc:item_display", respawnAfter(context, display, 15).getIdentifier());
            while (context.nextPacket() != null);
        });
    }

    /**
     * The client forgets everything with the old entity, and Geyser usually only sends changes.
     */
    @Test
    void aNewEntityGetsAllValuesAgain() {
        spawn((context, display) -> {
            Entity vehicle = mock(Entity.class);
            Entity passenger = mock(Entity.class);
            List<Entity> riders = List.of(mock(Entity.class), display);
            when(vehicle.geyserId()).thenReturn(50L);
            when(vehicle.position()).thenReturn(Vector3f.from(5, 6, 7));
            when(vehicle.getPassengers()).thenReturn(riders);
            when(passenger.geyserId()).thenReturn(51L);
            display.setVehicle(vehicle);
            display.setPassengers(List.of(passenger));
            display.setTranslation(new ObjectEntityMetadata<>(11, MetadataTypes.VECTOR3, Vector3f.from(1, 2, 3)));
            display.setRiderSeatPosition(Vector3f.from(0, 2, 0));
            display.showItem(STICK, 1);
            display.updateBedrockMetadata();
            while (context.nextPacket() != null);

            AddEntityPacket packet = respawnAfter(context, display, 15);
            assertEquals("geysermc:item_display_lit", packet.getIdentifier());
            EntityProperties properties = packet.getProperties();
            assertEquals(BedrockEntityDefinitions.ITEM_DISPLAY.registeredProperties().getProperties().size(),
                properties.getIntProperties().size() + properties.getFloatProperties().size());
            assertEquals(3, property(properties, "translation_z"));
            assertEquals(1, property(properties, "scale_z"));
            assertEquals(3, property(properties, "revision"));
            assertEquals(1f, packet.getMetadata().get(EntityDataTypes.SCALE));
            assertEquals(HitboxImpl.DISABLED, packet.getMetadata().get(EntityDataTypes.HITBOX));
            assertEquals(Vector3f.from(0, 2, 0), packet.getMetadata().get(EntityDataTypes.SEAT_OFFSET));
            assertEquals(vehicle.position(), packet.getPosition());

            assertEquals(STICK, next(context, MobEquipmentPacket.class).getItem());
            assertEquals(new EntityLinkData(50, display.geyserId(), EntityLinkData.Type.PASSENGER, false, false, 0f), next(context, SetEntityLinkPacket.class).getEntityLink());
            assertEquals(new EntityLinkData(display.geyserId(), 51, EntityLinkData.Type.RIDER, false, false, 0f), next(context, SetEntityLinkPacket.class).getEntityLink());
        });
    }

    /**
     * Geyser replaces mushroom blocks with its own, which only the integrated pack has a model for in every state.
     */
    @Test
    void ownBlocksHaveTheModelOfTheVanillaOnes() {
        mockContextScoreboard(context -> {
            GeyserImpl geyser = GeyserImpl.getInstance();
            GeyserBootstrap bootstrap = mock(GeyserBootstrap.class);
            when(bootstrap.getResourceOrThrow(any())).thenAnswer(call -> getClass().getClassLoader().getResourceAsStream(call.getArgument(0)));
            when(geyser.getBootstrap()).thenReturn(bootstrap);
            GeyserConfig.GameplayConfig gameplay = mock(GeyserConfig.GameplayConfig.class);
            when(gameplay.enableIntegratedPack()).thenReturn(true);
            when(geyser.config().gameplay()).thenReturn(gameplay);
            doCallRealMethod().when(geyser).provider(any());
            BuiltInMappings.registerBlocks(mock(GeyserDefineCustomBlocksEvent.class));
            BlockState mushroom = Blocks.BROWN_MUSHROOM_BLOCK.defaultBlockState();
            DisplayModel.load();

            GeyserSession session = context.session();
            when(session.protocolVersion()).thenReturn(2259);
            BlockMappings mappings = mock(BlockMappings.class);
            when(mappings.getBedrockBlock(mushroom)).thenReturn(new GeyserBedrockBlock(1, NbtMap.builder().putString("name", "geyser_custom:brown_mushroom_block").build()));
            when(session.getBlockMappings()).thenReturn(mappings);

            BlockDisplayEntity display = new BlockDisplayEntity(EntitySpawnContext.DUMMY_CONTEXT.apply(session, UUID.randomUUID(), VanillaEntities.BLOCK_DISPLAY));
            display.setBlockState(new IntEntityMetadata(23, MetadataTypes.INT, mushroom.javaId()));
            display.spawnEntity();
            assertNotEquals(0, DisplayModel.of(session, mushroom).model());
            assertEquals(DisplayModel.of(session, mushroom).model(), property(next(context, AddEntityPacket.class).getProperties(), "model"));
        });
    }

    @Test
    void entitiesOfExtensionsOnlyGetTheirOwnProperties() {
        GeyserEntityProperties properties = new GeyserEntityProperties.Builder("test:display").add(ItemDisplayEntity.CONTEXT).build();
        spawn(new CustomBedrockEntityDefinition(IdentifierImpl.of("test", "display"), properties), (context, display) -> {
            EntityProperties sent = next(context, AddEntityPacket.class).getProperties();
            assertEquals(1, sent.getIntProperties().size());
            assertTrue(sent.getFloatProperties().isEmpty());
        });
    }

    /**
     * @return the spawn of the entity that replaces the old one, null if none does
     */
    private static AddEntityPacket respawnAfter(GeyserMockContext context, HeldDisplayEntity display, int blockLight) {
        display.setBrightness(new IntEntityMetadata(16, MetadataTypes.INT, blockLight << 4));
        display.updateBedrockMetadata();
        return next(context, RemoveEntityPacket.class) == null ? null : next(context, AddEntityPacket.class);
    }

    private static void spawn(BiConsumer<GeyserMockContext, HeldDisplayEntity> test) {
        spawn(BedrockEntityDefinitions.ITEM_DISPLAY, test);
    }

    private static void spawn(BedrockEntityDefinition definition, BiConsumer<GeyserMockContext, HeldDisplayEntity> test) {
        mockContextScoreboard(context -> {
            when(context.session().getBedrockDimension()).thenReturn(BedrockDimension.OVERWORLD);
            EntitySpawnContext spawnContext = EntitySpawnContext.DUMMY_CONTEXT.apply(context.session(), UUID.randomUUID(), VanillaEntities.ITEM_DISPLAY);
            spawnContext.bedrockEntityDefinition(definition);
            spawnContext.yaw(90);
            spawnContext.pitch(45);
            HeldDisplayEntity display = new ItemDisplayEntity(spawnContext);
            display.spawnEntity();
            test.accept(context, display);
        });
    }

    private static Float property(EntityProperties properties, String name) {
        int index = BedrockEntityDefinitions.ITEM_DISPLAY.registeredProperties().getPropertyIndex("geysermc:" + name);
        for (var property : properties.getFloatProperties()) {
            if (property.getIndex() == index) {
                return property.getValue();
            }
        }
        for (var property : properties.getIntProperties()) {
            if (property.getIndex() == index) {
                return (float) property.getValue();
            }
        }
        return null;
    }

    private static <T extends BedrockPacket> T next(GeyserMockContext context, Class<T> type) {
        BedrockPacket packet;
        while ((packet = context.nextPacket()) != null) {
            if (type.isInstance(packet)) {
                return type.cast(packet);
            }
        }
        return null;
    }
}
