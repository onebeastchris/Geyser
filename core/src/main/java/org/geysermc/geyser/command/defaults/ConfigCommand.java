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

package org.geysermc.geyser.command.defaults;

import org.geysermc.geyser.GeyserImpl;
import org.geysermc.geyser.api.util.TriState;
import org.geysermc.geyser.command.GeyserCommand;
import org.geysermc.geyser.command.GeyserCommandSource;
import org.geysermc.geyser.configuration.LiveOptions;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.suggestion.SuggestionProvider;

import java.time.Duration;
import java.util.stream.Collectors;

import static org.incendo.cloud.parser.standard.StringParser.stringParser;

/**
 * Shows and changes {@link org.geysermc.geyser.configuration.Live} config options while Geyser runs.
 */
public class ConfigCommand extends GeyserCommand {
    private static final String OPTION = "option";
    private static final String VALUE = "value";
    private static final String DURATION = "duration";
    private static final SuggestionProvider<GeyserCommandSource> OPTION_SUGGESTIONS = SuggestionProvider.blockingStrings(
        (context, input) -> LiveOptions.all().stream().map(LiveOptions.Option::path).toList());

    private final GeyserImpl geyser;

    public ConfigCommand(GeyserImpl geyser, String name, String description, String permission) {
        super(name, description, permission, TriState.NOT_SET);
        this.geyser = geyser;
    }

    @Override
    public void register(CommandManager<GeyserCommandSource> manager) {
        manager.command(baseBuilder(manager).handler(this::execute));
        manager.command(baseBuilder(manager).literal("list").handler(this::execute));
        manager.command(baseBuilder(manager)
            .literal("set")
            .required(OPTION, stringParser(), OPTION_SUGGESTIONS)
            .required(VALUE, stringParser())
            .optional(DURATION, stringParser())
            .handler(this::set));
        manager.command(baseBuilder(manager)
            .literal("reset")
            .required(OPTION, stringParser(), OPTION_SUGGESTIONS)
            .handler(this::reset));
    }

    /**
     * Lists every live option with its value, and any change made to it.
     */
    @Override
    public void execute(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        source.sendMessage("Options that can be changed while Geyser runs, until it restarts or reloads:");
        for (LiveOptions.Option option : LiveOptions.all()) {
            LiveOptions.Change change = LiveOptions.change(option.path());
            String suffix = change == null ? "" : " (changed by " + change.by()
                + (change.expiresAt() == null ? "" : ", until " + change.expiresAt()) + "; was " + change.original() + ")";
            source.sendMessage("  " + option.path() + ": " + option.get(geyser.config()) + suffix);
        }
        source.sendMessage("Usage: " + rootCommand() + " " + name() + " set <option> <value> [duration, e.g. 30m] | reset <option>");
    }

    private void set(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        LiveOptions.Option option = option(source, context.get(OPTION));
        if (option == null) {
            return;
        }

        Object value;
        try {
            value = option.parse(context.get(VALUE));
        } catch (IllegalArgumentException e) {
            source.sendMessage("Invalid value for " + option.path() + ": " + e.getMessage());
            return;
        }

        Duration duration = null;
        String rawDuration = context.<String>optional(DURATION).orElse(null);
        if (rawDuration != null) {
            try {
                duration = LiveOptions.parseDuration(rawDuration);
            } catch (IllegalArgumentException e) {
                source.sendMessage("Invalid duration \"" + rawDuration + "\": " + e.getMessage());
                return;
            }
        }

        LiveOptions.set(geyser, option, value, source.name(), duration);
        source.sendMessage(option.path() + " set to " + value + (duration == null ? " until Geyser restarts or reloads." : " for " + rawDuration + "."));
    }

    private void reset(CommandContext<GeyserCommandSource> context) {
        GeyserCommandSource source = context.sender();
        LiveOptions.Option option = option(source, context.get(OPTION));
        if (option == null) {
            return;
        }
        if (LiveOptions.reset(geyser, option, source.name())) {
            source.sendMessage(option.path() + " reset to " + option.get(geyser.config()) + ".");
        } else {
            source.sendMessage(option.path() + " has not been changed.");
        }
    }

    private static LiveOptions.Option option(GeyserCommandSource source, String path) {
        LiveOptions.Option option = LiveOptions.find(path);
        if (option == null) {
            source.sendMessage("Unknown option \"" + path + "\". It can be one of: "
                + LiveOptions.all().stream().map(LiveOptions.Option::path).collect(Collectors.joining(", ")));
        }
        return option;
    }
}
