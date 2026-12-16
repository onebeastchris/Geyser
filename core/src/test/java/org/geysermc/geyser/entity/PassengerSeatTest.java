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

package org.geysermc.geyser.entity;

import static org.geysermc.geyser.scoreboard.network.util.AssertUtils.assertNoNextPacket;
import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockSession;
import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContextScoreboard.spawnPlayerSilently;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.DebugDrawerPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.entity.type.BoatEntity;
import org.geysermc.geyser.entity.type.TextDisplayEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.cache.EntityCache;
import org.geysermc.geyser.translator.protocol.java.entity.JavaSetPassengersTranslator;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.entity.ClientboundSetPassengersPacket;
import org.junit.jupiter.api.Test;

public class PassengerSeatTest {
    private static final JavaSetPassengersTranslator TRANSLATOR = new JavaSetPassengersTranslator();

    @Test
    void seatFollowsThePacketIndexAndIsOnlySentWhenItChanges() {
        mockSession(context -> {
            BoatEntity boat = spawnBoat(context, 10);
            spawnPlayerSilently(context, "player", 11);

            // The first passenger is not known (yet), the player still takes the second seat
            ClientboundSetPassengersPacket packet = new ClientboundSetPassengersPacket(10, new int[] {999, 11});
            assertTrue(assertSeat(context, packet).getMetadata().getFlag(EntityFlag.RIDING));

            boat.updateBedrockMetadata();
            assertNoNextPacket(context);

            // A passengers packet always sends the seat again
            assertSeat(context, packet);
        });
    }

    @Test
    void ridingTextStaysAttachedToItsOwnSeat() {
        mockSession(context -> {
            when(context.session().getBedrockDimension()).thenReturn(BedrockDimension.OVERWORLD);
            spawnBoat(context, 30);
            TextDisplayEntity text = new TextDisplayEntity(new EntitySpawnContext(context.session(), VanillaEntities.TEXT_DISPLAY, 31, 31));
            context.mockOrSpy(EntityCache.class).spawnEntity(text);
            assertInstanceOf(AddEntityPacket.class, context.nextPacket());
            assertEquals(text.geyserId(), assertInstanceOf(DebugDrawerPacket.class, context.nextPacket()).getShapes().get(0).getAttachedToEntityId());

            context.translate(TRANSLATOR, new ClientboundSetPassengersPacket(30, new int[] {999, 31}));
            assertInstanceOf(SetEntityLinkPacket.class, context.nextPacket());
            SetEntityDataPacket data = assertInstanceOf(SetEntityDataPacket.class, context.nextPacket());
            // Java's boat point without the client's boat offset
            assertEquals(Vector3f.from(-0.6f, 0.1875f - 0.375f, 0), data.getMetadata().get(EntityDataTypes.SEAT_OFFSET));
            assertNoNextPacket(context);
        });
    }

    @Test
    void entitiesRidingEachOtherDoNotRecurseForever() {
        mockSession(context -> {
            BoatEntity first = spawnBoat(context, 20);
            BoatEntity second = spawnBoat(context, 21);
            context.translate(TRANSLATOR, new ClientboundSetPassengersPacket(20, new int[] {21}));
            context.translate(TRANSLATOR, new ClientboundSetPassengersPacket(21, new int[] {20}));

            // Forget the seat of one, so the update has to pass on to the other
            second.setVehicle(first);
            assertDoesNotThrow(first::updateBedrockMetadata);
        });
    }

    private static SetEntityDataPacket assertSeat(GeyserMockContext context, ClientboundSetPassengersPacket packet) {
        context.translate(TRANSLATOR, packet);

        assertInstanceOf(SetEntityLinkPacket.class, context.nextPacket());
        SetEntityDataPacket data = assertInstanceOf(SetEntityDataPacket.class, context.nextPacket());
        Vector3f seat = data.getMetadata().get(EntityDataTypes.SEAT_OFFSET);
        assertEquals(-0.6f, seat.getX());
        // Java's boat point - player point, with the client's player and boat offsets
        assertEquals(0.1875f - 0.6f + 1.62001f - 0.375f, seat.getY(), 1e-5f);
        return data;
    }

    private static BoatEntity spawnBoat(GeyserMockContext context, int id) {
        var boat = new BoatEntity(new EntitySpawnContext(context.session(), VanillaEntities.OAK_BOAT, id, id), BoatEntity.BoatVariant.OAK);
        context.mockOrSpy(EntityCache.class).spawnEntity(boat);
        assertInstanceOf(AddEntityPacket.class, context.nextPacket());
        return boat;
    }
}
