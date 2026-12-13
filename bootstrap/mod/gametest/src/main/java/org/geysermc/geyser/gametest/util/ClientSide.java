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

package org.geysermc.geyser.gametest.util;

import net.minecraft.server.level.ServerLevel;

import java.util.function.Supplier;

/**
 * Runs code on the server's level as a Java client would run it: every Level#isClientSide check returns true, and so
 * do the ServerLevel checks in the classes ClientSideMixinPlugin rewrites. A check for a ServerPlayer fails anyway, as
 * the tests' players aren't server players.
 */
public final class ClientSide {
    private static final ThreadLocal<Boolean> ACTIVE = ThreadLocal.withInitial(() -> false);

    private ClientSide() {}

    public static boolean isActive() {
        return ACTIVE.get();
    }

    /**
     * Replaces "instanceof ServerLevel" in the classes ClientSideMixinPlugin rewrites: no level is a server's on a client.
     */
    public static boolean isServerLevel(Object level) {
        return !isActive() && level instanceof ServerLevel;
    }

    public static <T> T run(Supplier<T> action) {
        ACTIVE.set(true);
        try {
            return action.get();
        } finally {
            ACTIVE.set(false);
        }
    }
}
