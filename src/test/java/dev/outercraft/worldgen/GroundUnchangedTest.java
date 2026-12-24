package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Saved worlds go on being made as they were begun: what a column of ground is made of, block for block, by the rules a world was
 * made by. Taken over the home system and others, on every kind of body, near faces' middles and edges, as flat ground and as crags
 * (without trees, ores and the like, which are the game's own). A change here changes the new chunks of worlds already played in.
 */
class GroundUnchangedTest {
	private static final long[] SEEDS = {1, -987654321L};
	private static final double[] SIZES = {1, 1.5};
	/** Systems: home's (0), the nearest, which are likeliest to have been gone to, and a few farther off. */
	private static final int[] SYSTEMS = {0, 1, 2, 3, 4, 5, 6, 7, 40, 80, 120, 160, 200, 240};
	private static final double[] ACROSS = {-0.97, -0.55, -0.12, 0.34, 0.8};
	private static final int UP = 50, DOWN = 60;
	/** One fingerprint per rule set, those before 2026-12-23's (rules 5) taken from the code as it was before them. */
	private static final long[] EXPECTED = {57409380L, 1577742616L, 1935918273L, 1935918273L, 1687307521L, 1456870771L};

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	@Test
	void savedWorldsGroundIsAsItWas() {
		long[] found = new long[EXPECTED.length];

		for (int rules = 0; rules < EXPECTED.length; rules++) {
			CRC32 crc = new CRC32();

			for (long seed : SEEDS) {
				for (double scale : SIZES) {
					Universe home = Universe.forSeed(seed, scale, 1, rules);
					Universe.setCurrent(home);

					for (int number : SYSTEMS) {
						Universe system = number == 0 ? home : home.systemFor(number);

						for (BodySpec body : system.bodies()) {
							if (!body.isStar()) {
								Universe.within(system, () -> {
									add(system, body, crc);
									return null;
								});
							}
						}
					}
				}
			}

			found[rules] = crc.getValue();
			System.out.println("Ground's fingerprint, rules " + rules + ": " + found[rules]);
		}

		for (int rules = 0; rules < EXPECTED.length; rules++) {
			assertEquals(EXPECTED[rules], found[rules], "ground by rules " + rules + " should be as it was: " + Arrays.toString(found));
		}
	}

	private static void add(Universe universe, BodySpec body, CRC32 crc) {
		int r = body.halfWidth();

		for (CubeFace face : List.of(CubeFace.POS_Y, CubeFace.NEG_X)) {
			FaceTransform map = body.faceTransform(face);
			LevelHeightAccessor heights = LevelHeightAccessor.create(map.originY() + r - DOWN, UP + DOWN);

			for (double a : ACROSS) {
				// (Not in rows: each at a place of its own.)
				int lx = (int) Math.round(a * r), lz = (int) Math.round(ACROSS[(int) Math.floorMod(Math.round(a * 100) + face.ordinal(), ACROSS.length)] * r * 0.9);

				for (boolean steep : new boolean[] {false, true}) {
					for (BlockState state : column(universe, map.originX() + lx, map.originZ() + lz, heights, steep)) {
						int id = Block.BLOCK_STATE_REGISTRY.getId(state);
						crc.update(id);
						crc.update(id >> 8);
					}
				}
			}
		}
	}

	private static BlockState[] column(Universe universe, int x, int z, LevelHeightAccessor heights, boolean steep) {
		return UniverseChunkGenerator.columnOf(universe, x, z, heights, steep);
	}
}
