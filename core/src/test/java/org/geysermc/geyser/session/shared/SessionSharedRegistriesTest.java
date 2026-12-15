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

package org.geysermc.geyser.session.shared;

import org.geysermc.geyser.session.shared.SessionSharedRegistries.RegistryDataKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

public class SessionSharedRegistriesTest {

    @Test
    void tagsWithTheSameHashCodeAreDifferentKeys() {
        assertEquals("Aa".hashCode(), "BB".hashCode());
        assertNotEquals(new RegistryDataKey<>(null, "Aa"), new RegistryDataKey<>(null, "BB"));
        assertEquals(new RegistryDataKey<>(null, "Aa"), new RegistryDataKey<>(null, "Aa"));
    }

    @Test
    void entryWithoutDataIsAKey() {
        RegistryDataKey<Object> key = new RegistryDataKey<>(null, null);
        assertEquals(key.hashCode(), new RegistryDataKey<>(null, null).hashCode());
        assertEquals(key, new RegistryDataKey<>(null, null));
    }
}
