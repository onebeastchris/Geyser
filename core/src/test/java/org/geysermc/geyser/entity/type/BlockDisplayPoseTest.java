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

import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.geyser.GeyserBootstrap;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.mockContextScoreboard;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The expected values come from comparing the models of both games, see {@link BlockDisplayPose}.
 */
public class BlockDisplayPoseTest {
    private static final int BEFORE_26_70 = 2225;
    private static final int SINCE_26_70 = 2259;

    @Test
    void modelsAreTurnedToTheState() {
        assertPose(SINCE_26_70, "minecraft:red_shulker_box[facing=down]", 180, 0, Vector3f.ZERO);

        String chest = "minecraft:chest[facing=west,type=single,waterlogged=false]";
        assertPose(BEFORE_26_70, chest, 0, 180, Vector3f.ZERO);
        assertPose(SINCE_26_70, chest, 0, 270, Vector3f.ZERO);

        assertPose(SINCE_26_70, "minecraft:copper_golem_statue[copper_golem_pose=standing,facing=west,waterlogged=false]", 0, 90, Vector3f.ZERO);
        assertPose(SINCE_26_70, "minecraft:decorated_pot[cracked=false,facing=west,waterlogged=false]", 0, 270, Vector3f.ZERO);
    }

    /**
     * The client draws a held head in the center of the block, but in Java it's on the ground.
     */
    @Test
    void headsAreMovedBack() {
        assertPose(SINCE_26_70, "minecraft:skeleton_skull[powered=false,rotation=0]", 0, 0, Vector3f.from(0.05f, -0.25f, -0.025f));
    }

    private static void assertPose(int protocolVersion, String name, float x, float y, Vector3f offset) {
        mockContextScoreboard(context -> {
            GeyserBootstrap bootstrap = mock(GeyserBootstrap.class);
            when(bootstrap.getResourceOrThrow(any())).thenAnswer(call -> BlockDisplayPoseTest.class.getClassLoader().getResourceAsStream(call.getArgument(0)));
            when(GeyserImpl.getInstance().getBootstrap()).thenReturn(bootstrap);
            Blocks.AIR.javaId(); // Loads all blocks
            BlockRegistries.SHAPES.load();

            GeyserSession session = context.session();
            when(session.javaRegistries()).thenReturn(mock(JavaRegistryProvider.class));
            when(session.protocolVersion()).thenReturn(protocolVersion);
            BlockState state = BlockRegistries.BLOCK_STATES.get().stream().filter(other -> other.toString().equals(name)).findFirst().orElseThrow();
            BlockDisplayPose pose = BlockDisplayPose.of(session, state);
            assertEquals(new BlockDisplayPose(x, y, offset), new BlockDisplayPose(pose.x() % 360, pose.y() % 360, pose.offset()));
        });
    }
}
