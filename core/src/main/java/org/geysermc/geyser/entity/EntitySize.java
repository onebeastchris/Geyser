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
 * An entity's size on Java, the seats its passengers sit at, and how high it sits itself when riding.
 *
 * @param unscaled whether {@link #scaled(float, float)} keeps this size
 */
public record EntitySize(float width, float height, List<Vector3f> seats, Vector3f ridingOffset, boolean unscaled) {

    public static EntitySize of(float width, float height) {
        return new EntitySize(width, height, List.of(Vector3f.from(0, height, 0)), Vector3f.ZERO, false);
    }

    public static EntitySize unscaled(float width, float height) {
        return new EntitySize(width, height, List.of(Vector3f.from(0, height, 0)), Vector3f.ZERO, true);
    }

    public EntitySize withSeats(float height) {
        return withSeats(Vector3f.from(0, height, 0));
    }

    public EntitySize withSeats(Vector3f... seats) {
        return new EntitySize(width, height, List.of(seats), ridingOffset, unscaled);
    }

    public EntitySize withRidingOffset(float height) {
        return new EntitySize(width, this.height, seats, Vector3f.from(0, height, 0), unscaled);
    }

    public EntitySize scaled(float scale) {
        return scaled(scale, scale);
    }

    public EntitySize scaled(float width, float height) {
        if (unscaled || (width == 1f && height == 1f)) {
            return this;
        }
        return new EntitySize(this.width * width, this.height * height,
                seats.stream().map(seat -> seat.mul(width, height, width)).toList(),
                ridingOffset.mul(width, height, width), false);
    }

    /**
     * @return the seat at this index; passengers past the last seat share the last one, as on Java
     */
    public Vector3f seat(int index) {
        return seats.get(Math.clamp(index, 0, seats.size() - 1));
    }
}
