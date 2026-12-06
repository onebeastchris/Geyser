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

package org.geysermc.geyser.flag;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.GeyserLogger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Every {@link Flag} Geyser reads. See {@link Flag} for how they are set.
 */
public final class GeyserFlags {
    private static final List<Flag<?>> ALL = new ArrayList<>();
    /** Warnings raised before Geyser's logger existed. */
    private static final Queue<String> PENDING_WARNINGS = new ConcurrentLinkedQueue<>();

    // Logging

    public static final Flag<Boolean> HIDE_PROXY_PROTOCOL_WARNINGS = register(bool("logging.hide-proxy-protocol-warnings", false)
        .description("Hide the startup warnings about HAProxy and WebRTC proxy protocol options")
        .legacy("Geyser.HideProxyProtocolWarnings"));
    public static final Flag<Boolean> CHUNK_HEIGHT_WARNINGS = register(bool("logging.chunk-height-warnings", true)
        .description("Warn when chunks go beyond the heights the Bedrock dimension supports")
        .legacy("Geyser.ShowChunkHeightWarningLogs"));
    public static final Flag<Boolean> SCOREBOARD_LOGS = register(bool("logging.scoreboard", true)
        .description("Log scoreboard warnings, such as updates for objectives or teams that do not exist")
        .legacy("Geyser.ShowScoreboardLogs"));
    public static final Flag<Boolean> PLAYER_LIST_LOGS = register(bool("logging.player-list", true)
        .description("Log when a player entity is spawned without a player list entry")
        .legacy("Geyser.ShowPlayerListLogs"));
    public static final Flag<Boolean> RESOURCE_PACK_LENGTH_WARNING = register(bool("logging.resource-pack-length-warning", true)
        .description("Warn about resource pack file paths too long for Bedrock")
        .legacy("Geyser.ShowResourcePackLengthWarning"));
    public static final Flag<Boolean> SECURE_CHAT_INFORMATION = register(bool("logging.secure-chat-information", true)
        .description("Tell players why their chat message was refused when the server enforces secure chat")
        .legacy("Geyser.PrintSecureChatInformation"));

    // Debugging, only in effect with debug mode on

    public static final Flag<Boolean> DEBUG_PINGS = register(bool("debug.pings", true)
        .description("Log Bedrock pings while debug mode is on")
        .legacy("Geyser.PrintPingsInDebugMode"));
    public static final Flag<Boolean> DEBUG_ENTITY_SPAWNS = register(bool("debug.entity-spawns", false)
        .description("Log every entity spawned while debug mode is on")
        .legacy("Geyser.PrintEntitySpawnDebug"));
    public static final Flag<Boolean> ALLOW_MALFORMED_PALETTES = register(bool("debug.allow-malformed-palettes", false)
        .description("Replace blocks missing from the Bedrock palette with update blocks instead of failing")
        .legacy("Geyser.Debug.AllowMalformedPalettes"));

    // Gameplay

    public static final Flag<Boolean> NO_PLAYER_LIST_PS = register(bool("gameplay.no-player-list-ps", false)
        .description("Leave other players out of the player list for PlayStation 4 players")
        .legacy("Geyser.NoPlayerListPS"));
    /** Defaults to the {@code add-team-suggestions} config option. */
    public static final Flag<Boolean> ADD_TEAM_SUGGESTIONS = register(bool("gameplay.team-suggestions", null)
        .description("Add team names to command suggestions; overrides the config option")
        .legacy("Geyser.AddTeamSuggestions"));

    // Network

    /** Defaults to Netty's own event loop thread count. */
    public static final Flag<Integer> BEDROCK_NETWORK_THREADS = register(Flag.builder("network.bedrock-threads", Flag.Parser.intAtLeast(1))
        .description("Threads handling Bedrock connections")
        .legacy("Geyser.BedrockNetworkThreads"));
    public static final Flag<Integer> LISTEN_COUNT = register(Flag.builder("network.listen-count", Flag.Parser.intAtLeast(1))
        .defaultValue(1)
        .description("Sockets bound to the Bedrock port, where SO_REUSEPORT is available")
        .legacy("Geyser.ListenCount"));
    /** Defaults to RakNet's own limit. */
    public static final Flag<Integer> RAKNET_PACKET_LIMIT = register(Flag.builder("network.raknet.packet-limit", Flag.Parser.intAtLeast(1))
        .description("RakNet packets accepted per connection per tick")
        .legacy("Geyser.RakPacketLimit"));
    /** Defaults to RakNet's own limit. */
    public static final Flag<Integer> RAKNET_GLOBAL_PACKET_LIMIT = register(Flag.builder("network.raknet.global-packet-limit", Flag.Parser.intAtLeast(1))
        .description("RakNet packets accepted across all connections per tick")
        .legacy("Geyser.RakGlobalPacketLimit"));
    public static final Flag<Boolean> RAKNET_SEND_COOKIE = register(bool("network.raknet.send-cookie", true)
        .description("Send a RakNet cookie to protect against spoofed connection requests")
        .legacy("Geyser.RakSendCookie"));
    /** Defaults to the {@code use-waterdogpe-forwarding} config option. */
    public static final Flag<Boolean> RAKNET_RATE_LIMITING_DISABLED = register(bool("network.raknet.rate-limiting-disabled", null)
        .description("Turn off RakNet's packet and connection rate limits")
        .legacy("Geyser.RakRateLimitingDisabled"));
    public static final Flag<Integer> MAX_CONNECTIONS_PER_ADDRESS = register(Flag.builder("network.raknet.max-connections-per-address", Flag.Parser.intAtLeast(1))
        .defaultValue(10)
        .description("Connection attempts allowed per address before it is throttled")
        .legacy("Geyser.MaxConnectionsPerAddress"));
    public static final Flag<Boolean> PARTNERED_SERVER_PACKETS = register(bool("network.partnered-server-packets", false)
        .description("Keep the packets only partnered servers use, such as purchase receipts and entitlements")
        .legacy("Geyser.PartneredServerPackets")
        .deprecated("Geyser.ReceiptPackets"));
    public static final Flag<Boolean> VALIDATE_DECOMPRESSION = register(bool("network.validate-decompression", false)
        .description("Validate decompressed packets from the Java server")
        .legacy("Geyser.ValidateDecompression"));
    public static final Flag<Integer> MICROSOFT_LOGIN_THREADS = register(Flag.builder("auth.microsoft-login-threads", Flag.Parser.intAtLeast(1))
        .defaultValue(16)
        .description("Microsoft login flows run at once")
        .legacy("Geyser.MicrosoftLoginThreads"));

    // Platforms

    public static final Flag<Boolean> SPIGOT_DIRECT_ADAPTERS = register(bool("spigot.direct-adapters", true)
        .description("On Spigot and Paper, use the NMS or Paper world adapters")
        .legacy("Geyser.UseDirectAdapters"));

    private GeyserFlags() {
    }

    /**
     * @return every flag, in the order declared
     */
    public static List<Flag<?>> all() {
        return Collections.unmodifiableList(ALL);
    }

    /**
     * Logs the warnings raised while resolving flags before Geyser's logger existed.
     */
    public static void flushWarnings(GeyserLogger logger) {
        String warning;
        while ((warning = PENDING_WARNINGS.poll()) != null) {
            logger.warning(warning);
        }
    }

    static void warn(String message) {
        GeyserImpl geyser = GeyserImpl.getInstance();
        if (geyser == null) {
            PENDING_WARNINGS.add(message);
        } else {
            geyser.getLogger().warning(message);
        }
    }

    private static Flag.Builder<Boolean> bool(String key, @Nullable Boolean defaultValue) {
        return Flag.builder(key, Flag.Parser.BOOLEAN).defaultValue(defaultValue);
    }

    private static <T> Flag<T> register(Flag.Builder<T> builder) {
        Flag<T> flag = builder.build();
        ALL.add(flag);
        return flag;
    }
}
