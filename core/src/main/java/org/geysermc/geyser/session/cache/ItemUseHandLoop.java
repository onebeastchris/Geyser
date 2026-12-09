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

import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.HandSlot;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.BlockItem;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.bedrock.BedrockInventoryTransactionTranslator;
import org.geysermc.geyser.util.BlockUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.AdventureModePredicate;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundUseItemOnPacket;

/**
 * Follows one right click of a 26.70+ client. The client tries the main hand, then the offhand, and sends one
 * transaction per step it tries, all before its next tick. Where its loop stops at a different step than a Java
 * client's would, this drops the steps Java would not take, or takes the offhand steps Java would take.
 */
public final class ItemUseHandLoop {
    private final GeyserSession session;

    private long clientTick = -1;
    /**
     * A Java client would have stopped this click already.
     */
    private boolean ended;
    /**
     * The main hand item was used, and the client has not tried the offhand.
     */
    private boolean mainItemUsed;
    private boolean mainItemOnCooldown;
    private @Nullable GeyserItemStack mainItem;
    private boolean mainItemUsedByBlockClick;
    private boolean offhandItemUsedByBlockClick;

    private @Nullable Vector3i blockPosition;
    private Direction blockFace = Direction.DOWN;
    private float cursorX, cursorY, cursorZ;
    private @Nullable Entity entity;
    private Vector3f entityClickPosition = Vector3f.ZERO;

    /*
     * What the last main hand click hit, kept while the player neither moves nor turns. When the use button is held,
     * a Java client picks its target again for every retry and clicks it first. The client instead retries only the
     * item use after it used a thrown item, and does not say what it looks at. With the same view, the Java client
     * would hit the same target, unless the target itself moved or changed shape.
     */
    private @Nullable Vector3i aimedBlock;
    private Direction aimedBlockFace = Direction.DOWN;
    private float aimedCursorX, aimedCursorY, aimedCursorZ;
    private @Nullable Entity aimedEntity;
    private Vector3f aimedEntityPosition = Vector3f.ZERO;
    private Vector3f aimedEntityClickPosition = Vector3f.ZERO;
    private Vector3f viewPosition = Vector3f.ZERO;
    private Vector3f viewRotation = Vector3f.ZERO;

    public ItemUseHandLoop(GeyserSession session) {
        this.session = session;
    }

    /**
     * Called for each item use transaction of a click.
     *
     * @return false if a Java client would not have taken this step
     */
    public boolean next(HandSlot hand) {
        if (session.getClientTicks() != clientTick) {
            clientTick = session.getClientTicks();
            ended = false;
            mainItemUsed = false;
            mainItemUsedByBlockClick = false;
            offhandItemUsedByBlockClick = false;
            blockPosition = null;
            entity = null;
        }
        if (hand == HandSlot.OFFHAND) {
            mainItemUsed = false;
        }
        return !ended;
    }

    /**
     * A Java client stops the click here.
     */
    public void end() {
        ended = true;
        mainItemUsed = false;
    }

    public void blockClicked(HandSlot hand, Vector3i position, Direction face, float cursorX, float cursorY, float cursorZ) {
        if (hand == HandSlot.MAINHAND) {
            this.blockPosition = position;
            this.blockFace = face;
            this.cursorX = cursorX;
            this.cursorY = cursorY;
            this.cursorZ = cursorZ;
            this.aimedBlock = position;
            this.aimedBlockFace = face;
            this.aimedCursorX = cursorX;
            this.aimedCursorY = cursorY;
            this.aimedCursorZ = cursorZ;
            this.aimedEntity = null;
        }
    }

    public void entityClicked(HandSlot hand, Entity entity, Vector3f clickPosition) {
        if (hand == HandSlot.MAINHAND) {
            this.entity = entity;
            this.entityClickPosition = clickPosition;
            this.aimedEntity = entity;
            this.aimedEntityPosition = entity.position();
            this.aimedEntityClickPosition = clickPosition;
            this.aimedBlock = null;
        }
    }

    /**
     * The block click already sent the item use of this hand, as Java does for items placed by looking at water.
     */
    public void itemUsedByBlockClick(HandSlot hand) {
        if (hand == HandSlot.MAINHAND) {
            mainItemUsedByBlockClick = true;
        } else {
            offhandItemUsedByBlockClick = true;
        }
    }

    public boolean wasItemUsedByBlockClick(HandSlot hand) {
        return hand == HandSlot.MAINHAND ? mainItemUsedByBlockClick : offhandItemUsedByBlockClick;
    }

    /**
     * @param item the item as it was when it was used
     * @param onCooldown whether the item was on cooldown when it was used
     */
    public void mainItemUsed(GeyserItemStack item, boolean onCooldown) {
        mainItemUsed = true;
        mainItem = item;
        mainItemOnCooldown = onCooldown;
    }

    /**
     * The client stops after using a thrown item even when the use fails. A Java client goes on to the offhand when its
     * main hand use does not succeed, so the offhand steps are taken here, before the movement of the next tick.
     */
    public void onAuthInput(PlayerAuthInputPacket packet) {
        takeOffhandSteps(packet);

        if (!packet.getPosition().equals(viewPosition) || !packet.getRotation().equals(viewRotation)) {
            viewPosition = packet.getPosition();
            viewRotation = packet.getRotation();
            aimedBlock = null;
            aimedEntity = null;
        }
    }

    /**
     * A main hand item use without a block or entity click this tick is a retry of a held button. Clicks what the last
     * click hit first, as a Java client would, if the player has not moved or turned since.
     *
     * @return false if a Java client stops at that target, before the item use
     */
    public boolean clickAimedTarget() {
        if (blockPosition != null || entity != null) {
            return true;
        }
        if (aimedEntity != null) {
            if (aimedEntity.isValid() && aimedEntity.position().equals(aimedEntityPosition)) {
                entity = aimedEntity;
                entityClickPosition = aimedEntityClickPosition;
                if (BedrockInventoryTransactionTranslator.interactWithEntity(session, aimedEntity, HandSlot.MAINHAND, aimedEntityClickPosition).consumesAction()) {
                    end();
                    return false;
                }
            }
            return true;
        }
        if (aimedBlock != null) {
            blockPosition = aimedBlock;
            blockFace = aimedBlockFace;
            cursorX = aimedCursorX;
            cursorY = aimedCursorY;
            cursorZ = aimedCursorZ;
            // The block was not used by the click that the client turned into item uses only, so it passes again
            session.sendDownstreamGamePacket(new ServerboundUseItemOnPacket(aimedBlock, aimedBlockFace.mcpl(), Hand.MAIN_HAND,
                cursorX, cursorY, cursorZ, false, false, session.getWorldCache().nextPredictionSequence()));
        }
        return true;
    }

    private void takeOffhandSteps(PlayerAuthInputPacket packet) {
        if (!mainItemUsed) {
            return;
        }
        mainItemUsed = false;

        GeyserItemStack mainHand = mainItem;
        mainItem = null;
        if (mainHand == null) {
            return;
        }
        boolean startedUsing = packet.getInputData().contains(PlayerAuthInputData.START_USING_ITEM);
        if (!javaUseFails(mainHand, startedUsing)) {
            return;
        }

        GeyserItemStack offhand = session.getPlayerInventory().getOffhand();
        if (entity != null) {
            if (BedrockInventoryTransactionTranslator.interactWithEntity(session, entity, HandSlot.OFFHAND, entityClickPosition).consumesAction()) {
                return;
            }
        } else if (blockPosition != null) {
            session.sendDownstreamGamePacket(new ServerboundUseItemOnPacket(blockPosition, blockFace.mcpl(), Hand.OFF_HAND,
                cursorX, cursorY, cursorZ, false, false, session.getWorldCache().nextPredictionSequence()));
            if (endsAtBlockClick(session, offhand, blockPosition)) {
                return;
            }
        }
        if (!offhand.isEmpty()) {
            session.useItem(Hand.OFF_HAND);
        }
    }

    /**
     * @return whether a Java client's use of this main hand item, which the client stopped at, would not succeed
     */
    private boolean javaUseFails(GeyserItemStack item, boolean startedUsing) {
        if (item.isEmpty()) {
            return false;
        }
        if (mainItemOnCooldown) {
            return true;
        }
        if (item.is(Items.TRIDENT)) {
            // The client starts using a trident on the same conditions, except that Java also refuses the last use
            return !startedUsing || item.nextDamageWillBreak();
        }
        if (item.is(Items.ENDER_EYE) && blockPosition != null) {
            // Java passes on an end portal frame that already holds an eye, instead of throwing
            BlockState state = session.getGeyser().getWorldManager().blockAt(session, blockPosition);
            return state.is(Blocks.END_PORTAL_FRAME) && state.getValue(Properties.EYE);
        }
        return false;
    }

    /**
     * @return whether a Java client stops after clicking a block with this item, because placing it either works or fails.
     * In adventure mode, the item is only placed where its can_place_on allows.
     */
    public static boolean endsAtBlockClick(GeyserSession session, GeyserItemStack item, Vector3i position) {
        if (!(item.asItem() instanceof BlockItem) || item.is(Items.LILY_PAD) || item.is(Items.FROGSPAWN)
            || session.getWorldCache().hasCooldown(item)) {
            return false;
        }
        if (session.getGameMode() == GameMode.ADVENTURE) {
            AdventureModePredicate canPlaceOn = item.getComponent(DataComponentTypes.CAN_PLACE_ON);
            if (canPlaceOn == null) {
                return false;
            }
            BlockState state = session.getGeyser().getWorldManager().blockAt(session, position);
            for (AdventureModePredicate.BlockPredicate predicate : canPlaceOn.getPredicates()) {
                if (BlockUtils.blockMatchesPredicate(session, state, predicate)) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }
}
