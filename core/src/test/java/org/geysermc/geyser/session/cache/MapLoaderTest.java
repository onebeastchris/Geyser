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

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.BlockEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.geysermc.geyser.entity.type.ItemFrameDisplayEntity;
import org.geysermc.geyser.level.WorldManager;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.registry.type.BlockMappings;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.object.Direction;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockSession;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class MapLoaderTest {
    private static final int WITH_BLOCK_ENTITY = 50;

    private final Map<Vector3i, ItemFrameDisplayEntity> blocks = new HashMap<>();
    private final Map<Vector3i, Integer> world = new HashMap<>();
    /**
     * The blocks that were given back.
     */
    private final List<Integer> restored = new ArrayList<>();
    /**
     * The map that the block at a position shows.
     */
    private final Map<Vector3i, Long> shown = new HashMap<>();
    /**
     * The blocks that the client hasn't answered yet.
     */
    private final Set<Vector3i> unanswered = new HashSet<>();
    /**
     * Whether a frame had its block when it was last updated, as that moves its map.
     */
    private final Map<ItemFrameDisplayEntity, Boolean> updatedWithBlock = new HashMap<>();
    private int placed;
    private int ticks;
    private GeyserMockContext context;
    private MapLoader loader;

    @Test
    void theRealBlockComesBackOnceTheMapIsDrawn() {
        test(() -> {
            ItemFrameDisplayEntity frame = addFrame(700, Vector3i.ZERO);
            assertEquals(0, frame.getPicture().getId(), "The pack only has textures for the first ids");
            tick(1);
            assertSame(frame, blocks.get(Vector3i.ZERO), "Clicks on the block have to reach the frame");
            assertTrue(updatedWithBlock.get(frame));

            world.put(Vector3i.ZERO, 7);
            play(1, true);
            assertTrue(frame.getPicture().isLoaded());
            assertEquals(List.of(7), restored);
            assertTrue(blocks.isEmpty());
            assertFalse(updatedWithBlock.get(frame));

            play(200, true);
            assertEquals(1, placed);
        });
    }

    @Test
    void aPlayerWhoLooksAwayInBetweenGetsTheMapLater() {
        test(() -> {
            ItemFrameDisplayEntity frame = addFrame(5, Vector3i.ZERO);
            tick(1);
            request(Vector3i.ZERO, true);
            play(15, false);
            assertFalse(frame.getPicture().isLoaded());
            assertEquals(List.of(0), restored);

            play(20, true);
            assertTrue(frame.getPicture().isLoaded());
        });
    }

    @Test
    void theRealBlockComesBackWhenTheFrameIsGone() {
        test(() -> {
            ItemFrameDisplayEntity frame = addFrame(5, Vector3i.ZERO);
            MapLoader.Picture picture = frame.getPicture();
            tick(1);
            loader.removeFrame(frame);
            when(frame.getPicture()).thenReturn(null);
            assertEquals(List.of(0), restored);

            play(100, true);
            assertEquals(1, placed);

            // The client already has the pixels, like for a map from the player's hand
            when(frame.getPicture()).thenReturn(picture);
            loader.addFrame(frame);
            play(1, true);
            assertTrue(picture.isLoaded());
        });
    }

    /**
     * The client removes a block that the player breaks in creative mode, and a resent chunk doesn't have it either.
     */
    @Test
    void aBlockThatStaysIsPlacedAgain() {
        test(() -> {
            ItemFrameDisplayEntity frame = addFrame(5, Vector3i.ZERO);
            tick(1);
            request(Vector3i.ZERO, true);
            for (int i = 0; i < 250; i++) {
                loader.onPixels(frame.getPicture());
                play(1, true);
            }
            assertEquals(2, placed);
        });
    }

    /**
     * Geyser couldn't give back their text or items.
     */
    @Test
    void blockEntitiesAreNotReplaced() {
        test(() -> {
            world.put(Vector3i.ZERO, WITH_BLOCK_ENTITY);
            addFrame(5, Vector3i.ZERO);
            play(100, true);
            assertEquals(0, placed);
        });
    }

    @Test
    void framesInOneSpaceTakeTurns() {
        test(() -> {
            ItemFrameDisplayEntity first = addFrame(1, Vector3i.ZERO);
            ItemFrameDisplayEntity second = addFrame(2, Vector3i.ZERO);
            tick(1);
            assertEquals(1, placed);
            play(5, true);
            assertTrue(first.getPicture().isLoaded());
            assertTrue(second.getPicture().isLoaded());
        });
    }

    @Test
    void aMapInManyFramesLoadsOnce() {
        test(() -> {
            addFrame(1, Vector3i.ZERO);
            ItemFrameDisplayEntity second = addFrame(1, Vector3i.ONE);
            play(100, true);
            assertEquals(1, placed);
            verify(second, atLeastOnce()).updateBedrockMetadata();
        });
    }

    @Test
    void aChangingMapKeepsItsBlockUntilItIsQuiet() {
        test(() -> {
            ItemFrameDisplayEntity frame = addFrame(1, Vector3i.ZERO);
            tick(1);
            request(Vector3i.ZERO, true);
            for (int i = 0; i < 100; i++) {
                loader.onPixels(frame.getPicture());
                play(1, true);
                assertEquals(frame.getPicture().getId(), shown.get(Vector3i.ZERO));
            }
            assertEquals(1, placed);
            assertTrue(restored.isEmpty());

            play(25, true);
            assertEquals(List.of(0), restored);
            assertTrue(frame.getPicture().isLoaded());
        });
    }

    @Test
    void bigGalleriesLoadInParts() {
        test(() -> {
            List<ItemFrameDisplayEntity> frames = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                frames.add(addFrame(i, Vector3i.from(0, 0, i)));
            }
            tick(1);
            assertEquals(16, blocks.size());
            play(30, true);
            for (ItemFrameDisplayEntity frame : frames) {
                boolean isNear = frame.getBlockPosition().getZ() < 64;
                assertEquals(isNear, frame.getPicture().isLoaded());
            }
        });
    }

    @Test
    void mapsWithoutATextureKeepTheirBlock() {
        test(() -> {
            for (int i = 0; i < MapLoader.TEXTURES; i++) {
                loader.picture(i);
            }
            ItemFrameDisplayEntity frame = addFrame(5000, Vector3i.ZERO);
            play(150, true);
            assertSame(frame, blocks.get(Vector3i.ZERO));
            assertEquals(frame.getPicture().getId(), shown.get(Vector3i.ZERO));
            assertEquals(1, placed);
            play(100, true);
            assertEquals(2, placed);

            loader.removeFrame(frame);
            assertEquals(List.of(0), restored);
        });
    }

    private void test(Runnable test) {
        mockSession(newContext -> {
            context = newContext;
            when(context.session().getItemFrameCache()).thenReturn(blocks);
            when(context.session().getTicks()).thenAnswer(call -> ticks);
            when(context.session().getPlayerEntity().position()).thenReturn(Vector3f.ZERO);
            BlockMappings mappings = mock(BlockMappings.class);
            when(context.session().getBlockMappings()).thenReturn(mappings);
            doAnswer(call -> {
                call.getArgument(0, Runnable.class).run();
                return null;
            }).when(context.session()).ensureInEventLoop(any());
            WorldManager worldManager = mock(WorldManager.class);
            when(worldManager.getBlockAtAsync(any(), any(Vector3i.class)))
                .thenAnswer(call -> CompletableFuture.completedFuture(world.getOrDefault(call.<Vector3i>getArgument(1), 0)));
            when(context.session().getGeyser().getWorldManager()).thenReturn(worldManager);
            loader = new MapLoader(context.session());

            Map<BlockState, Integer> ids = new HashMap<>();
            Map<Integer, BlockState> states = new HashMap<>();
            for (int id : new int[] {0, 7, WITH_BLOCK_ENTITY}) {
                Block block = mock(Block.class);
                when(block.hasBlockEntity()).thenReturn(id == WITH_BLOCK_ENTITY);
                BlockState state = mock(BlockState.class);
                when(state.block()).thenReturn(block);
                ids.put(state, id);
                states.put(id, state);
            }
            try (MockedStatic<BlockState> stateLookup = mockStatic(BlockState.class); MockedStatic<ChunkUtils> updates = mockStatic(ChunkUtils.class)) {
                stateLookup.when(() -> BlockState.of(anyInt())).thenAnswer(call -> states.get(call.<Integer>getArgument(0)));
                updates.when(() -> ChunkUtils.updateBlockClientSide(any(), any(), any())).thenAnswer(call -> {
                    shown.remove(call.<Vector3i>getArgument(2));
                    unanswered.remove(call.<Vector3i>getArgument(2));
                    return restored.add(ids.get(call.<BlockState>getArgument(1)));
                });
                test.run();
            }
        });
    }

    private ItemFrameDisplayEntity addFrame(int map, Vector3i position) {
        ItemFrameDisplayEntity frame = mock(ItemFrameDisplayEntity.class);
        MapLoader.Picture picture = loader.picture(map);
        when(frame.getPicture()).thenReturn(picture);
        when(frame.getBlockPosition()).thenReturn(position);
        when(frame.bedrockPosition()).thenReturn(position.toFloat());
        when(frame.getDirection()).thenReturn(Direction.NORTH);
        doAnswer(call -> updatedWithBlock.put(frame, blocks.get(position) == frame)).when(frame).updateBedrockMetadata();
        loader.addFrame(frame);
        loader.onPixels(picture);
        return frame;
    }

    private void tick(int count) {
        for (int i = 0; i < count; i++) {
            ticks++;
            loader.tick();
            receive();
        }
    }

    /**
     * Ticks with a client that answers everything at once.
     */
    private void play(int count, boolean isInView) {
        for (int i = 0; i < count; i++) {
            tick(1);
            while (!unanswered.isEmpty()) {
                request(unanswered.iterator().next(), isInView);
            }
        }
    }

    /**
     * What the client does for a block: it requests a map that it doesn't know when it draws it, and any map in the tick
     * after that.
     */
    private void request(Vector3i position, boolean isDrawn) {
        unanswered.remove(position);
        long map = shown.get(position);
        if (isDrawn && map > Integer.MAX_VALUE) {
            loader.onRequest(map);
        }
        loader.onRequest(map);
        receive();
    }

    private void receive() {
        for (Object packet = context.nextPacket(); packet != null; packet = context.nextPacket()) {
            if (packet instanceof UpdateBlockPacket) {
                placed++;
            } else if (packet instanceof BlockEntityDataPacket data) {
                shown.put(data.getBlockPosition(), data.getData().getCompound("Item").getCompound("tag").getLong("map_uuid"));
                unanswered.add(data.getBlockPosition());
            }
        }
    }
}
