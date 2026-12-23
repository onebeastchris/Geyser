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

import lombok.RequiredArgsConstructor;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageHandler;

import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Takes a packet or plugin message through its handlers, one after the other.
 */
@RequiredArgsConstructor
final class HandlerRun {
    private final Pipelines pipelines;
    /**
     * Whether the connection has closed, which any handler can do. Later ones don't run then.
     */
    private final BooleanSupplier closed;
    private final GeyserLogger logger;

    /**
     * @param sender the extension that sent it, whose handlers and all before them are skipped, or null if it wasn't an
     *               extension
     * @return the content that the handlers have left, or null if one of them stopped it
     */
    <C> @Nullable C run(InTransit<C> inTransit, @Nullable String sender) {
        List<ChannelRegistration<?>> handlers = inTransit.handlers(pipelines);
        int position = sender == null ? 0 : positionAfter(sender, handlers);
        while (position < handlers.size() && !closed.getAsBoolean()) {
            ChannelRegistration<?> handler = handlers.get(position);
            InTransit<C> next = call(handler, inTransit);
            if (next == null) {
                return null;
            }
            if (next != inTransit) {
                // A new packet can match other channels than the previous one
                inTransit = next;
                handlers = inTransit.handlers(pipelines);
                position = handlers.indexOf(handler);
            }
            position++;
        }
        return inTransit.content();
    }

    private static int positionAfter(String sender, List<ChannelRegistration<?>> handlers) {
        int position = handlers.size();
        while (position > 0 && !handlers.get(position - 1).owner().equals(sender)) {
            position--;
        }
        return position;
    }

    /**
     * @return what to go on with, or null if the handler stopped it
     */
    private <C> @Nullable InTransit<C> call(ChannelRegistration<?> handler, InTransit<C> inTransit) {
        if (handler.readsBytes()) {
            inTransit.bytes(); // Not in the try, as it isn't the handler's fault if Geyser can't encode a packet
        }

        try {
            Message<?> message = inTransit.messageFor(handler);
            MessageHandler.State state = handler.handle(message, inTransit.direction());
            if (state == null || state == MessageHandler.State.UNHANDLED) {
                return inTransit;
            } else if (state == MessageHandler.State.HANDLED) {
                return null;
            } else if (state == MessageHandler.State.MODIFIED) {
                return inTransit.modified(handler, message);
            } else {
                return inTransit.replaced(handler, state.replacement());
            }
        } catch (Throwable failure) {
            handler.logFailure(logger, inTransit.direction(), failure);
            return inTransit;
        }
    }
}
