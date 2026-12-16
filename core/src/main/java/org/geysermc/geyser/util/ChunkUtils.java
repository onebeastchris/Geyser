/*
 * Copyright (c) 2019-2022 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.util;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.IntLists;
import lombok.experimental.UtilityClass;
import org.cloudburstmc.math.vector.Vector2i;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkChunkPublisherUpdatePacket;
import org.geysermc.geyser.entity.type.ItemFrameEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.level.JavaDimension;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.registry.java.JavaRegistries;
import org.geysermc.geyser.text.GeyserLocale;

import java.util.concurrent.ConcurrentHashMap;

@UtilityClass
public class ChunkUtils {

    private static final boolean SHOW_CHUNK_HEIGHT_WARNING_LOGS = Boolean.parseBoolean(System.getProperty("Geyser.ShowChunkHeightWarningLogs", "true"));

    public static final byte[] EMPTY_BIOME_DATA;
    public static final BlockStorage[] EMPTY_BLOCK_STORAGE;
    public static final int EMPTY_CHUNK_SECTION_SIZE;
    private static final ConcurrentHashMap<Integer, byte[]> EMPTY_CHUNK_PAYLOAD_CACHE = new ConcurrentHashMap<>(3);
    /**
     * Java clamps the view distance a client requests to at least 2.
     */
    private static final int MIN_JAVA_VIEW_DISTANCE = 2;
    /**
     * The farthest chunk Java sends on either axis: a view distance of at most 32, plus one up to 1.17.
     */
    public static final int MAX_JAVA_VIEW_REACH = 33;
    private static final int MAX_JAVA_VIEW_DISTANCE = 32;
    private static final int PROTOCOL_1_14 = 477;
    private static final int PROTOCOL_1_18 = 757;

    static {
        EMPTY_BLOCK_STORAGE = new BlockStorage[0];

        ByteBuf byteBuf = Unpooled.buffer();
        try {
            new GeyserChunkSection(EMPTY_BLOCK_STORAGE, 0)
                    .writeToNetwork(byteBuf);

            byte[] emptyChunkData = new byte[byteBuf.readableBytes()];
            byteBuf.readBytes(emptyChunkData);

            EMPTY_CHUNK_SECTION_SIZE = emptyChunkData.length;

            emptyChunkData = null;
        } finally {
            byteBuf.release();
        }

        byteBuf = Unpooled.buffer();
        try {
            BlockStorage blockStorage = new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(0));
            blockStorage.writeToNetwork(byteBuf);

            EMPTY_BIOME_DATA = new byte[byteBuf.readableBytes()];
            byteBuf.readBytes(EMPTY_BIOME_DATA);
        } finally {
            byteBuf.release();
        }
    }

    public static int indexYZXtoXZY(int yzx) {
        return (yzx >> 8) | (yzx & 0x0F0) | ((yzx & 0x00F) << 8);
    }

    /**
     * Moves the publisher to the player, or while spectating to Java's view centre.
     */
    public static void updateChunkPosition(GeyserSession session) {
        Vector2i centre = session.spectateViewCentre();
        updateChunkPosition(session, centre == null ? session.getPlayerEntity().position().toInt() : Vector3i.from(centre.getX() << 4, 0, centre.getY() << 4));
    }

    public static void updateChunkPosition(GeyserSession session, Vector3i position) {
        Vector2i chunkPos = session.getLastChunkPosition();
        Vector2i newChunkPos = Vector2i.from(position.getX() >> 4, position.getZ() >> 4);

        if (chunkPos == null || !chunkPos.equals(newChunkPos)) {
            sendPublisherUpdate(session, position);
            session.setLastChunkPosition(newChunkPos);
        }
    }

    public static void sendPublisherUpdate(GeyserSession session, Vector3i position) {
        NetworkChunkPublisherUpdatePacket chunkPublisherUpdatePacket = new NetworkChunkPublisherUpdatePacket();
        chunkPublisherUpdatePacket.setPosition(position);
        // Mitigates chunks not loading on 1.17.1 Paper and 1.19.3 Fabric. As of Bedrock 1.19.60.
        // https://github.com/GeyserMC/Geyser/issues/3490
        int radius = Math.max(session.getBedrockChunkRadius(), 0);
        chunkPublisherUpdatePacket.setRadius(radius << 4);
        session.sendUpstreamPacket(chunkPublisherUpdatePacket);
        session.getHeldChunkCache().onPublisherUpdate(position, radius);
    }

    /**
     * The chunk radius to send to Bedrock. Geyser assumes the client renders and keeps chunks out to this radius + 1.
     * <p>
     * From 1.20.2 Java's view for a Geyser player is the server's view distance, lowered to the client's request that
     * Geyser forwards in ClientInformation. It is a circle that reaches one chunk past the view distance on the axes,
     * so view + 1 shows everything Java sends without a ring of chunks that never load. 1.18 to 1.20.1 send a similar
     * shape. 1.14 to 1.17 send a square to view + 1, whose corners need a larger radius.
     * Servers before 1.14 send a square of their own view distance, which ViaVersion reports as 64, so only the chunks
     * sent count. {@code loadedRadius} raises the radius to keep those, and for servers whose version is not known.
     * Capped at 96, as a larger value crashes mobile clients and 96 is the maximum of any Bedrock platform.
     *
     * @param serverViewDistance the view distance the server sent; above 32 from an unknown server it is taken as
     *                           ViaVersion's placeholder for servers before 1.14
     * @param clientViewDistance the radius the client requested, or -1
     * @param loadedRadius the largest {@link #radiusToKeep} of the chunks Java has loaded, or 0
     * @param backendProtocol the Java protocol version of the server, or -1 if not known
     */
    public static int bedrockChunkRadius(int serverViewDistance, int clientViewDistance, int loadedRadius, int backendProtocol) {
        boolean known = backendProtocol >= 0;
        int view;
        if (known ? backendProtocol < PROTOCOL_1_14 : serverViewDistance > MAX_JAVA_VIEW_DISTANCE) {
            view = MIN_JAVA_VIEW_DISTANCE;
        } else {
            // Java tracks at most 32 chunks, whatever the configured value (#3529)
            view = Math.min(serverViewDistance, MAX_JAVA_VIEW_DISTANCE);
        }
        int squareView = view;
        // Servers before 1.18 ignore the client's view distance. Vanilla 1.18 to 1.20.1 too, which the chunks sent cover
        if (clientViewDistance > 0 && (!known || backendProtocol >= PROTOCOL_1_18)) {
            view = Math.min(view, clientViewDistance);
        }
        int radius = Math.max(view, MIN_JAVA_VIEW_DISTANCE) + 1;
        if (known && backendProtocol >= PROTOCOL_1_14 && backendProtocol < PROTOCOL_1_18) {
            int corner = squareView + 1;
            radius = Math.max(radius, radiusToKeep(corner, corner));
        }
        return Math.min(Math.max(radius, loadedRadius), 96);
    }

    /**
     * Raises the radius for a player high above the terrain, as the client measures it vertically too.
     * <p>
     * Geyser assumes the client's fog ends a chunk inside the radius, and that it renders a chunk past the radius.
     * So the terrain at the edge of the fog on the ground must be within that distance from the camera as well.
     * The radius stays until that needs more than the chunk rendered past it: raising it near the ground only shows a
     * ring of chunks Java never sends.
     *
     * @param blocksAboveTerrain the player's height above the terrain below, or 0 if not known
     */
    public static int coverHeight(int radius, int blocksAboveTerrain) {
        if (blocksAboveTerrain <= 0) {
            return radius;
        }
        double needed = Math.hypot(radius - 1, blocksAboveTerrain / 16.0) + 1;
        return needed <= radius + 1 ? radius : Math.min((int) Math.ceil(needed), 96);
    }

    /**
     * Geyser's model of the client keeps a chunk while {@code max(|dx|, |dz|) <= radius + 1} and
     * {@code dx² + dz² < (radius + 1.5 + √3)²}, measured from the player's chunk.
     * This leaves out one chunk in both for movement Geyser has not received yet.
     */
    public static boolean isKept(int dx, int dz, int radius) {
        double keep = radius + 0.5 + MathUtils.SQRT_OF_THREE;
        return Math.max(Math.abs(dx), Math.abs(dz)) <= radius && dx * dx + dz * dz < keep * keep;
    }

    /**
     * @return the smallest chunk radius with which the client keeps a chunk Java sends. Unlike {@link #isKept}, this uses
     * the whole {@code radius + 1} along the axes: Paper's view reaches that far, and a larger radius shows a ring of
     * chunks Java never sends.
     */
    public static int radiusToKeep(int dx, int dz) {
        int circle = (int) Math.floor(Math.sqrt(dx * dx + dz * dz) - 0.5 - MathUtils.SQRT_OF_THREE) + 1;
        return Math.max(Math.max(Math.abs(dx), Math.abs(dz)) - 1, circle);
    }

    /**
     * Sends a block update to the Bedrock client. If the platform is not Spigot, this also
     * adds that block to the cache.
     * @param session the Bedrock session to send/register the block to
     * @param blockState the Java block state of the block
     * @param position the position of the block
     */
    public static void updateBlock(GeyserSession session, int blockState, Vector3i position) {
        updateBlockClientSide(session, BlockState.of(blockState), position);
        session.getChunkCache().updateBlock(position.getX(), position.getY(), position.getZ(), blockState);
    }

    /**
     * Sends a block update to the Bedrock client. If the platform does not have an integrated world manager, this also
     * adds that block to the cache.
     * @param session the Bedrock session to send/register the block to
     * @param blockState the Java block state of the block
     * @param position the position of the block
     */
    public static void updateBlock(GeyserSession session, BlockState blockState, Vector3i position) {
        updateBlockClientSide(session, blockState, position);
        session.getChunkCache().updateBlock(position.getX(), position.getY(), position.getZ(), blockState.javaId());
    }

    /**
     * Updates a block, but client-side only.
     */
    public static void updateBlockClientSide(GeyserSession session, BlockState blockState, Vector3i position) {
        // Checks for item frames so they aren't tripped up and removed
        ItemFrameEntity itemFrameEntity = ItemFrameEntity.getItemFrameEntity(session, position);
        if (itemFrameEntity != null) {
            if (blockState.is(Blocks.AIR)) { // Item frame is still present and no block overrides that; refresh it
                itemFrameEntity.updateBlock(true);
                // Still update the chunk cache with the new block if updateBlock is called
                return;
            }
            // Otherwise, let's still store our reference to the item frame, but let the new block take precedence for now
        }

        blockState.block().updateBlock(session, blockState, position);
    }

    public static void sendEmptyChunk(GeyserSession session, int chunkX, int chunkZ) {
        BedrockDimension bedrockDimension = session.getBedrockDimension();
        int bedrockSubChunkCount = bedrockDimension.height() >> 4;

        byte[] payload = EMPTY_CHUNK_PAYLOAD_CACHE.computeIfAbsent(bedrockSubChunkCount, subChunkCount -> {
            int biomeLength = EMPTY_BIOME_DATA.length;
            int totalLength = biomeLength + subChunkCount;
            byte[] data = new byte[totalLength];
            // Copy biome data
            System.arraycopy(EMPTY_BIOME_DATA, 0, data, 0, biomeLength);
            // Marker byte (carry previous biome forward)
            // The byte written here is a header that says to carry on the biome data from the previous chunk
            byte marker = (byte) ((127 << 1) | 1);
            // Fill marker bytes
            for (int i = 0; i < subChunkCount - 1; i++) {
                data[biomeLength + i] = marker;
            }
            data[totalLength - 1] = 0; // Border blocks - Edu edition only
            return data;
        });

        LevelChunkPacket data = new LevelChunkPacket();
        data.setDimension(bedrockDimension.bedrockId());
        data.setChunkX(chunkX);
        data.setChunkZ(chunkZ);
        data.setSubChunksLength(0);
        data.setData(Unpooled.wrappedBuffer(payload));
        data.setCachingEnabled(false);
        session.sendUpstreamPacket(data);
    }

    public static void sendEmptyChunks(GeyserSession session, Vector3i position, int radius) {
        int chunkX = position.getX() >> 4;
        int chunkZ = position.getZ() >> 4;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                sendEmptyChunk(session, chunkX + x, chunkZ + z);
            }
        }
    }

    /**
     * Process the minimum and maximum heights for this dimension, and processes the world coordinate scale.
     * This must be done after the player has switched dimensions so we know what their dimension is
     */
    public static void loadDimension(GeyserSession session) {
        JavaDimension dimension = session.getDimensionType();
        int minY = dimension.minY();
        int height = dimension.height();
        int maxY = minY + height;

        BedrockDimension bedrockDimension = session.getBedrockDimension();
        // Yell in the console if the world height is too height in the current scenario
        // The constraints change depending on if the player is in the overworld or not, and if experimental height is enabled
        // (Ignore this for the Nether. We can't change that at the moment without the workaround. :/ )
        if (SHOW_CHUNK_HEIGHT_WARNING_LOGS && (minY < bedrockDimension.minY() || (bedrockDimension.doUpperHeightWarn() && maxY > bedrockDimension.maxY()))) {
            session.getGeyser().getLogger().warning(GeyserLocale.getLocaleStringLog("geyser.network.translator.chunk.out_of_bounds",
                    String.valueOf(bedrockDimension.minY()),
                    String.valueOf(bedrockDimension.maxY()),
                    JavaRegistries.DIMENSION_TYPE.getKey(session.javaRegistries(), session.getDimensionType())));
        }

        session.getChunkCache().setMinY(minY);
        session.getChunkCache().setHeightY(height);
    }
}
