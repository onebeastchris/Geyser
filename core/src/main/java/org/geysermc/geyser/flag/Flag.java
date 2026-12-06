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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A switch read from the environment or a system property, for behaviour that does not belong in the config:
 * debugging aids, tuning knobs and workarounds. Each flag is resolved once, on first use, from the first of these
 * that is set:
 * <ol>
 *     <li>the environment variable {@code GEYSER_FLAG_<KEY>}, e.g. {@code GEYSER_FLAG_NETWORK_RAKNET_SEND_COOKIE}</li>
 *     <li>the system property {@code -Dgeyser.flag.<key>}, e.g. {@code -Dgeyser.flag.network.raknet.send-cookie}</li>
 *     <li>its legacy system properties, in order, e.g. {@code -DGeyser.RakSendCookie}</li>
 * </ol>
 * A value that cannot be parsed is reported and the default is used; lower sources are not consulted.
 *
 * @param <T> the type of the value
 */
public final class Flag<T> {
    static final String ENV_PREFIX = "GEYSER_FLAG_";
    static final String PROPERTY_PREFIX = "geyser.flag.";

    private final String key;
    private final String description;
    private final @Nullable T defaultValue;
    private final Parser<T> parser;
    private final List<String> legacyKeys;
    private final List<String> deprecatedKeys;

    private volatile @Nullable Resolution<T> resolution;

    private Flag(Builder<T> builder) {
        this.key = builder.key;
        this.description = builder.description;
        this.defaultValue = builder.defaultValue;
        this.parser = builder.parser;
        this.legacyKeys = List.copyOf(builder.legacyKeys);
        this.deprecatedKeys = List.copyOf(builder.deprecatedKeys);
    }

    public String key() {
        return key;
    }

    public String description() {
        return description;
    }

    public @Nullable T defaultValue() {
        return defaultValue;
    }

    /**
     * @return the system properties this flag was read from before, in the order they are checked
     */
    public List<String> legacyKeys() {
        return legacyKeys;
    }

    public String envKey() {
        return ENV_PREFIX + key.replace('.', '_').replace('-', '_').toUpperCase(Locale.ROOT);
    }

    public String propertyKey() {
        return PROPERTY_PREFIX + key;
    }

    /**
     * @return the resolved value; null only when the flag has no default and is not set
     */
    public @Nullable T value() {
        return resolution().value();
    }

    /**
     * For flags whose default depends on something else, such as a config option.
     *
     * @return the value if this flag is set, otherwise the given fallback
     */
    public T orElse(T fallback) {
        Resolution<T> resolution = resolution();
        return resolution.source() == Source.DEFAULT || resolution.value() == null ? fallback : resolution.value();
    }

    public Resolution<T> resolution() {
        Resolution<T> resolved = this.resolution;
        if (resolved == null) {
            synchronized (this) {
                resolved = this.resolution;
                if (resolved == null) {
                    resolved = resolve(System::getenv, System::getProperty, GeyserFlags::warn);
                    this.resolution = resolved;
                }
            }
        }
        return resolved;
    }

    /**
     * Resolves this flag against the given sources without caching the result.
     */
    Resolution<T> resolve(Function<String, @Nullable String> env, Function<String, @Nullable String> properties,
                          Consumer<String> warn) {
        List<Map.Entry<Source, String>> candidates = new ArrayList<>();
        candidates.add(Map.entry(Source.ENVIRONMENT, envKey()));
        candidates.add(Map.entry(Source.SYSTEM_PROPERTY, propertyKey()));
        for (String legacy : legacyKeys) {
            candidates.add(Map.entry(Source.LEGACY_SYSTEM_PROPERTY, legacy));
        }

        for (Map.Entry<Source, String> candidate : candidates) {
            Source source = candidate.getKey();
            String sourceKey = candidate.getValue();
            String raw = source == Source.ENVIRONMENT ? env.apply(sourceKey) : properties.apply(sourceKey);
            if (raw == null) {
                continue;
            }

            if (deprecatedKeys.contains(sourceKey)) {
                warn.accept(describe(source, sourceKey) + " is deprecated; use -D" + propertyKey() + " or " + envKey() + " instead.");
            }

            try {
                return new Resolution<>(parser.parse(raw.trim()), source, sourceKey);
            } catch (IllegalArgumentException e) {
                warn.accept("Invalid value \"" + raw + "\" for " + describe(source, sourceKey) + " (" + e.getMessage()
                    + "); using the default" + (defaultValue == null ? "" : ": " + defaultValue));
                return new Resolution<>(defaultValue, Source.DEFAULT, null);
            }
        }
        return new Resolution<>(defaultValue, Source.DEFAULT, null);
    }

    private static String describe(Source source, String sourceKey) {
        return source == Source.ENVIRONMENT ? "environment variable " + sourceKey : "-D" + sourceKey;
    }

    @Override
    public String toString() {
        return "Flag{" + key + "}";
    }

    public static <T> Builder<T> builder(String key, Parser<T> parser) {
        return new Builder<>(key, parser);
    }

    /**
     * @param value the value; null when the flag has no default and is not set
     * @param source where the value came from
     * @param sourceKey the environment variable or system property it was read from, or null for the default
     */
    public record Resolution<T>(@Nullable T value, Source source, @Nullable String sourceKey) {
    }

    public enum Source {
        DEFAULT,
        ENVIRONMENT,
        SYSTEM_PROPERTY,
        LEGACY_SYSTEM_PROPERTY
    }

    @FunctionalInterface
    public interface Parser<T> {
        /**
         * @throws IllegalArgumentException if the value is invalid; its message is shown to the user
         */
        T parse(String raw);

        Parser<Boolean> BOOLEAN = raw -> {
            if (raw.equalsIgnoreCase("true")) {
                return true;
            }
            if (raw.equalsIgnoreCase("false")) {
                return false;
            }
            throw new IllegalArgumentException("expected true or false");
        };

        static Parser<Integer> intAtLeast(int min) {
            return raw -> {
                int value;
                try {
                    value = Integer.parseInt(raw);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("expected a whole number");
                }
                if (value < min) {
                    throw new IllegalArgumentException("must be at least " + min);
                }
                return value;
            };
        }
    }

    public static final class Builder<T> {
        private final String key;
        private final Parser<T> parser;
        private String description = "";
        private @Nullable T defaultValue;
        private final List<String> legacyKeys = new ArrayList<>();
        private final List<String> deprecatedKeys = new ArrayList<>();

        private Builder(String key, Parser<T> parser) {
            this.key = key;
            this.parser = parser;
        }

        public Builder<T> description(String description) {
            this.description = description;
            return this;
        }

        public Builder<T> defaultValue(@Nullable T defaultValue) {
            this.defaultValue = defaultValue;
            return this;
        }

        /**
         * A system property this flag was read from before, still honoured silently.
         */
        public Builder<T> legacy(String property) {
            this.legacyKeys.add(property);
            return this;
        }

        /**
         * A system property still honoured, but with a warning to switch.
         */
        public Builder<T> deprecated(String property) {
            this.legacyKeys.add(property);
            this.deprecatedKeys.add(property);
            return this;
        }

        public Flag<T> build() {
            return new Flag<>(this);
        }
    }
}
