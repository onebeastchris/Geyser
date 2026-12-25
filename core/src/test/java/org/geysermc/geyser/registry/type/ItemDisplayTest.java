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

import com.google.gson.reflect.TypeToken;
import org.geysermc.geyser.registry.type.ItemDisplay.Hand;
import org.geysermc.geyser.util.JsonUtils;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

public class ItemDisplayTest {

    /**
     * Gson reads names it doesn't know as null.
     */
    @Test
    void mappingsOnlyHaveKnownValues() {
        InputStreamReader reader = new InputStreamReader(ItemDisplayTest.class.getClassLoader().getResourceAsStream("mappings/items.json"));
        Map<String, GeyserMappingItem> items = JsonUtils.createGson().fromJson(reader, new TypeToken<Map<String, GeyserMappingItem>>() {}.getType());
        items.forEach((name, item) -> {
            ItemDisplay display = item.getDisplay();
            assertNotNull(display.hand(), name);
            assertEquals(display.hand() == Hand.BLOCK, display.state() != null, name);
        });
        assertEquals(Hand.BLOCK, items.get("minecraft:stone").getDisplay().hand());
    }
}
