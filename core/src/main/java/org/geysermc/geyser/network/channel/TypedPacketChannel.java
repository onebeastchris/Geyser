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

import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.network.PacketChannel;
import org.geysermc.geyser.api.util.Identifier;
import org.geysermc.geyser.impl.IdentifierImpl;

import java.util.Locale;

/**
 * A channel for the packets of a class, and of its subclasses.
 */
@Getter
@Accessors(fluent = true)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@RequiredArgsConstructor
public final class TypedPacketChannel<P> implements PacketChannel<P>, GeyserChannel {
    private final String extensionId;
    @Getter(AccessLevel.NONE)
    @EqualsAndHashCode.Include
    private final boolean java;
    @EqualsAndHashCode.Include
    private final Class<P> messageType;

    public TypedPacketChannel(Extension extension, String edition, Class<P> packetClass) {
        this(extension.description().id(), edition.equals("java"), packetClass);
    }

    @Override
    public boolean isPacket() {
        return true;
    }

    @Override
    public boolean isJava() {
        return java;
    }

    @Override
    public boolean matches(PacketType type) {
        return java == type.isJava() && messageType.isAssignableFrom(type.packetClass());
    }

    @Override
    public Identifier identifier() {
        return IdentifierImpl.of(extensionId, (java ? "java/" : "bedrock/") + messageType.getSimpleName().toLowerCase(Locale.ROOT));
    }

    @Override
    public String toString() {
        return identifier().toString();
    }
}
