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

package org.geysermc.geyser.translator.protocol.java.level;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.nbt.NBTOutputStream;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.nbt.NbtUtils;
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.geysermc.geyser.entity.type.ItemFrameEntity;
import org.geysermc.geyser.level.BedrockDimension;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.chunk.BlockStorage;
import org.geysermc.geyser.level.chunk.GeyserChunkSection;
import org.geysermc.geyser.level.chunk.bitarray.BitArray;
import org.geysermc.geyser.level.chunk.bitarray.BitArrayVersion;
import org.geysermc.geyser.level.chunk.bitarray.SingletonBitArray;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.ChunkBlobCache;
import org.geysermc.geyser.session.cache.HeldChunkCache;
import org.geysermc.geyser.registry.java.JavaRegistries;
import org.geysermc.geyser.translator.level.BiomeTranslator;
import org.geysermc.geyser.translator.level.block.entity.BedrockChunkWantsBlockEntityTag;
import org.geysermc.geyser.translator.level.block.entity.BlockEntityTranslator;
import org.geysermc.geyser.translator.level.block.entity.SkullBlockEntityTranslator;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.protocol.Translator;
import org.geysermc.geyser.util.BlockEntityUtils;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.mcprotocollib.protocol.codec.MinecraftTypes;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.BitStorage;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.ChunkSection;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.DataPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.GlobalPalette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.Palette;
import org.geysermc.mcprotocollib.protocol.data.game.chunk.palette.SingletonPalette;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityInfo;
import org.geysermc.mcprotocollib.protocol.data.game.level.block.BlockEntityType;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundLevelChunkWithLightPacket;

import java.io.IOException;
import java.util.BitSet;
import java.util.List;

import static org.geysermc.geyser.util.ChunkUtils.EMPTY_BLOCK_STORAGE;
import static org.geysermc.geyser.util.ChunkUtils.EMPTY_CHUNK_SECTION_SIZE;
import static org.geysermc.geyser.util.ChunkUtils.indexYZXtoXZY;

@Translator(packet = ClientboundLevelChunkWithLightPacket.class)
public class JavaLevelChunkWithLightTranslator extends PacketTranslator<ClientboundLevelChunkWithLightPacket> {

    @Override
    public void translate(GeyserSession session, ClientboundLevelChunkWithLightPacket packet) {
        if (session.isSpawned()) {
            ChunkUtils.updateChunkPosition(session);
        } else if (session.getLastChunkPosition() == null) {
            // After a dimension change, put the first chunk inside a publisher view before spawn, so the client has no reason to drop it
            ChunkUtils.updateChunkPosition(session, Vector3i.from(packet.getX() << 4, 0, packet.getZ() << 4));
        }

        boolean resend = session.getHeldChunkCache().shouldSend(packet.getX(), packet.getZ(), HeldChunkCache.hash(packet));
        session.coverChunk(packet.getX(), packet.getZ());

        // Ensure that, if the player is using lower world heights, the position is not offset
        int yOffset = session.getChunkCache().getChunkMinY();
        int chunkSize = session.getChunkCache().getChunkHeightY();

        DataPalette[] javaChunks = new DataPalette[chunkSize];
        DataPalette[] javaBiomes = new DataPalette[chunkSize];

        final BlockEntityInfo[] blockEntities = packet.getBlockEntities();
        final List<NbtMap> bedrockBlockEntities = new ObjectArrayList<>(blockEntities.length);

        BitSet waterloggedPaletteIds = new BitSet();
        BitSet bedrockOnlyBlockEntityIds = new BitSet();

        BedrockDimension bedrockDimension = session.getBedrockDimension();
        int maxBedrockSectionY = (bedrockDimension.height() >> 4) - 1;

        int sectionCount;
        ByteBuf byteBuf = null;

        // calculate the difference between the java dimension minY and the bedrock dimension minY as
        // the java chunk sections may need to be placed higher up in the bedrock chunk section array
        int sectionCountDiff = yOffset - (bedrockDimension.minY() >> 4);
        GeyserChunkSection[] sections = new GeyserChunkSection[chunkSize + sectionCountDiff];

        ChunkSection[] javaSections = new ChunkSection[chunkSize];
        ByteBuf in = Unpooled.wrappedBuffer(packet.getChunkData());
        for (int sectionY = 0; sectionY < chunkSize; sectionY++) {
            ChunkSection javaSection = MinecraftTypes.readChunkSection(in, BlockRegistries.BLOCK_STATES.get().size(),
                session.javaRegistries().registry(JavaRegistries.BIOME).size());
            javaSections[sectionY] = javaSection;
            javaChunks[sectionY] = javaSection.getBlockData();
            javaBiomes[sectionY] = javaSection.getBiomeData();
        }

        for (int sectionY = chunkSize - 1; sectionY >= 0; sectionY--) {
            if (!javaSections[sectionY].isBlockCountEmpty()) {
                session.getHeldChunkCache().setTerrainTop(packet.getX(), packet.getZ(), (sectionY + yOffset + 1) << 4);
                break;
            }
        }

        if (!session.getErosionHandler().isActive()) {
            session.getChunkCache().addToCache(packet.getX(), packet.getZ(), javaChunks);
        }

        if (!resend) {
            // Held with this exact data, so not sent again
            return;
        }

        try {
            for (int sectionY = 0; sectionY < chunkSize; sectionY++) {
                ChunkSection javaSection = javaSections[sectionY];

                int bedrockSectionY = sectionY + sectionCountDiff;
                int subChunkIndex = sectionY + yOffset;
                if (bedrockSectionY < 0 || maxBedrockSectionY < bedrockSectionY) {
                    // Ignore this chunk section since it goes outside the bounds accepted by the Bedrock client
                    continue;
                }

                // No need to encode an empty section...
                if (javaSection.isBlockCountEmpty()) {
                    continue;
                }

                Palette javaPalette = javaSection.getBlockData().getPalette();
                BitStorage javaData = javaSection.getBlockData().getStorage();

                if (javaPalette instanceof GlobalPalette) {
                    sections[bedrockSectionY] = translateGlobalPaletteSection(session, javaData, subChunkIndex, bedrockBlockEntities,
                        packet.getX(), sectionY + yOffset, packet.getZ());
                    continue;
                }

                if (javaPalette instanceof SingletonPalette) {
                    // There's only one block here. Very easy!
                    int javaId = javaPalette.idToState(0);
                    int bedrockId = session.getBlockMappings().getBedrockBlockId(javaId);
                    BlockStorage blockStorage = new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(bedrockId));

                    if (BlockRegistries.WATERLOGGED.get().get(javaId)) {
                        BlockStorage waterlogged = new BlockStorage(SingletonBitArray.INSTANCE, IntLists.singleton(session.getBlockMappings().getBedrockWater().getRuntimeId()));
                        sections[bedrockSectionY] = new GeyserChunkSection(new BlockStorage[] {blockStorage, waterlogged}, subChunkIndex);
                    } else {
                        sections[bedrockSectionY] = new GeyserChunkSection(new BlockStorage[] {blockStorage}, subChunkIndex);
                    }
                    // If a chunk contains all of the same piston or flower pot then god help us
                    continue;
                }

                IntList bedrockPalette = new IntArrayList(javaPalette.size());
                int airPaletteId = -1;
                waterloggedPaletteIds.clear();
                bedrockOnlyBlockEntityIds.clear();

                // Iterate through palette and convert state IDs to Bedrock, doing some additional checks as we go
                for (int i = 0; i < javaPalette.size(); i++) {
                    int javaId = javaPalette.idToState(i);
                    bedrockPalette.add(session.getBlockMappings().getBedrockBlockId(javaId));

                    if (BlockRegistries.WATERLOGGED.get().get(javaId)) {
                        waterloggedPaletteIds.set(i);
                    }

                    if (javaId == Block.JAVA_AIR_ID) {
                        airPaletteId = i;
                    }

                    // Check if block is piston, flower or cauldron to see if we'll need to create additional block entities, as they're only block entities in Bedrock
                    // TODO this needs a performance check when my head is clearer
                    BlockState state = BlockState.of(javaId);
                    if (state.block() instanceof BedrockChunkWantsBlockEntityTag) {
                        bedrockOnlyBlockEntityIds.set(i);
                    }
                }

                // Add Bedrock-exclusive block entities
                // We only if the palette contained any blocks that are Bedrock-exclusive block entities to avoid iterating through the whole block data
                // for no reason, as most sections will not contain any pistons or flower pots
                if (!bedrockOnlyBlockEntityIds.isEmpty()) {
                    for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                        int paletteId = javaData.get(yzx);
                        if (bedrockOnlyBlockEntityIds.get(paletteId)) {
                            BlockState state = BlockState.of(javaPalette.idToState(paletteId));
                            bedrockBlockEntities.add(((BedrockChunkWantsBlockEntityTag) state.block()).createTag(session,
                                    Vector3i.from((packet.getX() << 4) + (yzx & 0xF), ((sectionY + yOffset) << 4) + ((yzx >> 8) & 0xF), (packet.getZ() << 4) + ((yzx >> 4) & 0xF)),
                                    state
                            ));
                        }
                    }
                }

                int bedrockDataBits = Integer.SIZE - Integer.numberOfLeadingZeros(javaPalette.size());
                BitArray bedrockData = BitArrayVersion.forBitsCeil(bedrockDataBits).createArray(BlockStorage.SIZE);
                BlockStorage layer0 = new BlockStorage(bedrockData, bedrockPalette);
                int[] layer1Data = null;

                // Convert data array from YZX to XZY coordinate order
                if (waterloggedPaletteIds.isEmpty()) {
                    // No blocks are waterlogged, simply convert coordinate order
                    // This could probably be optimized further...
                    for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                        int paletteId = javaData.get(yzx);
                        int xzy = indexYZXtoXZY(yzx);
                        bedrockData.set(xzy, paletteId);
                    }
                } else {
                    // The section contains waterlogged blocks, we need to convert coordinate order AND generate a V1 block storage for
                    // layer 1 with palette ID 1 indicating water
                    layer1Data = new int[BlockStorage.SIZE >> 5];
                    for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
                        int paletteId = javaData.get(yzx);
                        int xzy = indexYZXtoXZY(yzx);
                        bedrockData.set(xzy, paletteId);

                        if (waterloggedPaletteIds.get(paletteId)) {
                            layer1Data[xzy >> 5] |= 1 << (xzy & 0x1F);
                        }
                    }
                }

                sections[bedrockSectionY] = new GeyserChunkSection(layers(session, layer0, layer1Data), subChunkIndex);
            }

            final int chunkBlockX = packet.getX() << 4;
            final int chunkBlockZ = packet.getZ() << 4;
            for (BlockEntityInfo blockEntity : blockEntities) {
                BlockEntityType type = blockEntity.getType();
                NbtMap tag = blockEntity.getNbt();
                if (type == null) {
                    // As an example: ViaVersion will send -1 if it cannot find the block entity type
                    // Vanilla Minecraft gracefully handles this
                    continue;
                }
                int x = blockEntity.getX(); // Relative to chunk
                int y = blockEntity.getY();
                int z = blockEntity.getZ(); // Relative to chunk

                // Get the Java block state ID from block entity position
                DataPalette section = javaChunks[(y >> 4) - yOffset];
                BlockState blockState = BlockState.of(section.get(x, y & 0xF, z));

                // Note that, since 1.20.5, tags can be null, but Bedrock still needs a default tag to render the item
                // Also, some properties - like banner base colors - are part of the tag and is processed here.
                BlockEntityTranslator blockEntityTranslator = BlockEntityUtils.getBlockEntityTranslator(type);

                // The Java server can send block entity data for blocks that aren't actually those blocks.
                // A Java client ignores these
                if (type == blockState.block().blockEntityType()) {
                    bedrockBlockEntities.add(blockEntityTranslator.getBlockEntityTag(session, type, x + chunkBlockX, y, z + chunkBlockZ, tag, blockState));

                    // Check for custom skulls
                    if (session.getPreferencesCache().showCustomSkulls() && type == BlockEntityType.SKULL && tag != null && tag.containsKey("profile")) {
                        BlockDefinition blockDefinition = SkullBlockEntityTranslator.translateSkull(session, tag, Vector3i.from(x + chunkBlockX, y, z + chunkBlockZ), blockState);
                        if (blockDefinition != null) {
                            setBlock(session, sections, bedrockDimension, x, y, z, blockDefinition.getRuntimeId());
                        }
                    }
                }
            }

            // Item frames are blocks on Bedrock; put them in the chunk, as a block update for a chunk the client is still loading pauses its packet handling
            for (ItemFrameEntity itemFrame : session.getItemFrameCache().values()) {
                Vector3i position = itemFrame.getBedrockPosition();
                if ((position.getX() >> 4) == packet.getX() && (position.getZ() >> 4) == packet.getZ()) {
                    setBlock(session, sections, bedrockDimension, position.getX() & 0xF, position.getY(), position.getZ() & 0xF, itemFrame.getBlockDefinition().getRuntimeId());
                    bedrockBlockEntities.add(itemFrame.getBlockEntityTag());
                }
            }

            // Find highest section
            sectionCount = sections.length - 1;
            while (sectionCount >= 0 && sections[sectionCount] == null) {
                sectionCount--;
            }
            sectionCount++;

            // As of 1.18.30, the amount of biomes read is dependent on how high Bedrock thinks the dimension is
            int biomeCount = bedrockDimension.height() >> 4;

            // Estimate chunk size
            int size = 0;
            for (int i = 0; i < sectionCount; i++) {
                GeyserChunkSection section = sections[i];
                if (section != null) {
                    size += section.estimateNetworkSize();
                } else {
                    size += EMPTY_CHUNK_SECTION_SIZE;
                }
            }
            size += ChunkUtils.EMPTY_BIOME_DATA.length * biomeCount;
            size += 1; // Border blocks
            size += bedrockBlockEntities.size() * 64; // Conservative estimate of 64 bytes per tile entity

            // Allocate output buffer
            byteBuf = Unpooled.buffer(size);
            // Where each sub-chunk, then the biomes, end: the blobs of the chunk cache
            int[] blobEnds = new int[sectionCount + 1];
            for (int i = 0; i < sectionCount; i++) {
                GeyserChunkSection section = sections[i];
                if (section != null) {
                    section.writeToNetwork(byteBuf);
                } else {
                    int subChunkIndex = (i + (bedrockDimension.minY() >> 4));
                    new GeyserChunkSection(EMPTY_BLOCK_STORAGE, subChunkIndex).writeToNetwork(byteBuf);
                }
                blobEnds[i] = byteBuf.writerIndex();
            }

            int dimensionOffset = bedrockDimension.minY() >> 4;
            for (int i = 0; i < biomeCount; i++) {
                int biomeYOffset = dimensionOffset + i;
                if (biomeYOffset < yOffset) {
                    // Ignore this biome section since it goes below the height of the Java world
                    byteBuf.writeBytes(ChunkUtils.EMPTY_BIOME_DATA);
                    continue;
                }
                if (biomeYOffset >= (chunkSize + yOffset)) {
                    // This biome section goes above the height of the Java world
                    // The byte written here is a header that says to carry on the biome data from the previous chunk
                    byteBuf.writeByte((127 << 1) | 1);
                    continue;
                }

                BiomeTranslator.toNewBedrockBiome(session, javaBiomes[i + (dimensionOffset - yOffset)]).writeToNetwork(byteBuf);
            }

            blobEnds[sectionCount] = byteBuf.writerIndex();

            byteBuf.writeByte(0); // Border blocks - Edu edition only

            // Encode tile entities into buffer
            NBTOutputStream nbtStream = NbtUtils.createNetworkWriter(new ByteBufOutputStream(byteBuf));
            for (NbtMap blockEntity : bedrockBlockEntities) {
                nbtStream.writeTag(blockEntity);
            }
            LevelChunkPacket levelChunkPacket = new LevelChunkPacket();
            levelChunkPacket.setSubChunksLength(sectionCount);
            ChunkBlobCache blobCache = session.getChunkBlobCache();
            if (blobCache.isEnabled() && blobCache.add(byteBuf, blobEnds, levelChunkPacket.getBlobIds())) {
                // Only the border blocks and block entities stay in the packet
                levelChunkPacket.setCachingEnabled(true);
                int dataStart = blobEnds[sectionCount];
                levelChunkPacket.setData(byteBuf.retainedSlice(dataStart, byteBuf.writerIndex() - dataStart));
            } else {
                levelChunkPacket.setCachingEnabled(false);
                levelChunkPacket.setData(byteBuf.retainedSlice());
            }
            levelChunkPacket.setChunkX(packet.getX());
            levelChunkPacket.setChunkZ(packet.getZ());
            levelChunkPacket.setDimension(session.getBedrockDimension().bedrockId());
            session.sendUpstreamPacket(levelChunkPacket);
        } catch (IOException e) {
            session.getGeyser().getLogger().error("IO error while encoding chunk", e);
            return;
        } finally {
            if (byteBuf != null) {
                byteBuf.release();
            }
        }
    }

    /**
     * @param sectionY the absolute section Y
     */
    private static GeyserChunkSection translateGlobalPaletteSection(GeyserSession session, BitStorage javaData, int subChunkIndex,
                                                                    List<NbtMap> bedrockBlockEntities, int chunkX, int sectionY, int chunkZ) {
        // Build a section palette as we go; BlockStorage#idFor would search the palette list once per block
        Int2IntMap paletteIds = new Int2IntOpenHashMap();
        paletteIds.defaultReturnValue(-1);
        IntList bedrockPalette = new IntArrayList();
        int[] paletteIdsXZY = new int[BlockStorage.SIZE];
        int[] layer1Data = null;
        for (int yzx = 0; yzx < BlockStorage.SIZE; yzx++) {
            int javaId = javaData.get(yzx);
            int paletteId = paletteIds.get(javaId);
            if (paletteId == -1) {
                paletteId = bedrockPalette.size();
                paletteIds.put(javaId, paletteId);
                bedrockPalette.add(session.getBlockMappings().getBedrockBlockId(javaId));
            }
            int xzy = indexYZXtoXZY(yzx);
            paletteIdsXZY[xzy] = paletteId;

            if (BlockRegistries.WATERLOGGED.get().get(javaId)) {
                if (layer1Data == null) {
                    layer1Data = new int[BlockStorage.SIZE >> 5];
                }
                layer1Data[xzy >> 5] |= 1 << (xzy & 0x1F);
            }

            // Check if block is piston or flower to see if we'll need to create additional block entities, as they're only block entities in Bedrock
            BlockState state = BlockState.of(javaId);
            if (state.block() instanceof BedrockChunkWantsBlockEntityTag blockEntity) {
                bedrockBlockEntities.add(blockEntity.createTag(session,
                        Vector3i.from((chunkX << 4) + (yzx & 0xF), (sectionY << 4) + ((yzx >> 8) & 0xF), (chunkZ << 4) + ((yzx >> 4) & 0xF)),
                        state
                ));
            }
        }

        BitArray bedrockData = BitArrayVersion.forBitsCeil(Integer.SIZE - Integer.numberOfLeadingZeros(bedrockPalette.size())).createArray(BlockStorage.SIZE);
        for (int xzy = 0; xzy < BlockStorage.SIZE; xzy++) {
            bedrockData.set(xzy, paletteIdsXZY[xzy]);
        }
        return new GeyserChunkSection(layers(session, new BlockStorage(bedrockData, bedrockPalette), layer1Data), subChunkIndex);
    }

    private static BlockStorage[] layers(GeyserSession session, BlockStorage layer0, int @Nullable [] waterloggedXZY) {
        if (waterloggedXZY == null) {
            return new BlockStorage[]{ layer0 };
        }
        // Layer 1 holds the water of waterlogged blocks: a V1 palette where ID 1 is water
        IntList layer1Palette = IntList.of(
                session.getBlockMappings().getBedrockAir().getRuntimeId(), // Air - see BlockStorage's constructor for more information
                session.getBlockMappings().getBedrockWater().getRuntimeId());
        return new BlockStorage[]{ layer0, new BlockStorage(BitArrayVersion.V1.createArray(BlockStorage.SIZE, waterloggedXZY), layer1Palette) };
    }

    /**
     * Sets a layer 0 block in a section that is already translated, if Bedrock accepts its height.
     *
     * @param x the x position relative to the chunk
     * @param y the absolute y position
     * @param z the z position relative to the chunk
     */
    private static void setBlock(GeyserSession session, GeyserChunkSection[] sections, BedrockDimension bedrockDimension, int x, int y, int z, int runtimeId) {
        int bedrockSectionY = (y >> 4) - (bedrockDimension.minY() >> 4);
        if (bedrockSectionY < 0 || bedrockSectionY >= Math.min(sections.length, bedrockDimension.height() >> 4)) {
            return;
        }
        int subChunkIndex = y >> 4;
        GeyserChunkSection section = sections[bedrockSectionY];
        if (section == null) {
            section = new GeyserChunkSection(new BlockStorage[]{ new BlockStorage(session.getBlockMappings().getBedrockAir().getRuntimeId()) }, subChunkIndex);
            sections[bedrockSectionY] = section;
        } else {
            IntList palette = section.getBlockStorageArray()[0].getPalette();
            if (palette instanceof IntImmutableList || palette instanceof IntLists.Singleton) {
                // The singleton palette can't grow
                section = section.copy(subChunkIndex);
                sections[bedrockSectionY] = section;
            }
        }
        section.setFullBlock(x, y & 0xF, z, 0, runtimeId);
    }
}
