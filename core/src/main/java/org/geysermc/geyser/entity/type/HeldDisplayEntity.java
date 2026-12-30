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
import org.cloudburstmc.protocol.bedrock.data.entity.EntityLinkData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ContainerId;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket;
import org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.geysermc.geyser.entity.BedrockEntityDefinition;
import org.geysermc.geyser.entity.CustomBedrockEntityDefinition;
import org.geysermc.geyser.entity.properties.GeyserEntityProperties;
import org.geysermc.geyser.entity.properties.type.FloatProperty;
import org.geysermc.geyser.entity.properties.type.IntProperty;
import org.geysermc.geyser.entity.properties.type.PropertyType;
import org.geysermc.geyser.entity.spawn.EntitySpawnContext;
import org.geysermc.geyser.impl.IdentifierImpl;
import org.geysermc.geyser.registry.type.DisplayModel;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.EntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.Pose;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.ByteEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.FloatEntityMetadata;
import org.geysermc.mcprotocollib.protocol.data.game.entity.metadata.type.IntEntityMetadata;

import java.util.List;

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
    private static final FloatProperty[] MODEL_ROTATION = {decimal("model_x", 0), decimal("model_y", 0)};
    private static final IntProperty BILLBOARD = integer("billboard");
    /**
     * 0 for the light of the world, or 1 + block light + 16 * sky light.
     */
    private static final IntProperty LIGHT = integer("light");
    private static final IntProperty DURATION = integer("duration");
    private static final IntProperty TELEPORT_DURATION = integer("teleport_duration");
    /**
     * How the client holds the item, or a bit for each part of the model to show. A display never has both, so the pack reads
     * them from the same property.
     */
    private static final IntProperty HAND_OR_PARTS = integer("hand");
    private static final IntProperty MODEL = integer("model");
    private static final IntProperty TEXTURES = integer("textures");
    // Decimals, because Geyser warns about integer properties above a million. Both are exact up to 2^24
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

    private final BedrockEntityDefinition normalDefinition = bedrockDefinition;
    private final BedrockEntityDefinition litDefinition;
    private int restarts;
    private int revision;
    private int teleportDuration;
    private ItemData heldItem = ItemData.AIR;
    private int handOrParts;
    private DisplayModel model = DisplayModel.NONE;
    private Vector3f shownPosition = position;
    private int stepsLeft;
    private float shadowRadius;
    private boolean castsShadow = true;
    private boolean bright;
    private boolean invisible;

    protected HeldDisplayEntity(EntitySpawnContext context, BedrockEntityDefinition litDefinition) {
        super(context);
        // Extensions can replace the entity
        this.litDefinition = bedrockDefinition == javaDefinition.defaultBedrockDefinition() ? litDefinition : bedrockDefinition;
        metadata.keepSent();
        setDisplayDataDirty(); // The pack has no values before the first revision, not even for an empty display
    }

    public static CustomBedrockEntityDefinition createDefinition(String identifier, PropertyType<?, ?>... additional) {
        GeyserEntityProperties.Builder properties = new GeyserEntityProperties.Builder(identifier);
        for (FloatProperty[] group : new FloatProperty[][] {TRANSLATION, SCALE, LEFT_ROTATION, RIGHT_ROTATION, ENTITY_ROTATION, MODEL_ROTATION, {TINT, ANIMATION}}) {
            for (FloatProperty property : group) {
                properties.add(property);
            }
        }
        for (IntProperty property : new IntProperty[] {BILLBOARD, LIGHT, DURATION, TELEPORT_DURATION, HAND_OR_PARTS, MODEL, TEXTURES, START, REVISION}) {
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
            // Servers can send any number, but the client was only told about this range
            properties[i].apply(propertyManager, Float.isNaN(values[i]) ? 0 : Math.clamp(values[i], -1_000_000, 1_000_000));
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
        apply(ENTITY_ROTATION, yaw, pitch);
    }

    @Override
    protected Vector3f spawnPosition(Vector3f packetPosition) {
        if (vehicle != null) {
            return super.spawnPosition(vehicle.position()); // Java doesn't move passengers, so the own position is where the ride began
        }
        return shownPosition = super.spawnPosition(packetPosition);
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
        show(ItemData.AIR, model.parts(), model);
    }

    protected void showItem(ItemData item, int hand) {
        show(item, hand, DisplayModel.NONE);
    }

    private void show(ItemData item, int handOrParts, DisplayModel model) {
        if (handOrParts != this.handOrParts || !model.equals(this.model)) {
            this.handOrParts = handOrParts;
            this.model = model;
            HAND_OR_PARTS.apply(propertyManager, handOrParts);
            apply(MODEL_ROTATION, model.x(), model.y());
            MODEL.apply(propertyManager, model.model());
            TEXTURES.apply(propertyManager, model.textures());
            TINT.apply(propertyManager, (float) model.tint());
            ANIMATION.apply(propertyManager, (float) model.animation());
            setDisplayDataDirty();
        }

        if (!item.equals(heldItem)) {
            heldItem = item;
            sendHeldItem();
        }
    }

    private void sendHeldItem() {
        MobEquipmentPacket packet = new MobEquipmentPacket();
        packet.setRuntimeEntityId(geyserId);
        packet.setItem(heldItem);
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
        // The client only has two kinds of light for a held item, and the type of the entity decides which
        BedrockEntityDefinition definition = bright && !heldItem.equals(ItemData.AIR) ? litDefinition : normalDefinition;
        // If the client loses the vehicle of its own player, it tells the server that the player got off
        if (valid && definition != bedrockDefinition && session.getPlayerEntity().getVehicle() != this) {
            bedrockDefinition = definition;
            respawn();
        }
        super.updateBedrockMetadata();
    }

    /**
     * Java doesn't know about this, so the client gets everything again that it knew about the display.
     */
    private void respawn() {
        RemoveEntityPacket packet = new RemoveEntityPacket();
        packet.setUniqueEntityId(geyserId);
        session.sendUpstreamPacket(packet);

        metadata.resend();
        propertyManager.resend();
        spawnEntity();
        sendHeldItem();
        if (vehicle != null) {
            sendLink(vehicle, this);
        }
        for (Entity passenger : passengers) {
            sendLink(this, passenger);
        }
        session.getCameraData().onEntityRespawned(this);
    }

    private void sendLink(Entity vehicle, Entity passenger) {
        EntityLinkData.Type type = vehicle.getPassengers().indexOf(passenger) == 0 ? EntityLinkData.Type.RIDER : EntityLinkData.Type.PASSENGER;
        SetEntityLinkPacket packet = new SetEntityLinkPacket();
        packet.setEntityLink(new EntityLinkData(vehicle.geyserId(), passenger.geyserId(), type, false, false, 0f));
        session.sendUpstreamPacket(packet);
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
        BILLBOARD.apply(propertyManager, Billboard.getById(metadata.getPrimitiveValue()).ordinal());
        setDisplayDataDirty();
    }

    @Override
    public void setBrightness(IntEntityMetadata metadata) {
        // The block light starts at bit 4 and the sky light at bit 20, -1 is the light of the world
        int brightness = metadata.getPrimitiveValue();
        LIGHT.apply(propertyManager, brightness == -1 ? 0 : 1 + (brightness >> 4 & 15) + 16 * (brightness >> 20 & 15));
        bright = brightness != -1 && (brightness >> 4 & 15) >= 8;
        setDisplayDataDirty();
    }

    @Override
    public void setShadowRadius(FloatEntityMetadata metadata) {
        float radius = metadata.getPrimitiveValue();
        shadowRadius = radius > 0 ? Math.min(radius, 32) : 0; // Also 0 if it isn't a number
        updateShadow();
    }

    @Override
    public void setShadowStrength(FloatEntityMetadata metadata) {
        castsShadow = metadata.getPrimitiveValue() > 0;
        updateShadow();
    }

    /**
     * The radius of the client's shadow is 0.75 times the width of the entity. All of its shadows are equally dark.
     */
    private void updateShadow() {
        setBoundingBoxWidth(castsShadow && !invisible ? shadowRadius / 0.75f : 0);
    }

    @Override
    protected void setDimensionsFromPose(Pose pose) {
        updateShadow(); // The size isn't used for anything else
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
        // Java still draws invisible displays, only without a shadow
        invisible = value;
        updateShadow();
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
        if (!position.equals(this.position) || stepsLeft == 0 && !position.equals(shownPosition)) {
            setPosition(position);
            // The client takes 3 ticks for every move, so a longer one is sent in steps that end 2 ticks early
            stepsLeft = teleported ? 1 : Math.max(1, teleportDuration - 2);
            if (stepsLeft == 1) {
                step(teleported || teleportDuration == 0); // Otherwise the session's next tick sends the first step
            }
        }
    }

    @Override
    public void tick() {
        if (stepsLeft > 0) {
            step(false);
        }
    }

    private void step(boolean teleported) {
        shownPosition = stepsLeft == 1 ? position : shownPosition.add(position.sub(shownPosition).div(stepsLeft));
        stepsLeft--;
        super.moveAbsoluteRaw(position, yaw, pitch, headYaw, isOnGround(), teleported);
    }

    @Override
    public void setVehicle(Entity vehicle) {
        if (vehicle == null && this.vehicle != null) {
            shownPosition = this.vehicle.position(); // The next move starts there, not where the ride began
        }
        super.setVehicle(vehicle);
    }

    @Override
    public void setPassengers(List<Entity> passengers) {
        super.setPassengers(passengers);
        updateBedrockMetadata(); // The respawn may have waited for the player to get off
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
