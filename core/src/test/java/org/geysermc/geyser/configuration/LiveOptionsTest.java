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

package org.geysermc.geyser.configuration;

import org.geysermc.geyser.api.util.PlatformType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LiveOptionsTest {
    @TempDir
    Path tempDirectory;

    @Test
    void testFindsLiveOptions() {
        List<String> paths = LiveOptions.all().stream().map(LiveOptions.Option::path).toList();
        assertEquals(List.of(
            "debug-mode",
            "gameplay.secure-chat-information",
            "logging.chunk-height-warnings",
            "logging.player-list-warnings",
            "logging.scoreboard-warnings"
        ), paths);
        assertNull(LiveOptions.find("bedrock.port"));
    }

    @Test
    void testGetAndSet() throws Exception {
        GeyserConfig config = new ConfigLoader(tempDirectory.resolve("live.yml").toFile(), PlatformType.STANDALONE)
            .load0(GeyserRemoteConfig.class);

        LiveOptions.Option debug = LiveOptions.find("debug-mode");
        assertNotNull(debug);
        assertEquals(false, debug.get(config));
        debug.set(config, true);
        assertTrue(config.debugMode());

        LiveOptions.Option scoreboard = LiveOptions.find("logging.scoreboard-warnings");
        assertNotNull(scoreboard);
        scoreboard.set(config, scoreboard.parse("FALSE"));
        assertFalse(config.logging().scoreboardWarnings());
        assertEquals(false, scoreboard.get(config));
    }

    @Test
    void testParse() {
        LiveOptions.Option option = LiveOptions.find("logging.player-list-warnings");
        assertNotNull(option);
        assertEquals(true, option.parse(" true "));
        assertThrows(IllegalArgumentException.class, () -> option.parse("yes"));
    }

    @Test
    void testParseDuration() {
        assertEquals(Duration.ofSeconds(30), LiveOptions.parseDuration("30s"));
        assertEquals(Duration.ofMinutes(15), LiveOptions.parseDuration("15M"));
        assertEquals(Duration.ofHours(2), LiveOptions.parseDuration("2h"));
        assertEquals(Duration.ofDays(1), LiveOptions.parseDuration("1d"));
        assertThrows(IllegalArgumentException.class, () -> LiveOptions.parseDuration("0m"));
        assertThrows(IllegalArgumentException.class, () -> LiveOptions.parseDuration("soon"));
        assertThrows(IllegalArgumentException.class, () -> LiveOptions.parseDuration("5w"));
    }
}
