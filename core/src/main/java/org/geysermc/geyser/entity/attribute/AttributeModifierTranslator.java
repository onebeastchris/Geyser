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

import net.kyori.adventure.key.Key;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeModifierData;
import org.cloudburstmc.protocol.bedrock.data.attribute.AttributeOperation;
import org.geysermc.geyser.util.MinecraftKey;
import org.geysermc.mcprotocollib.protocol.data.game.entity.attribute.AttributeModifier;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

/**
 * Translates MCJE attribute modifiers to MCBE ones.
 * <p>
 * MCBE applies some modifiers itself, and finds them again by UUID, or by UUID, name, operation and operand:
 * `Mob::setSprinting` (sprinting), `MobEffect::applyModsAndBuffs` and `MobEffect::removeEffects` (effects),
 * `Mob::_processSoulSpeed` (soul speed) and `Mob::addSpeedModifier` (freezing).
 * A MCJE modifier with a MCBE counterpart therefore uses the MCBE UUID and name, so the client replaces it instead of adding a second one.
 * All other modifiers get a UUID derived from their MCJE id, which stays the same across updates.
 */
public final class AttributeModifierTranslator {
    /**
     * MCBE modifier operand: 0 = minimum, 1 = maximum, 2 = current value. MCJE modifiers always change the current value.
     */
    private static final int OPERAND_VALUE = 2;

    /**
     * MCJE modifier id -> MCBE UUID and name, from the MCBE modifier initializers (`SharedModifiers` and the others named above).
     */
    private static final Map<Key, BedrockModifier> BEDROCK_MODIFIERS = Map.of(
        MinecraftKey.key("sprinting"), new BedrockModifier("D208FC00-42AA-4AAD-9276-D5446530DE43", "Sprinting speed boost"),
        MinecraftKey.key("effect.speed"), new BedrockModifier("91AEAA56-376B-4498-935B-2F7F68070635", "MovementSpeed"),
        MinecraftKey.key("effect.slowness"), new BedrockModifier("7107DE5E-7CE8-4030-940E-514C1F160890", "MovementSlowdown"),
        MinecraftKey.key("effect.strength"), new BedrockModifier("648D7064-6A60-4F59-8ABE-C2C23A6DD7A9", "DamageBoost"),
        MinecraftKey.key("effect.weakness"), new BedrockModifier("22653B89-116E-49DC-9B6B-9971489B5BE5", "Weakness"),
        MinecraftKey.key("powder_snow"), new BedrockModifier("f1800c58-22ab-11eb-adc1-0242ac120002", "Freeze effect"),
        // MCBE reuses the sprinting name for soul speed
        MinecraftKey.key("enchantment.soul_speed"), new BedrockModifier("87f46a96-686f-4796-b035-22e16ee9e038", "Sprinting speed boost"),
        MinecraftKey.key("drinking"), new BedrockModifier("5CD17E52-A79A-43D3-A529-90FDE04B181E", "Drinking speed penalty"),
        MinecraftKey.key("random_spawn_bonus"), new BedrockModifier("C30FCD33-1E56-46A0-B46E-D73DDF6972FD", "RandomSpawnBonus")
    );

    private AttributeModifierTranslator() {
    }

    public static AttributeModifierData translate(AttributeModifier modifier) {
        AttributeOperation operation = switch (modifier.getOperation()) {
            case ADD -> AttributeOperation.ADDITION;
            case ADD_MULTIPLIED_BASE -> AttributeOperation.MULTIPLY_BASE;
            case ADD_MULTIPLIED_TOTAL -> AttributeOperation.MULTIPLY_TOTAL;
        };

        BedrockModifier bedrock = BEDROCK_MODIFIERS.get(modifier.getId());
        if (bedrock == null) {
            String name = modifier.getId().asString();
            bedrock = new BedrockModifier(UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)).toString(), name);
        }
        return new AttributeModifierData(bedrock.uuid(), bedrock.name(), (float) modifier.getAmount(), operation, OPERAND_VALUE, false);
    }

    private record BedrockModifier(String uuid, String name) {
    }
}
