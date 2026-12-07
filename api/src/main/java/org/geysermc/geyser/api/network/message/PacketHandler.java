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

package org.geysermc.geyser.api.network.message;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.api.network.MessageDirection;

/**
 * Handles the packets of a {@link org.geysermc.geyser.api.network.PacketChannel}.
 * <p>
 * A handler returns the packet to continue with:
 * <ul>
 *     <li>the packet it was given, changed or not, to pass it on;</li>
 *     <li>another packet to replace it, which later handlers and Geyser receive instead;</li>
 *     <li>{@code null} to cancel it: later handlers don't see it, and neither Geyser nor the other side receives it.</li>
 * </ul>
 * Returning a replacement works whether or not the packet class can be changed in place.
 *
 * @param <P> the packet type
 * @since 2.12.1
 */
@FunctionalInterface
public interface PacketHandler<P> {

    /**
     * Handles a packet sent in either direction.
     *
     * @param packet the packet to handle
     * @param direction the direction of the packet
     * @return the packet to continue with, or null to cancel it
     */
    @Nullable P handle(P packet, MessageDirection direction);

    /**
     * A packet handler for one direction (clientbound or serverbound).
     *
     * @param <P> the packet type
     */
    @FunctionalInterface
    interface Sided<P> {

        /**
         * Handles a packet.
         *
         * @param packet the packet to handle
         * @return the packet to continue with, or null to cancel it
         */
        @Nullable P handle(P packet);
    }
}
