package dev.outercraft.mixin;

import java.util.function.Predicate;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.feature.MonsterRoomFeature;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import dev.outercraft.worldgen.Dungeons;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Planets get the game's biome decoration (trees, plants, springs), with twice its dungeons (see
 * {@link dev.outercraft.worldgen.Dungeons}), but their own ores (see
 * {@link UniverseChunkGenerator#skipsFeature}), and the game's structures only where they fit a face
 * (see {@link UniverseChunkGenerator#fitted}): one that does not counts as not made there, so a set
 * of several (the villages) tries its next.
 */
@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorMixin {
	@WrapOperation(method = "applyBiomeDecoration", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/placement/FeaturePlacer;placeWithBiomeCheck(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"))
	private boolean outercraft$planetOresInstead(FeaturePlacer placer, PlacedFeature feature, RandomSource random, BlockPos origin, Operation<Boolean> original) {
		if (!((Object) this instanceof UniverseChunkGenerator universe)) {
			return original.call(placer, feature, random, origin);
		}

		if (universe.skipsFeature(feature, origin)) {
			return false;
		}

		boolean placed = original.call(placer, feature, random, origin);

		// More dungeons than the game's (see Dungeons): tried again, further on in the same random.
		if (feature.feature().value() instanceof MonsterRoomFeature) {
			for (int more = 1; more < Dungeons.TIMES; more++) {
				placed |= original.call(placer, feature, random, origin);
			}
		}

		return placed;
	}

	@WrapOperation(method = "tryGenerateStructure", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/structure/Structure;generate(Lnet/minecraft/core/Holder;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/core/RegistryAccess;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/world/level/biome/BiomeSource;Lnet/minecraft/world/level/biome/Climate$Sampler;Lnet/minecraft/world/level/levelgen/RandomState;Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;JLnet/minecraft/world/level/ChunkPos;ILnet/minecraft/world/level/LevelHeightAccessor;Ljava/util/function/Predicate;)Lnet/minecraft/world/level/levelgen/structure/StructureStart;"))
	private StructureStart outercraft$fittedToAFace(Structure structure, Holder<Structure> selected, ResourceKey<Level> dimension, RegistryAccess registryAccess,
			ChunkGenerator generator, BiomeSource biomeSource, Climate.Sampler climate, RandomState randomState, StructureTemplateManager templates, long seed,
			ChunkPos chunkPos, int references, LevelHeightAccessor heightAccessor, Predicate<Holder<Biome>> validBiome, Operation<StructureStart> original) {
		if (!((Object) this instanceof UniverseChunkGenerator universe)) {
			return original.call(structure, selected, dimension, registryAccess, generator, biomeSource, climate, randomState, templates, seed, chunkPos, references,
					heightAccessor, validBiome);
		}

		if (!universe.mayStartStructure(selected, chunkPos)) {
			return StructureStart.INVALID_START;
		}

		StructureStart start = original.call(structure, selected, dimension, registryAccess, generator, biomeSource, climate, randomState, templates, seed, chunkPos,
				references, heightAccessor, validBiome);
		return start.isValid() ? universe.fitted(selected, start) : start;
	}
}
