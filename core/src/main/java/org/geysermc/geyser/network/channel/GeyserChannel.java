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

package org.geysermc.geyser.network.channel;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.network.NetworkChannel;

/**
 * What Geyser needs to know about any channel. Two channels are equal if their handlers share a pipeline, no matter
 * which extension made them or which message type they use.
 */
public sealed interface GeyserChannel extends NetworkChannel permits PluginChannel, TypedPacketChannel, GeyserRawPacketChannel {

    /**
     * The ID of the extension that the channel was created for, or null if it is the channel of a plugin or mod.
     */
    @Nullable String extensionId();

    /**
     * The class of the messages that handlers on this channel get. For {@link TypedPacketChannel}s, the packet class.
     */
    Class<?> messageType();

    /**
     * Whether packets of this type go through this channel. They can go through several ones, but never through the ones
     * for plugin messages.
     */
    default boolean matches(PacketType type) {
        return false;
    }

    /**
     * The codec for messages on this channel if the extension doesn't bring its own.
     */
    default ByteBufCodec defaultCodec() {
        return ByteBufCodec.BIG_ENDIAN;
    }
}
