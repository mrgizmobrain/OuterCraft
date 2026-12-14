package dev.outercraft.mixin;

import java.util.Set;
import java.util.concurrent.CompletableFuture;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

import dev.outercraft.nether.NetherGeneration;

/** The Nether's band has none of the game's Nether terrain, only its floating islands (see {@link NetherGeneration}). */
@Mixin(NoiseBasedChunkGenerator.class)
abstract class NetherTerrainMixin {
	@Inject(method = "buildTerrain", at = @At("HEAD"), cancellable = true)
	private void outercraft$noTerrainInTheBand(ChunkAccess chunk, Blender blender, RandomState random, StructureManager structures, BiomeManager biomes, WorldGenRegion region,
			Set<Holder<Biome>> biomesThere, CallbackInfoReturnable<CompletableFuture<ChunkAccess>> cir) {
		if (NetherGeneration.leftAlone((NoiseBasedChunkGenerator) (Object) this, chunk)) {
			net.minecraft.server.level.ServerLevel overworld = region.getServer() == null ? null : region.getServer().overworld();
			dev.outercraft.universe.Universe universe = overworld == null ? null : dev.outercraft.universe.UniverseDimension.of(overworld);
			dev.outercraft.nether.NetherIslands.of(region.getSeed()).fill(chunk, universe == null ? null : dev.outercraft.nether.NetherGateways.of(universe));
			cir.setReturnValue(CompletableFuture.completedFuture(chunk));
		}
	}
}
