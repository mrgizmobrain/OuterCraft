package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetGenerator;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetTraits.Feature;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 8f: tidally locked worlds, crystal fields, hollow worlds and fungal worlds; and Phase 8g, life by traits. */
class WorldFeaturesTest {
	private static final long WORLD = 31_337L;
	private static final int SYSTEMS = 400;
	private static final Set<Feature> NEW = EnumSet.of(Feature.LOCKED, Feature.CRYSTALS, Feature.HOLLOW, Feature.FUNGAL);

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void everyFeatureOccursByTheNewRulesOnly() {
		Universe home = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_TRAITS);
		Map<Feature, Integer> counts = new EnumMap<>(Feature.class);
		int planets = 0;

		for (int n = 0; n <= SYSTEMS; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null || body.kind() != BodySpec.Kind.PLANET) {
					continue;
				}

				planets++;

				for (Feature feature : NEW) {
					if (world.has(feature)) {
						counts.merge(feature, 1, Integer::sum);
					}
				}

				// Locked worlds are those close round their stars, and keep one face to them: their days never end.
				assertEquals(n != 0 && PlanetGenerator.locks(body, system.systemTraits()), world.has(Feature.LOCKED), body.name());

				if (world.has(Feature.LOCKED)) {
					assertTrue(Double.isInfinite(SolarTime.dayLength(system, body)), body.name() + "'s day is " + SolarTime.dayLength(system, body));
				}

				// A hollow world's life is all in its caverns.
				if (world.has(Feature.HOLLOW)) {
					assertTrue(world.has(Feature.FROZEN_CAVERNS) && world.lifeless() && world.livesBelow(), body.name());
				}

				assertTrue(world.giant() || PlanetDescription.sentence(world).endsWith("."), body.name());
			}
		}

		for (Feature feature : NEW) {
			assertTrue(counts.getOrDefault(feature, 0) > 0, feature + " never occurs in " + planets + " planets: " + counts);
		}

		System.out.println(planets + " planets: " + counts);
		Universe old = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_ORIGINAL);

		for (int n = 0; n <= 60; n++) {
			Universe system = old.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);
				assertTrue(world == null || NEW.stream().noneMatch(world::has), body.name() + " by the old rules");
			}
		}
	}

	@Test
	void aLockedWorldIsScorchedUnderItsStarAndFrozenOpposite() {
		BodySpec body = find((world, b) -> world.has(Feature.LOCKED) && !world.lifeless() && !world.giant());
		Universe system = SYSTEM_OF.get(body);
		Universe.within(system, () -> {
			PlanetClimate climate = PlanetClimate.of(system, body);
			assertTrue(climate.locked(), body.name());
			Vector3d toward = PlanetClimate.sunward(body);
			double base = climate.baseTemperature();
			double day = climate.latitudeShift(toward.x, toward.y, toward.z), night = climate.latitudeShift(-toward.x, -toward.y, -toward.z);
			assertTrue(day > 1, body.name() + ": under its star only " + day + " warmer");
			assertTrue(night < -1.2, body.name() + ": opposite only " + night + " colder");
			// The ring between is as warm as the world is.
			Vector3d ring = new Vector3d(toward).cross(new Vector3d(0, 1, 0)).normalize();
			assertEquals(0, climate.latitudeShift(ring.x, ring.y, ring.z), 1e-9, body.name());
			System.out.println(body.name() + " (" + PlanetDescription.phrase(system.traits(body)) + ", " + base + "): day " + day + ", night " + night);
			return null;
		});
	}

	@Test
	void crystalFieldsHaveSpiresInThem() {
		BodySpec body = find((world, b) -> world.has(Feature.CRYSTALS));
		CrystalField field = CrystalField.of(body, SYSTEM_OF.get(body).traits(body));
		int r = body.halfWidth(), in = 0, spires = 0, tallest = 0;
		Vector3d p = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			for (int lx = -r; lx < r; lx += 2) {
				for (int lz = -r; lz < r; lz += 2) {
					face.localToBody().apply(p.set(lx + 0.5, r, lz + 0.5), p);
					CrystalField.Spot spot = field.spotAt(p.x, p.y, p.z);

					if (spot != null) {
						in++;
						int height = field.spireAt(spot, p.x, p.y, p.z).height();
						spires += height > 0 ? 1 : 0;
						tallest = Math.max(tallest, height);
					}
				}
			}
		}

		assertTrue(in > 50 && spires > 5, body.name() + ": " + in + " in fields, " + spires + " under spires");
		assertTrue(tallest <= CrystalField.SPIRE_TALLEST, "a spire " + tallest + " tall");
	}

	@Test
	void hollowWorldsAreMostlyCavernUnderAThinCrust() {
		BodySpec body = find((world, b) -> world.has(Feature.HOLLOW));
		FrozenCaverns hollow = FrozenCaverns.of(body, true), frozen = new FrozenCaverns(body);
		int r = body.halfWidth();
		double[] open = new double[2];
		int columns = 0, roof = Integer.MAX_VALUE;

		for (int lx = -r + 8; lx < r - 8; lx += 7) {
			for (int lz = -r + 8; lz < r - 8; lz += 7) {
				columns++;

				for (int i = 0; i < 2; i++) {
					FrozenCaverns caverns = i == 0 ? hollow : frozen;

					for (int ly = caverns.lowestCell(); ly <= Math.min(caverns.highestCell(), r - 1); ly++) {
						FrozenCaverns.Cell cell = caverns.at(lx + 0.5, ly + 0.5, lz + 0.5, 0, 1, 0, ly, r - 1 - ly);

						if (cell == FrozenCaverns.Cell.OPEN || cell == FrozenCaverns.Cell.ON_FLOOR || cell == FrozenCaverns.Cell.WATER) {
							open[i]++;

							if (i == 0) {
								roof = Math.min(roof, r - 1 - ly);
							}
						}
					}
				}
			}
		}

		double hollowOpen = open[0] / columns, frozenOpen = open[1] / columns;
		assertTrue(hollowOpen > 20 && hollowOpen > 2 * frozenOpen, body.name() + ": " + hollowOpen + " open a column, against " + frozenOpen + " under a frozen world's crust");
		assertTrue(roof >= FrozenCaverns.ROOF, "a roof only " + roof + " thick");
		System.out.println(body.name() + " (half-width " + r + "): " + hollowOpen + " open a column (frozen " + frozenOpen + "), middle " + hollow.middle() + ", thinnest roof " + roof);
	}

	@Test
	void fungalWorldsGrowFungiInPlaceOfTrees() {
		BodySpec body = find((world, b) -> world.has(Feature.FUNGAL) && !world.giant());
		Universe system = SYSTEM_OF.get(body);
		Universe.within(system, () -> {
			PlanetClimate climate = PlanetClimate.of(system, body);
			PlanetTerrain terrain = PlanetTerrain.of(body);
			Map<PlanetBiome, Integer> seen = new EnumMap<>(PlanetBiome.class);
			int r = body.halfWidth();

			for (CubeFace face : CubeFace.ALL) {
				for (int lx = -r + 2; lx < r - 2; lx += 6) {
					for (int lz = -r + 2; lz < r - 2; lz += 6) {
						seen.merge(climate.surfaceBiome(face, lx, lz, terrain.groundOffset(face, lx, lz)), 1, Integer::sum);
					}
				}
			}

			assertTrue(seen.containsKey(PlanetBiome.FUNGAL_FOREST) || seen.containsKey(PlanetBiome.MUSHROOM_FIELDS), body.name() + ": " + seen);

			for (PlanetBiome biome : seen.keySet()) {
				assertEquals(biome, PlanetClimate.fungal(biome), body.name() + " has " + biome);
			}

			System.out.println(body.name() + ": " + seen);
			return null;
		});
	}

	/** The biomes with woods in them, more or fewer trees. */
	private static final Set<PlanetBiome> WOODED = EnumSet.of(PlanetBiome.FOREST, PlanetBiome.FLOWER_FOREST, PlanetBiome.BIRCH_FOREST, PlanetBiome.DARK_FOREST,
			PlanetBiome.TAIGA, PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA, PlanetBiome.OLD_GROWTH_PINE_TAIGA, PlanetBiome.OLD_GROWTH_BIRCH_FOREST, PlanetBiome.SNOWY_TAIGA,
			PlanetBiome.JUNGLE, PlanetBiome.SPARSE_JUNGLE, PlanetBiome.BAMBOO_JUNGLE, PlanetBiome.PALE_GARDEN, PlanetBiome.DAPPLED_FOREST, PlanetBiome.CHERRY_GROVE,
			PlanetBiome.WINDSWEPT_FOREST, PlanetBiome.GROVE, PlanetBiome.MANGROVE_SWAMP);

	@Test
	void thinLifeHasFewerWoodsThanRichLife() {
		Universe home = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_TRAITS);
		// Wooded and all land samples, on worlds of thin life, life like Cradle's, and rich life.
		int[][] counts = new int[3][2];

		for (int n = 1; n <= 200; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world == null || body.kind() != BodySpec.Kind.PLANET || world.giant() || world.lifeless() || world.has(Feature.FUNGAL) || world.dry()) {
					continue;
				}

				int group = world.life() < PlanetClimate.THIN_LIFE ? 0 : world.life() > PlanetClimate.RICH_LIFE ? 2 : 1;
				Universe.within(system, () -> {
					PlanetClimate climate = PlanetClimate.of(system, body);
					PlanetTerrain terrain = PlanetTerrain.of(body);
					int r = body.halfWidth();

					for (CubeFace face : CubeFace.ALL) {
						for (int lx = -r + 4; lx < r - 4; lx += 12) {
							for (int lz = -r + 4; lz < r - 4; lz += 12) {
								int ground = terrain.groundOffset(face, lx, lz);

								if (ground > PlanetTerrain.SEA_LEVEL_OFFSET) {
									counts[group][1]++;
									counts[group][0] += WOODED.contains(climate.surfaceBiome(face, lx, lz, ground)) ? 1 : 0;
								}
							}
						}
					}

					return null;
				});
			}
		}

		double thin = counts[0][0] / Math.max(1.0, counts[0][1]), mid = counts[1][0] / Math.max(1.0, counts[1][1]), rich = counts[2][0] / Math.max(1.0, counts[2][1]);
		System.out.println("wooded: thin life " + thin + " of " + counts[0][1] + ", like Cradle's " + mid + " of " + counts[1][1] + ", rich " + rich + " of " + counts[2][1]);
		assertTrue(counts[0][1] > 100 && counts[1][1] > 100, "too few samples");
		assertTrue(thin < mid, "thin life " + thin + " wooded, against " + mid);

		if (counts[2][1] > 100) {
			assertTrue(rich > mid, "rich life " + rich + " wooded, against " + mid);
		}

		// What thins or thickens is woods only, and never turns a wood into a different climate's.
		for (PlanetBiome biome : PlanetBiome.values()) {
			assertEquals(biome.surface() == PlanetBiome.Surface.SNOW, PlanetClimate.thinned(biome).surface() == PlanetBiome.Surface.SNOW, biome.name());
		}
	}

	private static final Map<BodySpec, Universe> SYSTEM_OF = new HashMap<>();

	/** The first planet of the new rules' systems that passes a test. */
	private static BodySpec find(BiPredicate<PlanetTraits, BodySpec> test) {
		Universe home = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_TRAITS);

		for (int n = 0; n <= SYSTEMS * 3; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = system.traits(body);

				if (world != null && body.kind() == BodySpec.Kind.PLANET && test.test(world, body)) {
					SYSTEM_OF.put(body, system);
					return body;
				}
			}
		}

		throw new AssertionError("no such world in " + SYSTEMS * 3 + " systems");
	}
}
