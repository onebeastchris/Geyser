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

/**
 * Picks how many chunks per tick to ask the Java server for, like the Java client does:
 * a 7 ms budget divided by the average time it took to translate one chunk of the recent batches.
 * The Java server clamps the result to 0.01–64.
 */
public class ChunkBatchSizeCalculator {
    private static final int MAX_OLD_SAMPLES_WEIGHT = 49;
    private static final double BUDGET_NANOS = 7_000_000.0;

    /**
     * The Java client starts at 2 ms (3.5 chunks per tick). This starts at the 20 chunks per tick Geyser used to ask for,
     * so the first batches of a join are not slower than before.
     */
    private double aggregatedNanosPerChunk = BUDGET_NANOS / 20;
    private int oldSamplesWeight = 1;
    private long batchStartTime = System.nanoTime();

    public void onBatchStart() {
        onBatchStart(System.nanoTime());
    }

    void onBatchStart(long nanoTime) {
        this.batchStartTime = nanoTime;
    }

    public void onBatchFinished(int batchSize) {
        onBatchFinished(batchSize, System.nanoTime());
    }

    void onBatchFinished(int batchSize, long nanoTime) {
        if (batchSize <= 0) {
            return;
        }
        double nanosPerChunk = (double) (nanoTime - batchStartTime) / batchSize;
        // One odd batch may move the average by at most a factor of three
        double clamped = Math.clamp(nanosPerChunk, aggregatedNanosPerChunk / 3.0, aggregatedNanosPerChunk * 3.0);
        aggregatedNanosPerChunk = (aggregatedNanosPerChunk * oldSamplesWeight + clamped) / (oldSamplesWeight + 1);
        oldSamplesWeight = Math.min(MAX_OLD_SAMPLES_WEIGHT, oldSamplesWeight + 1);
    }

    public float desiredChunksPerTick() {
        return (float) (BUDGET_NANOS / aggregatedNanosPerChunk);
    }
}
