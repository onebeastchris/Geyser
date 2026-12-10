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

package org.geysermc.geyser.translator.protocol.bedrock;

import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.geysermc.geyser.level.physics.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BedrockInventoryTransactionTranslatorTest {
    // Standing in the middle of the top of the block at the origin
    private static final Vector3i BELOW = Vector3i.ZERO;
    private static final Vector3f EYE = Vector3f.from(0.5f, 1 + 1.62f, 0.5f);
    // (pitch, yaw)
    private static final Vector2f DOWN = Vector2f.from(90, 0);
    private static final float TOLERANCE = 0.1f;

    private static boolean canClick(Vector3f eye, Vector2f rotation, Direction face) {
        return BedrockInventoryTransactionTranslator.canClickFace(eye, rotation, BELOW, face, TOLERANCE);
    }

    @Test
    void sideFacesOfTheBlockBelowAreHidden() {
        // Issue #2769: a touch tap on the air beside the block below, captured from a 26.70 client
        assertFalse(canClick(EYE, Vector2f.from(56.15f, -43f), Direction.SOUTH));
        for (Direction face : new Direction[] {Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST}) {
            assertFalse(canClick(EYE, DOWN, face));
        }
    }

    @Test
    void touchInputOnlyChecksTheEye() {
        // The tap's rotation isn't known yet when a touch placement arrives
        assertFalse(canClick(EYE, null, Direction.SOUTH));
        assertTrue(canClick(Vector3f.from(0.5f, EYE.getY(), 1.25f), null, Direction.SOUTH));
    }

    @Test
    void sideFaceCanBeClickedLookingBackOverTheEdge() {
        // Sneaking over the edge and looking back down at the block, as Java players do
        Vector3f overEdge = Vector3f.from(0.5f, EYE.getY(), 1.25f);
        assertTrue(canClick(overEdge, Vector2f.from(80, 180), Direction.SOUTH));
    }

    @Test
    void sideFaceIsRefusedWhenLookingAway() {
        // Issue #2787: walking backwards over the edge while looking ahead, where the assist picks the face behind
        Vector3f overEdge = Vector3f.from(0.5f, EYE.getY(), 1.25f);
        assertFalse(canClick(overEdge, Vector2f.from(30, 0), Direction.SOUTH));
    }

    @Test
    void topAndBottomFaces() {
        assertTrue(canClick(EYE, DOWN, Direction.UP));
        assertFalse(canClick(EYE, DOWN, Direction.DOWN));
        // Tapping the air beside the block
        assertFalse(canClick(EYE, Vector2f.from(30, 0), Direction.UP));
    }
}
