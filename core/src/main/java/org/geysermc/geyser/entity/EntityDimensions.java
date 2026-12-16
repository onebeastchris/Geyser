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

package org.geysermc.geyser.entity;

import org.cloudburstmc.math.vector.Vector3f;

import java.util.List;

/**
 * Java's entity dimensions with the points where passengers sit and where the entity sits on its vehicle.
 *
 * @param fixed whether {@link #scale(float, float)} leaves the dimensions unchanged
 */
public record EntityDimensions(float width, float height, List<Vector3f> passengerAttachments, Vector3f vehicleAttachment, boolean fixed) {

    public static EntityDimensions scalable(float width, float height) {
        return new EntityDimensions(width, height, List.of(Vector3f.from(0, height, 0)), Vector3f.ZERO, false);
    }

    public static EntityDimensions fixed(float width, float height) {
        return new EntityDimensions(width, height, List.of(Vector3f.from(0, height, 0)), Vector3f.ZERO, true);
    }

    public EntityDimensions withPassengerAttachments(float height) {
        return withPassengerAttachments(Vector3f.from(0, height, 0));
    }

    public EntityDimensions withPassengerAttachments(Vector3f... points) {
        return new EntityDimensions(width, height, List.of(points), vehicleAttachment, fixed);
    }

    public EntityDimensions withVehicleAttachment(float height) {
        return new EntityDimensions(width, this.height, passengerAttachments, Vector3f.from(0, height, 0), fixed);
    }

    public EntityDimensions scale(float scale) {
        return scale(scale, scale);
    }

    public EntityDimensions scale(float width, float height) {
        if (fixed || (width == 1f && height == 1f)) {
            return this;
        }
        return new EntityDimensions(this.width * width, this.height * height,
                passengerAttachments.stream().map(point -> point.mul(width, height, width)).toList(),
                vehicleAttachment.mul(width, height, width), false);
    }

    /**
     * @return the passenger point for a seat; an index past the last point uses the last one, as in Java
     */
    public Vector3f passengerAttachment(int index) {
        return passengerAttachments.get(Math.clamp(index, 0, passengerAttachments.size() - 1));
    }
}
