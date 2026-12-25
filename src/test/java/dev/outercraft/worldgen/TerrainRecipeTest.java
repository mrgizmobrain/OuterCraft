package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.text.English;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 8d: each world's terrain recipe from its traits, and the landforms it puts on its ground. */
class TerrainRecipeTest {
	private static final long WORLD = 31_337L;
	private static final int SYSTEMS = 300;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		English.load();
	}

	@Test
	void everyLandformOccursAndCradleLikeWorldsAreTheGames() {
		landforms(SystemGenerator.RULES_TRAITS, EnumSet.range(TerrainRecipe.Landform.MESAS, TerrainRecipe.Landform.SINKHOLES));
		landforms(SystemGenerator.RULES_VARIED, EnumSet.allOf(TerrainRecipe.Landform.class));
	}

	/** By these rules exactly these landforms occur. */
	private static void landforms(int rules, Set<TerrainRecipe.Landform> occur) {
		Universe home = Universe.forSeed(WORLD, 1, 1, rules);
		Map<TerrainRecipe.Landform, Integer> counts = new EnumMap<>(TerrainRecipe.Landform.class);
		int planets = 0, vanilla = 0, own3d = 0;

		for (int n = 0; n <= SYSTEMS; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				if (body.kind() != BodySpec.Kind.PLANET) {
					continue;
				}

				PlanetTraits world = system.traits(body);
				TerrainRecipe recipe = world.terrain();

				if (world.giant()) {
					assertNull(recipe, body.name());
					continue;
				}

				planets++;
				assertTrue(recipe != null, body.name());
				assertEquals(TerrainRecipe.cradleLike(world) || body.isCradle(), recipe.source() == TerrainRecipe.Source.VANILLA, body.name());

				if (recipe.source() == TerrainRecipe.Source.VANILLA) {
					vanilla++;
				} else if (recipe.in3d()) {
					own3d++;
				}

				// Cratered and volcanic worlds keep their ground in one height a column, their craters and volcanoes as they are.
				if (world.cratered() || world.has(PlanetTraits.Feature.VOLCANOES)) {
					assertTrue(!recipe.in3d() || recipe.source() == TerrainRecipe.Source.VANILLA, body.name());
				}

				for (TerrainRecipe.Landform landform : recipe.landforms()) {
					counts.merge(landform, 1, Integer::sum);
				}

				// Every world can be told in words.
				String told = PlanetDescription.phrase(world).getString() + ": " + PlanetDescription.sentences(world).getString();
				assertTrue(told.endsWith(".") && !told.contains("outercraft."), body.name() + ": " + told);
			}
		}

		assertEquals(occur, counts.keySet(), "in " + planets + " planets by rules " + rules + ": " + counts);

		assertTrue(vanilla > 0 && own3d > 0, vanilla + " like Cradle, " + own3d + " of their own land in 3D");
		System.out.println("Rules " + rules + ", " + planets + " planets: " + vanilla + " like Cradle, " + own3d + " of their own land in 3D; " + counts);
	}

	@Test
	void saltPlainsAreFlatAndMesasStandHigh() {
		BodySpec salty = find(TerrainRecipe.Landform.SALT_PLAINS), mesas = find(TerrainRecipe.Landform.MESAS);
		Universe.within(system(salty), () -> {
			PlanetTerrain terrain = PlanetTerrain.of(salty);
			int r = salty.halfWidth(), salt = 0, lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;

			for (int lx = -r + 4; lx < r - 4; lx += 3) {
				for (int lz = -r + 4; lz < r - 4; lz += 3) {
					int h = terrain.groundOffset(CubeFace.POS_Y, lx, lz);

					// (Near an edge a column whose ground is below the cells it holds has the neighboring face's land: not its own.)
					if (h >= PlanetTerrain.lowestHeld(lx, lz) - r + 1 && ground(terrain, r, lx, lz) == PlanetTerrain.Ground.SALT) {
						salt++;
						lo = Math.min(lo, h);
						hi = Math.max(hi, h);
					}
				}
			}

			assertTrue(salt > 20, "little salt: " + salt);
			assertTrue(hi - lo <= 0.7 * salty.terrainAmplitude() + 4, "salt plains from " + lo + " to " + hi);
			return null;
		});
		Universe.within(system(mesas), () -> {
			PlanetTerrain terrain = PlanetTerrain.of(mesas);
			int r = mesas.halfWidth(), on = 0;
			double onSum = 0;

			for (int lx = -r + 4; lx < r - 4; lx += 3) {
				for (int lz = -r + 4; lz < r - 4; lz += 3) {
					int h = terrain.groundOffset(CubeFace.POS_Y, lx, lz);

					if (h >= PlanetTerrain.lowestHeld(lx, lz) - r + 1 && ground(terrain, r, lx, lz) == PlanetTerrain.Ground.MESA) {
						on++;
						onSum += h;
					}
				}
			}

			assertTrue(on > 10, "few mesas: " + on);
			assertTrue(onSum / on > PlanetTerrain.SEA_LEVEL_OFFSET + 0.5 * mesas.terrainAmplitude(), mesas.name() + " (hills " + mesas.terrainAmplitude() + "): mesas average " + onSum / on + " over " + on);
			return null;
		});
	}

	/** What the ground is among the landforms at a column's top, as the chunk generator asks it. */
	private static PlanetTerrain.Ground ground(PlanetTerrain terrain, int r, int lx, int lz) {
		Vector3d at = new Vector3d();
		terrain.surfacePoint(CubeFace.POS_Y, lx, lz, terrain.groundOffset(CubeFace.POS_Y, lx, lz), at);
		return terrain.groundAt(at.x, at.y, at.z);
	}

	private static final Map<BodySpec, Universe> SYSTEM_OF = new HashMap<>();

	private static Universe system(BodySpec body) {
		return SYSTEM_OF.get(body);
	}

	/** The first planet whose recipe has a landform. */
	private static BodySpec find(TerrainRecipe.Landform landform) {
		Universe home = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_TRAITS);

		for (int n = 1; n <= SYSTEMS; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				TerrainRecipe recipe = body.kind() == BodySpec.Kind.PLANET ? system.traits(body).terrain() : null;

				if (recipe != null && recipe.has(landform)) {
					SYSTEM_OF.put(body, system);
					return body;
				}
			}
		}

		throw new AssertionError("no world with " + landform);
	}
}
