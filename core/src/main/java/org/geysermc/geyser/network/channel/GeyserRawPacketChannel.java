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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.ProtocolState;
import org.geysermc.geyser.api.network.RawPacketChannel;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.impl.IdentifierImpl;

import java.util.Locale;

/**
 * A channel for the bytes of packets with an ID.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@RequiredArgsConstructor
public final class GeyserRawPacketChannel implements RawPacketChannel, GeyserChannel {
    private final String extensionId;
    /**
     * The protocol state the ID belongs to, or null for Bedrock, where IDs are always the same.
     */
    @EqualsAndHashCode.Include
    private final @Nullable ProtocolState state;
    @EqualsAndHashCode.Include
    private final int packetId;
    private final Class<?> messageType;

    public static GeyserRawPacketChannel bedrock(Extension extension, int packetId, Class<?> messageType) {
        return new GeyserRawPacketChannel(extension.description().id(), null, packetId, messageType);
    }

    public static GeyserRawPacketChannel java(Extension extension, ProtocolState state, int packetId, Class<?> messageType) {
        return new GeyserRawPacketChannel(extension.description().id(), state, packetId, messageType);
    }

    @Override
    public boolean isPacket() {
        return true;
    }

    @Override
    public boolean isJava() {
        return state != null;
    }

    @Override
    public boolean matches(PacketType type) {
        return state == type.state() && packetId == type.id();
    }

    @Override
    public ByteBufCodec defaultCodec() {
        return isJava() ? ByteBufCodec.BIG_ENDIAN : ByteBufCodec.LITTLE_ENDIAN;
    }

    @Override
    public Identifier identifier() {
        String prefix = state == null ? "bedrock/" : "java/" + state.name().toLowerCase(Locale.ROOT) + "/";
        return IdentifierImpl.of(extensionId, prefix + packetId);
    }

    @Override
    public String toString() {
        return identifier().toString();
    }
}
