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

package org.geysermc.geyser.registry.type;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.pack.ResourcePackManifest;
import org.geysermc.geyser.item.type.Item;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.JsonUtils;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * How to show a block state or an item with the models that the integrated pack has for displays.
 *
 * @param model the number of the model, 0 to show nothing
 * @param textures the number of its list of textures
 * @param x how far to turn the model around the x axis, in degrees and clockwise like in a Java block state file
 * @param y how far to turn it around the y axis afterwards
 * @param tint the color of its tinted textures as RGB
 * @param animation which textures move and how, the integrated pack reads this
 */
public record DisplayModel(int model, int textures, int x, float y, int tint, int animation) {
    public static final DisplayModel NONE = new DisplayModel(0, 0, 0, 0, 0xFFFFFF, 0);

    private static final Int2ObjectMap<DisplayModel> BLOCKS = new Int2ObjectOpenHashMap<>();
    private static final Map<String, DisplayModel> ITEMS = new Object2ObjectOpenHashMap<>();
    private static final Map<String, DisplayModel> FLAT_ITEMS = new Object2ObjectOpenHashMap<>();
    private static final Object2IntMap<String> TRANSFORMS = new Object2IntOpenHashMap<>();
    private static final Object2IntMap<String> HANDS = new Object2IntOpenHashMap<>();
    private static String packVersion = "";

    public static boolean loaded() {
        return !BLOCKS.isEmpty();
    }

    /**
     * The numbers of the models only fit one version of the integrated pack. Another one would show the wrong blocks.
     */
    public static boolean fits(ResourcePackManifest.Version version) {
        return version.toString().equals(packVersion);
    }

    public static String packVersion() {
        return packVersion;
    }

    public static void load() {
        JsonObject models;
        try (InputStream stream = GeyserImpl.getInstance().getBootstrap().getResourceOrThrow("mappings/display_models.json")) {
            models = JsonUtils.fromJson(stream);
        } catch (IOException e) {
            throw new AssertionError("Unable to load display models", e);
        }
        packVersion = models.get("pack_version").getAsString();
        JsonObject blocks = models.getAsJsonObject("blocks");
        // The pack only has the properties that change the model
        Map<Block, Set<String>> properties = new IdentityHashMap<>();
        for (BlockState state : BlockRegistries.BLOCK_STATES.get()) {
            JsonObject block = blocks.getAsJsonObject(state.block().javaIdentifier().value());
            if (block != null) {
                Set<String> known = properties.computeIfAbsent(state.block(), key -> block.keySet().stream().flatMap(DisplayModel::split).collect(Collectors.toSet()));
                String name = split(state.toString().replaceAll("^[^\\[]*\\[?|]$", "")).filter(known::contains).collect(Collectors.joining(","));
                JsonArray model = block.getAsJsonArray(name);
                BLOCKS.put(state.javaId(), model == null ? NONE : of(model));
            }
        }
        models.getAsJsonObject("items").asMap().forEach((item, model) -> ITEMS.put(item, of(model.getAsJsonArray())));
        models.getAsJsonObject("flat_items").asMap().forEach((item, model) -> FLAT_ITEMS.put(item, of(model.getAsJsonArray())));
        models.getAsJsonObject("transforms").asMap().forEach((item, transform) -> TRANSFORMS.put(item, transform.getAsInt()));
        models.getAsJsonObject("hands").asMap().forEach((item, hand) -> HANDS.put(item, hand.getAsInt()));
    }

    private static DisplayModel of(JsonArray json) {
        return new DisplayModel(json.get(0).getAsInt(), json.get(1).getAsInt(), json.get(2).getAsInt(), json.get(3).getAsFloat(),
            json.get(4).getAsInt(), json.get(5).getAsInt());
    }

    /**
     * @return null if the client has to hold the block instead
     */
    public static @Nullable DisplayModel of(GeyserSession session, BlockState state) {
        return hasTextures(session, state.block().javaIdentifier().value()) ? BLOCKS.get(state.javaId()) : null;
    }

    /**
     * @param context the id of the Java display context, because some items are only flat in some of them
     * @param glint whether the item has one. The models don't, so the client holds it if that has the same shape
     * @return null if the client has to hold the item instead
     */
    public static @Nullable DisplayModel of(GeyserSession session, Item item, int context, boolean glint) {
        String name = item.javaKey().value();
        if (!hasTextures(session, name)) {
            return null;
        }
        DisplayModel model = FLAT_ITEMS.getOrDefault(name + "/" + context, ITEMS.get(name));
        return model == null && !glint ? FLAT_ITEMS.get(name) : model;
    }

    /**
     * @return the number of the item's display transforms in Java, the integrated pack has a keyframe for each
     */
    public static int transform(Item item) {
        return TRANSFORMS.getInt(item.javaKey().value());
    }

    /**
     * @return how the client holds the item if it has to, the integrated pack has a keyframe for each way
     */
    public static int hand(Item item) {
        String name = item.javaKey().value();
        // Older clients hold some of the items with a model as a block
        return HANDS.getOrDefault(name, ITEMS.containsKey(name) ? HANDS.getInt("stone") : 0);
    }

    /**
     * The models use the textures of the newest version. This doesn't check whether the client knows the block, because
     * some of those only have textures that it knows, like concrete stairs.
     */
    private static boolean hasTextures(GeyserSession session, String name) {
        if (name.equals("jukebox")) {
            return GameProtocol.is26_70orHigher(session.protocolVersion());
        }
        return GameProtocol.is26_50orHigher(session.protocolVersion())
            || !name.contains("poplar") && !name.equals("red_shrub") && !name.equals("shelf_mushroom") && !name.equals("straw_bed")
            && !name.endsWith("_cushion") && !name.endsWith("_map");
    }

    private static Stream<String> split(String properties) {
        return Arrays.stream(properties.split(","));
    }
}
