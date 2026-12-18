
package org.geysermc.geyser.session;

import org.cloudburstmc.math.vector.Vector2i;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChunkRadiusUpdatedPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkChunkPublisherUpdatePacket;
import org.geysermc.floodgate.util.DeviceOs;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.session.auth.BedrockClientData;
import org.geysermc.geyser.session.cache.HeldChunkCache;
import org.geysermc.geyser.translator.protocol.java.level.JavaSetChunkCacheCenterTranslator;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.network.packet.Packet;
import org.geysermc.mcprotocollib.protocol.packet.common.serverbound.ServerboundClientInformationPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundSetChunkCacheCenterPacket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ChunkRadiusFlowTest {
    private GeyserSession session;
    private UpstreamSession upstream;
    private HeldChunkCache chunks;
    private SessionPlayerEntity player;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        session = mock(GeyserSession.class, CALLS_REAL_METHODS);
        upstream = mock(UpstreamSession.class);
        player = mock(SessionPlayerEntity.class);
        when(player.position()).thenReturn(Vector3f.from(8, 64, 8));
        chunks = new HeldChunkCache(session);
        set("upstream", upstream);
        set("playerEntity", player);
        set("heldChunkCache", chunks);
        set("clientRenderDistance", -1);
        set("serverRenderDistance", -1);
        set("bedrockChunkRadius", -1);
        set("backendProtocolVersion", -1);
        set("bedrockDimension", BedrockDimension.OVERWORLD);
    }

    private void set(String name, Object value) throws ReflectiveOperationException {
        Field field = GeyserSession.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(session, value);
    }

    private List<BedrockPacket> sent() {
        ArgumentCaptor<BedrockPacket> captor = ArgumentCaptor.forClass(BedrockPacket.class);
        verify(upstream, atLeast(0)).sendPacket(captor.capture());
        clearInvocations(upstream);
        return captor.getAllValues();
    }

    private void spawn() throws ReflectiveOperationException {
        set("spawned", true);
        set("sentSpawnPacket", true);
        session.setLastChunkPosition(Vector2i.ZERO);
    }

    private static int radius(BedrockPacket packet) {
        return assertInstanceOf(ChunkRadiusUpdatedPacket.class, packet).getRadius();
    }

    @Test
    void joinUsesTheLowerOfServerAndClientView() {
        session.setClientRenderDistance(8);
        verify(upstream, never()).sendPacket(org.mockito.ArgumentMatchers.any());
        session.setServerRenderDistance(10);
        List<BedrockPacket> packets = sent();
        assertEquals(1, packets.size());
        assertEquals(9, radius(packets.get(0)));
    }

    @Test
    void runtimeChangesAreAnsweredAndMoveThePublisherRadius() throws ReflectiveOperationException {
        session.setServerRenderDistance(16);
        spawn();
        sent();

        session.setClientRenderDistance(12);
        List<BedrockPacket> packets = sent();
        assertEquals(13, radius(packets.get(0)));
        assertEquals(13 << 4, assertInstanceOf(NetworkChunkPublisherUpdatePacket.class, packets.get(1)).getRadius());

        // An unchanged request is still answered, as the client applies its own request otherwise
        session.setClientRenderDistance(12);
        packets = sent();
        assertEquals(1, packets.size());
        assertEquals(13, radius(packets.get(0)));

        // A plugin lowering the server view distance
        session.setServerRenderDistance(6);
        assertEquals(7, radius(sent().get(0)));
    }

    @Test
    void requestsDuringADimensionSwitchWaitForTheSpawn() throws ReflectiveOperationException {
        session.setServerRenderDistance(32);
        session.setClientRenderDistance(96);
        assertEquals(33, session.getBedrockChunkRadius());

        // DimensionUtils caps the radius until the player spawns
        set("spawned", false);
        set("sentSpawnPacket", true);
        session.sendChunkRadius(32);
        sent();
        session.setClientRenderDistance(64);
        assertTrue(sent().isEmpty());

        set("spawned", true);
        session.setLastChunkPosition(null);
        session.recalculateBedrockRenderDistance();
        assertEquals(33, radius(sent().get(0)));
    }

    @Test
    void squareCornersRaiseTheRadiusBeforeTheyAreSent() throws ReflectiveOperationException {
        // ViaVersion reports 64 for servers before 1.14
        session.setServerRenderDistance(64);
        session.setClientRenderDistance(12);
        spawn();
        assertEquals(3, session.getBedrockChunkRadius());
        sent();

        chunks.shouldSend(4, 0, 1);
        session.coverChunk(4, 0);
        assertTrue(sent().isEmpty());

        // Inside the circle of radius 3, but outside its square
        chunks.shouldSend(5, 0, 1);
        session.coverChunk(5, 0);
        assertEquals(4, radius(sent().get(0)));

        // A 1.8 view distance of 10: the corner is √200 ≈ 14.1 chunks away
        chunks.shouldSend(10, 10, 1);
        session.coverChunk(10, 10);
        List<BedrockPacket> packets = sent();
        assertEquals(12, radius(packets.get(0)));
        assertInstanceOf(NetworkChunkPublisherUpdatePacket.class, packets.get(1));

        // Once Java unloads it, the radius may shrink again
        chunks.clear();
        session.recalculateBedrockRenderDistance();
        assertEquals(3, session.getBedrockChunkRadius());
    }

    @Test
    void serverSwitchUsesTheNewServersVersion() throws ReflectiveOperationException {
        session.setClientRenderDistance(8);
        spawn();
        // A 1.16 server: the corners of its square to 11 from the start
        session.setBackendProtocolVersion(754);
        session.setServerRenderDistance(10);
        assertEquals(14, session.getBedrockChunkRadius());

        // The proxy's login for the next server, on 1.21
        session.setBackendProtocolVersion(767);
        session.setServerRenderDistance(10);
        assertEquals(9, session.getBedrockChunkRadius());
    }

    @Test
    void viaVersionSquareOfTenIsKeptWhole() throws ReflectiveOperationException {
        session.setServerRenderDistance(64);
        session.setClientRenderDistance(12);
        spawn();
        List<int[]> square = new ArrayList<>();
        for (int x = -10; x <= 10; x++) {
            for (int z = -10; z <= 10; z++) {
                square.add(new int[] {x, z});
            }
        }
        square.sort(Comparator.comparingInt(chunk -> chunk[0] * chunk[0] + chunk[1] * chunk[1]));
        double slack = 1.5 + Math.sqrt(3);
        for (int[] chunk : square) {
            chunks.shouldSend(chunk[0], chunk[1], 1);
            session.coverChunk(chunk[0], chunk[1]);
            double keep = session.getBedrockChunkRadius() + slack;
            assertTrue(chunk[0] * chunk[0] + chunk[1] * chunk[1] < keep * keep);
            assertTrue(Math.max(Math.abs(chunk[0]), Math.abs(chunk[1])) <= session.getBedrockChunkRadius() + 1);
        }
        // Set by the corners, √200 ≈ 14.1 chunks away
        assertEquals(12, session.getBedrockChunkRadius());
    }

    @Test
    void chunksOfAnAreaLeftByATeleportDoNotCount() throws ReflectiveOperationException {
        session.setServerRenderDistance(64);
        session.setClientRenderDistance(12);
        spawn();
        chunks.shouldSend(200, 0, 1);
        session.coverChunk(200, 0);
        session.recalculateBedrockRenderDistance();
        assertEquals(3, session.getBedrockChunkRadius());
    }

    @Test
    void fastMovementKeepsAChunkOfMargin() throws ReflectiveOperationException {
        session.setServerRenderDistance(10);
        spawn();
        assertEquals(11, session.getBedrockChunkRadius());

        for (int tick = 0; tick < 5; tick++) {
            when(player.position()).thenReturn(Vector3f.from(8 + tick * 2, 64, 8));
            session.tickChunkRadius();
        }
        assertEquals(12, session.getBedrockChunkRadius());

        for (int tick = 0; tick < 40; tick++) {
            session.tickChunkRadius();
        }
        assertEquals(11, session.getBedrockChunkRadius());

        // A teleport is not fast movement
        when(player.position()).thenReturn(Vector3f.from(1000, 64, 8));
        session.tickChunkRadius();
        assertEquals(11, session.getBedrockChunkRadius());
    }

    @Test
    void radiusReachesDownFromHighAbove() throws ReflectiveOperationException {
        session.setServerRenderDistance(10);
        session.setClientRenderDistance(8);
        spawn();
        chunks.shouldSend(0, 0, 1);
        // Terrain up to the section at 64 to 79
        chunks.setTerrainTop(0, 0, 80);
        when(player.position()).thenReturn(Vector3f.from(8, 66, 8));
        session.tickChunkRadius();
        assertEquals(9, session.getBedrockChunkRadius());
        sent();

        // A few blocks above the top section
        when(player.position()).thenReturn(Vector3f.from(8, 90, 8));
        set("lastTickPosition", null);
        session.tickChunkRadius();
        assertEquals(9, session.getBedrockChunkRadius());
        assertTrue(sent().isEmpty());

        // Flying up to y=250, 170 blocks above the top section: √(8² + 10.6²) + 1 ≈ 14.3
        when(player.position()).thenReturn(Vector3f.from(8, 250, 8));
        set("lastTickPosition", null);
        session.tickChunkRadius();
        assertEquals(15, session.getBedrockChunkRadius());
        List<BedrockPacket> packets = sent();
        assertEquals(15, radius(packets.get(0)));
        assertInstanceOf(NetworkChunkPublisherUpdatePacket.class, packets.get(1));

        // Back on the ground
        when(player.position()).thenReturn(Vector3f.from(8, 66, 8));
        set("lastTickPosition", null);
        session.tickChunkRadius();
        assertEquals(9, session.getBedrockChunkRadius());
    }

    @Test
    void radiusReachesDownFromAboveTheWorldTop() throws ReflectiveOperationException {
        session.setServerRenderDistance(10);
        session.setClientRenderDistance(8);
        spawn();
        chunks.shouldSend(0, 0, 1);
        chunks.setTerrainTop(0, 0, 80);

        // 920 blocks above the terrain: √(8² + 57.5²) + 1 ≈ 59.1
        when(player.position()).thenReturn(Vector3f.from(8, 1000, 8));
        session.tickChunkRadius();
        assertEquals(60, session.getBedrockChunkRadius());

        when(player.position()).thenReturn(Vector3f.from(8, 5000, 8));
        set("lastTickPosition", null);
        session.tickChunkRadius();
        assertEquals(96, session.getBedrockChunkRadius());
    }

    @Test
    void spectatingMovesThePublisherWithJavasViewCentre() throws ReflectiveOperationException {
        session.setServerRenderDistance(10);
        session.setClientRenderDistance(8);
        spawn();
        chunks.onRadiusRequest(8);
        set("spectatedEntity", mock(Entity.class));
        BedrockClientData clientData = mock(BedrockClientData.class);
        when(clientData.getDeviceOs()).thenReturn(DeviceOs.UWP);
        set("clientData", clientData);
        sent();

        // Java keeps the spectating player on the camera entity, so the view centre follows it; the Bedrock player stays
        new JavaSetChunkCacheCenterTranslator().translate(session, new ClientboundSetChunkCacheCenterPacket(40, 0));
        NetworkChunkPublisherUpdatePacket update = assertInstanceOf(NetworkChunkPublisherUpdatePacket.class, sent().get(0));
        assertEquals(40 << 4, update.getPosition().getX());

        // A chunk arriving doesn't move the publisher back to the player
        ChunkUtils.updateChunkPosition(session);
        assertTrue(sent().isEmpty());
        assertEquals(Vector2i.from(40, 0), session.getLastChunkPosition());

        // Chunks around the entity are held; the publisher keeps a chunk less than the requested 8
        chunks.shouldSend(47, 0, 1);
        assertFalse(chunks.clearOnForget(47, 0));
        assertFalse(chunks.shouldSend(47, 0, 1));
        chunks.shouldSend(49, 0, 1);
        assertTrue(chunks.clearOnForget(49, 0), "outside the held area, blanked");
        // Those around the player are not, as Java re-sends them when spectating ends
        chunks.shouldSend(2, 0, 1);
        assertFalse(chunks.clearOnForget(2, 0));
        assertTrue(chunks.shouldSend(2, 0, 1));
    }

    /**
     * Paper at view distance 10 with a client at 8 has chunks loaded 10 away. Asked for 9, the client keeps only 9.
     */
    private void requestNineWithAChunkTenAway() throws ReflectiveOperationException {
        doReturn("en_us").when(session).locale();
        doNothing().when(session).sendDownstreamPacket(any());
        session.setServerRenderDistance(10);
        session.setClientRenderDistance(8);
        spawn();
        chunks.shouldSend(9, 0, 1);
        chunks.shouldSend(10, 0, 1);

        chunks.onRadiusRequest(9);
        session.setClientRenderDistance(9);
        session.sendViewDistanceForRequest();
    }

    private List<Integer> javaViewDistances() {
        ArgumentCaptor<Packet> captor = ArgumentCaptor.forClass(Packet.class);
        verify(session, atLeast(0)).sendDownstreamPacket(captor.capture());
        clearInvocations(session);
        return captor.getAllValues().stream()
            .filter(ServerboundClientInformationPacket.class::isInstance)
            .map(packet -> ((ServerboundClientInformationPacket) packet).getRenderDistance())
            .toList();
    }

    @Test
    void javaForgetsChunksTheClientDroppedBeforeTheRealViewDistance() throws ReflectiveOperationException {
        requestNineWithAChunkTenAway();
        assertEquals(List.of(7), javaViewDistances());
        assertEquals(10, session.getBedrockChunkRadius());

        // Paper echoes the lowered view distance; the chunk radius stays
        session.setServerRenderDistance(8);
        assertEquals(10, session.getBedrockChunkRadius());
        session.tickForgetViewDistance();
        assertTrue(javaViewDistances().isEmpty());

        // Once Java forgot the chunk, the real view distance follows, and Java's re-send goes through
        chunks.clearOnForget(10, 0);
        session.tickForgetViewDistance();
        assertEquals(List.of(9), javaViewDistances());
        assertTrue(chunks.shouldSend(10, 0, 1));
        session.tickForgetViewDistance();
        assertTrue(javaViewDistances().isEmpty());
    }

    @Test
    void realViewDistanceFollowsAfterASecondAnyway() throws ReflectiveOperationException {
        requestNineWithAChunkTenAway();
        javaViewDistances();
        for (int tick = 0; tick < 19; tick++) {
            session.tickForgetViewDistance();
        }
        assertTrue(javaViewDistances().isEmpty());
        session.tickForgetViewDistance();
        assertEquals(List.of(9), javaViewDistances());
    }

    @Test
    void aRequestThatDropsNothingSendsOnlyTheRealViewDistance() throws ReflectiveOperationException {
        doReturn("en_us").when(session).locale();
        doNothing().when(session).sendDownstreamPacket(any());
        session.setServerRenderDistance(10);
        session.setClientRenderDistance(8);
        spawn();
        chunks.shouldSend(9, 0, 1);

        chunks.onRadiusRequest(9);
        session.setClientRenderDistance(9);
        session.sendViewDistanceForRequest();
        assertEquals(List.of(9), javaViewDistances());
    }
}
