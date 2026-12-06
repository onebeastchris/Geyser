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

package org.geysermc.geyser.flag;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FlagTest {
    private static final Flag<Boolean> BOOL = Flag.builder("test.some-switch", Flag.Parser.BOOLEAN)
        .defaultValue(true)
        .legacy("Geyser.SomeSwitch")
        .deprecated("Geyser.OldSwitch")
        .build();
    private static final Flag<Integer> COUNT = Flag.builder("test.count", Flag.Parser.intAtLeast(1)).build();

    private final List<String> warnings = new ArrayList<>();

    private <T> Flag.Resolution<T> resolve(Flag<T> flag, Map<String, String> env, Map<String, String> properties) {
        return flag.resolve(env::get, properties::get, warnings::add);
    }

    @Test
    void testKeys() {
        assertEquals("GEYSER_FLAG_TEST_SOME_SWITCH", BOOL.envKey());
        assertEquals("geyser.flag.test.some-switch", BOOL.propertyKey());
    }

    @Test
    void testDefault() {
        Flag.Resolution<Boolean> resolution = resolve(BOOL, Map.of(), Map.of());
        assertEquals(true, resolution.value());
        assertEquals(Flag.Source.DEFAULT, resolution.source());
        assertNull(resolve(COUNT, Map.of(), Map.of()).value());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void testPrecedence() {
        Map<String, String> allProperties = Map.of("geyser.flag.test.some-switch", "false", "Geyser.SomeSwitch", "true");

        Flag.Resolution<Boolean> fromEnv = resolve(BOOL, Map.of("GEYSER_FLAG_TEST_SOME_SWITCH", "FALSE"),
            Map.of("geyser.flag.test.some-switch", "true"));
        assertEquals(false, fromEnv.value());
        assertEquals(Flag.Source.ENVIRONMENT, fromEnv.source());
        assertEquals("GEYSER_FLAG_TEST_SOME_SWITCH", fromEnv.sourceKey());

        Flag.Resolution<Boolean> fromProperty = resolve(BOOL, Map.of(), allProperties);
        assertEquals(false, fromProperty.value());
        assertEquals(Flag.Source.SYSTEM_PROPERTY, fromProperty.source());

        Flag.Resolution<Boolean> fromLegacy = resolve(BOOL, Map.of(), Map.of("Geyser.SomeSwitch", "false"));
        assertEquals(false, fromLegacy.value());
        assertEquals(Flag.Source.LEGACY_SYSTEM_PROPERTY, fromLegacy.source());
        assertEquals("Geyser.SomeSwitch", fromLegacy.sourceKey());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void testDeprecatedKeyWarns() {
        Flag.Resolution<Boolean> resolution = resolve(BOOL, Map.of(), Map.of("Geyser.OldSwitch", "false"));
        assertEquals(false, resolution.value());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("-DGeyser.OldSwitch is deprecated"), warnings.get(0));
        assertTrue(warnings.get(0).contains("geyser.flag.test.some-switch"), warnings.get(0));
    }

    @Test
    void testInvalidValueIsSkipped() {
        // An invalid value is reported, and the next valid one wins
        Flag.Resolution<Boolean> resolution = resolve(BOOL, Map.of("GEYSER_FLAG_TEST_SOME_SWITCH", "flase"),
            Map.of("Geyser.SomeSwitch", "false"));
        assertEquals(false, resolution.value());
        assertEquals(Flag.Source.LEGACY_SYSTEM_PROPERTY, resolution.source());
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains("GEYSER_FLAG_TEST_SOME_SWITCH"), warnings.get(0));

        // With no valid value anywhere, the default applies
        Flag.Resolution<Boolean> allInvalid = resolve(BOOL, Map.of("GEYSER_FLAG_TEST_SOME_SWITCH", "yes"),
            Map.of("geyser.flag.test.some-switch", "no"));
        assertEquals(true, allInvalid.value());
        assertEquals(Flag.Source.DEFAULT, allInvalid.source());
        assertEquals(3, warnings.size());

        assertNull(resolve(COUNT, Map.of(), Map.of("geyser.flag.test.count", "0")).value());
        assertNull(resolve(COUNT, Map.of(), Map.of("geyser.flag.test.count", "lots")).value());
        assertEquals(5, warnings.size());
        assertEquals(5, resolve(COUNT, Map.of(), Map.of("geyser.flag.test.count", " 5 ")).value());
    }

    @Test
    void testOrElse() {
        // orElse depends on the cached resolution, which reads the real environment; this flag is never set there
        Flag<Boolean> unset = Flag.builder("test.never-set-" + System.nanoTime(), Flag.Parser.BOOLEAN).build();
        assertEquals(true, unset.orElse(true));
        assertEquals(false, unset.orElse(false));
    }

    @Test
    void testRegisteredKeysAreUnique() {
        Set<String> keys = new HashSet<>();
        Set<String> envKeys = new HashSet<>();
        Set<String> legacyKeys = new HashSet<>();
        for (Flag<?> flag : GeyserFlags.all()) {
            assertTrue(keys.add(flag.key()), "Duplicate flag " + flag.key());
            assertTrue(envKeys.add(flag.envKey()), "Duplicate environment variable " + flag.envKey());
            assertFalse(flag.description().isEmpty(), "No description for " + flag.key());
            for (String legacy : flag.legacyKeys()) {
                assertTrue(legacyKeys.add(legacy), "Legacy property used twice: " + legacy);
            }
        }
    }
}
