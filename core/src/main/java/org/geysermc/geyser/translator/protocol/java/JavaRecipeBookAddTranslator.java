/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.translator.protocol.java;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapelessRecipeData;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.inventory.recipe.GeyserRecipe;
import org.geysermc.geyser.inventory.recipe.GeyserShapedRecipe;
import org.geysermc.geyser.inventory.recipe.GeyserShapelessRecipe;
import org.geysermc.geyser.inventory.InventoryHolder;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.geyser.translator.inventory.SmithingInventoryTranslator;
import org.geysermc.geyser.translator.protocol.Translator;
import org.geysermc.geyser.translator.protocol.java.inventory.JavaContainerSetSlotTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.FurnaceRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.RecipeDisplayEntry;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.ShapedCraftingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.ShapelessCraftingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.SmithingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRecipeBookAddPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundUpdateRecipesPacket;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;

@Translator(packet = ClientboundRecipeBookAddPacket.class)
public class JavaRecipeBookAddTranslator extends PacketTranslator<ClientboundRecipeBookAddPacket> {

    @Override
    public void translate(GeyserSession session, ClientboundRecipeBookAddPacket packet) {
        Int2ObjectMap<List<String>> javaToBedrockRecipeIds = session.getJavaToBedrockRecipeIds();
        Map<RecipeDisplayEntry, List<String>> bookRecipes = session.getBookRecipes();

        ClientboundUpdateRecipesPacket deferredUpdate = session.getDeferredRecipeUpdate();
        if (deferredUpdate != null) {
            session.setDeferredRecipeUpdate(null);
            if (packet.isReplace() && session.getLastRecipeUpdate() != null && containsAll(packet, bookRecipes.keySet())) {
                // The client keeps its recipes, but their Java IDs may have changed
                javaToBedrockRecipeIds.clear();
            } else {
                // The client can't forget single recipes, so clear all of them and send everything again
                JavaUpdateRecipesTranslator.sendRecipes(session, deferredUpdate);
            }
        }

        int firstNetId = session.getLastRecipeNetId().get();
        CraftingDataPacket craftingDataPacket = new CraftingDataPacket();
        UnlockedRecipesPacket recipesPacket = new UnlockedRecipesPacket();
        recipesPacket.setAction(packet.isReplace() ? UnlockedRecipesPacket.ActionType.INITIALLY_UNLOCKED : UnlockedRecipesPacket.ActionType.NEWLY_UNLOCKED);

        for (ClientboundRecipeBookAddPacket.Entry entry : packet.getEntries()) {
            RecipeDisplayEntry contents = entry.contents();
            if (javaToBedrockRecipeIds.containsKey(contents.id())) {
                continue;
            }

            List<String> bedrockRecipeIds = bookRecipes.computeIfAbsent(withoutPosition(contents), $ -> addRecipe(session, contents, craftingDataPacket));
            recipesPacket.getUnlockedRecipes().addAll(bedrockRecipeIds);
            javaToBedrockRecipeIds.put(contents.id(), bedrockRecipeIds);
        }

        // Empty if the client already has all of these recipes
        if (session.getLastRecipeNetId().get() != firstNetId) {
            session.sendUpstreamPacket(craftingDataPacket);
        }
        if (!recipesPacket.getUnlockedRecipes().isEmpty()) {
            // Sending an empty list here will crash the client as of 1.20.60
            // This was definitely in the codebase the entire time and did not
            // accidentally get refactored out during Java 1.21.3. :)
            session.sendUpstreamPacket(recipesPacket);
        }

        if (packet.isReplace() && session.getInventoryHolder() instanceof InventoryHolder<?> holder) {
            if (session.isCraftingGridHidden() && holder.translator().getGridSize() != -1) {
                for (int i = 1; i <= holder.translator().getGridSize(); i++) {
                    holder.updateSlot(i);
                }
            }
            // Recipes learned from a result aren't in the recipe book, so learn the open inventory's result again
            JavaContainerSetSlotTranslator.updateCraftingGrid(0, holder.inventory().getItem(0).getItemStack(), holder);
            if (holder.translator() instanceof SmithingInventoryTranslator) {
                JavaContainerSetSlotTranslator.updateSmithingTableOutput(SmithingInventoryTranslator.OUTPUT,
                    holder.inventory().getItem(SmithingInventoryTranslator.OUTPUT).getItemStack(), holder);
            }
        }
        session.setCraftingGridHidden(false);
    }

    /**
     * Adds the recipe to the packet, and returns its Bedrock recipe IDs. These come from net IDs, as Java's IDs can move to another recipe.
     */
    private static List<String> addRecipe(GeyserSession session, RecipeDisplayEntry contents, CraftingDataPacket craftingDataPacket) {
        int netId = session.getLastRecipeNetId().get();
        GeyserRecipe<?> geyserRecipe;
        int count;
        switch (contents.display()) {
            // Hacky fix: on 26.20 and above, the client crashes when there are no furnace recipes. Furnace recipes also have to be shapeless.
            // Before this fix, Geyser did not translate furnace recipes at all.
            // TODO rewrite this, but properly
            case FurnaceRecipeDisplay furnaceRecipe -> {
                GeyserShapelessRecipe recipe = new GeyserShapelessRecipe(netId, netId, furnaceRecipe, contents.category());
                List<ShapelessRecipeData> recipeData = recipe.asRecipeData(session);
                craftingDataPacket.getShapelessData().addAll(recipeData);
                geyserRecipe = recipe;
                count = recipeData.size();
            }
            case ShapedCraftingRecipeDisplay shapedRecipe -> {
                GeyserShapedRecipe recipe = new GeyserShapedRecipe(netId, netId, shapedRecipe);
                List<ShapedRecipeData> recipeData = recipe.asRecipeData(session);
                craftingDataPacket.getShapedData().addAll(recipeData);
                geyserRecipe = recipe;
                count = recipeData.size();
            }
            case ShapelessCraftingRecipeDisplay shapelessRecipe -> {
                GeyserShapelessRecipe recipe = new GeyserShapelessRecipe(netId, netId, shapelessRecipe);
                List<ShapelessRecipeData> recipeData = recipe.asRecipeData(session);
                craftingDataPacket.getShapelessData().addAll(recipeData);
                geyserRecipe = recipe;
                count = recipeData.size();
            }
            case SmithingRecipeDisplay smithingRecipe -> {
                // Smithing recipes can't be locked on Bedrock, so they have no IDs to unlock
                session.getLastRecipeNetId().addAndGet(session.getTrimRecipes().addSmithingRecipe(smithingRecipe, netId).addToPacket(session, craftingDataPacket));
                return List.of();
            }
            default -> {
                GeyserImpl.getInstance().getLogger().debug("Ignoring unknown recipe display type! " + contents);
                return List.of();
            }
        }

        List<String> bedrockRecipeIds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            bedrockRecipeIds.add(netId + "_" + i);
            session.getCraftingRecipes().put(netId + i, geyserRecipe);
        }
        session.getLastRecipeNetId().set(netId + count);
        return List.copyOf(bedrockRecipeIds);
    }

    private static boolean containsAll(ClientboundRecipeBookAddPacket packet, Set<RecipeDisplayEntry> recipes) {
        return packet.getEntries().stream().map(entry -> withoutPosition(entry.contents())).collect(Collectors.toSet()).containsAll(recipes);
    }

    /**
     * Java numbers recipes and their groups by their position in the server's list, so both change when another recipe is removed.
     */
    private static RecipeDisplayEntry withoutPosition(RecipeDisplayEntry contents) {
        return new RecipeDisplayEntry(0, contents.display(), OptionalInt.empty(), contents.category(), null);
    }
}
