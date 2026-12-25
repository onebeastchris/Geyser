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
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.block.type.ChestBlock;
import org.geysermc.geyser.level.block.type.ShulkerBoxBlock;
import org.geysermc.geyser.level.block.type.SkullBlock;
import org.geysermc.geyser.level.physics.BoundingBox;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;

/**
 * How to place the model of a held block so that it looks like the Java block state. The client draws one model for all
 * states of a block, and always the same way around, so everything the state changes has to be done here. That's only needed
 * for blocks that Java draws in code, the integrated pack has models for others.
 *
 * @param x how far to turn the model around the x axis, in degrees and clockwise like in a Java block state file
 * @param y how far to turn it around the y axis afterwards
 * @param offset how far to move it afterwards, in blocks
 */
record BlockDisplayPose(float x, float y, Vector3f offset) {
    static final BlockDisplayPose NONE = turn(0, 0);

    static BlockDisplayPose of(GeyserSession session, BlockState state) {
        // 26.70 changed how some blocks are held
        boolean newHand = GameProtocol.is26_70orHigher(session.protocolVersion());
        Block block = state.block();
        Direction facing = state.getValue(Properties.FACING, state.getValueNullable(Properties.HORIZONTAL_FACING));
        float yaw = facing != null ? yaw(facing) : state.getValue(Properties.ROTATION_16, 0) * 22.5f;

        if (block instanceof SkullBlock) {
            float skullYaw = yaw + (facing != null ? 180 : 0) + (newHand ? 0 : 180);
            Vector3f center = newHand ? Vector3f.from(-0.05f, 0, 0.025f) : Vector3f.from(0.25f, 0, 0.01f);
            BoundingBox box = BlockRegistries.SHAPES.get(state.javaId())[0];
            Vector3f shapeCenter = Vector3f.from(box.getMiddleX() - 0.5, box.getMiddleY() - 0.5, box.getMiddleZ() - 0.5);
            return new BlockDisplayPose(0, skullYaw, shapeCenter.sub(Quaternionf.fromAxesAnglesDeg(0, -skullYaw, 0).rotate(center)));
        }
        if (block == Blocks.CONDUIT) {
            return new BlockDisplayPose(0, 0, Vector3f.from(-0.25f, 0.1f, -0.01f));
        }
        if (block instanceof ShulkerBoxBlock) {
            return facing.isHorizontal() ? turn(270, yaw) : turn(facing == Direction.UP ? 0 : 180, 0);
        }
        if (block instanceof ChestBlock || block == Blocks.ENDER_CHEST) {
            return turn(0, yaw + (newHand ? 180 : 90));
        }
        if (block == Blocks.DECORATED_POT) {
            return turn(0, yaw + 180);
        }
        return turn(0, yaw);
    }

    private static BlockDisplayPose turn(float x, float y) {
        return new BlockDisplayPose(x, y, Vector3f.ZERO);
    }

    private static float yaw(Direction direction) {
        return switch (direction) {
            case WEST -> 90;
            case NORTH -> 180;
            case EAST -> 270;
            default -> 0;
        };
    }
}
