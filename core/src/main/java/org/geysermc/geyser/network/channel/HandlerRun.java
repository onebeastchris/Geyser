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
import java.util.stream.Stream;

/**
 * Takes a packet or plugin message through its handlers, one after the other.
 */
@RequiredArgsConstructor
final class HandlerRun {
    private final Registrations registrations;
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
        List<ChannelRegistration<?>> handlers = inTransit.handlers(registrations);
        int position = sender == null ? 0 : positionAfter(sender, handlers);
        while (position < handlers.size() && !closed.getAsBoolean()) {
            ChannelRegistration<?> handler = handlers.get(position);
            InTransit<C> next = call(handler, inTransit);
            if (next == null) {
                return null;
            }
            if (next != inTransit) {
                inTransit = next;
                handlers = goOnWith(inTransit.handlers(registrations), handlers.subList(0, position + 1));
            }
            position++;
        }
        return inTransit.content();
    }

    /**
     * A new packet can match other channels than the previous one, which can also change the order of the handlers.
     *
     * @param handlers the ones for the new packet
     * @param passed the ones before, up to the one that gave the new packet. None of them runs again
     * @return those that have passed, followed by those that come next
     */
    private static List<ChannelRegistration<?>> goOnWith(List<ChannelRegistration<?>> handlers, List<ChannelRegistration<?>> passed) {
        Stream<ChannelRegistration<?>> next = handlers.stream().skip(handlers.indexOf(passed.getLast()) + 1).filter(handler -> !passed.contains(handler));
        return Stream.concat(passed.stream(), next).toList();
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
