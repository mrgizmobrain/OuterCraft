package dev.outercraft.galaxy;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.Ecliptic;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalaxyTest {
	@Test
	void sameWorldSameGalaxy() {
		Galaxy a = Galaxy.of(Universe.forSeed(42, 1.5));
		Galaxy b = Galaxy.of(Universe.forSeed(42, 1.5));
		Galaxy other = Galaxy.of(Universe.forSeed(43, 1.5));
		assertNotNull(a);
		assertNotNull(other);
		assertEquals(a.systems(), b.systems());
		assertNotEquals(a.systems().get(1), other.systems().get(1));
		// What a client is sent (the bodies, not the seed) gives the same galaxy.
		assertEquals(a.systems(), Galaxy.of(Universe.of(Universe.forSeed(42, 1.5).bodies())).systems());
	}

	@Test
	void everyWorldSizeHasTheWholeGalaxyPackedWithSystemsToGoTo() {
		long seed = Galaxy.seedFor(1);

		for (double[] size : new double[][] {{1, 1}, {2, 1}, {3, 1}, {5, 1}, {10, 0.5}, {10, 1}, {10, 1.5}}) {
			Galaxy galaxy = Galaxy.of(seed, size[0], size[1]);
			System.out.printf("%.0fx, orbits %.1f: %,d systems, %.0f pc thick each way%n", size[0], size[1], galaxy.reachable(), galaxy.thickness());
			assertEquals(galaxy.systems().size(), galaxy.reachable());
			assertTrue(galaxy.reachable() <= Galaxy.TARGET);
			assertTrue(galaxy.reachable() >= (size[0] >= 10 ? 1000 : size[0] >= 5 ? 5000 : 50_000), "at " + size[0] + "x, orbits " + size[1]);
		}
	}

	@Test
	void packedNoNearerThanApartAndNoRoomLeft() {
		Galaxy galaxy = Galaxy.of(Galaxy.seedFor(3), 10, 1);
		double apart = galaxy.apart();
		List<Galaxy.StarSystem> all = galaxy.systems();
		double nearestAll = Double.POSITIVE_INFINITY;

		for (int i = 0; i < all.size(); i++) {
			double nearest = Double.POSITIVE_INFINITY;

			for (int j = 0; j < all.size(); j++) {
				if (i != j) {
					Galaxy.StarSystem a = all.get(i), b = all.get(j);
					nearest = Math.min(nearest, Math.sqrt((a.x() - b.x()) * (a.x() - b.x()) + (a.y() - b.y()) * (a.y() - b.y()) + (a.z() - b.z()) * (a.z() - b.z())));
				}
			}

			assertTrue(nearest >= apart - 1e-9, "system " + i + " " + nearest + " from another, at least " + apart);
			nearestAll = Math.min(nearestAll, nearest);
		}

		// Packed: few places in the disk are left farther than 2 apart from every system.
		Random random = new Random(5);
		int empty = 0, tries = 2000;

		for (int k = 0; k < tries; k++) {
			double r = Galaxy.RADIUS * 0.9 * Math.sqrt(random.nextDouble()), t = random.nextDouble() * 2 * Math.PI;
			double x = r * Math.cos(t), y = (2 * random.nextDouble() - 1) * galaxy.thickness() * 0.8, z = r * Math.sin(t);

			if (Math.hypot(Math.hypot(x, y), z) < Galaxy.HOLE_CLEARING / galaxy.blocksPerParsec() + 3 * apart) {
				continue;
			}

			boolean near = false;

			for (Galaxy.StarSystem s : all) {
				if ((s.x() - x) * (s.x() - x) + (s.y() - y) * (s.y() - y) + (s.z() - z) * (s.z() - z) < 4 * apart * apart) {
					near = true;
					break;
				}
			}

			empty += near ? 0 : 1;
		}

		System.out.printf("10x: %,d systems, nearest two %.0f pc apart (at least %.0f); %d of %d places with none within twice that%n", all.size(), nearestAll, apart, empty, tries);
		assertTrue(empty < tries / 50, "packed: " + empty + " empty places");
	}

	@Test
	void homeOnAnArmPartwayOut() {
		Galaxy galaxy = Galaxy.of(7, 4000);
		Galaxy.StarSystem home = galaxy.home();
		double r = Math.hypot(home.x(), home.z());
		assertEquals(GalaxyShape.HOME.arrival() * Galaxy.RADIUS, r, 1e-6);
		assertTrue(galaxy.armFactor(home.x(), home.z()) > 0.5, "home is on an arm");
		assertEquals(Galaxy.Kind.YELLOW_DWARF, home.kind());
		assertEquals(1, home.luminosity(), 1e-9);
	}

	@Test
	void mostlyRedDwarfsAFewBlueGiants() {
		for (long seed = 0; seed < 2; seed++) {
			Galaxy galaxy = Galaxy.of(Galaxy.seedFor(seed), 1, 1);
			Map<Galaxy.Kind, Integer> counts = new EnumMap<>(Galaxy.Kind.class);
			int blueOnArms = 0, n = galaxy.systems().size();

			for (Galaxy.StarSystem system : galaxy.systems()) {
				counts.merge(system.kind(), 1, Integer::sum);
				double r = Math.hypot(system.x(), system.z());
				assertTrue(r <= Galaxy.RADIUS, "inside the disk");
				assertTrue(system.temperature() >= system.kind().coolest && system.temperature() <= system.kind().hottest);
				assertTrue(system.mass() > 0 && system.radius() > 0);

				if (system.kind() == Galaxy.Kind.BLUE_GIANT) {
					blueOnArms += galaxy.armFactor(system.x(), system.z()) > 0.5 ? 1 : 0;
				}
			}

			System.out.println("kinds: " + counts);
			assertEquals(counts.get(Galaxy.Kind.BLUE_GIANT), blueOnArms, "blue giants keep to the arms: " + blueOnArms + " of " + counts);
			assertTrue(counts.get(Galaxy.Kind.RED_DWARF) > 0.6 * n, "mostly red dwarfs: " + counts);
			assertTrue(counts.get(Galaxy.Kind.BLUE_GIANT) > 0.0005 * n && counts.get(Galaxy.Kind.BLUE_GIANT) < 0.02 * n, "a few blue giants: " + counts);
		}
	}

	@Test
	void skyIsABandWithTheCoreBehindDust() {
		Galaxy galaxy = Galaxy.of(Galaxy.seedFor(11), 1, 1);
		Vector3d home = galaxy.home().position(new Vector3d());
		List<Galaxy.SkyStar> sky = galaxy.skyFrom(home);
		assertEquals(galaxy.systems().size() - 1, sky.size());
		// The far-off stars lie along the band; the near ones fill the whole sky.
		List<Galaxy.SkyStar> far = sky.stream().filter(s -> s.distance() > 2000).toList();
		long farInBand = far.stream().filter(s -> Math.abs(s.direction().y()) < Math.sin(Math.toRadians(15))).count();
		assertTrue(farInBand > 0.9 * far.size(), "far-off stars lie near the band: " + farInBand + " of " + far.size());
		List<Galaxy.SkyStar> near = sky.stream().filter(s -> s.distance() < 600).toList();
		long offBand = near.stream().filter(s -> Math.abs(s.direction().y()) > Math.sin(Math.toRadians(30))).count();
		assertTrue(offBand > 0.25 * near.size(), "near stars all round the sky, not only along the band: " + offBand + " of " + near.size());

		// In every part of the sky (each of its eight octants), some of the nearest.
		int[] octants = new int[8];
		List<Galaxy.SkyStar> nearest = sky.stream().sorted((a, b) -> Double.compare(a.distance(), b.distance())).limit(200).toList();

		for (Galaxy.SkyStar s : nearest) {
			Vector3dc d = s.direction();
			octants[(d.x() > 0 ? 1 : 0) + (d.y() > 0 ? 2 : 0) + (d.z() > 0 ? 4 : 0)]++;
		}

		System.out.printf("sky: %,d far, %,d in the band; %,d near, %,d off it; nearest 200 by octant %s%n", far.size(), farInBand, near.size(), offBand, Arrays.toString(octants));

		for (int count : octants) {
			assertTrue(count > 5, "near stars all round the sky: " + Arrays.toString(octants));
		}

		Vector3d toCore = new Vector3d(home).negate().normalize();
		Vector3d away = new Vector3d(home).normalize();
		Vector3d up = new Vector3d(0, 1, 0);
		double[] core = galaxy.glow(home, toCore, 160), anticenter = galaxy.glow(home, away, 160), pole = galaxy.glow(home, up, 160);
		assertTrue(core[0] > anticenter[0] * 2, "the core is the brightest part of the band");
		assertTrue(anticenter[1] > pole[1] * 3, "the band is brighter than the sky away from it");
		// Just off the plane toward the core, past the dust lane, it is brighter than right along the plane.
		Vector3d offPlane = new Vector3d(toCore).add(0, 0.05, 0).normalize();
		assertTrue(galaxy.glow(home, offPlane, 160)[1] > core[1], "a dark lane of dust runs along the band");
		assertTrue(core[0] / core[2] > 1.1, "the dust reddens the core");
	}

	@Test
	void tiltedAgainstTheSolarSystem() {
		for (long seed = 0; seed < 10; seed++) {
			Galaxy galaxy = Galaxy.of(seed, 300);
			Vector3d north = galaxy.north(new Vector3d());
			assertEquals(1, north.length(), 1e-9);
			assertEquals(1 / Math.sqrt(3), north.dot(Ecliptic.NORMAL), 1e-9);
			assertEquals(0, north.distance(0, 1, 0), 1e-12, "flat in the world");
			assertEquals(1, galaxy.toSpace().determinant(), 1e-9);
		}
	}
}
