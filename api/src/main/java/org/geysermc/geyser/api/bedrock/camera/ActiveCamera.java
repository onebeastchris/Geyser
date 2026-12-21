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

import org.jetbrains.annotations.ApiStatus;

/**
 * The camera that {@link CameraData#setCamera(CameraSet)} switched to. It changes that camera without switching again,
 * so an ease that is still running is not cut short.
 * <p>
 * It controls the camera until the camera is switched again, by any {@code setCamera} call, an animation, a clear, or
 * by Geyser when the player changes dimension or server. After that its methods do nothing. While the player spectates
 * an entity, changes are held back and applied when spectating ends.
 *
 * @since 2.13.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface ActiveCamera {

    /**
     * Gets the set this camera was switched to with.
     *
     * @return the set
     * @since 2.13.0
     */
    CameraSet<?> set();

    /**
     * Gets whether this is still the connection's camera, so that its methods change something. Calls queued from
     * other threads may still switch the camera before a change made after this check.
     *
     * @return whether this camera is still active
     * @since 2.13.0
     */
    boolean isActive();
}
