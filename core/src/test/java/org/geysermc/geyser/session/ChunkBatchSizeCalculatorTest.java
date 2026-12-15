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


package org.geysermc.geyser.session;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class ChunkBatchSizeCalculatorTest {
    private static final long MS = 1_000_000;

    @Test
    void startsAtTwentyChunksPerTick() {
        assertEquals(20f, new ChunkBatchSizeCalculator().desiredChunksPerTick(), 0.001f);
    }

    @Test
    void oneBatchMovesTheAverageByAtMostAFactorOfThree() {
        ChunkBatchSizeCalculator calculator = new ChunkBatchSizeCalculator();
        calculator.onBatchStart(0);
        calculator.onBatchFinished(10, 10_000); // 1 µs per chunk, clamped to 350 µs / 3
        // (350 µs + 116.7 µs) / 2 = 233.3 µs per chunk
        assertEquals(30f, calculator.desiredChunksPerTick(), 0.001f);
    }

    @Test
    void fastTranslationReachesTheServerMaximum() {
        ChunkBatchSizeCalculator calculator = new ChunkBatchSizeCalculator();
        for (int i = 0; i < 30; i++) {
            calculator.onBatchStart(0);
            calculator.onBatchFinished(64, 64 * 50_000); // 50 µs per chunk
        }
        assertEquals(111f, calculator.desiredChunksPerTick(), 1f);
    }

    @Test
    void slowTranslationAsksForFewerChunks() {
        ChunkBatchSizeCalculator calculator = new ChunkBatchSizeCalculator();
        for (int i = 0; i < 60; i++) {
            calculator.onBatchStart(0);
            calculator.onBatchFinished(4, 4 * 14 * MS);
        }
        assertEquals(0.54f, calculator.desiredChunksPerTick(), 0.01f);
    }

    @Test
    void emptyBatchIsIgnored() {
        ChunkBatchSizeCalculator calculator = new ChunkBatchSizeCalculator();
        calculator.onBatchStart(0);
        calculator.onBatchFinished(0, 100 * MS);
        assertEquals(20f, calculator.desiredChunksPerTick(), 0.001f);
    }
}
