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

package org.geysermc.geyser.api.bedrock.camera;

import org.cloudburstmc.math.vector.Vector3f;
import org.geysermc.geyser.api.entity.type.GeyserEntity;
import org.jetbrains.annotations.ApiStatus;

/**
 * A free camera that {@link CameraData#setCamera(CameraSet)} switched to.
 *
 * @see ActiveCamera
 * @since 2.13.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface FreeCamera extends ActiveCamera {

    /**
     * {@inheritDoc}
     *
     * @since 2.13.0
     */
    @Override
    FreeCameraSet set();

    /**
     * Makes the camera keep looking at the center of an entity. When the entity is removed, the camera keeps its last
     * direction.
     *
     * @param entity the entity to look at
     * @throws IllegalArgumentException if the entity belongs to another connection, is no longer spawned or is an item
     *     frame, which is a block on Bedrock
     * @since 2.13.0
     */
    void lookAt(GeyserEntity entity);

    /**
     * Makes the camera keep looking at a point relative to the center of an entity.
     *
     * @param entity the entity to look at
     * @param offset the offset from the center of the entity
     * @throws IllegalArgumentException if the entity belongs to another connection, is no longer spawned or is an item
     *     frame, or a value of the offset is not finite
     * @see #lookAt(GeyserEntity)
     * @since 2.13.0
     */
    void lookAt(GeyserEntity entity, Vector3f offset);

    /**
     * Stops looking at an entity. The camera keeps its last direction.
     *
     * @since 2.13.0
     */
    void stopLookingAt();
}
