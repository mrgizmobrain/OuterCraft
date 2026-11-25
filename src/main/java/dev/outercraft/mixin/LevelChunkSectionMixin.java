package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;

/**
 * A sub-chunk's biomes, once worked out, kept as one value when they are all the same biome. The game
 * fills them into a copy of the container they start in, which holds a default biome: so even a
 * sub-chunk of one biome throughout (any of space's, and most of a tall world's sky) was left with a
 * palette of two and a storage array, four objects more for each of hundreds of thousands of them.
 */
@Mixin(LevelChunkSection.class)
abstract class LevelChunkSectionMixin {
	@Shadow
	private PalettedContainerRO<Holder<Biome>> biomes;

	@Inject(method = "fillBiomesFromNoise", at = @At("RETURN"))
	private void outercraft$oneBiomeAsOneValue(BiomeResolver resolver, int quartMinX, int quartMinY, int quartMinZ, CallbackInfo ci) {
		if (!(biomes instanceof PalettedContainer<Holder<Biome>> container) || container.bitsPerEntry() == 0) {
			return;
		}

		Holder<Biome> first = container.get(0, 0, 0);

		for (int x = 0; x < 4; x++) {
			for (int y = 0; y < 4; y++) {
				for (int z = 0; z < 4; z++) {
					if (container.get(x, y, z) != first) {
						return;
					}
				}
			}
		}

		@SuppressWarnings("unchecked")
		net.minecraft.world.level.chunk.Strategy<Holder<Biome>> strategy = (net.minecraft.world.level.chunk.Strategy<Holder<Biome>>) ((PalettedContainerAccessor) (Object) container).outercraft$strategy();
		biomes = new PalettedContainer<>(first, strategy);
	}
}
