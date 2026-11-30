package dev.outercraft.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BaseSpawner;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.SpawnData;

import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.Dungeons;

/** Creeper spawners in the universe wait less between spawns (see {@link Dungeons#CREEPER_SPAWN_SPEEDUP}). */
@Mixin(BaseSpawner.class)
abstract class BaseSpawnerMixin {
	@Shadow
	private int spawnDelay;

	@Shadow
	private @Nullable SpawnData nextSpawnData;

	@Inject(method = "delay", at = @At("TAIL"))
	private void outercraft$creepersSooner(Level level, BlockPos pos, CallbackInfo ci) {
		if (UniverseDimension.is(level) && nextSpawnData != null
				&& nextSpawnData.entityToSpawn().getString("id").filter("minecraft:creeper"::equals).isPresent()) {
			spawnDelay /= Dungeons.CREEPER_SPAWN_SPEEDUP;
		}
	}
}
