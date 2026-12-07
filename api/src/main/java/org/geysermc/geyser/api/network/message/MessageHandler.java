/*
 * Copyright (c) 2025 GeyserMC. http://geysermc.org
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

import org.geysermc.geyser.api.network.MessageDirection;

/**
 * Represents a handler for processing messages.
 *
 * @param <T> the type of message to handle
 * @since 2.12.1
 */
@FunctionalInterface
public interface MessageHandler<T extends Message<? extends MessageBuffer>> {

    /**
     * Handles the given message in the specified direction.
     *
     * @param message the message to handle
     * @param direction the direction of the message
     * @return the state after handling the message
     */
    State handle(T message, MessageDirection direction);

    /**
     * A message handler that belongs to a specific side (clientbound or serverbound).
     *
     * @param <T> the type of message to handle
     */
    interface Sided<T extends Message<? extends MessageBuffer>> {

        /**
         * Handles the given message in the specified direction.
         *
         * @param message the message to handle
         * @return the state after handling the message
         */
        State handle(T message);
    }

    /**
     * Represents the state after handling a message.
     */
    enum State {
        /**
         * The message was handled: later handlers don't see it, and the packet is
         * cancelled, so neither Geyser nor the other side receives it.
         */
        HANDLED,
        /**
         * The message was not handled and is passed on unchanged.
         */
        UNHANDLED,
        /**
         * The message was modified and is passed on. For packet objects the change
         * is already in place; for messages of a raw packet channel the message is
         * encoded again and replaces the original packet.
         */
        MODIFIED
    }
}
