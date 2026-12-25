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

import org.cloudburstmc.math.imaginary.Quaternionf;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtType;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityProperties;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.geysermc.geyser.entity.BedrockEntityDefinitions;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.VanillaEntityType;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.registry.type.ItemMapping;
import org.geysermc.geyser.registry.type.ItemMappings;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.cache.MapLoader;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.geyser.translator.protocol.java.entity.JavaAddEntityTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.object.Direction;
import org.geysermc.mcprotocollib.protocol.data.game.entity.type.EntityType;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponents;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundAddEntityPacket;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.mockContextScoreboard;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class ItemFrameDisplayEntityTest {
    private static final ItemStack STICK = new ItemStack(1);
    private static final Vector3f CENTER = Vector3f.from(3.5f, 4.5f, 5.5f);

    private final Map<Vector3i, ItemFrameDisplayEntity> blocks = new HashMap<>();

    @Test
    void woodAndHitboxAreOnTheRightSide() {
        for (Direction direction : Direction.VALUES) {
            test(VanillaEntities.ITEM_FRAME, (context, frame) -> {
                frame.setDirection(direction);
                frame.spawnEntity();
                AddEntityPacket packet = next(context, AddEntityPacket.class);
                assertEquals(CENTER, packet.getPosition());
                assertEquals(1 + direction.ordinal(), property(packet.getProperties(), "frame"));
                assertEquals(0f, packet.getMetadata().get(EntityDataTypes.WIDTH), "The client would draw a shadow");

                NbtMap hitbox = packet.getMetadata().get(EntityDataTypes.HITBOX).getList("Hitboxes", NbtType.COMPOUND).getFirst();
                Vector3f size = Vector3f.from(hitbox.getFloat("MaxX") - hitbox.getFloat("MinX"), hitbox.getFloat("MaxY") - hitbox.getFloat("MinY"), hitbox.getFloat("MaxZ") - hitbox.getFloat("MinZ"));
                Vector3f offset = Vector3f.from(hitbox.getFloat("PivotX"), hitbox.getFloat("PivotY"), hitbox.getFloat("PivotZ"));
                switch (direction) {
                    case DOWN -> assertBox(0.75f, 0.0625f, 0.75f, size, 0, 0.46875f, 0, offset);
                    case UP -> assertBox(0.75f, 0.0625f, 0.75f, size, 0, -0.46875f, 0, offset);
                    case NORTH -> assertBox(0.75f, 0.75f, 0.0625f, size, 0, 0, 0.46875f, offset);
                    case SOUTH -> assertBox(0.75f, 0.75f, 0.0625f, size, 0, 0, -0.46875f, offset);
                    case WEST -> assertBox(0.0625f, 0.75f, 0.75f, size, 0.46875f, 0, 0, offset);
                    case EAST -> assertBox(0.0625f, 0.75f, 0.75f, size, -0.46875f, 0, 0, offset);
                }
            });
        }
    }

    /**
     * What a Java player sees: the item faces away from the block that the frame hangs on, its top points up on a wall,
     * north on the floor and south on the ceiling, and every rotation step turns it 45 degrees clockwise.
     */
    @Test
    void itemsAreTurnedLikeInJava() {
        for (Direction direction : Direction.VALUES) {
            Vector3f facing = org.geysermc.geyser.level.physics.Direction.fromMCPL(direction).getUnitVector().toFloat();
            Vector3f top = switch (direction) {
                case UP -> Vector3f.from(0, 0, -1);
                case DOWN -> Vector3f.from(0, 0, 1);
                default -> Vector3f.UNIT_Y;
            };
            Vector3f right = top.cross(facing);
            for (int rotation = 0; rotation < 8; rotation++) {
                // An item display does a half turn of its own
                Quaternionf shown = ItemFrameDisplayEntity.itemRotation(direction, rotation).mul(Quaternionf.fromAngleDegAxis(180, 0, 1, 0));
                double angle = Math.toRadians(rotation * 45);
                assertClose(facing, shown.rotate(0, 0, -1));
                assertClose(top.mul((float) Math.cos(angle)).add(right.mul((float) Math.sin(angle))), shown.rotate(0, 1, 0));
            }
        }
    }

    @Test
    void invisibleFramesOnlyShowTheirItem() {
        test(VanillaEntities.ITEM_FRAME, (context, frame) -> {
            frame.setDirection(Direction.UP);
            frame.spawnEntity();
            frame.setItemInFrame(item(STICK));
            frame.setInvisible(true);
            frame.updateBedrockMetadata();
            List<SetEntityDataPacket> packets = sent(context, SetEntityDataPacket.class).toList();
            EntityProperties item = packets.stream().filter(packet -> packet.getRuntimeEntityId() != frame.geyserId()).toList().getLast().getProperties();
            int translation = BedrockEntityDefinitions.ITEM_DISPLAY.registeredProperties().getPropertyIndex("geysermc:translation_y");
            assertEquals(-0.5f, item.getFloatProperties().stream().filter(property -> property.getIndex() == translation).findFirst().orElseThrow().getValue());
            assertEquals(0, property(packets.getLast().getProperties(), "frame"));

            frame.setInvisible(false);
            frame.updateBedrockMetadata();
            assertEquals(2, property(sent(context, SetEntityDataPacket.class).toList().getLast().getProperties(), "frame"));
        });
    }

    /**
     * Glowing, so that the numbers of all parts add up.
     */
    @Test
    void mapsAreDrawnByTheFrame() {
        test(VanillaEntities.GLOW_ITEM_FRAME, (context, frame) -> {
            frame.setDirection(Direction.WEST);
            frame.setItemRotation(new IntEntityMetadata(0, MetadataTypes.INT, 7));
            frame.spawnEntity();
            frame.setItemInFrame(item(STICK));
            sent(context, BedrockPacket.class);

            frame.setItemInFrame(item(map(700)));
            assertNotNull(next(context, RemoveEntityPacket.class), "The item is gone");
            frame.updateBedrockMetadata();
            EntityProperties properties = next(context, SetEntityDataPacket.class).getProperties();
            assertEquals(1 + 4 + 6 + 12, property(properties, "frame"));
            assertEquals(0, property(properties, "map"), "The client doesn't have the picture yet");
            assertEquals(4 + 3 * 6 + 48, property(properties, "map_placement"));

            frame.setInvisible(true);
            frame.updateBedrockMetadata();
            assertEquals(4 + 3 * 6 + 24 + 48, property(next(context, SetEntityDataPacket.class).getProperties(), "map_placement"));

            // In front of the wood of the block that loads the map
            blocks.put(CENTER.toInt(), frame);
            frame.updateBedrockMetadata();
            assertEquals(4 + 3 * 6 + 48, property(next(context, SetEntityDataPacket.class).getProperties(), "map_placement"));
        });
    }

    @Test
    void theItemGoesWithTheFrame() {
        test(VanillaEntities.ITEM_FRAME, (context, frame) -> {
            frame.spawnEntity();
            frame.setItemInFrame(item(STICK));
            sent(context, BedrockPacket.class);
            frame.despawnEntity();
            assertEquals(2, sent(context, RemoveEntityPacket.class).count());

            frame.setItemInFrame(item(map(1)));
            frame.despawnEntity();
            assertNull(frame.getPicture());
        });
    }

    @Test
    void playersWithoutThePackGetNothing() {
        test(VanillaEntities.ITEM_FRAME, (context, unused) -> {
            for (EntityType type : List.of(EntityType.ITEM_FRAME, EntityType.GLOW_ITEM_FRAME)) {
                ClientboundAddEntityPacket packet = new ClientboundAddEntityPacket(type.ordinal(), UUID.randomUUID(), type, Direction.UP, 3.5, 4.5, 5.5, 0, 0, 0);
                when(context.session().displaysSupported()).thenReturn(false);
                context.translate(new JavaAddEntityTranslator(), packet);
                assertNull(next(context, AddEntityPacket.class));

                when(context.session().displaysSupported()).thenReturn(true);
                context.translate(new JavaAddEntityTranslator(), packet);
                assertNotNull(next(context, AddEntityPacket.class));
            }
        });
    }

    private void test(VanillaEntityType<ItemFrameDisplayEntity> type, BiConsumer<GeyserMockContext, ItemFrameDisplayEntity> test) {
        mockContextScoreboard(context -> {
            MapLoader loader = new MapLoader(context.session());
            when(context.session().getMapLoader()).thenReturn(loader);
            when(context.session().getItemFrameCache()).thenReturn(blocks);
            when(context.session().getBedrockDimension()).thenReturn(BedrockDimension.OVERWORLD);
            ItemMappings items = mock(ItemMappings.class);
            when(items.getMapping(anyInt())).thenReturn(ItemMapping.AIR);
            when(context.session().getItemMappings()).thenReturn(items);
            EntitySpawnContext spawnContext = EntitySpawnContext.DUMMY_CONTEXT.apply(context.session(), UUID.randomUUID(), type);
            spawnContext.position(CENTER);
            try (MockedStatic<ItemTranslator> translator = mockStatic(ItemTranslator.class)) {
                translator.when(() -> ItemTranslator.translateToBedrock(any(), any(GeyserItemStack.class))).thenReturn(ItemData.AIR);
                test.accept(context, new ItemFrameDisplayEntity(spawnContext));
            }
        });
    }

    private static ItemStack map(int id) {
        DataComponents components = new DataComponents(new HashMap<>());
        components.put(DataComponentTypes.MAP_ID, id);
        return new ItemStack(1, 1, components);
    }

    private static ObjectEntityMetadata<ItemStack> item(ItemStack item) {
        return new ObjectEntityMetadata<>(0, MetadataTypes.ITEM_STACK, item);
    }

    private static int property(EntityProperties properties, String name) {
        int index = BedrockEntityDefinitions.ITEM_FRAME.registeredProperties().getPropertyIndex("geysermc:" + name);
        return properties.getIntProperties().stream().filter(property -> property.getIndex() == index).findFirst().orElseThrow().getValue();
    }

    private static <T extends BedrockPacket> T next(GeyserMockContext context, Class<T> type) {
        return sent(context, type).findFirst().orElse(null);
    }

    private static <T extends BedrockPacket> Stream<T> sent(GeyserMockContext context, Class<T> type) {
        Stream.Builder<T> packets = Stream.builder();
        for (Object packet = context.nextPacket(); packet != null; packet = context.nextPacket()) {
            if (type.isInstance(packet)) {
                packets.add(type.cast(packet));
            }
        }
        return packets.build();
    }

    private static void assertBox(float sizeX, float sizeY, float sizeZ, Vector3f size, float x, float y, float z, Vector3f offset) {
        assertClose(Vector3f.from(sizeX, sizeY, sizeZ), size);
        assertClose(Vector3f.from(x, y, z), offset);
    }

    private static void assertClose(Vector3f expected, Vector3f actual) {
        assertEquals(0, expected.distance(actual), 1.0e-5, "expected " + expected + ", got " + actual);
    }
}
