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

import com.google.gson.annotations.SerializedName;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * How to show an item in an item display, which is an entity that holds the item on Bedrock.
 *
 * @param hand how the client holds the item
 * @param state the id of the Java block state that looks like the item, if the client holds it as a block
 */
public record ItemDisplay(Hand hand, @Nullable Integer state) {
    public static final ItemDisplay ICON = new ItemDisplay(Hand.FLAT, null);
    public static final ItemDisplay TOOL = new ItemDisplay(Hand.HANDHELD, null);
    public static final ItemDisplay BLOCK = new ItemDisplay(Hand.BLOCK, null);

    /**
     * Each needs its own correction in the integrated pack, so the order must match the pack's.
     */
    public enum Hand {
        @SerializedName("flat") FLAT,
        @SerializedName("handheld") HANDHELD,
        @SerializedName("block") BLOCK,
        @SerializedName("arrow") ARROW,
        @SerializedName("fishing_rod") FISHING_ROD,
        @SerializedName("dripstone") DRIPSTONE,
        @SerializedName("bow") BOW,
        @SerializedName("crossbow") CROSSBOW,
        @SerializedName("shield") SHIELD,
        @SerializedName("trident") TRIDENT,
        @SerializedName("spear") SPEAR,
        @SerializedName("spyglass") SPYGLASS,
        @SerializedName("banner") BANNER,
        @SerializedName("golem_statue") GOLEM_STATUE,
        @SerializedName("decorated_pot") DECORATED_POT
    }
}
