package dev.outercraft.nether;

import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/**
 * What the game's Nether generator makes in each layer's area ({@link NetherLayers}): the floor and the
 * roof are its own Nether (with the top of its terrain faded out, by the data pack's noise settings, and no
 * bedrock roof); the band is left to its floating islands, so the game's terrain, carvers, features and
 * structures are not made there.
 */
public final class NetherGeneration {
	private NetherGeneration() {
	}

	/** Whether a generator is the game's Nether one. */
	public static boolean isNether(ChunkGenerator generator) {
		return generator instanceof NoiseBasedChunkGenerator noise && noise.generatorSettings().is(NoiseGeneratorSettings.NETHER);
	}

	/** Whether the game's Nether generator leaves a chunk alone: one in the band's area. */
	public static boolean leftAlone(ChunkGenerator generator, ChunkAccess chunk) {
		return isNether(generator) && NetherLayers.layerAt(chunk.getPos().getMinBlockZ()) == NetherLayers.Layer.BAND;
	}
}
