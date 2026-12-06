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

import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserLogger;
import org.geysermc.geyser.network.bedrock.nethernet.NetherNetServer;
import org.spongepowered.configurate.CommentedConfigurationNode;
import org.spongepowered.configurate.NodePath;
import org.spongepowered.configurate.interfaces.meta.range.NumericRange;
import org.spongepowered.configurate.serialize.SerializationException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Sets config options from outside the config file, without writing them to it. For each option, the first valid
 * value of these wins:
 * <ol>
 *     <li>the environment variable named after its path, e.g. {@code bedrock.port} -> {@code GEYSER_BEDROCK_PORT}</li>
 *     <li>the system property named after its path, e.g. {@code -Dgeyser.config.bedrock.port}</li>
 *     <li>the system properties it was set with before it was an option, see {@link LegacyProperty}</li>
 * </ol>
 * List values are comma-separated. A value that does not fit the option, such as {@code yes} for a boolean, is
 * reported and skipped.
 */
public final class ConfigOverrides {
    private static final String ENV_PREFIX = "GEYSER";
    private static final String PROPERTY_PREFIX = "geyser.config.";
    private static final String CONFIG_VERSION_KEY = "GEYSER_CONFIG_VERSION";
    /** Environment variables Geyser reads directly rather than as config overrides. */
    private static final Set<String> NON_CONFIG_KEYS = Set.of(NetherNetServer.ADDITIONAL_HEADERS_ENV);
    /** Prefix of environment variables read as {@link org.geysermc.geyser.flag.Flag}s. */
    private static final String FLAG_PREFIX = "GEYSER_FLAG_";

    /** The overrides of the config last loaded by Geyser, by option path. */
    private static volatile Map<String, Applied> current = Map.of();

    private ConfigOverrides() {
    }

    /**
     * @return what set each overridden option of the config Geyser last loaded, keyed by its path, e.g. {@code bedrock.port}
     */
    public static Map<String, Applied> current() {
        return current;
    }

    static void current(Map<String, Applied> applied) {
        current = Collections.unmodifiableMap(applied);
    }

    /**
     * Applies environment variables alone, as before system properties were supported.
     *
     * @return whether any value was overridden
     */
    static boolean apply(CommentedConfigurationNode root, Set<NodePath> platformExcluded,
                         Map<String, String> env, @Nullable GeyserLogger logger) throws SerializationException {
        return !apply(root, platformExcluded, env, Map.of(), Annotations.NONE, logger).isEmpty();
    }

    /**
     * @param platformExcluded paths removed from the config because they do not apply to this platform
     * @param annotations what the options' annotations say about the values they take
     * @return what set each overridden option, keyed by its path
     */
    static Map<String, Applied> apply(CommentedConfigurationNode root, Set<NodePath> platformExcluded,
                                      Map<String, String> env, Map<String, String> properties,
                                      Annotations annotations, @Nullable GeyserLogger logger) throws SerializationException {
        Map<String, String> remainingEnv = new Object2ObjectOpenHashMap<>();
        env.forEach((key, value) -> {
            if (key.startsWith(ENV_PREFIX + "_") && !key.startsWith(FLAG_PREFIX) && !NON_CONFIG_KEYS.contains(key)) {
                remainingEnv.put(key, value);
            }
        });
        Map<String, String> remainingProperties = new Object2ObjectOpenHashMap<>();
        properties.forEach((key, value) -> {
            if (key.startsWith(PROPERTY_PREFIX)) {
                remainingProperties.put(key, value);
            }
        });

        // The config version is only read by migrations, which have already run at this point
        if (remainingEnv.remove(CONFIG_VERSION_KEY) != null && logger != null) {
            logger.warning("The config version cannot be set via environment variables; ignoring " + CONFIG_VERSION_KEY);
        }
        if (remainingProperties.remove(propertyKey(NodePath.path("config-version"))) != null && logger != null) {
            logger.warning("The config version cannot be set via system properties; ignoring -D" + propertyKey(NodePath.path("config-version")));
        }

        Map<String, Applied> applied = new Object2ObjectLinkedOpenHashMap<>();
        if (!remainingEnv.isEmpty() || !remainingProperties.isEmpty() || !annotations.legacy().isEmpty()) {
            visit(root, new Sources(remainingEnv, remainingProperties, properties, annotations), applied, logger);
        }

        // Options that exist, just not on this platform
        for (NodePath path : platformExcluded) {
            String excludedEnv = envKey(path);
            remainingEnv.keySet().removeIf(key -> key.equals(excludedEnv) || key.startsWith(excludedEnv + "_"));
            String excludedProperty = propertyKey(path);
            remainingProperties.keySet().removeIf(key -> key.equals(excludedProperty) || key.startsWith(excludedProperty + "."));
        }

        if (logger != null) {
            for (String key : remainingEnv.keySet()) {
                logger.warning("Environment variable " + key + " does not match any config option");
            }
            for (String key : remainingProperties.keySet()) {
                logger.warning("System property -D" + key + " does not match any config option");
            }
        }
        return applied;
    }

    /**
     * @param legacy the {@link LegacyProperty} of each option that has one
     * @param ranges the {@link NumericRange} of each option that has one
     */
    record Annotations(Map<NodePath, LegacyProperty> legacy, Map<NodePath, NumericRange> ranges) {
        static final Annotations NONE = new Annotations(Map.of(), Map.of());
    }

    private record Sources(Map<String, String> env, Map<String, String> properties, Map<String, String> allProperties,
                           Annotations annotations) {
    }

    private static void visit(CommentedConfigurationNode node, Sources sources, Map<String, Applied> applied,
                              @Nullable GeyserLogger logger) throws SerializationException {
        if (node.isMap()) {
            for (CommentedConfigurationNode child : node.childrenMap().values()) {
                visit(child, sources, applied, logger);
            }
            return;
        }

        for (Candidate candidate : candidates(node.path(), sources, logger)) {
            String problem = validate(node, candidate.value(), sources.annotations().ranges().get(node.path()));
            if (problem != null) {
                if (logger != null) {
                    logger.warning("Ignoring invalid value \"" + candidate.value() + "\" for config option " + pathString(node.path())
                        + " from " + candidate.describe() + " (" + problem + ")");
                }
                continue;
            }

            if (node.isList()) {
                node.setList(String.class, splitList(candidate.value()));
            } else {
                // Configurate's scalar serializers coerce strings, so type conversion happens on deserialization
                node.raw(candidate.value());
            }
            applied.put(pathString(node.path()), new Applied(candidate.source(), candidate.key()));
            if (logger != null) {
                logger.info("Config option " + node.path() + " set from " + candidate.describe());
            }
            return;
        }
    }

    /**
     * @return the values set for this option, highest priority first
     */
    private static List<Candidate> candidates(NodePath path, Sources sources, @Nullable GeyserLogger logger) {
        List<Candidate> candidates = new ArrayList<>(1);

        String envKey = envKey(path);
        String envValue = sources.env().remove(envKey);
        if (envValue != null) {
            candidates.add(new Candidate(Source.ENVIRONMENT, envKey, envValue));
        }

        String propertyKey = propertyKey(path);
        String propertyValue = sources.properties().remove(propertyKey);
        if (propertyValue != null) {
            candidates.add(new Candidate(Source.SYSTEM_PROPERTY, propertyKey, propertyValue));
        }

        LegacyProperty legacy = sources.annotations().legacy().get(path);
        if (legacy != null) {
            List<String> names = new ArrayList<>(Arrays.asList(legacy.value()));
            List<String> deprecated = Arrays.asList(legacy.deprecated());
            names.addAll(deprecated);
            for (String name : names) {
                String raw = sources.allProperties().get(name);
                if (raw == null) {
                    continue;
                }
                if (deprecated.contains(name) && logger != null) {
                    logger.warning("-D" + name + " is deprecated; use -D" + propertyKey + " or " + envKey + " instead.");
                }
                candidates.add(new Candidate(Source.LEGACY_PROPERTY, name, raw));
            }
        }
        return candidates;
    }

    /**
     * Catches values that cannot fit the option's current value's type, so that one bad value does not stop the whole
     * config from loading. Other problems, such as a value out of range, are still reported when the config is read.
     *
     * @return why the value is invalid, or null if it may be valid
     */
    private static @Nullable String validate(CommentedConfigurationNode node, String value, @Nullable NumericRange range) {
        if (node.isList()) {
            return null;
        }
        Object current = node.raw();
        String trimmed = value.trim();
        if (current instanceof Boolean) {
            return trimmed.equalsIgnoreCase("true") || trimmed.equalsIgnoreCase("false") ? null : "expected true or false";
        }
        if (current instanceof Integer || current instanceof Long) {
            long parsed;
            try {
                parsed = Long.parseLong(trimmed);
            } catch (NumberFormatException e) {
                return "expected a whole number";
            }
            if (range != null && (parsed < range.from() || parsed > range.to())) {
                return "must be between " + range.from() + " and " + range.to();
            }
            if (current instanceof Integer && (parsed < Integer.MIN_VALUE || parsed > Integer.MAX_VALUE)) {
                return "too large";
            }
            return null;
        }
        if (current instanceof Number) {
            try {
                Double.parseDouble(trimmed);
                return null;
            } catch (NumberFormatException e) {
                return "expected a number";
            }
        }
        return null;
    }

    private static List<String> splitList(String value) {
        return Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(entry -> !entry.isEmpty())
            .toList();
    }

    static String envKey(NodePath path) {
        StringJoiner joiner = new StringJoiner("_");
        joiner.add(ENV_PREFIX);
        for (Object part : path) {
            joiner.add(part.toString().replace('-', '_').toUpperCase(Locale.ROOT));
        }
        return joiner.toString();
    }

    static String propertyKey(NodePath path) {
        return PROPERTY_PREFIX + pathString(path);
    }

    static String pathString(NodePath path) {
        StringJoiner joiner = new StringJoiner(".");
        for (Object part : path) {
            joiner.add(part.toString());
        }
        return joiner.toString();
    }

    public enum Source {
        ENVIRONMENT,
        SYSTEM_PROPERTY,
        LEGACY_PROPERTY,
        /** Set while Geyser runs, with {@code /geyser config}. */
        RUNTIME
    }

    /**
     * @param key the environment variable or system property it was set with, or who set it at runtime
     */
    public record Applied(Source source, String key) {
    }

    private record Candidate(Source source, String key, String value) {
        String describe() {
            return switch (source) {
                case ENVIRONMENT -> "environment variable " + key;
                case SYSTEM_PROPERTY, LEGACY_PROPERTY -> "system property -D" + key;
                case RUNTIME -> key;
            };
        }
    }
}
