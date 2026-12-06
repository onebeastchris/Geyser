/*
 * Copyright (c) 2019-2026 GeyserMC. http://geysermc.org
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

package org.geysermc.geyser.impl.camera;

import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.protocol.bedrock.data.camera.CameraPreset;
import org.cloudburstmc.protocol.common.DefinitionRegistry;
import org.cloudburstmc.protocol.common.NamedDefinition;
import org.cloudburstmc.protocol.common.SimpleDefinitionRegistry;
import org.geysermc.geyser.api.bedrock.camera.CameraControlScheme;
import org.geysermc.geyser.api.bedrock.camera.CameraPresetRegisterException;
import org.geysermc.geyser.api.util.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The camera presets of one session: Geyser's built-in presets at their fixed indices, then the presets registered
 * in the session event. The client cannot change or remove a preset once it has it, so this never changes after it
 * is sent.
 */
public final class CameraPresetRegistry {

    /**
     * The scheme the client uses for a preset that does not name one.
     */
    static final CameraControlScheme DEFAULT_SCHEME = CameraControlScheme.LOCKED_PLAYER_RELATIVE_STRAFE;

    /**
     * @param root the built-in preset at the top of the inheritance chain, which decides what the preset can do
     * @param preset the custom preset's values with those of its custom parents filled in, or null for built-in ones
     * @param handle the preset as given to the API, or null for Geyser's own geyser:free_* presets
     */
    public record Entry(Identifier identifier, Identifier root, NamedDefinition definition, @Nullable CameraPresetData preset,
                        @Nullable GeyserCameraPreset handle) {

        public boolean canLookAt() {
            return root.equals(GeyserCameraPreset.FREE.identifier());
        }

        public boolean canAttach() {
            return root.equals(GeyserCameraPreset.FOLLOW_ORBIT.identifier()) || root.equals(GeyserCameraPreset.FIXED_BOOM.identifier());
        }

        public boolean canMove() {
            return root.equals(GeyserCameraPreset.FREE.identifier());
        }

        /**
         * The scheme the client uses while this preset is active and nothing else was asked for.
         */
        public CameraControlScheme defaultScheme() {
            if (preset != null && preset.controlScheme() != null) {
                return preset.controlScheme();
            }
            return DEFAULT_SCHEME;
        }
    }

    private final Map<Identifier, Entry> entries;
    private final List<CameraPreset> bedrockPresets;
    private final DefinitionRegistry<NamedDefinition> definitions;

    private CameraPresetRegistry(Map<Identifier, Entry> entries, List<CameraPreset> bedrockPresets) {
        this.entries = Collections.unmodifiableMap(entries);
        this.bedrockPresets = List.copyOf(bedrockPresets);

        SimpleDefinitionRegistry.Builder<NamedDefinition> builder = SimpleDefinitionRegistry.builder();
        for (Entry entry : entries.values()) {
            builder.add(entry.definition());
        }
        this.definitions = builder.build();
    }

    /**
     * Builds the registry for a session from the presets registered in the session event, in registration order.
     * Each preset's parent must already be known.
     *
     * @throws CameraPresetRegisterException if a parent is unknown or an identifier is taken
     */
    public static CameraPresetRegistry create(List<GeyserCameraPreset> custom) {
        Map<Identifier, Entry> entries = new LinkedHashMap<>();
        List<CameraPreset> bedrockPresets = new ArrayList<>(CameraDefinitions.CAMERA_PRESETS);

        for (int i = 0; i < CameraDefinitions.CAMERA_PRESETS.size(); i++) {
            Identifier identifier = Identifier.of(CameraDefinitions.CAMERA_PRESETS.get(i).getIdentifier());
            // Geyser's own geyser:free_* variants all inherit from free; the rest are built into the client
            Identifier root = identifier.vanilla() ? identifier : GeyserCameraPreset.FREE.identifier();
            GeyserCameraPreset handle = identifier.vanilla() ? GeyserCameraPreset.builtIn(GeyserCameraPreset.class, identifier) : null;
            entries.put(identifier, new Entry(identifier, root, CameraDefinitions.getById(i), null, handle));
        }

        for (GeyserCameraPreset preset : custom) {
            GeyserCameraPreset parentHandle = Objects.requireNonNull(preset.parent(), "custom presets have a parent");
            Entry parent = entries.get(parentHandle.identifier());
            // The parent must be the very preset registered under its identifier, not merely share it
            if (parent == null || !parentHandle.equals(parent.handle())) {
                throw new CameraPresetRegisterException("Unknown parent camera preset " + parentHandle.identifier() + " for " + preset.identifier());
            }
            if (entries.containsKey(preset.identifier())) {
                throw new CameraPresetRegisterException("Camera preset " + preset.identifier() + " is already registered");
            }
            NamedDefinition definition = CameraDefinitions.CameraDefinition.of(preset.identifier().toString(), bedrockPresets.size());
            CameraPresetData resolved = parent.preset() == null ? preset.data() : preset.data().inheriting(parent.preset());
            entries.put(preset.identifier(), new Entry(preset.identifier(), parent.root(), definition, resolved, preset));
            bedrockPresets.add(resolved.toBedrock());
        }

        return new CameraPresetRegistry(entries, bedrockPresets);
    }

    public @Nullable Entry get(Identifier identifier) {
        return entries.get(identifier);
    }

    public List<CameraPreset> bedrockPresets() {
        return bedrockPresets;
    }

    public DefinitionRegistry<NamedDefinition> definitions() {
        return definitions;
    }
}
