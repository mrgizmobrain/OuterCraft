package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.PlanetBiome;

/** The plants guessed for the far ground (2026-12-25): as much as the game grows, of the right kinds, in clumps, and only where they can grow. */
class FarPlantsTest {
	private static final int SIDE = 400;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private static int at(int x, int z, PlanetBiome biome, Block ground) {
		return FarPlants.at(77, CubeFace.POS_Y, x - SIDE / 2, z - SIDE / 2, biome, ground.defaultBlockState());
	}

	/** How much of the ground has something on it, and how often it does right beside what has. */
	private static double[] shares(PlanetBiome biome, Block ground, Set<Block> kinds) {
		int some = 0, beside = 0;

		for (int x = 0; x < SIDE; x++) {
			for (int z = 0; z < SIDE; z++) {
				int what = at(x, z, biome, ground);

				if (what != 0) {
					some++;
					beside += at(x + 1, z, biome, ground) != 0 ? 1 : 0;
					BlockState state = Block.stateById(RealGround.standing(what));
					kinds.add(state.getBlock());
					assertTrue(RealGround.standingHigh(what) >= 1 && RealGround.standingHigh(what) <= 2, state + " stands " + RealGround.standingHigh(what) + " high");
				}
			}
		}

		return new double[] {some / (double) (SIDE * SIDE), beside / (double) Math.max(1, some)};
	}

	@Test
	void asMuchGrowsAsInTheGame() {
		// (What the count of real chunks gave, over the ground that carries it; dense woods come out a little thinner, their clumps being full.)
		Object[][] counted = {{PlanetBiome.PLAINS, 0.27}, {PlanetBiome.SAVANNA, 0.38}, {PlanetBiome.TAIGA, 0.06}, {PlanetBiome.SWAMP, 0.2}, {PlanetBiome.SNOWY_TAIGA, 0.035}, {PlanetBiome.FOREST, 0.47}};

		for (Object[] of : counted) {
			Set<Block> kinds = new HashSet<>();
			double[] shares = shares((PlanetBiome) of[0], Blocks.GRASS_BLOCK, kinds);
			double share = (double) of[1];
			System.out.printf("%s: something on %.3f of its grass (in the game %.3f), beside another %.3f; %s%n", of[0], shares[0], share, shares[1], kinds);
			assertTrue(shares[0] > 0.82 * share && shares[0] < 1.15 * share, of[0] + " has " + shares[0]);
			assertTrue(shares[1] > 1.2 * shares[0], of[0] + "'s plants stand in clumps: " + shares[1] + " against " + shares[0]);
		}
	}

	@Test
	void eachBiomeHasItsOwnKinds() {
		Set<Block> forest = new HashSet<>(), grove = new HashSet<>(), desert = new HashSet<>(), fungal = new HashSet<>();
		shares(PlanetBiome.FOREST, Blocks.GRASS_BLOCK, forest);
		shares(PlanetBiome.CHERRY_GROVE, Blocks.GRASS_BLOCK, grove);
		shares(PlanetBiome.DESERT, Blocks.SAND, desert);
		shares(PlanetBiome.FUNGAL_FOREST, Blocks.WARPED_NYLIUM, fungal);
		assertEquals(Set.of(Blocks.LEAF_LITTER, Blocks.SHORT_GRASS, Blocks.BUSH), forest);
		assertTrue(grove.contains(Blocks.PINK_PETALS));
		assertEquals(Set.of(Blocks.DEAD_BUSH, Blocks.SHORT_DRY_GRASS, Blocks.TALL_DRY_GRASS), desert);
		assertTrue(fungal.contains(Blocks.WARPED_ROOTS) && fungal.contains(Blocks.NETHER_SPROUTS), fungal.toString());
	}

	/** No grass on bare rock, sand, snow blocks or a desert's sandstone, and nothing at all where nothing lives. */
	@Test
	void nothingGrowsWhereItCannot() {
		Set<Block> kinds = new HashSet<>();

		for (Block ground : new Block[] {Blocks.STONE, Blocks.SAND, Blocks.GRAVEL, Blocks.SNOW_BLOCK, Blocks.ICE, Blocks.LAVA}) {
			shares(PlanetBiome.PLAINS, ground, kinds);
		}

		shares(PlanetBiome.DESERT, Blocks.SANDSTONE, kinds);
		shares(PlanetBiome.DESERT, Blocks.GRASS_BLOCK, kinds);

		for (PlanetBiome biome : new PlanetBiome[] {PlanetBiome.BARREN, PlanetBiome.FROZEN_WASTE, PlanetBiome.OCEAN, PlanetBiome.BEACH, PlanetBiome.GROVE}) {
			shares(biome, Blocks.GRASS_BLOCK, kinds);
		}

		assertEquals(Set.of(), kinds);
	}
}
