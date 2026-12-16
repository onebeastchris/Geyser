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

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.codec.v2259.Bedrock_v2259;
import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.geysermc.geyser.configuration.GeyserConfig.GameplayConfig.HandInteractions;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.inventory.PlayerInventory;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.registry.java.JavaRegistryProvider;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Consumable;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundUseItemOnPacket;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ItemUseHandLoopTest {
    @BeforeAll
    static void registries() {
        JavaClickRulesTest.registries();
    }

    @Test
    void endedClickDropsLaterSteps() {
        GeyserSession session = handLoopSession();
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        assertTrue(loop.next(HandSlot.MAINHAND));
        loop.end();
        assertFalse(loop.next(HandSlot.MAINHAND));
        assertFalse(loop.next(HandSlot.OFFHAND));

        // A new click starts on a later client tick
        when(session.getClientTicks()).thenReturn(11L);
        assertTrue(loop.next(HandSlot.MAINHAND));
        assertTrue(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void olderClientsAreNotChangedInJavaMode() {
        GeyserSession session = handLoopSession();
        when(session.protocolVersion()).thenReturn(Bedrock_v2259.CODEC.getProtocolVersion() - 1);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        loop.end();
        assertTrue(loop.next(HandSlot.MAINHAND));
        assertTrue(loop.blockClickStep(HandSlot.MAINHAND, null, Vector3i.ZERO, Direction.UP));
        assertTrue(loop.itemUseStep(HandSlot.MAINHAND));
        assertTrue(loop.entityClickStep(HandSlot.MAINHAND));
        loop.afterBlockClick(HandSlot.MAINHAND, Blocks.STONE.defaultBlockState(), Direction.UP, true, false);
        assertTrue(loop.clickAimedTarget());
        verify(session, never()).useItem(any());
        verify(session, never()).sendDownstreamGamePacket(any());
    }

    @Test
    void itemUseByBlockClickIsPerHandAndClick() {
        GeyserSession session = handLoopSession(HandInteractions.BEDROCK);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        loop.next(HandSlot.MAINHAND);
        loop.itemUsedByBlockClick(HandSlot.MAINHAND);
        assertTrue(loop.wasItemUsedByBlockClick(HandSlot.MAINHAND));
        assertFalse(loop.wasItemUsedByBlockClick(HandSlot.OFFHAND));

        when(session.getClientTicks()).thenReturn(11L);
        loop.next(HandSlot.MAINHAND);
        assertFalse(loop.wasItemUsedByBlockClick(HandSlot.MAINHAND));
    }

    @Test
    void heldRetryClicksTheAimedBlockWhileTheViewIsUnchanged() {
        GeyserSession session = handLoopSession();
        ItemUseHandLoop loop = new ItemUseHandLoop(session);
        Vector3i block = Vector3i.from(1, 2, 3);
        BlockState stone = Blocks.STONE.defaultBlockState();
        when(session.getGeyser().getWorldManager().blockAt(session, block)).thenReturn(stone);

        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(30, 90, 90)));
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, block, Direction.UP, 0.5f, 1f, 0.5f);

        // The retry a few ticks later carries no block; the view drifted a little, as it does when keeping still
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(30.004f, 89.99f, 90)));
        when(session.getClientTicks()).thenReturn(14L);
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.clickAimedTarget());
        ArgumentCaptor<ServerboundUseItemOnPacket> packet = ArgumentCaptor.forClass(ServerboundUseItemOnPacket.class);
        verify(session).sendDownstreamGamePacket(packet.capture());
        assertEquals(block, packet.getValue().getPosition());
        assertEquals(Hand.MAIN_HAND, packet.getValue().getHand());

        // Turning forgets the block
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(31, 90, 90)));
        when(session.getClientTicks()).thenReturn(18L);
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.clickAimedTarget());
        // Still only the first retry's packet
        verify(session).sendDownstreamGamePacket(packet.capture());
    }

    @Test
    void sneakingWithAnEmptyMainHandTakesTheOffhandStepsTheClientSkipped() {
        GeyserSession session = handLoopSession();
        when(session.isSneaking()).thenReturn(true);
        when(session.getWorldCache().nextPredictionSequence()).thenReturn(7);
        GeyserItemStack dirt = JavaClickRulesTest.stack(Items.DIRT);
        when(session.getPlayerInventory().getOffhand()).thenReturn(dirt);
        Vector3i door = Vector3i.from(17, -60, 25);
        BlockState state = Blocks.OAK_DOOR.defaultBlockState();
        when(session.getGeyser().getWorldManager().blockAt(session, door)).thenReturn(state);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        // The client opened the door with its empty main hand; a Java client doesn't, and places the dirt with the offhand
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, door, Direction.NORTH, 0.5f, 0.3f, 0.8125f);
        loop.mainBlockClicked(state, true);
        ArgumentCaptor<ServerboundUseItemOnPacket> packet = ArgumentCaptor.forClass(ServerboundUseItemOnPacket.class);
        verify(session).sendDownstreamGamePacket(packet.capture());
        assertEquals(new ServerboundUseItemOnPacket(door, Direction.NORTH.mcpl(), Hand.OFF_HAND, 0.5f, 0.3f, 0.8125f,
            false, false, 7), packet.getValue());
        // Placing the dirt ends the click
        verify(session, never()).useItem(any());
        assertFalse(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void redstoneOreEndsTheClickTheClientGoesOnWith() {
        GeyserSession session = handLoopSession();
        GeyserItemStack snowball = JavaClickRulesTest.stack(Items.SNOWBALL);
        when(session.getPlayerInventory().getItemInHand()).thenReturn(snowball);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, Vector3i.from(1, 2, 3), Direction.UP, 0.5f, 1f, 0.5f);
        loop.mainBlockClicked(Blocks.REDSTONE_ORE.defaultBlockState(), false);
        // Neither the snowball throw nor the offhand follow
        assertFalse(loop.next(HandSlot.MAINHAND));
        assertFalse(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void aSkippedMainHandUseThatJavaFinishesEndsTheClick() {
        GeyserSession session = handLoopSession();
        GeyserItemStack shield = JavaClickRulesTest.stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class)));
        when(session.getPlayerInventory().getItemInHand()).thenReturn(shield);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        // With touch controls, the client skips the main hand's shield and goes on with the offhand
        assertFalse(loop.next(HandSlot.OFFHAND));

        when(session.getClientTicks()).thenReturn(11L);
        GeyserItemStack stick = JavaClickRulesTest.stack(Items.STICK);
        when(session.getPlayerInventory().getItemInHand()).thenReturn(stick);
        assertTrue(loop.next(HandSlot.OFFHAND));
        // Items used over time aren't started
        verify(session, never()).useItem(any());

        // An instant use the client skipped is sent, like a Java client's
        when(session.getClientTicks()).thenReturn(12L);
        GeyserItemStack snowball = JavaClickRulesTest.stack(Items.SNOWBALL);
        when(session.getPlayerInventory().getItemInHand()).thenReturn(snowball);
        assertFalse(loop.next(HandSlot.OFFHAND));
        verify(session).useItem(Hand.MAIN_HAND);
    }

    @Test
    void anOffhandBlockClickThatJavaStopsAtEndsTheClick() {
        GeyserSession session = handLoopSession();
        GeyserItemStack torch = JavaClickRulesTest.stack(Items.TORCH);
        when(session.getPlayerInventory().getOffhand()).thenReturn(torch);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        // A torch that can't be placed: the client goes on with the torch's use, a Java client stops at the placement
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.next(HandSlot.OFFHAND));
        loop.offhandBlockClicked(Blocks.STONE.defaultBlockState(), Direction.UP);
        assertFalse(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void takenStepsDoNotStartUsingItems() {
        Vector3i lever = Vector3i.from(1, 2, 3);
        BlockState state = Blocks.LEVER.defaultBlockState();

        // Food a Java client starts eating ends the click
        GeyserSession session = handLoopSession();
        when(session.isSneaking()).thenReturn(true);
        when(session.getGeyser().getWorldManager().blockAt(session, lever)).thenReturn(state);
        Consumable eating = JavaClickRulesTest.consumable(1.6f);
        GeyserItemStack bread = JavaClickRulesTest.stack(Items.BREAD, Map.of(DataComponentTypes.CONSUMABLE, eating));
        when(session.getPlayerInventory().getItemInHand()).thenReturn(bread);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, lever, Direction.UP, 0.5f, 1f, 0.5f);
        loop.mainBlockClicked(state, true);
        verify(session, never()).useItem(any());
        verify(session, never()).sendDownstreamGamePacket(any());

        // A stick's use fails, then the offhand's shield would be raised
        session = handLoopSession();
        when(session.isSneaking()).thenReturn(true);
        when(session.getGeyser().getWorldManager().blockAt(session, lever)).thenReturn(state);
        GeyserItemStack stick = JavaClickRulesTest.stack(Items.STICK);
        when(session.getPlayerInventory().getItemInHand()).thenReturn(stick);
        GeyserItemStack shield = JavaClickRulesTest.stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class)));
        when(session.getPlayerInventory().getOffhand()).thenReturn(shield);
        loop = new ItemUseHandLoop(session);
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, lever, Direction.UP, 0.5f, 1f, 0.5f);
        loop.mainBlockClicked(state, true);
        verify(session).useItem(Hand.MAIN_HAND);
        verify(session).sendDownstreamGamePacket(any(ServerboundUseItemOnPacket.class));
        verify(session, never()).useItem(Hand.OFF_HAND);
    }

    @Test
    void anOffhandRepeatFollowsTheMainHandsClickOnTheRepeatedBlock() {
        GeyserSession session = handLoopSession();
        GeyserItemStack stick = JavaClickRulesTest.stack(Items.STICK);
        when(session.getPlayerInventory().getItemInHand()).thenReturn(stick);
        Vector3i chest = Vector3i.from(1, 2, 3);
        Vector3i stone = Vector3i.from(4, 5, 6);
        when(session.getGeyser().getWorldManager().blockAt(session, chest)).thenReturn(Blocks.CHEST.defaultBlockState());
        when(session.getGeyser().getWorldManager().blockAt(session, stone)).thenReturn(Blocks.STONE.defaultBlockState());
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        // A Java client's repeat opens the chest with the main hand and never reaches the offhand
        loop.offhandRepeatClicked(chest, Direction.UP);
        assertFalse(loop.next(HandSlot.OFFHAND));

        when(session.getClientTicks()).thenReturn(11L);
        loop.offhandRepeatClicked(stone, Direction.UP);
        assertTrue(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void bedrockRulesForwardEveryStep() {
        GeyserSession session = handLoopSession(HandInteractions.BEDROCK);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        assertTrue(loop.next(HandSlot.MAINHAND));
        loop.end();
        assertTrue(loop.next(HandSlot.MAINHAND));
        assertTrue(loop.next(HandSlot.OFFHAND));
        // Except an entity the main hand already interacted with
        assertFalse(loop.entityClickStep(HandSlot.OFFHAND));

        // The client skipped the main hand's shield; a Java client would have raised it and stopped
        when(session.getClientTicks()).thenReturn(11L);
        GeyserItemStack shield = JavaClickRulesTest.stack(Items.SHIELD, Map.of(DataComponentTypes.BLOCKS_ATTACKS, mock(Object.class)));
        when(session.getPlayerInventory().getItemInHand()).thenReturn(shield);
        assertTrue(loop.next(HandSlot.OFFHAND));

        // A Java client's repeat would open the chest with the main hand
        when(session.getClientTicks()).thenReturn(12L);
        Vector3i chest = Vector3i.from(1, 2, 3);
        when(session.getGeyser().getWorldManager().blockAt(session, chest)).thenReturn(Blocks.CHEST.defaultBlockState());
        loop.offhandRepeatClicked(chest, Direction.UP);
        assertTrue(loop.next(HandSlot.OFFHAND));
    }

    @Test
    void bedrockRulesSynthesizeNothing() {
        GeyserSession session = handLoopSession(HandInteractions.BEDROCK);
        when(session.isSneaking()).thenReturn(true);
        GeyserItemStack dirt = JavaClickRulesTest.stack(Items.DIRT);
        when(session.getPlayerInventory().getOffhand()).thenReturn(dirt);
        Vector3i door = Vector3i.from(17, -60, 25);
        BlockState state = Blocks.OAK_DOOR.defaultBlockState();
        when(session.getGeyser().getWorldManager().blockAt(session, door)).thenReturn(state);
        ItemUseHandLoop loop = new ItemUseHandLoop(session);

        // The client opened the door with its empty main hand; only that is sent
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, door, Direction.NORTH, 0.5f, 0.3f, 0.8125f);
        loop.mainBlockClicked(state, true);
        loop.offhandBlockClicked(state, Direction.NORTH);
        assertTrue(loop.next(HandSlot.OFFHAND));
        verify(session, never()).sendDownstreamGamePacket(any());
        verify(session, never()).useItem(any());
    }

    @Test
    void heldRetryTakesTheViewAfterTheClickAndForgetsABrokenBlock() {
        GeyserSession session = handLoopSession();
        ItemUseHandLoop loop = new ItemUseHandLoop(session);
        Vector3i block = Vector3i.from(1, 2, 3);
        when(session.getGeyser().getWorldManager().blockAt(session, block)).thenReturn(Blocks.STONE.defaultBlockState());

        // Clicked while still turning: the view of the click's tick arrives after the click
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(20, 90, 90)));
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, block, Direction.UP, 0.5f, 1f, 0.5f);
        // The body yaw follows the head yaw a tick later; only the head yaw is the view
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(30, 80, 90)));
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(30, 90, 90)));
        when(session.getClientTicks()).thenReturn(14L);
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.clickAimedTarget());
        verify(session).sendDownstreamGamePacket(any(ServerboundUseItemOnPacket.class));

        // The block is gone: a Java client hits nothing, so nothing is clicked
        when(session.getGeyser().getWorldManager().blockAt(session, block)).thenReturn(Blocks.AIR.defaultBlockState());
        loop.onAuthInput(authInput(Vector3f.from(0, 1, 0), Vector3f.from(30, 90, 90)));
        when(session.getClientTicks()).thenReturn(18L);
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.clickAimedTarget());
        verify(session).sendDownstreamGamePacket(any(ServerboundUseItemOnPacket.class));
    }

    @Test
    void bedrockRulesClickNothingOnHeldRetries() {
        GeyserSession session = handLoopSession(HandInteractions.BEDROCK);
        Vector3i block = Vector3i.from(1, 2, 3);
        when(session.getGeyser().getWorldManager().blockAt(session, block)).thenReturn(Blocks.STONE.defaultBlockState());
        ItemUseHandLoop loop = new ItemUseHandLoop(session);
        Vector3f position = Vector3f.from(0, 1, 0);
        Vector3f rotation = Vector3f.from(30, 90, 90);

        loop.onAuthInput(authInput(position, rotation));
        loop.next(HandSlot.MAINHAND);
        loop.blockClicked(HandSlot.MAINHAND, block, Direction.UP, 0.5f, 1f, 0.5f);

        loop.onAuthInput(authInput(position, rotation));
        when(session.getClientTicks()).thenReturn(14L);
        loop.next(HandSlot.MAINHAND);
        assertTrue(loop.clickAimedTarget());
        verify(session, never()).sendDownstreamGamePacket(any());
    }

    @Test
    void onlyJavaRulesTakeOffhandStepsOnAuthInput() {
        for (HandInteractions mode : HandInteractions.values()) {
            GeyserSession session = handLoopSession(mode);
            GeyserItemStack snowball = JavaClickRulesTest.stack(Items.SNOWBALL);
            when(session.getPlayerInventory().getItemInHand()).thenReturn(snowball);
            Vector3i block = Vector3i.from(1, 2, 3);
            when(session.getGeyser().getWorldManager().blockAt(session, block)).thenReturn(Blocks.STONE.defaultBlockState());
            ItemUseHandLoop loop = new ItemUseHandLoop(session);

            // A snowball on cooldown: a Java client goes on with the offhand's block click
            loop.next(HandSlot.MAINHAND);
            loop.blockClicked(HandSlot.MAINHAND, block, Direction.UP, 0.5f, 1f, 0.5f);
            loop.mainItemUsed(snowball, true, JavaClickRules.Step.GOES_ON);
            loop.onAuthInput(authInput(Vector3f.ZERO, Vector3f.ZERO));

            if (mode == HandInteractions.JAVA) {
                ArgumentCaptor<ServerboundUseItemOnPacket> packet = ArgumentCaptor.forClass(ServerboundUseItemOnPacket.class);
                verify(session).sendDownstreamGamePacket(packet.capture());
                assertEquals(Hand.OFF_HAND, packet.getValue().getHand());
            } else {
                verify(session, never()).sendDownstreamGamePacket(any());
                verify(session, never()).useItem(any());
            }
        }
    }

    private static GeyserSession handLoopSession() {
        return handLoopSession(HandInteractions.JAVA);
    }

    private static GeyserSession handLoopSession(HandInteractions handInteractions) {
        GeyserSession session = mock(GeyserSession.class, RETURNS_DEEP_STUBS);
        when(session.protocolVersion()).thenReturn(Bedrock_v2259.CODEC.getProtocolVersion());
        when(session.getGeyser().config().gameplay().handInteractions()).thenReturn(handInteractions);
        when(session.getClientTicks()).thenReturn(10L);
        when(session.isSneaking()).thenReturn(false);
        when(session.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(session.getWorldCache().hasCooldown(any())).thenReturn(false);
        PlayerInventory inventory = mock(PlayerInventory.class);
        when(inventory.getItemInHand()).thenReturn(GeyserItemStack.EMPTY);
        when(inventory.getOffhand()).thenReturn(GeyserItemStack.EMPTY);
        when(session.getPlayerInventory()).thenReturn(inventory);
        when(session.javaRegistries()).thenReturn(mock(JavaRegistryProvider.class));
        return session;
    }

    private static PlayerAuthInputPacket authInput(Vector3f position, Vector3f rotation) {
        PlayerAuthInputPacket packet = new PlayerAuthInputPacket();
        packet.setPosition(position);
        packet.setRotation(rotation);
        return packet;
    }
}
