package dev.outercraft.mixin;

import java.util.Optional;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;

import dev.outercraft.worldgen.FacedStructures;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Jigsaw structures the game starts at a fixed height (trial chambers, ancient cities) start less deep in
 * smaller bodies (see {@link FacedStructures#deepStart}); those set on the ground (villages) are left be.
 */
@Mixin(JigsawStructure.class)
abstract class JigsawStructureMixin {
	@Shadow
	@Final
	private Optional<Heightmap.Types> projectStartToHeightmap;

	@ModifyExpressionValue(method = "findGenerationPoint", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/heightproviders/HeightProvider;sample(Lnet/minecraft/util/RandomSource;Lnet/minecraft/world/level/levelgen/WorldGenerationContext;)I"))
	private int outercraft$lessDeepInSmallBodies(int height, @Local(argsOnly = true) Structure.GenerationContext context) {
		if (projectStartToHeightmap.isEmpty() && context.chunkGenerator() instanceof UniverseChunkGenerator universe) {
			return universe.deepStart(height, context.chunkPos());
		}

		return height;
	}
}
