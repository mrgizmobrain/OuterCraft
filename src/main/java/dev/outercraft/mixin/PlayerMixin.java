package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * "Is this block within reach?" for a block on a neighbouring planet face: measured from where the
 * player's eyes would be in that face's map, not across the thousands of blocks between the maps.
 * Covers breaking, placing, picking and keeping a chest open.
 */
@Mixin(Player.class)
abstract class PlayerMixin {
	@ModifyExpressionValue(
			method = "isWithinBlockInteractionRange",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$reachAcrossFaces(Vec3 eye, BlockPos pos, double buffer) {
		return UniverseDimension.is(((Player) (Object) this).level()) ? Seams.mapInto(eye, pos.getX(), pos.getZ()) : eye;
	}
}
