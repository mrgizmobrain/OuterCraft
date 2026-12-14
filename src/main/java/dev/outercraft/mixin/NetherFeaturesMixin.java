package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import dev.outercraft.nether.NetherGeneration;

/** The Nether's band has none of the game's Nether features or structures (see {@link NetherGeneration}). */
@Mixin(ChunkGenerator.class)
abstract class NetherFeaturesMixin {
	@Inject(method = "applyBiomeDecoration", at = @At("HEAD"), cancellable = true)
	private void outercraft$noFeaturesInTheBand(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, CallbackInfo ci) {
		if (NetherGeneration.leftAlone((ChunkGenerator) (Object) this, chunk)) {
			ci.cancel();
		}
	}

	@Inject(method = "createStructures", at = @At("HEAD"), cancellable = true)
	private void outercraft$noStructuresInTheBand(RegistryAccess registries, ChunkGeneratorStructureState state, StructureManager structures, ChunkAccess chunk,
			StructureTemplateManager templates, ResourceKey<Level> dimension, CallbackInfo ci) {
		if (NetherGeneration.leftAlone((ChunkGenerator) (Object) this, chunk)) {
			ci.cancel();
		}
	}
}
