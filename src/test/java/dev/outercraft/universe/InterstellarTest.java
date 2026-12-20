package dev.outercraft.universe;

import java.util.Random;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InterstellarTest {
	private static final long[] SEEDS = {0, 1, -987654321L, 0x5EED_CAFE_F00DL, 42, 7_777_777L};

	private static Interstellar map(long seed, double scale, double orbits) {
		return Interstellar.of(Galaxy.seedFor(seed), scale, orbits);
	}

	@Test
	void everyStarIsASystemInsideTheGalaxysCircleAndHeights() {
		for (long seed : SEEDS) {
			Interstellar map = map(seed, 1, 1);
			Vector3d p = new Vector3d();
			double edge = map.edge();

			assertTrue(map.reachable(0), "home");
			assertEquals(map.galaxy().systems().size(), map.count(), "every star can be flown to");

			for (int i = 0; i < map.count(); i++) {
				map.place(i, p);
				assertTrue(Math.hypot(p.x, p.z) + edge < Interstellar.REACH, seed + ": " + i + " at " + p);
				assertTrue(Math.abs(p.y) + edge <= Interstellar.TOP, seed + ": " + i + " at " + p);
				assertTrue(p.length() >= Galaxy.HOLE_CLEARING + edge - 1, seed + ": " + i + " near the black hole at " + p);
				assertTrue(Interstellar.isIn(p.x, p.y, p.z));
				assertEquals(Math.rint(p.x), p.x, "on a whole block");
			}

			System.out.printf("seed %d: %,d systems, %.0f parsecs thick each way%n", seed, map.count(), map.galaxy().thickness());
			assertTrue(map.count() > 100_000, seed + ": only " + map.count());
			assertTrue(!map.reachable(map.count()));
		}
	}

	@Test
	void starsAreNumberedOutwardFromHome() {
		Interstellar map = map(1, 1, 1);
		Galaxy galaxy = map.galaxy();
		Vector3d home = galaxy.home().position(new Vector3d());
		double last = 0;

		for (Galaxy.StarSystem system : galaxy.systems()) {
			double d = system.position(new Vector3d()).distance(home);
			assertTrue(d >= last, system + " out of order");
			last = d;
		}
	}

	@Test
	void everyWorldSizeHasRoomForItsSystems() {
		for (double[] size : new double[][] {{0.25, 1}, {1, 1}, {2, 1}, {3, 1}, {5, 1}, {10, 0.5}, {10, 1}, {10, 1.5}}) {
			PlotLayout.Geometry g = PlotLayout.Geometry.of(size[0], size[1]);
			long start = System.nanoTime();
			Interstellar map = map(1, size[0], size[1]);
			System.out.printf("%.2fx, orbits %.1f: %,d systems, %.0f pc thick each way, %.1f blocks a parsec (made in %.1f s); corners for %,d, cubes for %,d%n", size[0], size[1],
					map.count(), map.galaxy().thickness(), map.blocksPerParsec(), (System.nanoTime() - start) / 1e9, g.cornerSystems(), g.cubeSystems());
			assertTrue(map.count() <= g.systemRoom());
			assertTrue(map.count() > 1000);
		}
	}

	@Test
	void noTwoSystemsSpheresMeet() {
		for (long seed : SEEDS) {
			Interstellar map = map(seed, 1, 1);
			Vector3d p = new Vector3d();
			double[] closest = {Double.POSITIVE_INFINITY};

			for (int i = 0; i < map.count(); i++) {
				map.place(i, p);
				int self = i;
				map.near(p.x, p.y, p.z, 3 * map.edge(), j -> {
					if (j != self) {
						closest[0] = Math.min(closest[0], map.place(j).distance(p));
					}
				});
			}

			System.out.printf("seed %d: the closest two systems' places %.0f blocks apart (edges at %.0f)%n", seed, closest[0], map.edge());
			assertTrue(closest[0] > 2 * map.edge(), seed + ": " + closest[0]);
		}
	}

	@Test
	void theGalaxyAndInterstellarSpaceMapBothWays() {
		Interstellar map = map(1, 1, 1);

		for (Galaxy.StarSystem system : map.galaxy().systems().subList(0, 200)) {
			Vector3d world = map.place(system.index(), new Vector3d());
			Vector3d back = map.galaxyAt(world.x, world.y, world.z, new Vector3d());
			// Within the block it was rounded to.
			assertTrue(back.distance(system.position(new Vector3d())) < 1 / map.blocksPerParsec(), system + " came back at " + back);
		}
	}

	@Test
	void neighborsAreHundredsOfThousandsOfBlocksApart() {
		for (long seed : SEEDS) {
			Interstellar map = map(seed, 1, 1);
			Vector3d home = map.place(0, new Vector3d());
			int nearest = map.nearest(home.x + map.edge() * 2.5, home.y, home.z);
			double d = Double.POSITIVE_INFINITY;

			for (int i = 1; i < map.count(); i++) {
				d = Math.min(d, map.place(i).distance(home));
			}

			System.out.printf("seed %d: Lantern's nearest neighbor %.0f blocks off, %.0f past both edges%n", seed, d, d - 2 * map.edge());
			assertTrue(d > 2 * map.edge() && d < 3_000_000, seed + ": nearest " + d);
			assertTrue(nearest >= 0);
		}
	}

	@Test
	void withinAndNearestAgreeWithLookingAtEveryStar() {
		Interstellar map = map(0x5EED_CAFE_F00DL, 1, 1);
		Random random = new Random(3);
		Vector3d p = new Vector3d(), star = new Vector3d();

		for (int k = 0; k < 300; k++) {
			int s = random.nextInt(map.count());
			double spread = 0.7 * map.edge();
			map.place(s, p).add(random.nextGaussian() * spread, random.nextGaussian() * spread, random.nextGaussian() * spread);
			int best = -1;
			double nearest = Double.POSITIVE_INFINITY;

			for (int i = 0; i < map.count(); i++) {
				double d = map.place(i, star).distance(p);

				if (d < nearest) {
					nearest = d;
					best = i;
				}
			}

			assertEquals(best, map.nearest(p.x, p.y, p.z));
			assertEquals(nearest <= map.edge() ? best : -1, map.within(p.x, p.y, p.z));
		}
	}

	@Test
	void aStarsSpaceIsItsSphereBetweenTheStars() {
		Universe home = Universe.forSeed(5, 1, WorldScale.ORBITS_DEFAULT, 0);
		Interstellar map = Interstellar.of(home);
		BodySpec star = home.star();
		Vector3d place = map.place(0, new Vector3d());
		double edge = map.edge();

		// The star's space is centered on its place, with space's own axes.
		Vector3d middle = star.spaceTransform().bodyToPlot(new Vector3d(), new Vector3d());
		assertEquals(0, middle.distance(place), 1e-6);
		assertEquals(CubeFace.POS_Y, star.spaceTransform().face());
		Frame frame = home.star().spaceFrame();
		Vector3d d = frame.directionToSpace(new Vector3d(0.2, 0.7, -0.4), 1234, new Vector3d());
		assertTrue(d.distance(new Vector3d(0.2, 0.7, -0.4)) < 1e-12, "turned to " + d);

		Vector3d out = new Vector3d(0.3, -0.5, 0.8).normalize();
		Vector3d inside = new Vector3d(out).mul(edge - 1).add(place), outside = new Vector3d(out).mul(edge + 1).add(place);
		Frame in = home.frameAt(inside.x, inside.y, inside.z);
		assertTrue(in != null && in.isSpace() && in.body().equals(star), "in " + in);
		assertNull(home.frameAt(outside.x, outside.y, outside.z));

		// Another system's star likewise.
		Universe other = home.systemFor(1);
		Vector3d there = map.place(1, new Vector3d());
		Frame at = home.frameAt(there.x, there.y + 100, there.z);
		assertTrue(at != null && at.body().equals(other.star()), "at " + at);
		assertEquals(0, other.star().spaceTransform().bodyToPlot(new Vector3d(), new Vector3d()).distance(there), 1e-6);
	}

	@Test
	void theBlackHoleIsAtTheWorldsMiddle() {
		Interstellar map = map(1, 1, 1);
		assertEquals(0, map.blackHole().length(), 1e-12);
		Vector3d center = map.toWorld(new Vector3d(), new Vector3d());
		assertEquals(0, center.length(), 1e-9);
		// The disk lies flat: its rim at the world's middle height.
		Vector3d rim = map.toWorld(new Vector3d(Galaxy.RADIUS, 0, 0), new Vector3d());
		assertEquals(0, rim.y, 1e-6);
		assertEquals(Interstellar.REACH - map.edge() - PlotLayout.CORNER_MARGIN, rim.length(), 1);
	}

	@Test
	void aNearStarInOnesSightsIsNamedBeforeAFarOneOnTheCrosshair() {
		Interstellar map = map(1, 1, 1);
		Vector3d lantern = map.place(0, new Vector3d());
		int near = 1, far = map.count() - 1;

		// From Lantern: looking at its nearest neighbor names it; looking halfway toward the farthest star, still the near one while it is in sights.
		Vector3d toNear = map.place(near, new Vector3d()).sub(lantern).normalize();
		assertEquals(near, map.inSights(lantern, toNear, Math.toRadians(15)));
		Vector3d toFar = map.place(far, new Vector3d()).sub(lantern).normalize();
		Vector3d between = new Vector3d(toNear).lerp(toFar, 0.5).normalize();

		if (between.angle(toNear) < Math.toRadians(14)) {
			assertEquals(near, map.inSights(lantern, between, Math.toRadians(15)), "the near star, before one far off nearer the crosshair");
		}

		assertEquals(-1, map.inSights(lantern, new Vector3d(toNear).negate(), Math.toRadians(0.001)), "nothing straight behind, to a hair");
	}
}
