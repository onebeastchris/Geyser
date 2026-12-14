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

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Thread-safe: sessions on different event loops use the same cache.
 */
// IntelliJ likes to pretend fastutil's maps never return null
@SuppressWarnings("ConstantValue")
public abstract class SessionSharedCache<K, V> {
    private final Object2ObjectOpenHashMap<K, Value<V>> values = new Object2ObjectOpenHashMap<>();
    // How often each session holds each key; a session can hold the same key more than once, e.g. identical chunk sections
    private final Object2ObjectOpenHashMap<UUID, Object2IntMap<K>> sessionHolders = new Object2ObjectOpenHashMap<>();

    SessionSharedCache() {}

    protected synchronized V getOrCompute(UUID session, K key, Supplier<V> computer) {
        Value<V> value = values.get(key);
        if (value == null) {
            value = new Value<>(computer.get());
            values.put(key, value);
        }
        trackKey(session, key);
        value.references++;
        return value.value;
    }

    protected synchronized Map<K, V> getForSession(UUID session, Map<K, V> base) {
        Object2IntMap<K> keys = sessionHolders.get(session);
        if (keys != null) {
            keys.keySet().forEach(key -> base.put(key, values.get(key).value));
        }
        return base;
    }

    protected synchronized void release(UUID session, K key) {
        Object2IntMap<K> keys = sessionHolders.get(session);
        if (keys == null || !keys.containsKey(key)) {
            return;
        }
        if (keys.mergeInt(key, -1, Integer::sum) == 0) {
            keys.removeInt(key);
        }
        releaseValue(key, 1);
    }

    public synchronized void releaseAll(UUID session) {
        Object2IntMap<K> keys = sessionHolders.remove(session);
        if (keys != null) {
            for (Object2IntMap.Entry<K> entry : keys.object2IntEntrySet()) {
                releaseValue(entry.getKey(), entry.getIntValue());
            }
        }
    }

    /**
     * The number of values held by any session.
     */
    public synchronized int size() {
        return values.size();
    }

    private void releaseValue(K key, int count) {
        Value<V> value = values.get(key);
        // once no session holds the value, remove it and let it be collected by GC
        if (value != null && (value.references -= count) <= 0) {
            values.remove(key);
        }
    }

    private void trackKey(UUID session, K key) {
        sessionHolders.computeIfAbsent(session, $ -> new Object2IntOpenHashMap<>()).mergeInt(key, 1, Integer::sum);
    }

    private static class Value<V> {
        private final V value;
        private int references;

        private Value(V value) {
            this.value = value;
        }
    }
}
