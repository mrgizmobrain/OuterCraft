package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.TerrainRecipe.Landform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The landforms that give each world a face of its own ({@link Landforms}): where they are, how high, and that they run on over edges. */
class LandformShapesTest {
	private static final int SYSTEMS = 200;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	/** The rocks floating over a world, as they are drawn from afar before the server has told of its chunks, are where its chunks will have them. */
	@Test
	void floatingRocksFromAfarAreTheWorldsOwn() {
		Universe home = Universe.forSeed(1, 1.5, 1, SystemGenerator.RULES_VARIED);
		Universe.setCurrent(home);
		LandformPlaces.Place place = LandformPlaces.find(home, Landform.FLOATING_ROCKS, 1, SYSTEMS);
		assertNotNull(place, "worlds with floating rocks");
		Universe.within(place.system(), () -> {
			PlanetTerrain terrain = PlanetTerrain.of(place.body());
			GroundDensity density = terrain.density();
			CubeFace face = place.face();
			int r = place.body().halfWidth(), rocks = 0, both = 0, near = 0;

			for (int lx = -r; lx < r; lx += 3) {
				for (int lz = -r; lz < r; lz++) {
					int[] runs = density.column(face, lx, lz);
					long told = terrain.rockOver(face, lx, lz);
					// (Its highest run, where that is clear of the ground.)
					boolean rock = runs.length > 2 && runs[1] - runs[2] > 4 && runs[0] - r + 1 > terrain.groundOffset(face, lx, lz);

					if (rock || told != GroundDensity.NO_ROCK) {
						rocks++;

						if (rock && told != GroundDensity.NO_ROCK) {
							both++;
							near += Math.abs(runs[0] - r + 1 - (int) told) <= 1 && Math.abs(runs[1] - r - (int) (told >> 32)) <= 1 ? 1 : 0;
						}
					}
				}
			}

			System.out.printf("floating rocks on %s: %d columns under one, %d of them by both, %d to the block or nearly%n", place.body().name(), rocks, both, near);
			assertTrue(rocks > 200, "rocks over the face: " + rocks);
			assertTrue(both > 0.9 * rocks && near > 0.9 * both, both + " of " + rocks + " columns with a rock agree, " + near + " in where it begins and ends");
			return null;
		});
	}

	/** Whichever of its two faces a place at an edge is asked of, the same cells are round it, and its nearest is the same. */
	@Test
	void cellsRunOnOverEdges() {
		Random random = new Random(5);

		for (int r : new int[] {24, 96, 288}) {
			for (double size : new double[] {5.4, 17, 90}) {
				SurfaceCells cells = new SurfaceCells(r, size, 0.6, 77);
				double[] a = new double[3 * SurfaceCells.MOST], b = new double[3 * SurfaceCells.MOST];
				long[] ah = new long[SurfaceCells.MOST], bh = new long[SurfaceCells.MOST];

				for (int i = 0; i < 2000; i++) {
					// A point of the edge between two faces, moved a hair onto one and onto the other.
					int along = random.nextInt(3), one = (along + 1) % 3, other = (along + 2) % 3;
					double[] at = new double[3];
					at[along] = (2 * random.nextDouble() - 1) * (r - 0.6 * size);
					at[one] = random.nextBoolean() ? r : -r;
					at[other] = random.nextBoolean() ? r : -r;
					double[] onOne = at.clone(), onOther = at.clone();
					onOne[other] *= 1 - 1e-7;
					onOther[one] *= 1 - 1e-7;
					int m = nearest(cells.near(onOne[0], onOne[1], onOne[2], a, ah), a, onOne), n = nearest(cells.near(onOther[0], onOther[1], onOther[2], b, bh), b, onOther);
					double off = distance(a, m, onOne) - distance(b, n, onOther);
					assertEquals(0, off, 1e-4, "the nearest point's distance at an edge, cells of " + size + " on a cube of " + r);
				}
			}
		}
	}

	private static int nearest(int count, double[] points, double[] at) {
		int best = 0;

		for (int i = 1; i < count; i++) {
			best = distance(points, i, at) < distance(points, best, at) ? i : best;
		}

		return best;
	}

	private static double distance(double[] points, int i, double[] at) {
		return Math.sqrt(Math.pow(points[3 * i] - at[0], 2) + Math.pow(points[3 * i + 1] - at[1], 2) + Math.pow(points[3 * i + 2] - at[2], 2));
	}

	/** Each stands out where it is, meets itself over edges, and leaves the ground within what the world says it rises and falls, and reaches past its faces' edges. */
	@Test
	void landformsStandOutAndKeepWithinLimits() {
		Universe home = Universe.forSeed(1, 1.5, 1, SystemGenerator.RULES_VARIED);
		Universe.setCurrent(home);
		Map<Landform, Double> least = new EnumMap<>(Landform.class);
		least.put(Landform.RIFT, 15.0);
		least.put(Landform.BASIN, 15.0);
		least.put(Landform.GREAT_PEAK, 35.0);
		least.put(Landform.TERRACES, 1.0);

		// (In parallel: some take a while.)
		Landforms.OURS.parallelStream().forEach(landform -> {
			for (int k = 0; k < 2; k++) {
				LandformPlaces.Place place = LandformPlaces.find(home, landform, k, SYSTEMS);
				assertNotNull(place, "worlds with " + landform);
				Universe.within(place.system(), () -> {
					check(place, landform, least.getOrDefault(landform, 3.0));
					return null;
				});
			}
		});
	}

	private static void check(LandformPlaces.Place place, Landform landform, double least) {
		BodySpec body = place.body();
		PlanetTerrain terrain = PlanetTerrain.of(body);
		Landforms alone = LandformPlaces.alone(body, terrain, place.system().traits(body).terrain(), landform);
		int r = body.halfWidth(), highest = Integer.MIN_VALUE;
		double most = 0, land = landform == Landform.ATOLLS ? -40 : 6;

		for (CubeFace face : CubeFace.ALL) {
			int reach = r + terrain.maxRise() + 4, past = GroundExtent.of(terrain);

			// (Along lines: ground in 3D is worked out sixteen columns across at a time.)
			for (int lx = -reach; lx <= reach; lx += 47) {
				for (int lz = -reach; lz <= reach; lz += 3) {
					int ground = terrain.groundOffset(face, lx, lz);

					if (ground == PlanetTerrain.NO_GROUND) {
						continue;
					}

					String where = landform + " on " + body.name() + ", " + face + " " + lx + " " + lz + ": ground " + ground;
					assertTrue(ground <= terrain.maxRise() && ground >= -terrain.maxDepth(), where + " past its limits, " + -terrain.maxDepth() + " to " + terrain.maxRise());
					assertTrue(Math.abs(lx + 0.5) < past && Math.abs(lz + 0.5) < past, where + " farther past the edge than " + (past - r));
					assertTrue(ground <= terrain.maxRise(face, lx, lz, lx + 1, lz + 1), where + " higher than " + terrain.maxRise(face, lx, lz, lx + 1, lz + 1) + " there");
					highest = Math.max(highest, ground);
				}
			}

			for (int lx = -r + 1; lx < r; lx += 7) {
				for (int lz = -r + 1; lz < r; lz += 7) {
					double x = face.localToBody().applyX(lx, r, lz), y = face.localToBody().applyY(lx, r, lz), z = face.localToBody().applyZ(lx, r, lz);

					// (Over land of a few heights: land in steps leaves some as it was.)
					for (double level = land; level < land + 5; level += 2) {
						most = Math.max(most, Math.abs(alone.over(x, y, z, level) - level));
					}
				}
			}
		}

		assertTrue(most >= least, landform + " on " + body.name() + " changes the land by " + most + " at most");

		// Along every edge, a hair to either side.
		for (int axis = 0; axis < 3; axis++) {
			for (int way : List.of(0, 1, 2, 3)) {
				for (double along = -r + 0.5; along < r; along += 1.7) {
					double[] one = new double[3], other = new double[3];
					one[axis] = other[axis] = along;
					one[(axis + 1) % 3] = other[(axis + 1) % 3] = (way & 1) == 0 ? r : -r;
					one[(axis + 2) % 3] = other[(axis + 2) % 3] = (way & 2) == 0 ? r : -r;
					one[(axis + 1) % 3] *= 1 - 1e-8;
					other[(axis + 2) % 3] *= 1 - 1e-8;
					assertEquals(alone.over(one[0], one[1], one[2], land), alone.over(other[0], other[1], other[2], land), 0.02, landform + " on " + body.name() + " at an edge");
				}
			}
		}

		System.out.printf("%s on %s (%d wide, hills %d): changes the land by up to %.0f, highest ground %d of %d, past edges %d%n", landform, body.name(), 2 * r, body.terrainAmplitude(), most, highest,
				terrain.maxRise(), terrain.pastEdge());
	}

	/** How far out from a face's middle its far ground's patches reach. */
	private static final class GroundExtent {
		static int of(PlanetTerrain terrain) {
			return dev.outercraft.lod.GroundPatch.extent(terrain);
		}
	}
}
