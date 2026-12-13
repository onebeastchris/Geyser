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

package org.geysermc.geyser.gametest.mixin;

import org.spongepowered.asm.mixin.Mixin;

/**
 * Marks the classes whose right click code checks for a ServerLevel: the Java classes with a use or interact method
 * that does an instanceof check against ServerLevel. {@link org.geysermc.geyser.gametest.util.ClientSideMixinPlugin} makes those checks fail while
 * {@link org.geysermc.geyser.gametest.util.ClientSide} is active, as they would on a client.
 */
@Mixin(targets = {
    "net.minecraft.world.entity.AgeableMob",
    "net.minecraft.world.entity.Entity",
    "net.minecraft.world.entity.Mob",
    "net.minecraft.world.entity.animal.allay.Allay",
    "net.minecraft.world.entity.animal.armadillo.Armadillo",
    "net.minecraft.world.entity.animal.axolotl.Axolotl",
    "net.minecraft.world.entity.animal.cow.MushroomCow",
    "net.minecraft.world.entity.animal.equine.AbstractHorse",
    "net.minecraft.world.entity.animal.frog.Tadpole",
    "net.minecraft.world.entity.animal.golem.CopperGolem",
    "net.minecraft.world.entity.animal.golem.SnowGolem",
    "net.minecraft.world.entity.animal.happyghast.HappyGhast",
    "net.minecraft.world.entity.animal.panda.Panda",
    "net.minecraft.world.entity.animal.sheep.Sheep",
    "net.minecraft.world.entity.animal.sniffer.Sniffer",
    "net.minecraft.world.entity.decoration.ArmorStand",
    "net.minecraft.world.entity.decoration.Cushion",
    "net.minecraft.world.entity.monster.Creeper",
    "net.minecraft.world.entity.monster.cubemob.SulfurCube",
    "net.minecraft.world.entity.monster.piglin.Piglin",
    "net.minecraft.world.entity.monster.skeleton.Bogged",
    "net.minecraft.world.entity.npc.villager.Villager",
    "net.minecraft.world.entity.vehicle.boat.AbstractBoat",
    "net.minecraft.world.entity.vehicle.boat.AbstractChestBoat",
    "net.minecraft.world.entity.vehicle.minecart.MinecartChest",
    "net.minecraft.world.item.ArmorStandItem",
    "net.minecraft.world.item.BoatItem",
    "net.minecraft.world.item.BoneMealItem",
    "net.minecraft.world.item.BowItem",
    "net.minecraft.world.item.BrushItem",
    "net.minecraft.world.item.BucketItem",
    "net.minecraft.world.item.CrossbowItem",
    "net.minecraft.world.item.CushionItem",
    "net.minecraft.world.item.EggItem",
    "net.minecraft.world.item.EmptyMapItem",
    "net.minecraft.world.item.EndCrystalItem",
    "net.minecraft.world.item.EnderEyeItem",
    "net.minecraft.world.item.EnderpearlItem",
    "net.minecraft.world.item.ExperienceBottleItem",
    "net.minecraft.world.item.FireworkRocketItem",
    "net.minecraft.world.item.FishingRodItem",
    "net.minecraft.world.item.ItemStack",
    "net.minecraft.world.item.MapItem",
    "net.minecraft.world.item.MinecartItem",
    "net.minecraft.world.item.SnowballItem",
    "net.minecraft.world.item.SpawnEggItem",
    "net.minecraft.world.item.ThrowablePotionItem",
    "net.minecraft.world.item.TridentItem",
    "net.minecraft.world.item.WindChargeItem",
    "net.minecraft.world.level.block.AbstractFurnaceBlock",
    "net.minecraft.world.level.block.BarrelBlock",
    "net.minecraft.world.level.block.BeehiveBlock",
    "net.minecraft.world.level.block.BrewingStandBlock",
    "net.minecraft.world.level.block.CampfireBlock",
    "net.minecraft.world.level.block.ChestBlock",
    "net.minecraft.world.level.block.CommandBlock",
    "net.minecraft.world.level.block.ComposterBlock",
    "net.minecraft.world.level.block.DecoratedPotBlock",
    "net.minecraft.world.level.block.EnderChestBlock",
    "net.minecraft.world.level.block.PumpkinBlock",
    "net.minecraft.world.level.block.RespawnAnchorBlock",
    "net.minecraft.world.level.block.ShulkerBoxBlock",
    "net.minecraft.world.level.block.SignBlock",
    "net.minecraft.world.level.block.StructureBlock",
    "net.minecraft.world.level.block.SweetBerryBushBlock",
    "net.minecraft.world.level.block.TestBlock",
    "net.minecraft.world.level.block.TntBlock",
    "net.minecraft.world.level.block.VaultBlock"
})
public abstract class ServerLevelChecksMixin {
}
