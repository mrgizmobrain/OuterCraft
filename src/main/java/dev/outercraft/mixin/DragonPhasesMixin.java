package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.phases.DragonLandingApproachPhase;
import net.minecraft.world.entity.boss.enderdragon.phases.DragonTakeoffPhase;

/**
 * Where the dragon heads, landing and taking off, is given round the End's middle (0, 0): for another galaxy's dragon
 * on its island in home's End (see GalaxyFights), round its island's middle instead.
 */
@Mixin({DragonLandingApproachPhase.class, DragonTakeoffPhase.class})
abstract class DragonPhasesMixin {
	@WrapOperation(method = "findNewTarget",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/boss/enderdragon/EnderDragon;findClosestNode(DDD)I"))
	private int outercraft$roundItsIsland(EnderDragon dragon, double x, double y, double z, Operation<Integer> original) {
		return original.call(dragon, x + dragon.getFightOrigin().getX(), y, z + dragon.getFightOrigin().getZ());
	}
}
