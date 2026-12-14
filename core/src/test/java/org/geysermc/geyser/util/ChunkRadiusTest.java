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

package org.geysermc.geyser.util;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ChunkRadiusTest {
    private static final double CLIENT_KEEP_SLACK = 1.5 + Math.sqrt(3);

    /**
     * The chunks Java sends around the player's chunk, by server version.
     */
    enum JavaView {
        /** Before 1.14, behind ViaVersion, which reports a view distance of 64 instead */
        SQUARE(47, false, false) {
            @Override
            boolean sends(int dx, int dz, int view) {
                return Math.max(Math.abs(dx), Math.abs(dz)) <= view;
            }
        },
        /** 1.14 to 1.17.1: checkerboard distance up to view + 1 */
        SQUARE_PLUS_ONE(498, true, false) {
            @Override
            boolean sends(int dx, int dz, int view) {
                return Math.max(Math.abs(dx), Math.abs(dz)) <= view + 1;
            }
        },
        /** 1.18 to 1.19.4 */
        ROUNDED_1_18(757, true, true) {
            @Override
            boolean sends(int dx, int dz, int view) {
                return rounded(dx, dz) <= view * view;
            }
        },
        /** 1.20.1 */
        ROUNDED_1_20_1(763, true, true) {
            @Override
            boolean sends(int dx, int dz, int view) {
                return rounded(dx, dz) < view * view;
            }
        },
        /** 1.20.2 and later, and Paper: ChunkTrackingView */
        CIRCLE(764, true, true) {
            @Override
            boolean sends(int dx, int dz, int view) {
                int a = Math.max(0, Math.abs(dx) - 2);
                int b = Math.max(0, Math.abs(dz) - 2);
                return a * a + b * b < view * view;
            }
        };

        final int protocol;
        final boolean reportsViewDistance;
        final boolean circular;

        JavaView(int protocol, boolean reportsViewDistance, boolean circular) {
            this.protocol = protocol;
            this.reportsViewDistance = reportsViewDistance;
            this.circular = circular;
        }

        abstract boolean sends(int dx, int dz, int view);

        private static int rounded(int dx, int dz) {
            int n = Math.max(0, Math.abs(dx) - 1);
            int o = Math.max(0, Math.abs(dz) - 1);
            int p = Math.max(0, Math.max(n, o) - 1);
            int q = Math.min(n, o);
            return q * q + p * p;
        }
    }

    @Test
    void radius() {
        assertEquals(11, ChunkUtils.bedrockChunkRadius(10, -1, 0, -1));
        assertEquals(9, ChunkUtils.bedrockChunkRadius(10, 8, 0, -1));
        assertEquals(11, ChunkUtils.bedrockChunkRadius(10, 16, 0, -1));
        assertEquals(3, ChunkUtils.bedrockChunkRadius(10, 1, 0, -1));
        assertEquals(33, ChunkUtils.bedrockChunkRadius(32, 96, 0, -1));
        // ViaVersion's 64: only the chunks sent count
        assertEquals(3, ChunkUtils.bedrockChunkRadius(64, 12, 0, -1));
        assertEquals(96, ChunkUtils.bedrockChunkRadius(64, 96, 200, -1));
        // A configured view distance of 100 (#3529): Java tracks at most 32
        assertEquals(3, ChunkUtils.bedrockChunkRadius(100, 12, 0, -1));
    }

    @Test
    void radiusByServerVersion() {
        // 1.20.2+: the lower of server and client view, + 1
        assertEquals(9, ChunkUtils.bedrockChunkRadius(10, 8, 0, 764));
        assertEquals(33, ChunkUtils.bedrockChunkRadius(100, 96, 0, 774));
        // 1.18 to 1.20.1
        assertEquals(9, ChunkUtils.bedrockChunkRadius(10, 8, 0, 757));
        // 1.14 to 1.17.1: the corners of the square to 11, √242 ≈ 15.6 chunks away
        assertEquals(14, ChunkUtils.bedrockChunkRadius(10, 8, 0, 756));
        assertEquals(14, ChunkUtils.bedrockChunkRadius(10, 8, 0, 477));
        // Before 1.14: ViaVersion's 64 never counts, only the chunks sent
        assertEquals(3, ChunkUtils.bedrockChunkRadius(64, 12, 0, 47));
        assertEquals(3, ChunkUtils.bedrockChunkRadius(10, 12, 0, 0));
        assertEquals(12, ChunkUtils.bedrockChunkRadius(64, 12, ChunkUtils.radiusToKeep(10, 10), 47));
    }

    @Test
    void chunksAreKeptInsideTheCircleAndTheSquare() {
        // Along an axis the square ends first
        assertTrue(ChunkUtils.isKept(9, 0, 9));
        assertFalse(ChunkUtils.isKept(10, 0, 9));
        assertFalse(ChunkUtils.isKept(0, -11, 9));
        // On the diagonal the circle does: √98 ≈ 9.9 and √128 ≈ 11.3 against 9.5 + √3 ≈ 11.2
        assertTrue(ChunkUtils.isKept(7, -7, 9));
        assertFalse(ChunkUtils.isKept(8, 8, 9));
        for (int dx = 0; dx <= 33; dx++) {
            for (int dz = 0; dz <= 33; dz++) {
                int radius = ChunkUtils.radiusToKeep(dx, dz);
                for (int r = 0; r <= 48; r++) {
                    double circle = r + 0.5 + Math.sqrt(3);
                    assertEquals(Math.max(dx, dz) <= r + 1 && dx * dx + dz * dz < circle * circle, r >= radius, dx + "," + dz + " at " + r);
                }
            }
        }
    }

    /**
     * Paper sends a view one larger than the client's request while the server's view distance allows it, as seen in packet logs.
     */
    @Test
    void paperViewAboveTheRequestAddsAtMostOneChunk() {
        for (int request = 2; request < 32; request++) {
            int needed = 0;
            for (int dx = -request - 3; dx <= request + 3; dx++) {
                for (int dz = -request - 3; dz <= request + 3; dz++) {
                    if (JavaView.CIRCLE.sends(dx, dz, request + 1)) {
                        needed = Math.max(needed, ChunkUtils.radiusToKeep(dx, dz));
                    }
                }
            }
            assertTrue(ChunkUtils.bedrockChunkRadius(32, request, needed, 774) <= request + 2, "request " + request);
        }
    }

    @Test
    void radiusReachesDownToTheTerrain() {
        assertEquals(9, ChunkUtils.coverHeight(9, 0));
        // Underground or unknown
        assertEquals(9, ChunkUtils.coverHeight(9, -40));
        // Just above the terrain
        for (int height = 1; height <= 48; height++) {
            assertEquals(9, ChunkUtils.coverHeight(9, height), "height " + height);
            assertEquals(33, ChunkUtils.coverHeight(33, height), "height " + height);
        }
        // Moderately high: √(8² + 6.25²) + 1 ≈ 11.2 and √(8² + 11.25²) + 1 ≈ 14.8
        assertEquals(12, ChunkUtils.coverHeight(9, 100));
        assertEquals(15, ChunkUtils.coverHeight(9, 180));
        // Very high: √(8² + 58.5²) + 1 ≈ 60.04
        assertEquals(61, ChunkUtils.coverHeight(9, 936));
        assertEquals(96, ChunkUtils.coverHeight(9, 5000));
        assertEquals(96, ChunkUtils.coverHeight(96, 600));
        for (int radius = 3; radius <= 33; radius++) {
            for (int height = 0; height <= 900; height++) {
                int covered = ChunkUtils.coverHeight(radius, height);
                // From the camera to the edge of the fog on the ground below
                double edge = Math.hypot((radius - 1) * 16, height);
                assertTrue((covered + (covered == radius ? 0 : -1)) * 16 >= edge, "radius " + radius + " height " + height);
                assertTrue(covered == radius || (covered - 2) * 16 < edge, "radius " + radius + " height " + height);
            }
        }
    }

    /**
     * Replays every Java view, nearest chunk first as Java sends them, raising the radius like GeyserSession#coverChunk.
     */
    @Test
    void everyJavaChunkIsKeptWithoutAnUnloadedRing() {
        for (JavaView shape : JavaView.values()) {
            for (int serverView = 2; serverView <= 32; serverView++) {
                for (int request = 2; request <= 96; request++) {
                    // Servers before 1.20.2 may ignore the client's view distance
                    for (int protocol : new int[] {-1, shape.protocol}) {
                        // 1.14 to 1.17 always send their own view distance
                        if (protocol < 0 || shape != JavaView.SQUARE_PLUS_ONE) {
                            check(shape, serverView, request, Math.max(2, Math.min(request, serverView)), protocol);
                        }
                        check(shape, serverView, request, serverView, protocol);
                    }
                }
            }
        }
    }

    /**
     * The server reports a configured view distance above 32 and tracks 32 (#3529).
     */
    @Test
    void viewDistanceAboveJavasMaximum() {
        for (int request = 2; request <= 96; request++) {
            check(JavaView.CIRCLE, 100, request, Math.max(2, Math.min(request, 32)), 100, -1);
            check(JavaView.CIRCLE, 100, request, Math.max(2, Math.min(request, 32)), 100, JavaView.CIRCLE.protocol);
        }
    }

    private static void check(JavaView shape, int serverView, int request, int javaView, int protocol) {
        if (shape == JavaView.SQUARE) {
            // Servers before 1.14 clamp their view distance to at least 3
            javaView = Math.max(javaView, 3);
        }
        check(shape, serverView, request, javaView, shape.reportsViewDistance ? serverView : 64, protocol);
    }

    private static void check(JavaView shape, int serverView, int request, int javaView, int reported, int protocol) {
        String context = shape + " protocol " + protocol + " view " + javaView + " server " + serverView + " request " + request;

        List<int[]> sent = new ArrayList<>();
        int reach = javaView + 3;
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (shape.sends(dx, dz, javaView)) {
                    sent.add(new int[] {dx, dz, dx * dx + dz * dz});
                }
            }
        }
        sent.sort(Comparator.comparingInt(chunk -> chunk[2]));

        int radius = ChunkUtils.bedrockChunkRadius(reported, request, 0, protocol);
        int initialRadius = radius;
        int farthest = 0;
        int needed = 0;
        for (int[] chunk : sent) {
            farthest = chunk[2];
            needed = Math.max(needed, ChunkUtils.radiusToKeep(chunk[0], chunk[1]));
            radius = Math.max(radius, ChunkUtils.bedrockChunkRadius(reported, request, needed, protocol));
            double keep = radius + CLIENT_KEEP_SLACK;
            assertTrue(chunk[2] < keep * keep && Math.max(Math.abs(chunk[0]), Math.abs(chunk[1])) <= radius + 1,
                context + ": chunk " + chunk[0] + "," + chunk[1] + " dropped at radius " + radius);
        }
        assertEquals(ChunkUtils.bedrockChunkRadius(reported, request, needed, protocol), radius, context);

        // A known version needs no raise while chunks arrive, when the server follows the view distance as expected:
        // the client's request from 1.18 (Paper; vanilla before 1.20.2 ignores it), its own before
        boolean expectedView = shape == JavaView.SQUARE_PLUS_ONE ? javaView == serverView : javaView == Math.max(2, Math.min(request, Math.min(serverView, 32)));
        if (protocol >= 0 && shape != JavaView.SQUARE && expectedView) {
            assertEquals(initialRadius, radius, context + ": raised while chunks arrived");
        }

        // Above the request only to keep Java's chunks
        boolean forced = needed >= radius;
        assertTrue(radius <= request + 1 || forced, context + ": radius " + radius);

        // The client renders dx² + dz² < (radius + 1)²
        int render = radius + 1;
        assertTrue(render * render <= farthest + 2 * Math.sqrt(farthest) + 1, context + ": renders past Java's farthest chunk at radius " + radius);
        if (shape.circular) {
            for (int dx = -render; dx <= render; dx++) {
                for (int dz = -render; dz <= render; dz++) {
                    if (dx * dx + dz * dz < render * render) {
                        assertTrue(shape.sends(dx, dz, javaView), context + ": chunk " + dx + "," + dz + " never loads at radius " + radius);
                    }
                }
            }
        }
    }
}
