
package org.geysermc.geyser.session;

import org.cloudburstmc.math.vector.Vector2i;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChunkRadiusUpdatedPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkChunkPublisherUpdatePacket;
import org.geysermc.geyser.entity.type.player.SessionPlayerEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.session.cache.HeldChunkCache;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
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
}
