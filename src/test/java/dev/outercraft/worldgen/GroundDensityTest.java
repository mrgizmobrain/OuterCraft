package dev.outercraft.worldgen;

import java.util.Random;
import java.util.function.Function;

import org.joml.Vector3i;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Phase 8b and 8d: ground in 3D in worlds made by the rules of Phase 8: Cradle's by the game's own recipe, and worlds of
 * their own land with its 3D landforms (floating rocks, sinkholes, arches).
 */
class GroundDensityTest {
	private static final double SCALE = 1.5;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	private static <T> T in(long seed, int rules, Function<Universe, T> work) {
		Universe universe = Universe.forSeed(seed, SCALE, 1, rules);
		return Universe.within(universe, () -> work.apply(universe));
	}

	@Test
	void worldsMadeBeforeKeepTheirHandMadeGround() {
		for (int rules : new int[] {SystemGenerator.RULES_ORIGINAL, SystemGenerator.RULES_SHRINK}) {
			in(7, rules, universe -> {
				for (BodySpec body : universe.bodies()) {
					assertNull(PlanetTerrain.of(body).density(), body.name() + " by rules " + rules);
				}

				return null;
			});
		}
	}

	@Test
	void theWorldsIn3DAreThoseTheirRecipesSay() {
		Universe home = Universe.forSeed(7, SCALE, 1, SystemGenerator.RULES_TRAITS);
		int own = 0;

		for (int n = 0; n <= 60; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = body.isStar() ? null : system.traits(body);
				TerrainRecipe recipe = world == null ? null : world.terrain();
				GroundDensity density = Universe.within(system, () -> PlanetTerrain.of(body).density());
				assertEquals(recipe != null && recipe.in3d(), density != null, body.name());

				if (body.isCradle()) {
					assertEquals(TerrainRecipe.VANILLA, recipe);
					assertTrue(density.isVanilla());
				}

				if (body.kind() != BodySpec.Kind.PLANET || world.giant()) {
					assertNull(recipe, body.name());
				}

				if (density != null && !density.isVanilla()) {
					own++;
				}
			}
		}

		assertTrue(own > 0, "no world of its own land in 3D");
	}

	@Test
	void theTopOfTheGroundIsGroundWithAirOverIt() {
		in(11, SystemGenerator.RULES_TRAITS, universe -> topIsGround(universe.bodies().get(SystemGenerator.HOME)));
		// A world of its own land with rocks floating over it: its top is its ground's, never a rock's.
		inWorld(TerrainRecipe.Landform.FLOATING_ROCKS, GroundDensityTest::topIsGround);
		inWorld(TerrainRecipe.Landform.SINKHOLES, GroundDensityTest::topIsGround);
	}

	private static Void topIsGround(BodySpec cradle) {
		{
			PlanetTerrain terrain = PlanetTerrain.of(cradle);
			int r = cradle.halfWidth();
			Random random = new Random(3);

			for (int k = 0; k < 2000; k++) {
				CubeFace face = CubeFace.ALL[random.nextInt(6)];
				int lx = random.nextInt(2 * r) - r, lz = random.nextInt(2 * r) - r, ground = terrain.groundOffset(face, lx, lz);
				int[] runs = terrain.column(face, lx, lz);
				int top = r + ground - 1;

				// (A column holding none of its ground, at an edge, has the land's height there: not a cell of its own.)
				if (top < PlanetTerrain.lowestHeld(lx, lz)) {
					continue;
				}

				assertTrue(GroundDensity.solid(runs, top), "top of " + face + " " + lx + ", " + lz);
				assertFalse(GroundDensity.solid(runs, top + 1), "over the top of " + face + " " + lx + ", " + lz);
				// The core, a ball (since 2026-12-21): just under its top only near the face's middle.
				int under = cradle.coreHalfWidth() - 1;
				assertEquals(terrain.inCore(lx, under, lz), terrain.materialAt(runs, lx, under, lz, ground) == PlanetTerrain.Material.CORE);
				assertEquals(PlanetTerrain.Material.CORE, terrain.materialAt(terrain.column(face, 0, 0), 0, under, 0, terrain.groundOffset(face, 0, 0)));
				assertTrue(terrain.columnTop(runs, ground) >= ground && terrain.solidTop(runs, ground) <= ground);
			}

			return null;
		}
	}

	/** A patch of columns, which works out only what is not known beforehand, makes the very ground the rule says: saved worlds' ground is made by it. */
	@Test
	void quickColumnsAreThoseTheRuleMakes() {
		in(11, SystemGenerator.RULES_TRAITS, universe -> asTheRuleSays(universe.bodies().get(SystemGenerator.HOME)));
		in(20261121, SystemGenerator.RULES_CURRENT, universe -> asTheRuleSays(universe.bodies().get(SystemGenerator.HOME)));

		for (TerrainRecipe.Landform landform : new TerrainRecipe.Landform[] {TerrainRecipe.Landform.FLOATING_ROCKS, TerrainRecipe.Landform.SINKHOLES, TerrainRecipe.Landform.ARCHES}) {
			inWorld(landform, GroundDensityTest::asTheRuleSays);
		}
	}

	private static Void asTheRuleSays(BodySpec body) {
		GroundDensity density = PlanetTerrain.of(body).density();
		// (Past the edges too, where a face's columns hold the cells it owns of the ground there.)
		int reach = body.halfWidth() + 12;
		Random random = new Random(5);

		for (int k = 0; k < 1200; k++) {
			CubeFace face = CubeFace.ALL[random.nextInt(6)];
			int lx = random.nextInt(2 * reach) - reach, lz = random.nextInt(2 * reach) - reach;
			assertArrayEquals(density.plainColumn(face, lx, lz), density.column(face, lx, lz), body.name() + " " + face + " " + lx + ", " + lz);
		}

		return null;
	}

	/** The far ground's quick heights are those of the ground half a block away (the lattice's columns stand between the blocks'): the same, or on slopes a block off. */
	@Test
	void quickHeightsAreTheGroundsOwn() {
		in(11, SystemGenerator.RULES_TRAITS, universe -> nearlyRight(universe.bodies().get(SystemGenerator.HOME)));
		inWorld(TerrainRecipe.Landform.SINKHOLES, GroundDensityTest::nearlyRight);
	}

	private static Void nearlyRight(BodySpec body) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth(), right = 0, near = 0, columns = 3000;
		Random random = new Random(9);

		for (int k = 0; k < columns; k++) {
			CubeFace face = CubeFace.ALL[random.nextInt(6)];
			int lx = (random.nextInt(2 * r) - r) / GroundDensity.STEP * GroundDensity.STEP, lz = (random.nextInt(2 * r) - r) / GroundDensity.STEP * GroundDensity.STEP;
			int off = Math.abs(terrain.roughOffset(face, lx, lz) - terrain.groundOffset(face, lx, lz));
			right += off == 0 ? 1 : 0;
			near += off <= 1 ? 1 : 0;
		}

		assertTrue(right > 0.6 * columns, body.name() + ": right for " + right + " of " + columns);
		assertTrue(near > 0.85 * columns, body.name() + ": within a block for " + near + " of " + columns);
		return null;
	}

	/** Does work on the first planet found (in home's neighbors, by the rules of Phase 8) of its own land in 3D whose recipe has a landform, in its system. */
	private static <T> T inWorld(TerrainRecipe.Landform landform, Function<BodySpec, T> work) {
		Universe home = Universe.forSeed(23, SCALE, 1, SystemGenerator.RULES_TRAITS);

		for (int n = 1; n <= 400; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				TerrainRecipe recipe = body.kind() == BodySpec.Kind.PLANET ? system.traits(body).terrain() : null;

				if (recipe != null && recipe.source() == TerrainRecipe.Source.OWN && recipe.in3d() && recipe.has(landform)) {
					return Universe.within(system, () -> work.apply(body));
				}
			}
		}

		throw new AssertionError("no world with " + landform);
	}

	@Test
	void everyFaceSeesTheGroundItsOwnerMakes() {
		in(13, SystemGenerator.RULES_TRAITS, universe -> facesAgree(universe.bodies().get(SystemGenerator.HOME)));
		inWorld(TerrainRecipe.Landform.FLOATING_ROCKS, GroundDensityTest::facesAgree);
	}

	private static Void facesAgree(BodySpec cradle) {
		{
			PlanetTerrain terrain = PlanetTerrain.of(cradle);
			GroundDensity density = terrain.density();
			int r = cradle.halfWidth();
			Random random = new Random(5);
			int far = 0;
			double clear = 0.5 * Math.max(1, PlanetTraits.of(cradle).terrain().strength());

			for (int k = 0; k < 20000; k++) {
				// Cells near the surface anywhere, many of them near an edge or corner.
				int bx = random.nextInt(2 * r + 40) - r - 20, by = random.nextInt(2 * r + 40) - r - 20, bz = random.nextInt(2 * r + 40) - r - 20;
				int axis = random.nextInt(3), sign = random.nextBoolean() ? 1 : -1, out = r - 20 + random.nextInt(70);

				if (axis == 0) {
					bx = sign > 0 ? out : -out - 1;
				} else if (axis == 1) {
					by = sign > 0 ? out : -out - 1;
				} else {
					bz = sign > 0 ? out : -out - 1;
				}

				CubeFace face = CubeFace.ownerOfCell(bx, by, bz);
				Vector3i local = face.bodyToLocal().applyCell(bx, by, bz, new Vector3i());
				boolean ground = terrain.isGround(bx, by, bz);
				assertEquals(GroundDensity.solid(terrain.column(face, local.x, local.z), local.y), ground);

				// Blended from the lattice, it is the exact density's ground wherever that is clearly ground or air.
				double exact = density.exact(face, local.x, local.y, local.z);

				// (Within the blending's error, which grows with the 3D noise's strength.)
				if (Math.abs(exact) > clear) {
					far++;
					assertEquals(exact > 0, ground, cradle.name() + " cell " + bx + ", " + by + ", " + bz + " (density " + exact + ")");
				}
			}

			assertTrue(far > 5000, "few cells clearly ground or air: " + far);
			return null;
		}
	}

	@Test
	void cradleSpawnsOnLand() {
		for (long seed : new long[] {0, 1, 42, 20261121, 987654321}) {
			int ground = in(seed, SystemGenerator.RULES_TRAITS, universe -> PlanetTerrain.of(universe.bodies().get(SystemGenerator.HOME)).groundOffset(CubeFace.POS_Y, 0, 0));
			assertTrue(ground > PlanetTerrain.SEA_LEVEL_OFFSET, "seed " + seed + ": spawn at " + ground);
		}
	}

	@Test
	void theSameSeedMakesTheSameGround() {
		int[][] a = in(17, SystemGenerator.RULES_TRAITS, universe -> columns(universe));
		// A fresh copy, worked out from nothing (as a client works it out from the bodies it is sent).
		int[][] b = in(17, SystemGenerator.RULES_TRAITS, universe -> {
			BodySpec cradle = universe.bodies().get(SystemGenerator.HOME);
			PlanetTerrain fresh = new PlanetTerrain(cradle);
			int[][] out = new int[64][];

			for (int i = 0; i < 64; i++) {
				out[i] = fresh.column(CubeFace.ALL[i % 6], i * 5 - 150, 120 - i * 3);
			}

			return out;
		});

		for (int i = 0; i < a.length; i++) {
			assertArrayEquals(a[i], b[i], "column " + i);
		}
	}

	private static int[][] columns(Universe universe) {
		PlanetTerrain terrain = PlanetTerrain.of(universe.bodies().get(SystemGenerator.HOME));
		int[][] out = new int[64][];

		for (int i = 0; i < 64; i++) {
			out[i] = terrain.column(CubeFace.ALL[i % 6], i * 5 - 150, 120 - i * 3);
		}

		return out;
	}
}
