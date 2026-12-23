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

package org.geysermc.geyser.network.channel;

/**
 * The place of a registration relative to others in its pipeline, instead of by priority.
 *
 * @param before whether it comes before or after the others
 * @param namespace the extension the others belong to
 * @param tag the name of the other registration within the extension, or {@code *} for all of them
 */
record Anchor(boolean before, String namespace, String tag) {

    /**
     * @param target the other registration, as given to {@code before} or {@code after}
     * @param owner the extension a target without a namespace refers to
     */
    static Anchor of(boolean before, String target, String owner) {
        int separator = target.indexOf(':');
        return separator == -1
            ? new Anchor(before, owner, target)
            : new Anchor(before, target.substring(0, separator), target.substring(separator + 1));
    }

    boolean matches(ChannelRegistration<?> registration) {
        return tag.equals("*") ? namespace.equals(registration.owner()) : registration.name().equals(namespace + ":" + tag);
    }

    @Override
    public String toString() {
        return (before ? "before " : "after ") + namespace + ":" + tag;
    }
}
