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
import org.geysermc.geyser.api.network.MessageDirection;
import org.geysermc.geyser.api.network.message.Message;
import org.geysermc.geyser.api.network.message.MessageHandler;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

@RequiredArgsConstructor
public final class HandlerRun {
    // Handlers aren't called again for what they cause while they run, or two extensions could answer each other forever
    private static final ThreadLocal<Call> CURRENT_CALL = new ThreadLocal<>();

    private final Registrations registrations;
    private final BooleanSupplier closed;
    private final GeyserLogger logger;

    <C> @Nullable C run(InTransit<C> inTransit, @Nullable String sender) {
        List<ChannelRegistration<?>> handlers = inTransit.handlers(registrations);
        int next = sender == null ? 0 : indexAfter(sender, handlers);
        while (next < handlers.size() && !closed.getAsBoolean()) {
            InTransit<C> result = call(handlers.get(next++), inTransit);
            if (result == null) {
                return null;
            }
            if (result != inTransit) {
                // The new packet can have other handlers
                inTransit = result;
                List<ChannelRegistration<?>> passed = handlers.subList(0, next);
                Stream<ChannelRegistration<?>> remaining = inTransit.handlers(registrations).stream()
                    .filter(handler -> !passed.contains(handler) && !handler.owner().equals(sender));
                handlers = Stream.concat(passed.stream(), remaining).toList();
            }
        }
        return inTransit.content();
    }

    /**
     * Senders don't see their own packets, so everything up to their last handler is skipped.
     */
    private static int indexAfter(String sender, List<ChannelRegistration<?>> handlers) {
        int index = handlers.size();
        while (index > 0 && !handlers.get(index - 1).owner().equals(sender)) {
            index--;
        }
        return index;
    }

    private <C> @Nullable InTransit<C> call(ChannelRegistration<?> handler, InTransit<C> inTransit) {
        Call outer = CURRENT_CALL.get();
        Call call = new Call(handler, inTransit.direction(), inTransit.type(), outer);
        if (call.isRepeated()) {
            return inTransit;
        }

        CURRENT_CALL.set(call);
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
        } finally {
            CURRENT_CALL.set(outer);
        }
    }

    /**
     * Has to wrap whatever sends a packet on another thread, so that it still counts as sent by the current handler.
     */
    public static Runnable withinCurrentCall(Runnable task) {
        Call call = CURRENT_CALL.get();
        if (call == null) {
            return task;
        }
        return () -> {
            Call outer = CURRENT_CALL.get();
            CURRENT_CALL.set(call);
            try {
                task.run();
            } finally {
                CURRENT_CALL.set(outer);
            }
        };
    }

    /**
     * @param outer the call that led to this one
     */
    private record Call(ChannelRegistration<?> handler, MessageDirection direction, Object type, @Nullable Call outer) {
        boolean isRepeated() {
            for (Call call = outer; call != null; call = call.outer) {
                if (call.handler == handler && call.direction == direction && call.type.equals(type)) {
                    return true;
                }
            }
            return false;
        }
    }
}
