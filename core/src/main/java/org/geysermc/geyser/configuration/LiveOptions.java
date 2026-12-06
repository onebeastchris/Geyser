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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.geysermc.geyser.GeyserImpl;
import org.spongepowered.configurate.BasicConfigurationNode;
import org.spongepowered.configurate.ConfigurationOptions;
import org.spongepowered.configurate.interfaces.meta.range.NumericRange;
import org.spongepowered.configurate.objectmapping.ConfigSerializable;
import org.spongepowered.configurate.serialize.SerializationException;
import org.spongepowered.configurate.util.NamingSchemes;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/**
 * The {@link Live} options of the config, and changes made to them while Geyser runs. A change sets the option on
 * the loaded config, so all code reading it sees the new value; it lasts until it is reset, it expires, or the config
 * is loaded again.
 */
public final class LiveOptions {
    private static final ConfigurationOptions PARSE_OPTIONS = ConfigurationOptions.defaults()
        .serializers(builder -> builder.register(new LowercaseEnumSerializer()));

    /**
     * What else has to happen when an option changes, beyond the config holding the new value.
     */
    private static final Map<String, BiConsumer<GeyserImpl, Object>> ON_CHANGE = Map.of(
        "debug-mode", (geyser, value) -> geyser.getLogger().setDebug((Boolean) value)
    );

    private static final List<Option> OPTIONS = Collections.unmodifiableList(scan(GeyserConfig.class, "", List.of(), new ArrayList<>()));

    /** Options changed while Geyser runs, by path. */
    private static final Map<String, Change> CHANGES = new ConcurrentHashMap<>();

    private LiveOptions() {
    }

    /**
     * @return every live option, in config order
     */
    public static List<Option> all() {
        return OPTIONS;
    }

    public static @Nullable Option find(String path) {
        for (Option option : OPTIONS) {
            if (option.path().equals(path)) {
                return option;
            }
        }
        return null;
    }

    /**
     * @return the options changed while Geyser runs, keyed by path, as {@link ConfigOverrides.Source#RUNTIME} overrides
     */
    public static Map<String, ConfigOverrides.Applied> current() {
        Map<String, ConfigOverrides.Applied> current = new LinkedHashMap<>();
        CHANGES.forEach((path, change) -> current.put(path, new ConfigOverrides.Applied(ConfigOverrides.Source.RUNTIME, change.describe())));
        return current;
    }

    public static @Nullable Change change(String path) {
        return CHANGES.get(path);
    }

    /**
     * Sets an option on the loaded config.
     *
     * @param by who changed it, for logs and dumps
     * @param duration how long until it is reset on its own, or null to keep it until reset
     */
    public static synchronized void set(GeyserImpl geyser, Option option, Object value, String by, @Nullable Duration duration) {
        Object current = option.get(geyser.config());
        Change previous = CHANGES.get(option.path());
        if (previous != null && previous.expiry() != null) {
            previous.expiry().cancel(false);
        }
        // Keep what the config had before the first change, so that a reset restores that
        Object original = previous != null ? previous.original() : current;

        ScheduledFuture<?> expiry = null;
        Instant expiresAt = null;
        if (duration != null) {
            expiresAt = Instant.now().plus(duration);
            expiry = geyser.getScheduledThread().schedule(() -> expire(geyser, option), duration.toMillis(), TimeUnit.MILLISECONDS);
        }
        CHANGES.put(option.path(), new Change(original, value, by, expiresAt, expiry));
        apply(geyser, option, value);

        geyser.getLogger().info("Option " + option.path() + " set to " + value + " by " + by
            + (duration == null ? "" : " for " + format(duration)) + " (was " + current + ")");
    }

    /**
     * Restores the value the option had before it was changed.
     *
     * @return false if it was not changed
     */
    public static synchronized boolean reset(GeyserImpl geyser, Option option, String by) {
        Change change = CHANGES.remove(option.path());
        if (change == null) {
            return false;
        }
        if (change.expiry() != null) {
            change.expiry().cancel(false);
        }
        apply(geyser, option, change.original());
        geyser.getLogger().info("Option " + option.path() + " reset to " + change.original() + " by " + by);
        return true;
    }

    private static synchronized void expire(GeyserImpl geyser, Option option) {
        Change change = CHANGES.remove(option.path());
        if (change != null) {
            apply(geyser, option, change.original());
            geyser.getLogger().info("Option " + option.path() + " expired, reset to " + change.original());
        }
    }

    /**
     * Forgets all changes, as the config they were made to is being replaced.
     */
    static synchronized void clear() {
        for (Change change : CHANGES.values()) {
            if (change.expiry() != null) {
                change.expiry().cancel(false);
            }
        }
        CHANGES.clear();
    }

    private static void apply(GeyserImpl geyser, Option option, Object value) {
        option.set(geyser.config(), value);
        BiConsumer<GeyserImpl, Object> onChange = ON_CHANGE.get(option.path());
        if (onChange != null) {
            onChange.accept(geyser, value);
        }
    }

    static String format(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds % 86400 == 0) return seconds / 86400 + "d";
        if (seconds % 3600 == 0) return seconds / 3600 + "h";
        if (seconds % 60 == 0) return seconds / 60 + "m";
        return seconds + "s";
    }

    /**
     * Parses a duration such as {@code 30s}, {@code 15m}, {@code 2h} or {@code 1d}.
     *
     * @throws IllegalArgumentException if it is not one
     */
    public static Duration parseDuration(String raw) {
        String trimmed = raw.trim().toLowerCase(Locale.ROOT);
        if (trimmed.length() < 2) {
            throw new IllegalArgumentException("expected a duration such as 30s, 15m, 2h or 1d");
        }
        long amount;
        try {
            amount = Long.parseLong(trimmed.substring(0, trimmed.length() - 1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("expected a duration such as 30s, 15m, 2h or 1d");
        }
        if (amount < 1) {
            throw new IllegalArgumentException("the duration must be positive");
        }
        return switch (trimmed.charAt(trimmed.length() - 1)) {
            case 's' -> Duration.ofSeconds(amount);
            case 'm' -> Duration.ofMinutes(amount);
            case 'h' -> Duration.ofHours(amount);
            case 'd' -> Duration.ofDays(amount);
            default -> throw new IllegalArgumentException("expected a duration such as 30s, 15m, 2h or 1d");
        };
    }

    private static List<Option> scan(Class<?> type, String prefix, List<Method> sections, List<Option> found) {
        for (Method getter : type.getMethods()) {
            if (getter.getParameterCount() != 0 || Modifier.isStatic(getter.getModifiers())) {
                continue;
            }
            String path = prefix + NamingSchemes.LOWER_CASE_DASHED.coerce(getter.getName());
            Class<?> returned = getter.getReturnType();
            if (returned.isInterface() && returned.isAnnotationPresent(ConfigSerializable.class)) {
                List<Method> nested = new ArrayList<>(sections);
                nested.add(getter);
                scan(returned, path + ".", nested, found);
            } else if (getter.isAnnotationPresent(Live.class)) {
                Method setter;
                try {
                    setter = type.getMethod(getter.getName(), returned);
                } catch (NoSuchMethodException e) {
                    throw new IllegalStateException("Live option " + path + " has no setter", e);
                }
                found.add(new Option(path, List.copyOf(sections), getter, setter));
            }
        }
        found.sort((a, b) -> a.path().compareTo(b.path()));
        return found;
    }

    /**
     * @param sections the getters leading from the root config to the section holding this option
     */
    public record Option(String path, List<Method> sections, Method getter, Method setter) {
        public Class<?> type() {
            return getter.getReturnType();
        }

        public Object get(GeyserConfig config) {
            return invoke(getter, section(config));
        }

        void set(GeyserConfig config, Object value) {
            invoke(setter, section(config), value);
        }

        private Object section(GeyserConfig config) {
            Object section = config;
            for (Method getter : sections) {
                section = invoke(getter, section);
            }
            return section;
        }

        /**
         * @throws IllegalArgumentException if the value does not fit this option
         */
        public Object parse(String raw) {
            String trimmed = raw.trim();
            if (type() == boolean.class || type() == Boolean.class) {
                if (trimmed.equalsIgnoreCase("true")) {
                    return true;
                }
                if (trimmed.equalsIgnoreCase("false")) {
                    return false;
                }
                throw new IllegalArgumentException("expected true or false");
            }
            Object value;
            try {
                value = BasicConfigurationNode.root(PARSE_OPTIONS).raw(trimmed).get(boxed(getter.getGenericReturnType()));
            } catch (SerializationException e) {
                throw new IllegalArgumentException(e.rawMessage());
            }
            if (value == null) {
                throw new IllegalArgumentException("not a valid value");
            }
            NumericRange range = getter.getAnnotation(NumericRange.class);
            if (range != null && value instanceof Number number
                    && (number.longValue() < range.from() || number.longValue() > range.to())) {
                throw new IllegalArgumentException("must be between " + range.from() + " and " + range.to());
            }
            return value;
        }

        private static Type boxed(Type type) {
            if (type == int.class) return Integer.class;
            if (type == long.class) return Long.class;
            if (type == double.class) return Double.class;
            if (type == float.class) return Float.class;
            return type;
        }

        private static Object invoke(Method method, Object target, Object... args) {
            try {
                return method.invoke(target, args);
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalStateException("Could not access option " + method.getName(), e);
            }
        }
    }

    /**
     * @param original the value the config had before the first change
     * @param expiresAt when the change is reset on its own, or null if never
     */
    public record Change(Object original, Object value, String by, @Nullable Instant expiresAt,
                         @Nullable ScheduledFuture<?> expiry) {
        String describe() {
            return "by " + by + (expiresAt == null ? "" : ", until " + expiresAt);
        }
    }
}
