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

package org.geysermc.geyser.entity.type;

import lombok.Getter;
import net.kyori.adventure.text.Component;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.cloudburstmc.math.imaginary.Quaternionf;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.geysermc.geyser.entity.CustomBedrockEntityDefinition;
import org.geysermc.geyser.entity.VanillaEntities;
import org.geysermc.geyser.entity.properties.GeyserEntityProperties;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.impl.entity.HitboxImpl;
import org.geysermc.geyser.session.cache.MapLoader;
import org.geysermc.geyser.translator.item.ItemTranslator;
import org.geysermc.geyser.translator.text.MessageTranslator;
import org.geysermc.geyser.util.InteractionResult;
import org.geysermc.geyser.util.InteractiveTag;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.MetadataTypes;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ObjectEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.object.Direction;
import org.geysermc.mcprotocollib.protocol.data.game.entity.player.Hand;
import org.geysermc.mcprotocollib.protocol.data.game.entity.type.EntityType;
import org.geysermc.mcprotocollib.protocol.data.game.item.ItemStack;
import org.geysermc.mcprotocollib.protocol.data.game.item.component.DataComponentTypes;

import java.util.List;

/**
 * Bedrock's own item frame is a block, so it can't be invisible and can't share its block space. This one is an entity of
 * the integrated pack that draws the wood and maps, and an item display in the same place that draws other items.
 */
public class ItemFrameDisplayEntity extends HangingEntity {
    /**
     * The wood: 0 for nothing, or 1 plus the side, plus 6 for a glowing frame, plus 12 for the wood behind a map.
     */
    private static final IntProperty FRAME = HeldDisplayEntity.integer("frame");
    /**
     * 0 for nothing, or 1 plus Bedrock's id of the map.
     */
    private static final IntProperty MAP = HeldDisplayEntity.integer("map");
    /**
     * The side, plus 6 for each quarter turn, plus 24 for a map without wood, plus 48 for one in a glowing frame.
     */
    private static final IntProperty MAP_PLACEMENT = HeldDisplayEntity.integer("map_placement");
    /**
     * Java's id of the display context that item frames use.
     */
    private static final byte FIXED = 8;
    private static final int FULL_LIGHT = 15 << 4 | 15 << 20;

    @Getter
    private Direction direction = Direction.SOUTH; // Like on Java, the spawn packet corrects this
    @Getter
    private int rotation;
    private boolean invisible;
    private @Nullable ItemStack heldItem;
    @Getter
    private MapLoader.@Nullable Picture picture;
    private @Nullable ItemDisplayEntity item;

    public ItemFrameDisplayEntity(EntitySpawnContext context) {
        super(context);
        // The models are already turned
        yaw = pitch = headYaw = 0;
    }

    public static CustomBedrockEntityDefinition createDefinition() {
        GeyserEntityProperties.Builder properties = new GeyserEntityProperties.Builder("geysermc:item_frame");
        properties.add(FRAME);
        properties.add(MAP);
        properties.add(MAP_PLACEMENT);
        return new CustomBedrockEntityDefinition(IdentifierImpl.parse("geysermc:item_frame"), properties.build());
    }

    @Override
    protected void initializeMetadata() {
        super.initializeMetadata();
        setFlag(EntityFlag.HAS_GRAVITY, false);
        setFlag(EntityFlag.HAS_COLLISION, false);
    }

    @Override
    public void addAdditionalSpawnData(AddEntityPacket addEntityPacket) {
        addEntityPacket.getMetadata().remove(EntityDataTypes.COLOR); // Would color the wood
    }

    /**
     * The middle of the block space, which is also where Java takes the light from.
     */
    @Override
    public Vector3f bedrockPosition() {
        return position.floor().add(0.5f, 0.5f, 0.5f);
    }

    @Override
    public void setDirection(Direction direction) {
        this.direction = direction;
    }

    @Override
    protected void setInvisible(boolean value) {
        invisible = value;
    }

    public void setItemRotation(IntEntityMetadata entityMetadata) {
        rotation = entityMetadata.getPrimitiveValue();
    }

    public void setItemInFrame(EntityMetadata<ItemStack, ?> entityMetadata) {
        heldItem = entityMetadata.getValue();
        Integer map = heldItem == null || heldItem.getDataComponentsPatch() == null ? null : heldItem.getDataComponentsPatch().get(DataComponentTypes.MAP_ID);
        setPicture(map == null ? null : session.getMapLoader().picture(map));
        if (heldItem == null || picture != null) {
            removeItem();
            return;
        }
        if (item == null) {
            item = new ItemDisplayEntity(EntitySpawnContext.inherited(session, VanillaEntities.ITEM_DISPLAY, this, bedrockPosition()));
            item.setContext(new ByteEntityMetadata(0, MetadataTypes.BYTE, FIXED));
            item.setScale(new ObjectEntityMetadata<>(0, MetadataTypes.VECTOR3, Vector3f.from(0.5f)));
            if (isGlowing()) {
                item.setBrightness(new IntEntityMetadata(0, MetadataTypes.INT, FULL_LIGHT));
            }
            item.spawnEntity();
        }
        item.setItem(entityMetadata);
    }

    private void setPicture(MapLoader.@Nullable Picture newPicture) {
        if (newPicture == picture) {
            return;
        }
        if (picture != null) {
            session.getMapLoader().removeFrame(this);
        }
        picture = newPicture;
        if (picture != null) {
            session.getMapLoader().addFrame(this);
        }
    }

    private void removeItem() {
        if (item != null) {
            item.despawnEntity();
            item = null;
        }
    }

    @Override
    public void spawnEntity() {
        updateFrame();
        super.spawnEntity();
    }

    @Override
    public void updateBedrockMetadata() {
        updateFrame();
        super.updateBedrockMetadata();
    }

    @Override
    public void despawnEntity() {
        setPicture(null);
        removeItem();
        super.despawnEntity();
    }

    private void updateFrame() {
        int side = direction.ordinal();
        FRAME.apply(propertyManager, invisible ? 0 : 1 + side + (isGlowing() ? 6 : 0) + (picture != null ? 12 : 0));
        MAP.apply(propertyManager, picture != null && picture.isLoaded() ? 1 + picture.getId() : 0);
        // The block that loads the map has wood, so the map has to be in front of that while it's there
        boolean onWall = invisible && session.getItemFrameCache().get(getBlockPosition()) != this;
        MAP_PLACEMENT.apply(propertyManager, side + rotation % 4 * 6 + (onWall ? 24 : 0) + (isGlowing() ? 48 : 0));

        // Java's box. The entity has no size of its own, as the client would draw a shadow
        float width = picture != null ? 1 : 0.75f;
        Vector3f facing = org.geysermc.geyser.level.physics.Direction.fromMCPL(direction).getUnitVector().toFloat();
        Vector3f halfSize = Vector3f.from(width).sub(facing.abs().mul(width - 0.0625f)).div(2);
        Vector3f offset = facing.mul(-0.46875f);
        Vector3f center = bedrockPosition().add(offset);
        metadata.put(EntityDataTypes.HITBOX, HitboxImpl.toNbtMap(List.of(new HitboxImpl(center.sub(halfSize), center.add(halfSize), offset))));

        // Java only labels the item, and only one with a custom name
        Component label = ItemTranslator.getJavaCustomName(heldItem == null ? null : heldItem.getDataComponentsPatch());
        metadata.put(EntityDataTypes.NAME, label == null ? "" : MessageTranslator.convertMessage(label, session.locale()));

        if (item != null) {
            // On the wood, or on the wall behind it
            item.setTranslation(new ObjectEntityMetadata<>(0, MetadataTypes.VECTOR3, facing.mul(invisible ? -0.5f : -0.4375f)));
            item.setLeftRotation(new ObjectEntityMetadata<>(0, MetadataTypes.QUATERNION, itemRotation(direction, rotation)));
            item.updateBedrockMetadata();
        }
    }

    public Vector3i getBlockPosition() {
        return position.toInt();
    }

    public boolean isGlowing() {
        return javaDefinition.is(EntityType.GLOW_ITEM_FRAME);
    }

    /**
     * How an item display has to turn its item to look like Java's frame. It already does a half turn by itself.
     */
    static Quaternionf itemRotation(Direction direction, int rotation) {
        Quaternionf side = switch (direction) {
            case DOWN -> Quaternionf.fromAngleDegAxis(90, 1, 0, 0);
            case UP -> Quaternionf.fromAngleDegAxis(-90, 1, 0, 0);
            case NORTH -> Quaternionf.fromAngleDegAxis(180, 0, 1, 0);
            case SOUTH -> Quaternionf.IDENTITY;
            case WEST -> Quaternionf.fromAngleDegAxis(-90, 0, 1, 0);
            case EAST -> Quaternionf.fromAngleDegAxis(90, 0, 1, 0);
        };
        return side.mul(Quaternionf.fromAngleDegAxis(-45 * rotation, 0, 0, 1));
    }

    @Override
    protected InteractiveTag testInteraction(Hand hand) {
        // Touch players need a button to use an entity
        return interact(hand).consumesAction() ? InteractiveTag.USE : InteractiveTag.NONE;
    }

    @Override
    public InteractionResult interact(Hand hand) {
        return heldItem == null && session.getPlayerInventory().getItemInHand(hand).isEmpty() ? InteractionResult.PASS : InteractionResult.SUCCESS;
    }
}
