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
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.ItemUseTransaction;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.geysermc.geyser.configuration.GeyserConfig;
import org.geysermc.geyser.entity.type.Entity;
import org.geysermc.geyser.inventory.GeyserItemStack;
import org.geysermc.geyser.item.Items;
import org.geysermc.geyser.item.type.BlockItem;
import org.geysermc.geyser.level.block.Blocks;
import org.geysermc.geyser.level.block.property.Properties;
import org.geysermc.geyser.level.block.type.Block;
import org.geysermc.geyser.level.block.type.BlockState;
import org.geysermc.geyser.level.block.type.DoorBlock;
import org.geysermc.geyser.level.physics.Direction;
import org.geysermc.geyser.network.bedrock.GameProtocol;
import org.geysermc.geyser.registry.BlockRegistries;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.bedrock.BedrockInventoryTransactionTranslator;
import org.geysermc.geyser.util.BlockUtils;
import org.geysermc.geyser.util.ChunkUtils;
import org.geysermc.geyser.util.MathUtils;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.GameMode;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.Equippable;
import org.geysermc.mcprotocollib.protocol.packet.ingame.serverbound.player.ServerboundUseItemOnPacket;

/**
 * Follows one right click of a 26.70+ client. The client tries the main hand, then the offhand, and sends one
 * transaction per step it tries, all before its next tick. Where its loop stops at a different step than a Java
 * client's would, this drops the steps Java would not take, or takes the offhand steps Java would take.
 * With {@link GeyserConfig.GameplayConfig#handInteractions()} set to Bedrock, every step is forwarded as the client sends it.
 * Older clients send only main hand steps, and every hook lets them through unchanged.
 */
public final class ItemUseHandLoop {
    private final GeyserSession session;

    private long clientTick = -1;
    /**
     * Whether the last press reached the offhand. The client repeats a held press with the hand that last placed a
     * block, even when this press never tried the offhand.
     */
    private boolean offhandPressed;
    /**
     * A Java client would have stopped this click already.
     */
    private boolean ended;
    /**
     * The main hand item was used, and the client has not tried the offhand.
     */
    private boolean mainItemUsed;
    private boolean mainItemOnCooldown;
    private JavaClickRules.Step mainItemJavaUse = JavaClickRules.Step.UNKNOWN;
    private @Nullable GeyserItemStack mainItem;
    private boolean mainItemUsedByBlockClick;
    private boolean offhandItemUsedByBlockClick;
    /**
     * The client sent the main hand's item use, or dropped it after its block click.
     */
    private boolean mainItemStepTaken;
    /**
     * What a Java client does after the main hand's block click.
     */
    private JavaClickRules.Step mainBlockClick = JavaClickRules.Step.UNKNOWN;

    private @Nullable Vector3i blockPosition;
    private Direction blockFace = Direction.DOWN;
    private float cursorX, cursorY, cursorZ;
    private @Nullable Entity entity;
    private Vector3f entityClickPosition = Vector3f.ZERO;

    /**
     * How far, in blocks and degrees, the view may move from the one of the last click before its target is forgotten.
     */
    private static final float MAX_AIMED_VIEW_MOVE = 0.01f;
    private static final float MAX_AIMED_VIEW_TURN = 0.5f;

    /*
     * What the last main hand click hit, kept while the view stays close to the one of that click. When the use button
     * is held, a Java client picks its target again for every retry and clicks it first. The client instead retries
     * only the item use after it used a thrown item, and does not say what it looks at. With nearly the same view, the
     * Java client would hit the same target, unless the target itself moved or changed shape. The view drifts by tiny
     * amounts even when the player keeps still, so it isn't compared exactly.
     */
    private @Nullable Vector3i aimedBlock;
    private @Nullable Block aimedBlockType;
    private Direction aimedBlockFace = Direction.DOWN;
    private float aimedCursorX, aimedCursorY, aimedCursorZ;
    private @Nullable Entity aimedEntity;
    private Vector3f aimedEntityPosition = Vector3f.ZERO;
    private Vector3f aimedEntityClickPosition = Vector3f.ZERO;
    private Vector3f viewPosition = Vector3f.ZERO;
    private Vector3f viewRotation = Vector3f.ZERO;
    private Vector3f aimedViewPosition = Vector3f.ZERO;
    private Vector3f aimedViewRotation = Vector3f.ZERO;
    /**
     * The view of the click's own tick arrives after the click, so the aimed view is taken from the next input.
     */
    private boolean aimedViewPending;

    public ItemUseHandLoop(GeyserSession session) {
        this.session = session;
    }

    private boolean tracksClicks() {
        return GameProtocol.is26_70orHigher(session.protocolVersion());
    }

    /**
     * Whether clicks follow the Java client's rules. Otherwise each step the client takes is forwarded as is.
     */
    public boolean followsJavaRules() {
        return tracksClicks()
            && session.getGeyser().config().gameplay().handInteractions() == GeyserConfig.GameplayConfig.HandInteractions.JAVA;
    }

    /**
     * Called for a click on a block, before it is sent.
     *
     * @return false if a Java client would not have taken this step
     */
    public boolean blockClickStep(HandSlot hand, ItemUseTransaction.@Nullable TriggerType trigger, Vector3i position, Direction face) {
        if (!tracksClicks()) {
            return true;
        }
        if (trigger == ItemUseTransaction.TriggerType.SIMULATION_TICK && hand == HandSlot.OFFHAND) {
            if (!offhandPressed && followsJavaRules()) {
                // A Java client repeats the whole press, which stops at the main hand again
                return false;
            }
            offhandRepeatClicked(position, face);
        }
        if (!next(hand)) {
            return false;
        }
        if (trigger == ItemUseTransaction.TriggerType.PLAYER_INPUT) {
            offhandPressed = hand == HandSlot.OFFHAND;
        }
        return true;
    }

    /**
     * Called for a use of the held item without a block, before it is sent.
     *
     * @return false if this use is not to be sent
     */
    public boolean itemUseStep(HandSlot hand) {
        if (hand == HandSlot.MAINHAND) {
            // A new press, which may start on air. The client sends no trigger type for air clicks.
            offhandPressed = false;
        }
        if (!tracksClicks()) {
            return true;
        }
        boolean next = next(hand);
        itemStepTaken(hand);
        return next && !wasItemUsedByBlockClick(hand);
    }

    /**
     * Called for a click on an entity, before it is sent.
     *
     * @return false if a Java client would not have taken this step
     */
    public boolean entityClickStep(HandSlot hand) {
        if (hand == HandSlot.MAINHAND) {
            offhandPressed = false;
        }
        return next(hand);
    }

    /**
     * Called after a block click, and the item use it may have sent along, were sent.
     *
     * @param predictedSuccess whether the client predicted the click to succeed, after which it tries no more steps
     * @param leashTransfer whether the click was a leash transfer, whose steps the translator already sent
     */
    public void afterBlockClick(HandSlot hand, BlockState state, Direction face, boolean predictedSuccess, boolean leashTransfer) {
        if (!tracksClicks() || session.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        if (hand == HandSlot.OFFHAND) {
            offhandBlockClicked(state, face);
        } else if (!leashTransfer) {
            mainBlockClicked(state, predictedSuccess);
        }
    }

    /**
     * Called for each item use transaction of a click.
     *
     * @return false if a Java client would not have taken this step
     */
    boolean next(HandSlot hand) {
        if (!tracksClicks()) {
            return true;
        }
        startTick();
        if (!followsJavaRules()) {
            return true;
        }
        if (hand == HandSlot.OFFHAND) {
            mainItemUsed = false;
            if (!ended && !mainItemStepTaken && javaStopsAtMainItemUse()) {
                // The client skips the main hand's item use after a failed click on a block it considers interactive,
                // after an entity click with an item it doesn't consider usable, and for a shield with touch controls.
                // A Java client uses the item, and stops if that succeeds. The use itself isn't sent, since the client
                // shows none.
                end();
            }
        }
        return !ended;
    }

    private void startTick() {
        if (session.getClientTicks() != clientTick) {
            clientTick = session.getClientTicks();
            ended = false;
            mainItemUsed = false;
            mainItemUsedByBlockClick = false;
            offhandItemUsedByBlockClick = false;
            mainItemStepTaken = false;
            mainBlockClick = JavaClickRules.Step.UNKNOWN;
            blockPosition = null;
            entity = null;
        }
    }

    /**
     * Called before {@link #next(HandSlot)} for a held repeat that the client only takes with the offhand. A Java client
     * repeats the whole click, so the main hand's steps on this block decide whether the offhand is reached.
     */
    void offhandRepeatClicked(Vector3i position, Direction face) {
        startTick();
        if (!followsJavaRules()) {
            return;
        }
        blockPosition = position;
        blockFace = face;
        BlockState state = session.getGeyser().getWorldManager().blockAt(session, position);
        mainBlockClick = JavaClickRules.blockClick(session, HandSlot.MAINHAND, session.getPlayerInventory().getItemInHand(), state, face);
        if (mainBlockClick == JavaClickRules.Step.STOPS) {
            end();
        }
    }

    /**
     * Called after the offhand's block click was sent. Ends the click where a Java client stops at it, such as a block
     * item that fails to be placed; the client then goes on with the item's use.
     */
    void offhandBlockClicked(BlockState state, Direction face) {
        if (followsJavaRules() && JavaClickRules.blockClick(session, HandSlot.OFFHAND, session.getPlayerInventory().getOffhand(), state, face) == JavaClickRules.Step.STOPS) {
            end();
        }
    }

    /**
     * The client sent the item use of this hand.
     */
    void itemStepTaken(HandSlot hand) {
        if (hand == HandSlot.MAINHAND) {
            mainItemStepTaken = true;
        }
    }

    private boolean javaStopsAtMainItemUse() {
        GeyserItemStack mainHand = session.getPlayerInventory().getItemInHand();
        if (mainHand.isEmpty() || (blockPosition != null && mainBlockClick != JavaClickRules.Step.GOES_ON)) {
            return false;
        }
        return JavaClickRules.itemUse(session, mainHand) == JavaClickRules.Step.STOPS;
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
            this.aimedBlockType = followsJavaRules() ? session.getGeyser().getWorldManager().blockAt(session, position).block() : null;
            this.aimedBlockFace = face;
            this.aimedCursorX = cursorX;
            this.aimedCursorY = cursorY;
            this.aimedCursorZ = cursorZ;
            this.aimedEntity = null;
            this.aimedViewPending = true;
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
            this.aimedViewPending = true;
        }
    }

    /**
     * Called after the main hand's block click, and the item use it may have sent along, were sent. Ends the click where
     * a Java client stops; where the client stopped but a Java client goes on, takes the rest of its steps.
     *
     * @param predictedSuccess whether the client predicted the click to succeed, after which it tries no more steps
     */
    void mainBlockClicked(BlockState state, boolean predictedSuccess) {
        if (blockPosition == null || !followsJavaRules()) {
            return;
        }
        GeyserItemStack mainHand = session.getPlayerInventory().getItemInHand();
        JavaClickRules.Step blockStep = JavaClickRules.blockStep(session, HandSlot.MAINHAND, mainHand, state, blockFace);
        mainBlockClick = JavaClickRules.blockClick(session, HandSlot.MAINHAND, mainHand, state, blockFace);
        if (mainBlockClick == JavaClickRules.Step.STOPS) {
            end();
            if (blockStep == JavaClickRules.Step.STOPS && mainHand.asItem() instanceof BlockItem
                && !BlockRegistries.INTERACTIVE.get().get(state.javaId())) {
                // The client may have placed the item where a Java client uses the block instead, such as a statue
                BlockUtils.restoreCorrectBlock(session, BlockUtils.getBlockPosition(blockPosition, blockFace),
                    session.getPlayerInventory().getHeldItemSlot());
            } else if (predictedSuccess && blockStep == JavaClickRules.Step.GOES_ON && BlockRegistries.INTERACTIVE.get().get(state.javaId())) {
                // The client may have used the block while sneaking with a tool, where a Java client uses the tool instead
                restoreClickedBlock();
            }
            return;
        }
        if (!predictedSuccess) {
            return;
        }
        if (JavaClickRules.toolYieldsToShield(session, HandSlot.MAINHAND, mainHand)) {
            // A Java client's tool leaves the block alone and raises the offhand shield instead. Only the block the
            // client changed is restored; the shield isn't raised, since the client shows no blocking.
            restoreClickedBlock();
            return;
        }
        if (mainBlockClick != JavaClickRules.Step.GOES_ON) {
            return;
        }

        // The client stopped where a Java client goes on with the main hand's item use and the offhand. What the
        // client changed by using the block or the item isn't changed by a Java client.
        restoreClickedBlock();
        end();
        if (!mainHand.isEmpty()) {
            if (mainItemUsedByBlockClick) {
                return;
            }
            JavaClickRules.Step use = JavaClickRules.itemUse(session, mainHand);
            useSkippedItem(Hand.MAIN_HAND, mainHand, use);
            if (use != JavaClickRules.Step.GOES_ON) {
                return;
            }
        }
        takeOffhandBlockSteps();
    }

    private void restoreClickedBlock() {
        BlockState state = session.getGeyser().getWorldManager().blockAt(session, blockPosition);
        ChunkUtils.updateBlockClientSide(session, state, blockPosition);
        if (state.block() instanceof DoorBlock && "lower".equals(state.getValue(Properties.DOUBLE_BLOCK_HALF))) {
            // The client opens both halves; restoring the upper half restores the lower one too
            Vector3i upperHalf = blockPosition.up();
            ChunkUtils.updateBlockClientSide(session, session.getGeyser().getWorldManager().blockAt(session, upperHalf), upperHalf);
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

    boolean wasItemUsedByBlockClick(HandSlot hand) {
        return hand == HandSlot.MAINHAND ? mainItemUsedByBlockClick : offhandItemUsedByBlockClick;
    }

    /**
     * @param item the item as it was when it was used
     * @param onCooldown whether the item was on cooldown when it was used
     * @param javaUse what a Java client's use of the item did, from the state before the use
     */
    public void mainItemUsed(GeyserItemStack item, boolean onCooldown, JavaClickRules.Step javaUse) {
        if (!followsJavaRules()) {
            return;
        }
        mainItemUsed = true;
        mainItem = item;
        mainItemOnCooldown = onCooldown;
        mainItemJavaUse = javaUse;
        if (javaUse == JavaClickRules.Step.STOPS) {
            // The client may go on with the offhand, for items it uses differently or not at all
            end();
        }
    }

    /**
     * The client stops after using a thrown item even when the use fails. A Java client goes on to the offhand when its
     * main hand use does not succeed, so the offhand steps are taken here, before the movement of the next tick.
     */
    public void onAuthInput(PlayerAuthInputPacket packet) {
        if (!followsJavaRules()) {
            return;
        }
        takeOffhandSteps(packet);

        viewPosition = packet.getPosition();
        viewRotation = packet.getRotation();
        if (aimedViewPending) {
            aimedViewPending = false;
            aimedViewPosition = viewPosition;
            aimedViewRotation = viewRotation;
        } else if (viewPosition.distanceSquared(aimedViewPosition) > MAX_AIMED_VIEW_MOVE * MAX_AIMED_VIEW_MOVE
                || Math.abs(viewRotation.getX() - aimedViewRotation.getX()) > MAX_AIMED_VIEW_TURN
                || Math.abs(MathUtils.wrapDegrees(viewRotation.getZ() - aimedViewRotation.getZ())) > MAX_AIMED_VIEW_TURN) {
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
        if (blockPosition != null || entity != null || !followsJavaRules()) {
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
        if (aimedBlock != null && session.getGeyser().getWorldManager().blockAt(session, aimedBlock).block() != aimedBlockType) {
            // A Java client would hit something else now, or nothing
            aimedBlock = null;
        }
        if (aimedBlock != null) {
            blockPosition = aimedBlock;
            blockFace = aimedBlockFace;
            cursorX = aimedCursorX;
            cursorY = aimedCursorY;
            cursorZ = aimedCursorZ;
            session.sendDownstreamGamePacket(new ServerboundUseItemOnPacket(aimedBlock, aimedBlockFace.mcpl(), Hand.MAIN_HAND,
                cursorX, cursorY, cursorZ, false, false, session.getWorldCache().nextPredictionSequence()));
            BlockState state = session.getGeyser().getWorldManager().blockAt(session, aimedBlock);
            mainBlockClick = JavaClickRules.blockClick(session, HandSlot.MAINHAND, session.getPlayerInventory().getItemInHand(), state, blockFace);
            if (mainBlockClick == JavaClickRules.Step.STOPS) {
                end();
                return false;
            }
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
            takeOffhandBlockSteps();
            return;
        }
        if (!offhand.isEmpty()) {
            useSkippedItem(Hand.OFF_HAND, offhand, JavaClickRules.itemUse(session, offhand));
        }
    }

    private void takeOffhandBlockSteps() {
        session.sendDownstreamGamePacket(new ServerboundUseItemOnPacket(blockPosition, blockFace.mcpl(), Hand.OFF_HAND,
            cursorX, cursorY, cursorZ, false, false, session.getWorldCache().nextPredictionSequence()));
        GeyserItemStack offhand = session.getPlayerInventory().getOffhand();
        BlockState state = session.getGeyser().getWorldManager().blockAt(session, blockPosition);
        if (JavaClickRules.blockClick(session, HandSlot.OFFHAND, offhand, state, blockFace) == JavaClickRules.Step.STOPS) {
            return;
        }
        if (!offhand.isEmpty()) {
            useSkippedItem(Hand.OFF_HAND, offhand, JavaClickRules.itemUse(session, offhand));
        }
    }

    /**
     * Sends the use of an item the client didn't use. An item a Java client would start using over time isn't used,
     * since the client never releases it; one whose use fails is, as a Java client sends that use too.
     */
    private void useSkippedItem(Hand hand, GeyserItemStack item, JavaClickRules.Step javaUse) {
        if (javaUse == JavaClickRules.Step.GOES_ON || !JavaClickRules.usesOverTime(session, item)) {
            session.useItem(hand);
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
        Equippable equippable = item.getComponent(DataComponentTypes.EQUIPPABLE);
        if (item.has(DataComponentTypes.CONSUMABLE) || (equippable != null && equippable.swappable())
            || item.is(Items.CARROT_ON_A_STICK) || item.is(Items.WARPED_FUNGUS_ON_A_STICK)) {
            // The client also eats when full in peaceful, swaps armor for an identical piece, and boosts the mob it
            // rides with an item on a stick. Java's eating and equipping fail there, and its client never boosts.
            return mainItemJavaUse == JavaClickRules.Step.GOES_ON;
        }
        return false;
    }
}
