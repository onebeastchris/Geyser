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

import org.cloudburstmc.math.imaginary.Quaternionf;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.geysermc.geyser.entity.CustomBedrockEntityDefinition;
import org.geysermc.geyser.entity.properties.GeyserEntityProperties;
import org.geysermc.geyser.entity.properties.type.FloatProperty;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.properties.type.PropertyType;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.registry.type.DisplayModel;
import org.geysermc.geyser.registry.type.ItemDisplay;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.FloatEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;

/**
 * An item or block display. On Bedrock it is a custom entity. It either shows a model of the integrated pack or holds the
 * item in its main hand. Geyser only passes on Java's values as entity properties; the pack interpolates and applies them.
 */
public abstract class HeldDisplayEntity extends DisplayBaseEntity implements Tickable {
    private static final FloatProperty[] TRANSLATION = vector("translation", 0);
    private static final FloatProperty[] SCALE = vector("scale", 1);
    private static final FloatProperty[] LEFT_ROTATION = quaternion("left_rotation");
    private static final FloatProperty[] RIGHT_ROTATION = quaternion("right_rotation");
    private static final FloatProperty[] ENTITY_ROTATION = {decimal("yaw", 0), decimal("pitch", 0)};
    private static final FloatProperty[] MODEL = {decimal("model_x", 0), decimal("model_y", 0),
        decimal("model_offset_x", 0), decimal("model_offset_y", 0), decimal("model_offset_z", 0)};
    /**
     * The billboard, plus 4 times the light. Item displays have no property left for the light.
     */
    private static final IntProperty BILLBOARD = integer("billboard");
    private static final IntProperty DURATION = integer("duration");
    private static final IntProperty TELEPORT_DURATION = integer("teleport_duration");
    private static final IntProperty HAND = integer("hand");
    private static final IntProperty DISPLAY_MODEL = integer("model");
    private static final IntProperty TEXTURES = integer("textures");
    // A decimal, as integer properties shouldn't go above a million
    private static final FloatProperty ANIMATION = decimal("animation", 10_000_000, 0, 0);
    private static final FloatProperty TINT = decimal("tint", 0xFFFFFF, 0, 0xFFFFFF);
    /**
     * The interpolation delay times 8, plus a counter. Java restarts the interpolation whenever it receives a delay, even an
     * unchanged one.
     */
    private static final IntProperty START = integer("start");
    /**
     * Counts up when something changes, so the pack doesn't have to read every value in every frame.
     */
    private static final IntProperty REVISION = integer("revision");

    private int restarts;
    private int revision;
    private int teleportDuration;
    private int billboard;
    private int light;
    private ItemData heldItem = ItemData.AIR;
    private ItemDisplay.Hand hand;
    private BlockDisplayPose pose;
    private DisplayModel model;

    // Not initialized here: this is set while the super constructor runs
    private Vector3f shownPosition;
    private int stepsLeft;

    protected HeldDisplayEntity(EntitySpawnContext context) {
        super(context);
        setDisplayDataDirty(); // The pack has no values before the first revision, not even for an empty display
    }

    public static CustomBedrockEntityDefinition createDefinition(String identifier, PropertyType<?, ?>... additional) {
        GeyserEntityProperties.Builder properties = new GeyserEntityProperties.Builder(identifier);
        for (FloatProperty[] group : new FloatProperty[][] {TRANSLATION, SCALE, LEFT_ROTATION, RIGHT_ROTATION, ENTITY_ROTATION, MODEL, {TINT, ANIMATION}}) {
            for (FloatProperty property : group) {
                properties.add(property);
            }
        }
        for (IntProperty property : new IntProperty[] {BILLBOARD, DURATION, TELEPORT_DURATION, HAND, DISPLAY_MODEL, TEXTURES, START, REVISION}) {
            properties.add(property);
        }
        for (PropertyType<?, ?> property : additional) {
            properties.add(property);
        }
        return new CustomBedrockEntityDefinition(IdentifierImpl.parse(identifier), properties.build());
    }

    private static FloatProperty[] vector(String name, float defaultValue) {
        return new FloatProperty[] {decimal(name + "_x", defaultValue), decimal(name + "_y", defaultValue), decimal(name + "_z", defaultValue)};
    }

    private static FloatProperty[] quaternion(String name) {
        return new FloatProperty[] {decimal(name + "_x", 0), decimal(name + "_y", 0), decimal(name + "_z", 0), decimal(name + "_w", 1)};
    }

    private static FloatProperty decimal(String name, float defaultValue) {
        return decimal(name, 1_000_000, -1_000_000, defaultValue);
    }

    private static FloatProperty decimal(String name, float max, float min, float defaultValue) {
        return new FloatProperty(IdentifierImpl.of("geysermc", name), max, min, defaultValue);
    }

    protected static IntProperty integer(String name) {
        return new IntProperty(IdentifierImpl.of("geysermc", name), 1_000_000, -1_000_000, 0);
    }

    private void apply(FloatProperty[] properties, float... values) {
        for (int i = 0; i < properties.length; i++) {
            properties[i].apply(propertyManager, values[i]);
        }
    }

    private void applyTransformation(FloatProperty[] properties, float... values) {
        apply(properties, values);
        setDisplayDataDirty();
    }

    @Override
    protected void initializeMetadata() {
        super.initializeMetadata();
        setFlag(EntityFlag.HAS_GRAVITY, false);
        setFlag(EntityFlag.HAS_COLLISION, false);
        shownPosition = position;
        apply(ENTITY_ROTATION, yaw, pitch);
    }

    @Override
    public void addAdditionalSpawnData(AddEntityPacket addEntityPacket) {
        // The pack turns the display. The client would clamp and smooth the rotation of a mob
        addEntityPacket.setRotation(Vector2f.ZERO);
        addEntityPacket.setHeadRotation(0);
        addEntityPacket.setBodyRotation(0);
        // Would replace the tint
        addEntityPacket.getMetadata().remove(EntityDataTypes.COLOR);
    }

    protected void showModel(DisplayModel model) {
        show(ItemData.AIR, ItemDisplay.Hand.BLOCK, new BlockDisplayPose(model.x(), model.y(), Vector3f.ZERO), model);
    }

    protected void showItem(ItemData item, ItemDisplay.Hand hand, BlockDisplayPose pose) {
        show(item, hand, pose, DisplayModel.NONE);
    }

    private void show(ItemData item, ItemDisplay.Hand hand, BlockDisplayPose pose, DisplayModel model) {
        if (hand != this.hand || !pose.equals(this.pose) || !model.equals(this.model)) {
            this.hand = hand;
            this.pose = pose;
            this.model = model;
            HAND.apply(propertyManager, hand.ordinal());
            apply(MODEL, pose.x(), pose.y(), pose.offset().getX(), pose.offset().getY(), pose.offset().getZ());
            DISPLAY_MODEL.apply(propertyManager, model.model());
            TEXTURES.apply(propertyManager, model.textures());
            TINT.apply(propertyManager, (float) model.tint());
            ANIMATION.apply(propertyManager, (float) model.animation());
            setDisplayDataDirty();
        }

        if (item.equals(heldItem)) {
            return;
        }
        heldItem = item;
        MobEquipmentPacket packet = new MobEquipmentPacket();
        packet.setRuntimeEntityId(geyserId);
        packet.setItem(item);
        packet.setHotbarSlot(-1);
        packet.setInventorySlot(0);
        packet.setContainerId(ContainerId.INVENTORY);
        session.sendUpstreamPacket(packet);
    }

    @Override
    public void updateBedrockMetadata() {
        if (valid && isDisplayDataDirty()) {
            // Never 0, that's what the pack starts with
            revision = revision % 1_000_000 + 1;
            REVISION.apply(propertyManager, revision);
            clearDisplayDataDirty();
        }
        super.updateBedrockMetadata();
    }

    @Override
    public void setTranslation(EntityMetadata<Vector3f, ?> metadata) {
        Vector3f value = metadata.getValue();
        applyTransformation(TRANSLATION, value.getX(), value.getY(), value.getZ());
    }

    @Override
    public void setScale(EntityMetadata<Vector3f, ?> metadata) {
        Vector3f value = metadata.getValue();
        applyTransformation(SCALE, value.getX(), value.getY(), value.getZ());
    }

    @Override
    public void setLeftRotation(EntityMetadata<Quaternionf, ?> metadata) {
        Quaternionf value = metadata.getValue();
        applyTransformation(LEFT_ROTATION, value.getX(), value.getY(), value.getZ(), value.getW());
    }

    @Override
    public void setRightRotation(EntityMetadata<Quaternionf, ?> metadata) {
        Quaternionf value = metadata.getValue();
        applyTransformation(RIGHT_ROTATION, value.getX(), value.getY(), value.getZ(), value.getW());
    }

    @Override
    public void setBillboard(ByteEntityMetadata metadata) {
        billboard = Billboard.getById(metadata.getPrimitiveValue()).ordinal();
        BILLBOARD.apply(propertyManager, billboard + 4 * light);
        setDisplayDataDirty();
    }

    @Override
    public void setBrightness(IntEntityMetadata metadata) {
        light = light(metadata.getPrimitiveValue());
        BILLBOARD.apply(propertyManager, billboard + 4 * light);
        setDisplayDataDirty();
    }

    /**
     * @param brightness Java's override: the block light from bit 4 and the sky light from bit 20, or -1 for the light of the world
     * @return 0 for the light of the world, or 1 + block light + 16 * sky light
     */
    private static int light(int brightness) {
        return brightness == -1 ? 0 : 1 + (brightness >> 4 & 15) + 16 * (brightness >> 20 & 15);
    }

    @Override
    public void setInterpolationDelay(IntEntityMetadata metadata) {
        int delay = Math.clamp(metadata.getPrimitiveValue(), -100_000, 100_000); // Properties shouldn't go above a million
        START.apply(propertyManager, delay * 8 + (++restarts & 7));
    }

    @Override
    public void setInterpolationDuration(IntEntityMetadata metadata) {
        // Doesn't count as a change: Java keeps the running interpolation too
        DURATION.apply(propertyManager, Math.clamp(metadata.getPrimitiveValue(), 0, 1_000_000));
    }

    @Override
    public void setTeleportDuration(IntEntityMetadata metadata) {
        teleportDuration = Math.clamp(metadata.getPrimitiveValue(), 0, 1_000_000);
        TELEPORT_DURATION.apply(propertyManager, teleportDuration);
    }

    @Override
    public void setViewDistance(FloatEntityMetadata metadata) {
        // Java never draws a display with a view range of 0. Other ranges aren't supported
        setScale(metadata.getPrimitiveValue() == 0 ? 0f : 1f);
    }

    @Override
    protected void setInvisible(boolean value) {
        // Java still draws invisible displays
    }

    @Override
    public void moveRelativeRaw(double relX, double relY, double relZ, float yaw, float pitch, float headYaw, boolean isOnGround) {
        moveAbsoluteRaw(position.add(relX, relY, relZ), yaw, pitch, headYaw, isOnGround, false);
    }

    @Override
    public void moveAbsoluteRaw(Vector3f position, float yaw, float pitch, float headYaw, boolean isOnGround, boolean teleported) {
        if (yaw != this.yaw || pitch != this.pitch) {
            setYaw(yaw);
            setPitch(pitch);
            apply(ENTITY_ROTATION, yaw, pitch);
            updateBedrockEntityProperties();
        }
        if (!position.equals(this.position)) {
            setPosition(position);
            // The client takes 3 ticks for every move, so a longer one is sent in steps that end 2 ticks early
            stepsLeft = Math.max(1, teleportDuration - 2);
            if (stepsLeft == 1) {
                tick(); // Otherwise the session's next tick sends the first step
            }
        }
    }

    @Override
    public void tick() {
        if (stepsLeft > 0) {
            shownPosition = shownPosition.add(position.sub(shownPosition).div(stepsLeft--));
            super.moveAbsoluteRaw(position, yaw, pitch, headYaw, isOnGround(), teleportDuration == 0);
        }
    }

    @Override
    public Vector3f bedrockPosition() {
        return shownPosition;
    }

    @Override
    public Vector3f bedrockRotation() {
        return Vector3f.ZERO;
    }
}
