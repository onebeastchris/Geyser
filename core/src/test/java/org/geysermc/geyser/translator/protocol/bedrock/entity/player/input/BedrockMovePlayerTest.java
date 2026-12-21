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

package org.geysermc.geyser.translator.protocol.bedrock.entity.player.input;

import org.cloudburstmc.math.vector.Vector3f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BedrockMovePlayerTest {

    @Test
    void seatTurnsWithTheVehicle() {
        Vector3f vehicle = Vector3f.from(10, 64, -5);
        // Front seat of a Bedrock boat, whose yaw is 90 degrees ahead of Java's: facing south, then west
        Vector3f seat = Vector3f.from(0.2f, 0.9f, 0);
        assertSeat(10, 64.9f, -4.8f, BedrockMovePlayer.seatPosition(vehicle, seat, 90));
        assertSeat(9.8f, 64.9f, -5, BedrockMovePlayer.seatPosition(vehicle, seat, 180));
        // Llama seat, behind the centre, facing west
        assertSeat(10.3f, 65, -5, BedrockMovePlayer.seatPosition(vehicle, Vector3f.from(0, 1, -0.3f), 90));
    }

    private static void assertSeat(float x, float y, float z, Vector3f actual) {
        assertEquals(x, actual.getX(), 1e-4);
        assertEquals(y, actual.getY(), 1e-4);
        assertEquals(z, actual.getZ(), 1e-4);
    }
}
