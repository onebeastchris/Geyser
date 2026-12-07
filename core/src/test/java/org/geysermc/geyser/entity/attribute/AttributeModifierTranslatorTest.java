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

package org.geysermc.geyser.entity.attribute;

import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.Attribute;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.AttributeModifier;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.AttributeType;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.ModifierOperation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class AttributeModifierTranslatorTest {

    private static AttributeModifierData translate(String id, double amount, ModifierOperation operation) {
        return AttributeModifierTranslator.translate(new AttributeModifier(MinecraftKey.key(id), amount, operation));
    }

    @Test
    void sprintingMatchesTheClientsOwnModifier() {
        AttributeModifierData data = translate("sprinting", 0.3, ModifierOperation.ADD_MULTIPLIED_TOTAL);

        assertEquals("D208FC00-42AA-4AAD-9276-D5446530DE43", data.getId());
        assertEquals("Sprinting speed boost", data.getName());
        assertEquals(AttributeOperation.MULTIPLY_TOTAL, data.getOperation());
        assertEquals(2, data.getOperand());
        assertEquals(0.3f, data.getAmount());
    }

    @Test
    void effectsUseBedrockIdentity() {
        AttributeModifierData speed = translate("effect.speed", 0.4, ModifierOperation.ADD_MULTIPLIED_TOTAL);

        assertEquals("91AEAA56-376B-4498-935B-2F7F68070635", speed.getId());
        assertEquals("MovementSpeed", speed.getName());
        assertEquals(0.4f, speed.getAmount());
    }

    @Test
    void unmappedModifiersGetStableIds() {
        AttributeModifierData armor = translate("armor.feet", 0.1, ModifierOperation.ADD);
        AttributeModifierData custom = translate("plugin_boost", 0.1, ModifierOperation.ADD_MULTIPLIED_BASE);

        assertEquals("minecraft:armor.feet", armor.getName());
        assertEquals(AttributeOperation.ADDITION, armor.getOperation());
        assertEquals(AttributeOperation.MULTIPLY_BASE, custom.getOperation());
        assertNotEquals(armor.getId(), custom.getId());
        assertEquals(armor.getId(), translate("armor.feet", 0.2, ModifierOperation.ADD).getId());
    }

    @Test
    void attributeSendsBaseValueAsDefault() {
        Attribute attribute = new Attribute(AttributeType.Builtin.MOVEMENT_SPEED, 0.1, List.of(
            new AttributeModifier(MinecraftKey.key("sprinting"), 0.3, ModifierOperation.ADD_MULTIPLIED_TOTAL),
            new AttributeModifier(MinecraftKey.key("effect.speed"), 0.4, ModifierOperation.ADD_MULTIPLIED_TOTAL)));

        AttributeData data = GeyserAttributeType.MOVEMENT_SPEED.getAttribute(attribute);

        assertEquals("minecraft:movement", data.getName());
        assertEquals(0.1f, data.getDefaultValue());
        assertEquals((float) (0.1 * 1.3 * 1.4), data.getValue());
        assertEquals(2, data.getModifiers().size());
    }
}
