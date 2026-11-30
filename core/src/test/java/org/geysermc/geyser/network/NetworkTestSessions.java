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
package org.geysermc.geyser.network;

import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.scoreboard.network.util.GeyserMockContext;
import org.geysermc.geyser.session.GeyserSession;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

final class NetworkTestSessions {

    private NetworkTestSessions() {
    }

    /**
     * A session that fails the test on any error the network logs. The network logs and skips handlers that throw,
     * so without this, failed assertions inside handlers would go unnoticed.
     */
    static GeyserSession failOnError(GeyserMockContext context) {
        return withErrorHandler(context, (message, error) -> {
            throw new AssertionError(message, error);
        });
    }

    /**
     * A session that collects the errors the network logs.
     */
    static GeyserSession recordingErrors(GeyserMockContext context, List<LoggedError> errors) {
        return withErrorHandler(context, (message, error) -> errors.add(new LoggedError(message, error)));
    }

    private static GeyserSession withErrorHandler(GeyserMockContext context, ErrorHandler handler) {
        GeyserSession session = context.mock(GeyserSession.class);
        GeyserImpl geyser = mock(GeyserImpl.class);
        GeyserLogger logger = mock(GeyserLogger.class);
        when(session.getGeyser()).thenReturn(geyser);
        when(geyser.getLogger()).thenReturn(logger);
        doAnswer(invocation -> {
            handler.error(invocation.getArgument(0), invocation.getArgument(1));
            return null;
        }).when(logger).error(anyString(), any(Throwable.class));
        return session;
    }

    record LoggedError(String message, Throwable error) {
    }

    @FunctionalInterface
    private interface ErrorHandler {
        void error(String message, Throwable error);
    }
}
