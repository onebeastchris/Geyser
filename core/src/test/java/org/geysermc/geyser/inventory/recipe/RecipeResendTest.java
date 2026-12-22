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

package org.geysermc.geyser.inventory.recipe;

import it.unimi.dsi.fastutil.Pair;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.kyori.adventure.key.Key;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.crafting.recipe.ShapedRecipeData;
import org.cloudburstmc.protocol.bedrock.data.inventory.descriptor.ItemDescriptorWithCount;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.CraftingDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.UnlockedRecipesPacket;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.session.cache.registry.JavaRegistryTagCache;
import org.geysermc.geyser.translator.protocol.java.JavaRecipeBookAddTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaRecipeBookRemoveTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaUpdateRecipesTranslator;
import org.geysermc.geyser.translator.protocol.java.JavaUpdateTagsTranslator;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.RecipeDisplayEntry;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.ShapedCraftingRecipeDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.EmptySlotDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.recipe.display.slot.ItemSlotDisplay;
import org.geysermc.mcprotocollib.protocol.packet.common.clientbound.ClientboundUpdateTagsPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRecipeBookAddPacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundRecipeBookRemovePacket;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.ClientboundUpdateRecipesPacket;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.geysermc.geyser.scoreboard.network.util.GeyserMockContext.mockSession;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Checks which recipes the client is sent when the server resends all of them, like Paper does whenever a plugin adds or removes a recipe.
 */
public class RecipeResendTest {

    @Test
    public void unchangedResendSendsNoRecipes() {
        test(context -> {
            join(context, 10, 11);
            assertEquals(List.of("unlock 5_0,6_0"), resend(context, 1, 10, 11));
        });
    }

    @Test
    public void addedRecipeIsTheOnlyOneSent() {
        test(context -> {
            join(context, 10, 11);
            // Inserted first, so the IDs of both other recipes change
            assertEquals(List.of("add 7_0", "unlock 7_0,5_0,6_0"), resend(context, 1, 12, 10, 11));
            assertEquals(List.of("5_0"), context.session().getJavaToBedrockRecipeIds().get(1));
        });
    }

    @Test
    public void removedRecipeClearsTheClient() {
        test(context -> {
            join(context, 10, 11);
            assertEquals(List.of("clear", "add 7_0", "unlock 7_0"), resend(context, 1, 11));
            // The next resend is compared with what the client was sent since
            assertEquals(List.of("add 8_0", "unlock 7_0,8_0"), resend(context, 1, 11, 10));
        });
    }

    @Test
    public void changedTagsClearTheClient() {
        test(context -> {
            join(context, 10);
            assertEquals(List.of("clear", "add 6_0", "unlock 6_0"), resend(context, 2, 10));
            assertEquals(List.of("unlock 6_0"), resend(context, 2, 10));
        });
    }

    @Test
    public void learnedRecipeIsClearedOnce() {
        test(context -> {
            join(context, 10);
            // See JavaContainerSetSlotTranslator
            context.session().setLastRecipeUpdate(null);
            assertEquals(List.of("clear", "add 6_0", "unlock 6_0"), resend(context, 1, 10));
            assertEquals(List.of("unlock 6_0"), resend(context, 1, 10));
        });
    }

    @Test
    public void bookThatDoesNotReplaceAfterResendClearsTheClient() {
        test(context -> {
            join(context, 10);
            updateRecipes(context, 1);
            assertEquals(List.of(), sent(context));
            context.translate(new JavaRecipeBookAddTranslator(), book(false, 10));
            assertEquals(List.of("clear", "add 6_0", "unlock 6_0"), sent(context));
        });
    }

    @Test
    public void recipeTakenAndGivenBackIsUnlockedAgain() {
        test(context -> {
            join(context, 10);
            context.translate(new JavaRecipeBookRemoveTranslator(), new ClientboundRecipeBookRemovePacket(new int[]{0}));
            context.translate(new JavaRecipeBookAddTranslator(), book(false, 10));
            assertEquals(List.of("unlock 5_0", "unlock 5_0"), sent(context));
        });
    }

    private static void join(GeyserMockContext context, int... recipes) {
        // The first recipes don't clear anything, see JavaFinishConfigurationTranslator
        updateRecipes(context, 1);
        context.translate(new JavaRecipeBookAddTranslator(), book(true, recipes));
        sent(context);
    }

    private static List<String> resend(GeyserMockContext context, int taggedItem, int... recipes) {
        updateRecipes(context, taggedItem);
        context.translate(new JavaRecipeBookAddTranslator(), book(true, recipes));
        return sent(context);
    }

    private static void updateRecipes(GeyserMockContext context, int taggedItem) {
        context.translate(new JavaUpdateTagsTranslator(), new ClientboundUpdateTagsPacket(
            Map.of(Key.key("item"), Map.of(Key.key("planks"), new int[]{taggedItem}))));
        Map<Key, int[]> itemSets = new HashMap<>();
        for (String itemSet : List.of("smithing_base", "smithing_template", "smithing_addition")) {
            itemSets.put(Key.key(itemSet), new int[0]);
        }
        context.translate(new JavaUpdateRecipesTranslator(), new ClientboundUpdateRecipesPacket(itemSets, List.of()));
    }

    /**
     * A recipe book where every recipe's ID and group are its position, like on Java.
     */
    private static ClientboundRecipeBookAddPacket book(boolean replace, int... ingredients) {
        List<ClientboundRecipeBookAddPacket.Entry> entries = new ArrayList<>();
        for (int i = 0; i < ingredients.length; i++) {
            ShapedCraftingRecipeDisplay display = new ShapedCraftingRecipeDisplay(1, 1, List.of(new ItemSlotDisplay(ingredients[i])),
                new ItemSlotDisplay(1), new EmptySlotDisplay());
            entries.add(new ClientboundRecipeBookAddPacket.Entry(new RecipeDisplayEntry(i, display, OptionalInt.of(i), 0, null), false, false));
        }
        return new ClientboundRecipeBookAddPacket(entries, replace);
    }

    private static List<String> sent(GeyserMockContext context) {
        List<String> sent = new ArrayList<>();
        BedrockPacket packet;
        while ((packet = context.nextPacket()) != null) {
            if (packet instanceof CraftingDataPacket recipes) {
                if (recipes.isCleanRecipes()) {
                    sent.add("clear");
                }
                if (!recipes.getShapedData().isEmpty()) {
                    sent.add("add " + String.join(",", recipes.getShapedData().stream().map(ShapedRecipeData::getId).toList()));
                }
            } else if (packet instanceof UnlockedRecipesPacket unlocked) {
                sent.add("unlock " + String.join(",", unlocked.getUnlockedRecipes()));
            }
        }
        return sent;
    }

    private static void test(Consumer<GeyserMockContext> test) {
        mockSession(context -> {
            GeyserSession session = context.session();
            // Loading these classes mocks as well, so not inside when()
            JavaRegistryTagCache javaRegistries = new JavaRegistryTagCache();
            TrimRecipes trimRecipes = new TrimRecipes();
            when(session.javaRegistries()).thenReturn(javaRegistries);
            when(session.getLastRecipeNetId()).thenReturn(new AtomicInteger(5));
            when(session.getCraftingRecipes()).thenReturn(new Int2ObjectOpenHashMap<>());
            when(session.getJavaToBedrockRecipeIds()).thenReturn(new Int2ObjectOpenHashMap<>());
            when(session.getBookRecipes()).thenReturn(new HashMap<>());
            when(session.getTrimRecipes()).thenReturn(trimRecipes);
            when(session.isCleanRecipesRequired()).thenCallRealMethod();
            doCallRealMethod().when(session).setCleanRecipesRequired(anyBoolean());
            when(session.getLastRecipeUpdate()).thenCallRealMethod();
            doCallRealMethod().when(session).setLastRecipeUpdate(any());
            when(session.getDeferredRecipeUpdate()).thenCallRealMethod();
            doCallRealMethod().when(session).setDeferredRecipeUpdate(any());

            // Translating items needs the item registries, which don't matter here
            try (var recipeUtil = mockStatic(RecipeUtil.class)) {
                recipeUtil.when(() -> RecipeUtil.combinations(any(), any(), any()))
                    .thenReturn(Pair.of(List.of(List.of(ItemDescriptorWithCount.EMPTY)), ItemData.AIR));
                test.accept(context);
            }
        });
    }
}
