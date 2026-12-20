package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AsteroidFieldTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261120L, 1.5);

	@Test
	void everyClusterHasRocksAllWithinItsBuildSphere() {
		for (OrbitingPlot plot : UNIVERSE.plots()) {
			AsteroidField field = AsteroidField.of(plot);
			assertTrue(field.rocks().size() >= 4, plot.name() + " has " + field.rocks().size() + " rocks");

			for (AsteroidField.Rock rock : field.rocks()) {
				double far = Math.sqrt(rock.x() * rock.x() + rock.y() * rock.y() + rock.z() * rock.z()) + rock.bound();
				assertTrue(far < plot.buildRadius(), plot.name() + " has a rock reaching " + far + " out of " + plot.buildRadius());
			}
		}
	}

	@Test
	void theSameClusterIsAlwaysTheSame() {
		OrbitingPlot plot = UNIVERSE.plots().get(3);
		AsteroidField field = AsteroidField.of(plot);
		AsteroidField.Rock rock = field.rocks().get(0);
		// A field built afresh from an equal plot (not the cached one) agrees cell for cell.
		AsteroidField again = AsteroidField.of(new OrbitingPlot(plot.index(), plot.name(), plot.kind(), plot.orbit(), plot.reach(), plot.seed(), plot.scale() + 0));
		assertEquals(field.rocks(), again.rocks());

		for (int i = 0; i < 200; i++) {
			int x = (int) Math.floor(rock.x()) + i % 7 - 3, y = (int) Math.floor(rock.y()) + i / 7 % 7 - 3, z = (int) Math.floor(rock.z()) + i / 49 - 2;
			assertEquals(field.at(x, y, z), again.at(x, y, z));
		}
	}

	@Test
	void rocksAreRicherInOreThanPlanetsAndHaveTheirKindsOfStone() {
		Map<AsteroidField.Material, Integer> counts = new EnumMap<>(AsteroidField.Material.class);
		int solid = 0, ore = 0;

		for (OrbitingPlot plot : UNIVERSE.plots()) {
			AsteroidField field = AsteroidField.of(plot);

			for (AsteroidField.Rock rock : field.rocks()) {
				int b = (int) Math.ceil(rock.bound());

				for (int x = -b; x <= b; x += 2) {
					for (int y = -b; y <= b; y += 2) {
						for (int z = -b; z <= b; z += 2) {
							int cx = (int) Math.floor(rock.x()) + x, cy = (int) Math.floor(rock.y()) + y, cz = (int) Math.floor(rock.z()) + z;
							AsteroidField.Material m = field.at(cx, cy, cz);

							if (m != null && m != AsteroidField.Material.HOLLOW) {
								solid++;
								ore += m.isOre() ? 1 : 0;
								counts.merge(m, 1, Integer::sum);
							}
						}
					}
				}
			}
		}

		double share = ore / (double) solid;
		// Planets' ores are about 2% of their rock (PlanetUnderground); asteroids several times that.
		assertTrue(share > 0.04 && share < 0.15, "ore is " + share + " of the rock");
		assertTrue(counts.containsKey(AsteroidField.Material.STONE) && counts.containsKey(AsteroidField.Material.BASALT)
				&& counts.containsKey(AsteroidField.Material.PACKED_ICE) && counts.containsKey(AsteroidField.Material.DEEPSLATE), "every kind of rock: " + counts.keySet());
		assertTrue(counts.containsKey(AsteroidField.Material.IRON_ORE) || counts.containsKey(AsteroidField.Material.DEEPSLATE_IRON_ORE), "iron");
	}

	@Test
	void theSurfaceIsLumpyButNeverFarFromTheRadius() {
		AsteroidField field = AsteroidField.of(UNIVERSE.plots().get(0));
		AsteroidField.Rock rock = field.rocks().get(0);
		double low = Double.POSITIVE_INFINITY, high = 0;
		Random random = new Random(1);

		for (int i = 0; i < 2000; i++) {
			double x = random.nextGaussian(), y = random.nextGaussian(), z = random.nextGaussian(), n = Math.sqrt(x * x + y * y + z * z);
			double s = field.surface(rock, x / n, y / n, z / n);
			low = Math.min(low, s);
			high = Math.max(high, s);
		}

		assertTrue(low >= rock.radius() * (1 - AsteroidField.ROUGHNESS) - 1e-9 && high <= rock.radius() * (1 + AsteroidField.ROUGHNESS) + 1e-9);
		assertTrue(high - low > 0.2 * rock.radius(), "lumpy: from " + low + " to " + high);
	}
}
