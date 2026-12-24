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

package org.geysermc.geyser.inventory;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockContext;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlayerInventorySleepFlagTest {
    private static SetEntityDataPacket restore(Vector3i bedPosition) {
        GeyserSession session = mock(GeyserSession.class);
        PlayerInventory inventory = mock(PlayerInventory.class, CALLS_REAL_METHODS);
        SessionPlayerEntity player = mock(SessionPlayerEntity.class, RETURNS_DEEP_STUBS);
        when(session.getPlayerEntity()).thenReturn(player);
        when(session.getBedrockDimension()).thenReturn(BedrockDimension.OVERWORLD);
        when(player.getBedPosition()).thenReturn(bedPosition);

        inventory.closeScreen(session);
        inventory.restoreSleepFlag(session);
        // Only one restore per close
        inventory.restoreSleepFlag(session);

        // Only the flags: a server ContainerClosePacket could close the next screen of the same type
        ArgumentCaptor<SetEntityDataPacket> sent = ArgumentCaptor.forClass(SetEntityDataPacket.class);
        verify(session, times(2)).sendUpstreamPacket(sent.capture());
        SetEntityDataPacket close = sent.getAllValues().get(0);
        assertEquals((byte) 2, close.getMetadata().get(EntityDataTypes.PLAYER_FLAGS));
        // Below the world, where there is no bed for the client to put the player in
        assertEquals(BedrockDimension.OVERWORLD.minY() - 1, ((Vector3i) close.getMetadata().get(EntityDataTypes.BED_POSITION)).getY());
        return sent.getAllValues().get(1);
    }

    @Test
    void awakePlayerGetsTheFlagCleared() {
        mockContext(context -> {
            SetEntityDataPacket packet = restore(null);
            assertEquals((byte) 0, packet.getMetadata().get(EntityDataTypes.PLAYER_FLAGS));
            assertFalse(packet.getMetadata().containsKey(EntityDataTypes.BED_POSITION));
        });
    }

    @Test
    void sleepingPlayerKeepsTheFlagAndGetsTheRealBedBack() {
        mockContext(context -> {
            Vector3i bed = Vector3i.from(3, 64, -2);
            SetEntityDataPacket packet = restore(bed);
            assertEquals((byte) 2, packet.getMetadata().get(EntityDataTypes.PLAYER_FLAGS));
            assertEquals(bed, packet.getMetadata().get(EntityDataTypes.BED_POSITION));
        });
    }

    @Test
    void nothingIsSentWithoutAPendingClose() {
        mockContext(context -> {
            GeyserSession session = mock(GeyserSession.class);
            PlayerInventory inventory = mock(PlayerInventory.class, CALLS_REAL_METHODS);

            inventory.restoreSleepFlag(session);

            verify(session, never()).sendUpstreamPacket(any());
        });
    }
}
