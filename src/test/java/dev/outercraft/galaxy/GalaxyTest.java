package dev.outercraft.galaxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.Ecliptic;
import dev.outercraft.universe.Universe;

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
	void fewerSystemsInBiggerWorlds() {
		assertEquals(6000, Galaxy.systemCount(0.25));
		assertEquals(6000, Galaxy.systemCount(1.5));
		assertTrue(Galaxy.systemCount(3) < 2000);
		assertTrue(Galaxy.systemCount(10) >= 200 && Galaxy.systemCount(10) <= 400);
		// Every one has room at the default size; the biggest worlds have room for fewer than they show.
		assertEquals(6000, Galaxy.roomFor(1.5, 1.5));
		assertEquals(Galaxy.systemCount(2), Galaxy.roomFor(2, 1));
		for (double scale : dev.outercraft.universe.WorldScale.STEPS) {
			System.out.printf("room at %.2fx: %d, %d, %d of %d%n", scale, Galaxy.roomFor(scale, 0.5), Galaxy.roomFor(scale, 1), Galaxy.roomFor(scale, 1.5), Galaxy.systemCount(scale));
		}
		assertTrue(Galaxy.roomFor(10, 1) >= 150, "at 10x: " + Galaxy.roomFor(10, 1));
		assertTrue(Galaxy.roomFor(10, 1.5) >= 10, "at 10x with the widest orbits: " + Galaxy.roomFor(10, 1.5));
		assertEquals(6000, Galaxy.of(Universe.forSeed(1, 1)).systems().size());
	}

	@Test
	void homeOnAnArmPartwayOut() {
		Galaxy galaxy = Galaxy.of(7, 4000);
		Galaxy.StarSystem home = galaxy.home();
		double r = Math.hypot(home.x(), home.z());
		assertEquals(Galaxy.HOME_RADIUS * Galaxy.RADIUS, r, 1e-6);
		assertTrue(galaxy.armFactor(home.x(), home.z()) > 0.5, "home is on an arm");
		assertEquals(Galaxy.Kind.YELLOW_DWARF, home.kind());
		assertEquals(1, home.luminosity(), 1e-9);
	}

	@Test
	void mostlyRedDwarfsAFewBlueGiants() {
		for (long seed = 0; seed < 5; seed++) {
			Galaxy galaxy = Galaxy.of(seed, 4000);
			Map<Galaxy.Kind, Integer> counts = new EnumMap<>(Galaxy.Kind.class);
			int blueOnArms = 0;

			for (Galaxy.StarSystem system : galaxy.systems()) {
				counts.merge(system.kind(), 1, Integer::sum);
				double r = Math.hypot(system.x(), system.z());
				assertTrue(r <= Galaxy.RADIUS, "inside the disk");
				assertTrue(system.temperature() >= system.kind().coolest && system.temperature() <= system.kind().hottest);
				assertTrue(system.mass() > 0 && system.radius() > 0);

				if (system.kind() == Galaxy.Kind.BLUE_GIANT) {
					blueOnArms += galaxy.armFactor(system.x(), system.z()) > 0.1 ? 1 : 0;
				}
			}

			assertTrue(blueOnArms >= 0.8 * counts.get(Galaxy.Kind.BLUE_GIANT), "blue giants keep to the arms: " + blueOnArms + " of " + counts);
			assertTrue(counts.get(Galaxy.Kind.RED_DWARF) > 2400, "mostly red dwarfs: " + counts);
			assertTrue(counts.getOrDefault(Galaxy.Kind.BLUE_GIANT, 0) > 5 && counts.get(Galaxy.Kind.BLUE_GIANT) < 80, "a few blue giants: " + counts);
		}
	}

	@Test
	void skyIsABandWithTheCoreBehindDust() {
		Galaxy galaxy = Galaxy.of(11, 4000);
		Vector3d home = galaxy.home().position(new Vector3d());
		List<Galaxy.SkyStar> sky = galaxy.skyFrom(home);
		assertEquals(3999, sky.size());
		// The far-off stars lie along the band; the near ones, most of them, fill the whole sky.
		List<Galaxy.SkyStar> far = sky.stream().filter(s -> s.distance() > 1000).toList();
		long farInBand = far.stream().filter(s -> Math.abs(s.direction().y()) < Math.sin(Math.toRadians(15))).count();
		assertTrue(farInBand > 0.6 * far.size(), "far-off stars lie near the band: " + farInBand + " of " + far.size());
		long offBand = sky.stream().filter(s -> Math.abs(s.direction().y()) > Math.sin(Math.toRadians(30))).count();
		assertTrue(offBand > 0.3 * sky.size(), "stars all round the sky, not only along the band: " + offBand);

		// In every part of the sky (each of its eight octants), plenty of them, the brightest included.
		int[] octants = new int[8];
		List<Galaxy.SkyStar> brightest = sky.stream().sorted((a, b) -> Double.compare(b.flux(), a.flux())).limit(400).toList();

		for (Galaxy.SkyStar s : brightest) {
			Vector3dc d = s.direction();
			octants[(d.x() > 0 ? 1 : 0) + (d.y() > 0 ? 2 : 0) + (d.z() > 0 ? 4 : 0)]++;
		}

		for (int count : octants) {
			assertTrue(count > 20, "bright stars all round the sky: " + java.util.Arrays.toString(octants));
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
			assertEquals(Math.cos(Math.toRadians(60)), north.dot(Ecliptic.NORMAL), 1e-9);
			assertEquals(1, galaxy.toSpace().determinant(), 1e-9);
		}
	}
}
