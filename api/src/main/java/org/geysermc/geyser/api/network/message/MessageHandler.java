/*
 * Copyright (c) 2025-2026 GeyserMC. http://geysermc.org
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
import org.jetbrains.annotations.ApiStatus;

import java.util.Objects;

/**
 * Represents a handler for processing messages.
 * <p>
 * Handlers are called on the thread Geyser processes the message on:
 * <ul>
 *     <li>Clientbound Java packets and plugin messages: the session's own thread. A few
 *     packets, such as those of the login phase, keep-alive, disconnect and custom payload,
 *     are handled on the Java connection's network thread instead.</li>
 *     <li>Serverbound Java packets: the Java connection's network thread. Packets that
 *     MCProtocolLib sends on its own, such as those of the login phase, protocol state
 *     changes and keep-alive answers, don't pass handlers.</li>
 *     <li>Serverbound plugin messages: the Java connection's network thread as well.</li>
 *     <li>Serverbound Bedrock packets: the Bedrock connection's network thread.</li>
 *     <li>Clientbound Bedrock packets: the thread that sent the packet, which is usually
 *     the session's own thread, but may be any thread.</li>
 * </ul>
 * Serverbound handlers on a plugin channel only see messages sent with
 * {@link org.geysermc.geyser.api.network.Network#send}. A custom payload packet that is sent
 * as a packet only passes the handlers of that packet.
 * <p>
 * Handlers are not called once the connection has closed.
 * <p>
 * Handlers must not block, as they hold up the connection they are called on.
 * Work that may take a while should be moved off the calling thread, and work that
 * touches state shared across threads must be synchronised or moved to one thread.
 *
 * @param <T> the type of message to handle
 * @since 2.13.0
 */
@FunctionalInterface
@ApiStatus.Experimental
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
     * Represents the state after handling a message: stop it, let it continue, or continue with another one.
     * <p>
     * A handler that throws is logged against its extension and treated as {@link #UNHANDLED}.
     */
    final class State {
        /**
         * The message was handled and should not be processed further.
         * <p>
         * Do not cancel a Java packet that ends a protocol phase, such as login finished or
         * finish configuration, unless you send it again soon: nothing more is read until the
         * phase has changed.
         */
        public static final State HANDLED = new State("HANDLED", null);
        /**
         * The message was not handled and should be passed through for further processing.
         */
        public static final State UNHANDLED = new State("UNHANDLED", null);
        /**
         * Indicates that the message has been modified in place but should still be
         * passed through to the next handler or processing step.
         * <p>
         * Not supported on raw packet channels, whose messages are decoded copies: return
         * {@link #HANDLED} and send the changed message instead.
         */
        public static final State MODIFIED = new State("MODIFIED", null);

        private final String name;
        private final @Nullable Message<?> replacement;

        private State(String name, @Nullable Message<?> replacement) {
            this.name = name;
            this.replacement = replacement;
        }

        // Not public, as only packets can be replaced so far, see Message.PacketWrapped#replace
        static State replace(Message<?> message) {
            return new State("REPLACED", Objects.requireNonNull(message, "message"));
        }

        /**
         * Gets the message to continue with, if this state replaces the original,
         * see {@link Message.PacketWrapped#replace(Object)}.
         *
         * @return the replacement, or null if there is none
         */
        public @Nullable Message<?> replacement() {
            return this.replacement;
        }

        @Override
        public String toString() {
            return this.name;
        }
    }
}
