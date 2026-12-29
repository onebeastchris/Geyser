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

package org.geysermc.geyser.registry.type;

import org.geysermc.geyser.GeyserBootstrap;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.pack.GeyserResourcePackManifest;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.mockContextScoreboard;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class DisplayModelTest {
    private static final Set<Block> INVISIBLE = Set.of(Blocks.AIR, Blocks.CAVE_AIR, Blocks.VOID_AIR, Blocks.BARRIER, Blocks.LIGHT,
        Blocks.STRUCTURE_VOID, Blocks.MOVING_PISTON, Blocks.WATER, Blocks.LAVA, Blocks.BUBBLE_COLUMN);

    /**
     * The names of the states in the integrated pack have to match Geyser's.
     */
    @Test
    void everyStateHasItsModel() {
        mockContextScoreboard(context -> {
            GeyserBootstrap bootstrap = mock(GeyserBootstrap.class);
            when(bootstrap.getResourceOrThrow(any())).thenAnswer(call -> DisplayModelTest.class.getClassLoader().getResourceAsStream(call.getArgument(0)));
            when(GeyserImpl.getInstance().getBootstrap()).thenReturn(bootstrap);
            Blocks.AIR.javaId(); // Loads all blocks
            DisplayModel.load();
            GeyserSession session = context.session();
            when(session.protocolVersion()).thenReturn(2259);

            // Besides blocks that are never drawn, only walls without any side and the upper half of young crops have nothing to show
            List<String> empty = BlockRegistries.BLOCK_STATES.get().stream().filter(state -> DisplayModel.of(session, state) == DisplayModel.NONE)
                .filter(state -> !INVISIBLE.contains(state.block()))
                .map(state -> state.toString().replaceAll("^minecraft:[a-z_]*_wall\\[|,?waterlogged=[a-z]*|]", "")).distinct().sorted().toList();
            assertEquals(List.of("east=none,north=none,south=none,up=false,west=none", "minecraft:pitcher_crop[age=0,half=upper",
                "minecraft:pitcher_crop[age=1,half=upper", "minecraft:pitcher_crop[age=2,half=upper"), empty);

            for (Block block : INVISIBLE) {
                assertEquals(DisplayModel.NONE, DisplayModel.of(session, block.defaultBlockState()));
            }

            assertFalse(DisplayModel.fits(new GeyserResourcePackManifest.Version(1, 1, 6)));
            assertNull(DisplayModel.of(session, Blocks.TEST_BLOCK.defaultBlockState()));
            assertNull(DisplayModel.of(session, Items.DIAMOND, 0));
            assertNull(DisplayModel.of(session, Items.COMPASS, 0));
            assertNotNull(DisplayModel.of(session, Items.RED_BED, 0));
            // An icon from the gui context on
            for (Item item : List.of(Items.TRIDENT, Items.IRON_SPEAR)) {
                assertNull(DisplayModel.of(session, item, 5));
                assertNotNull(DisplayModel.of(session, item, 6));
            }
            assertNotEquals(DisplayModel.of(session, state("minecraft:oak_door[facing=east,half=lower,hinge=left,open=false,powered=false]")),
                DisplayModel.of(session, state("minecraft:oak_door[facing=east,half=upper,hinge=left,open=false,powered=false]")));
            assertNotEquals(DisplayModel.of(session, state("minecraft:chest[facing=east,type=left,waterlogged=false]")),
                DisplayModel.of(session, state("minecraft:chest[facing=east,type=right,waterlogged=false]")));

            assertEquals(DisplayModel.transform(Items.APPLE), DisplayModel.transform(Items.PAPER));
            assertNotEquals(DisplayModel.transform(Items.STICK), DisplayModel.transform(Items.PAPER));
            assertNotEquals(DisplayModel.transform(Items.STONE), DisplayModel.transform(Items.PLAYER_HEAD));

            assertNotNull(DisplayModel.of(session, Items.TRAPPED_CHEST, 0));
            assertEquals(DisplayModel.of(session, state("minecraft:creeper_head[powered=false,rotation=8]")).y(), DisplayModel.of(session, Items.CREEPER_HEAD, 0).y());
            assertEquals(22.5f, DisplayModel.of(session, state("minecraft:creeper_head[powered=false,rotation=9]")).y());
            assertEquals(0, DisplayModel.hand(Items.PAPER));
            assertNotEquals(DisplayModel.hand(Items.STICK), DisplayModel.hand(Items.PAPER));
            assertEquals(DisplayModel.hand(Items.STICK), DisplayModel.hand(Items.IRON_SWORD));
            assertEquals(DisplayModel.hand(Items.STONE), DisplayModel.hand(Items.JUKEBOX));
            assertNotEquals(DisplayModel.hand(Items.STONE), DisplayModel.hand(Items.PLAYER_HEAD));

            // Older clients miss some textures
            when(session.protocolVersion()).thenReturn(2168);
            assertNull(DisplayModel.of(session, Items.JUKEBOX, 0));
            assertNull(DisplayModel.of(session, Blocks.POPLAR_FENCE.defaultBlockState()));
            assertNotNull(DisplayModel.of(session, Blocks.WHITE_CONCRETE_STAIRS.defaultBlockState()));
        });
    }

    private static BlockState state(String name) {
        return BlockRegistries.BLOCK_STATES.get().stream().filter(state -> state.toString().equals(name)).findFirst().orElseThrow();
    }
}
