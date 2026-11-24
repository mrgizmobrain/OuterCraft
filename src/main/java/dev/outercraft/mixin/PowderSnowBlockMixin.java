package dev.outercraft.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.GiantGas;

/**
 * Powder snow holds anything in it back to a slow sink; a gas giant's deck of cloud is powder snow,
 * and lets it sink {@link GiantGas#DECK_SINKING} times as fast, so dropping through to the sky under
 * it does not take long. Sideways it holds as the game's does.
 */
@Mixin(PowderSnowBlock.class)
abstract class PowderSnowBlockMixin {
	@ModifyArg(method = "entityInside", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/Entity;makeStuckInBlock(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/phys/Vec3;)V"), index = 1)
	private Vec3 outercraft$sinkFasterThroughAGiantsDeck(Vec3 held, @Local(argsOnly = true) Level level, @Local(argsOnly = true) Entity entity) {
		return GiantGas.onGiant(level, entity.getX(), entity.getZ()) ? new Vec3(held.x, held.y * GiantGas.DECK_SINKING, held.z) : held;
	}
}
