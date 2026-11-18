package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * The server only sends an entity to players within a certain distance of it. An entity in another
 * frame of the same body (a neighbouring planet face, or the space above) can be physically close
 * but thousands of blocks away in world coordinates, so this measures the distance from where the
 * player <em>would be</em> in the entity's own plot.
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
abstract class TrackedEntityMixin {
	@Shadow
	@Final
	Entity entity;

	@ModifyExpressionValue(
			method = "updatePlayer",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;position()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$measureAcrossFrames(Vec3 playerPosition, ServerPlayer player) {
		return UniverseDimension.is(entity.level()) ? Seams.mapInto(playerPosition, entity.getX(), entity.getZ()) : playerPosition;
	}
}
