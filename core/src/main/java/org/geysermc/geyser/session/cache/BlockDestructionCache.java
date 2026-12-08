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

package org.geysermc.geyser.session.cache;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.util.BlockUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage;

/**
 * Shows the block breaking progress of other players.
 * <p>
 * Java sends a stage (0-9) per breaking entity, and shows the highest stage of all entities breaking a block.
 * Bedrock keeps one crack per block that grows by {@code rate / 65535} every 50 ms; it ignores a start for a block
 * that already has a crack, ignores an update for a block without one, and removes a crack once it reaches 1.
 * So we estimate a rate from the time between stages.
 */
public class BlockDestructionCache {
    /**
     * Java's LevelRenderer forgets the progress of an entity not updated for this many ticks, checking every 20 ticks.
     */
    private static final int EXPIRY_TICKS = 400;
    private static final int EXPIRY_CHECK_INTERVAL = 20;
    /**
     * Slow rate for a newly started crack (5 minutes); corrected once the next stage arrives.
     */
    private static final int INITIAL_RATE = 65535 / 6000;
    /**
     * Bedrock removes a crack that reaches 1, and then ignores updates, so we never aim at the end of the last stage.
     */
    private static final double MAX_TARGET_PROGRESS = 0.95;

    private final GeyserSession session;
    private final Int2ObjectMap<Breaker> breakers = new Int2ObjectOpenHashMap<>();
    private final Object2ObjectMap<Vector3i, Crack> cracks = new Object2ObjectOpenHashMap<>();

    public BlockDestructionCache(GeyserSession session) {
        this.session = session;
    }

    public void handle(int breakerId, Vector3i position, BlockBreakStage stage) {
        Breaker previous;
        if (stage == BlockBreakStage.RESET) {
            previous = breakers.remove(breakerId);
        } else {
            previous = breakers.put(breakerId, new Breaker(position, stage.ordinal(), session.getTicks()));
        }

        if (previous != null) {
            updateCrack(previous.position());
        }
        if (stage != BlockBreakStage.RESET && (previous == null || !previous.position().equals(position))) {
            updateCrack(position);
        }
    }

    public void tick() {
        int tick = session.getTicks();
        if (tick % EXPIRY_CHECK_INTERVAL != 0 || breakers.isEmpty()) {
            return;
        }

        ObjectList<Vector3i> expired = new ObjectArrayList<>();
        breakers.values().removeIf(breaker -> {
            if (tick - breaker.updateTick() > EXPIRY_TICKS) {
                expired.add(breaker.position());
                return true;
            }
            return false;
        });
        expired.forEach(this::updateCrack);
    }

    public void clear() {
        breakers.clear();
        cracks.clear();
    }

    /**
     * Brings the Bedrock crack at this position in line with the highest stage of all entities breaking it.
     */
    private void updateCrack(Vector3i position) {
        int stage = -1;
        for (Breaker breaker : breakers.values()) {
            if (breaker.position().equals(position)) {
                stage = Math.max(stage, breaker.stage());
            }
        }

        Crack crack = cracks.get(position);
        if (stage < 0) {
            if (crack != null) {
                cracks.remove(position);
                BlockUtils.sendBedrockStopBlockBreak(session, position.toFloat());
            }
            return;
        }
        if (crack != null && crack.stage() == stage) {
            return;
        }

        int tick = session.getTicks();
        // Bedrock can't lower a crack
        boolean restart = crack == null || stage < crack.stage();
        double progress = 0;
        int rate = INITIAL_RATE;

        if (!restart) {
            int ticksSince = tick - crack.tick();
            progress = crack.progress() + crack.rate() * (double) ticksSince / 65535;
            if (progress >= 1) {
                // Bedrock has likely removed the crack already, and would ignore an update
                restart = true;
                progress = 0;
            }

            // Reach the end of this stage by the time Java likely sends the next one
            double ticksPerStage = Math.max(1, (double) ticksSince / (stage - crack.stage()));
            double target = Math.min((stage + 1) / 10D, MAX_TARGET_PROGRESS);
            rate = (int) Math.max(0, Math.ceil((target - progress) * 65535 / ticksPerStage));
        }

        LevelEventPacket packet = new LevelEventPacket();
        packet.setPosition(position.toFloat());
        if (restart) {
            if (crack != null) {
                // Bedrock ignores a start while the block still has a crack
                BlockUtils.sendBedrockStopBlockBreak(session, position.toFloat());
            }
            packet.setType(LevelEvent.BLOCK_START_BREAK);
        } else {
            packet.setType(LevelEvent.BLOCK_UPDATE_BREAK);
        }
        packet.setData(rate);
        cracks.put(position, new Crack(tick, stage, progress, rate));
        session.sendUpstreamPacket(packet);
    }

    private record Breaker(Vector3i position, int stage, int updateTick) {
    }

    /**
     * What we last told Bedrock about a crack, to estimate its current progress.
     */
    private record Crack(int tick, int stage, double progress, int rate) {
    }
}
