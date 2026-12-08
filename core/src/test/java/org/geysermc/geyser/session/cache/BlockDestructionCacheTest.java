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

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.LevelEvent;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelEventPacket;
import org.geysermc.geyser.session.GeyserSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.RESET;
import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.STAGE_1;
import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.STAGE_10;
import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.STAGE_2;
import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.STAGE_6;
import static org.geysermc.mcprotocollib.protocol.data.game.entity.player.BlockBreakStage.STAGE_9;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BlockDestructionCacheTest {
    private static final Vector3i POS = Vector3i.from(1, 2, 3);
    private static final Vector3i OTHER_POS = Vector3i.from(4, 5, 6);

    private final List<LevelEventPacket> sent = new ArrayList<>();
    private int ticks;
    private BlockDestructionCache cache;

    @BeforeEach
    void setUp() {
        GeyserSession session = mock(GeyserSession.class);
        when(session.getTicks()).thenAnswer(invocation -> ticks);
        doAnswer(invocation -> sent.add(invocation.getArgument(0))).when(session).sendUpstreamPacket(any(BedrockPacket.class));
        cache = new BlockDestructionCache(session);
    }

    @Test
    void nextStageCatchesUpToItsEnd() {
        cache.handle(1, POS, STAGE_1);
        assertPackets(LevelEvent.BLOCK_START_BREAK);

        ticks = 10;
        sent.clear();
        cache.handle(1, POS, STAGE_2);
        LevelEventPacket update = single(LevelEvent.BLOCK_UPDATE_BREAK);
        double progress = 10 * (65535 / 6000) / 65535D;
        // Reach the end of stage 2 (0.2) after another 10 ticks
        assertEquals(Math.ceil((0.2 - progress) * 65535 / 10), update.getData());
    }

    @Test
    void repeatedStageSendsNothing() {
        cache.handle(1, POS, STAGE_2);
        sent.clear();
        ticks = 5;
        cache.handle(1, POS, STAGE_2);
        assertTrue(sent.isEmpty());
    }

    @Test
    void lowerStageRestartsCrack() {
        cache.handle(1, POS, STAGE_6);
        sent.clear();
        cache.handle(1, POS, STAGE_2);
        assertPackets(LevelEvent.BLOCK_STOP_BREAK, LevelEvent.BLOCK_START_BREAK);
    }

    @Test
    void lastStageStaysBelowRemoval() {
        cache.handle(1, POS, STAGE_9);
        ticks = 10;
        sent.clear();
        cache.handle(1, POS, STAGE_10);
        LevelEventPacket update = single(LevelEvent.BLOCK_UPDATE_BREAK);
        double progress = 10 * (65535 / 6000) / 65535D;
        assertEquals(Math.ceil((0.95 - progress) * 65535 / 10), update.getData());
    }

    @Test
    void overshotCrackIsStartedAgain() {
        cache.handle(1, POS, STAGE_1);
        ticks = 1;
        cache.handle(1, POS, STAGE_2);
        int rate = sent.getLast().getData();
        // Long after the crack would have reached 1
        ticks = 1 + 2 * 65535 / rate;
        sent.clear();
        cache.handle(1, POS, STAGE_6);
        assertPackets(LevelEvent.BLOCK_STOP_BREAK, LevelEvent.BLOCK_START_BREAK);
    }

    @Test
    void showsHighestBreaker() {
        cache.handle(1, POS, STAGE_6);
        cache.handle(2, POS, STAGE_2);
        assertPackets(LevelEvent.BLOCK_START_BREAK);

        sent.clear();
        cache.handle(1, POS, RESET);
        assertPackets(LevelEvent.BLOCK_STOP_BREAK, LevelEvent.BLOCK_START_BREAK);

        sent.clear();
        cache.handle(2, POS, RESET);
        assertPackets(LevelEvent.BLOCK_STOP_BREAK);
    }

    @Test
    void breakerMovingToAnotherBlockClearsTheOld() {
        cache.handle(1, POS, STAGE_6);
        sent.clear();
        cache.handle(1, OTHER_POS, STAGE_1);
        assertPackets(LevelEvent.BLOCK_STOP_BREAK, LevelEvent.BLOCK_START_BREAK);
        assertEquals(POS.toFloat(), sent.get(0).getPosition());
        assertEquals(OTHER_POS.toFloat(), sent.get(1).getPosition());
    }

    @Test
    void resetOfUnknownBreakerSendsNothing() {
        cache.handle(1, POS, STAGE_6);
        sent.clear();
        cache.handle(2, POS, RESET);
        assertTrue(sent.isEmpty());
    }

    @Test
    void expiresLikeJava() {
        cache.handle(1, POS, STAGE_6);
        sent.clear();

        ticks = 400;
        cache.tick();
        assertTrue(sent.isEmpty());

        ticks = 420;
        cache.tick();
        assertPackets(LevelEvent.BLOCK_STOP_BREAK);
    }

    private void assertPackets(LevelEvent... types) {
        assertEquals(List.of(types), sent.stream().map(LevelEventPacket::getType).toList());
    }

    private LevelEventPacket single(LevelEvent type) {
        assertPackets(type);
        return sent.getFirst();
    }
}
