package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.dimension.end.EnderDragonFight;

import dev.outercraft.galaxy.GalaxyFights;

/**
 * Another galaxy's dragon, on its island in home's End (see GalaxyFights): the points it flies round and between are
 * round its island's middle, as home's are round the End's (the game's are always round 0, 0); and loaded again with
 * the world, it is told its fight and where it is (neither is saved with it).
 */
@Mixin(EnderDragon.class)
abstract class EnderDragonMixin {
	@Shadow
	public abstract BlockPos getFightOrigin();

	@Shadow
	public abstract EnderDragonFight getDragonFight();

	@ModifyArg(method = "findClosestNode()I", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;<init>(III)V"), index = 0)
	private int outercraft$nodeGroundX(int x) {
		return x + getFightOrigin().getX();
	}

	@ModifyArg(method = "findClosestNode()I", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;<init>(III)V"), index = 2)
	private int outercraft$nodeGroundZ(int z) {
		return z + getFightOrigin().getZ();
	}

	@ModifyArg(method = "findClosestNode()I", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/Node;<init>(III)V"), index = 0)
	private int outercraft$nodeX(int x) {
		return x + getFightOrigin().getX();
	}

	@ModifyArg(method = "findClosestNode()I", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/pathfinder/Node;<init>(III)V"), index = 2)
	private int outercraft$nodeZ(int z) {
		return z + getFightOrigin().getZ();
	}

	@Inject(method = "aiStep", at = @At("HEAD"))
	private void outercraft$findItsFight(CallbackInfo ci) {
		EnderDragon self = (EnderDragon) (Object) this;

		if (getDragonFight() == null && self.level() instanceof ServerLevel level && (level.getDragonFight() == null || !self.getUUID().equals(level.getDragonFight().dragonUUID()))) {
			GalaxyFights.adopt(level, self);
		}
	}
}
