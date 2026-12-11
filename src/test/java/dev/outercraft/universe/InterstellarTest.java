package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;

class InterstellarTest {
	private static final long[] SEEDS = {0, 1, -987654321L, 0x5EED_CAFE_F00DL, 42, 7_777_777L};

	private static Interstellar map(long seed, double scale, double orbits) {
		return Interstellar.of(Galaxy.seedFor(seed), scale, orbits);
	}

	@Test
	void everyStarThatCanBeFlownToIsInsideTheQuarterAndTheHeightsAllowed() {
		for (long seed : SEEDS) {
			Interstellar map = map(seed, 1, 1);
			Vector3d p = new Vector3d();
			double edge = map.edge();

			assertTrue(map.reachable(0), "home");
			assertEquals(0, map.place(0, p).distance(Interstellar.HOME_X, Interstellar.HOME_Y, Interstellar.HOME_Z), 1e-6);

			for (int i = 0; i < map.count(); i++) {
				map.place(i, p);
				assertTrue(p.x + edge < -400_000 && p.z + edge < -400_000, seed + ": " + i + " at " + p);
				assertTrue(p.x - edge > -29_600_000 && p.z - edge > -29_600_000, seed + ": " + i + " at " + p);
				assertTrue(Math.abs(p.y) + edge <= PlotLayout.TOP && Math.abs(p.y) - edge > 8192, seed + ": " + i + " at " + p);
				assertTrue(Interstellar.isIn(p.x, p.z));
				assertEquals(Math.rint(p.x), p.x, "on a whole block");
			}

			System.out.printf("seed %d: %d of %d stars can be flown to%n", seed, map.count(), map.galaxy().systems().size());
			assertTrue(map.count() > 15_000, seed + ": only " + map.count());
			assertTrue(!map.reachable(map.count()));
		}
	}

	@Test
	void starsAreNumberedOutwardFromHomeThoseThatCanBeFlownToFirst() {
		Interstellar map = map(1, 1, 1);
		Galaxy galaxy = map.galaxy();
		Vector3d home = galaxy.home().position(new Vector3d());
		double last = 0;

		for (Galaxy.StarSystem system : galaxy.systems()) {
			if (system.index() == map.count()) {
				last = 0;
			}

			double d = system.position(new Vector3d()).distance(home);
			assertTrue(d >= last, system + " out of order");
			last = d;
		}
	}

	@Test
	void fewerCanBeFlownToWhereTheirSpacesDoNotAllFit() {
		for (double[] size : new double[][] {{1, 1}, {5, 1}, {10, 1.5}}) {
			PlotLayout.Geometry g = PlotLayout.Geometry.of(size[0], size[1]);
			Interstellar map = map(1, size[0], size[1]);
			System.out.printf("%.0fx, orbits %.1f: %d can be flown to; cubes for %d%n", size[0], size[1], map.count(), g.cubeSystems());
			assertTrue(map.count() - 1 <= g.cubeSystems());
			assertTrue(map.count() > 500);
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
		java.util.Random random = new java.util.Random(3);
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
	void anOldWorldsPlayerInHomesStarsSquareGoesToTheSamePlaceRoundIt() {
		Universe home = Universe.forSeed(5, 1, WorldScale.ORBITS_DEFAULT, 0);
		int[] old = home.geometry().spaceOrigin(0, SystemGenerator.STAR);
		Vector3d now = OldWorlds.fromOldStarSpace(home, old[0] + 5000, old[1] - 300, old[2] + 70);
		assertEquals(0, now.distance(Interstellar.of(home).place(0).add(5000, -300, 70)), 1e-6);
		assertNull(OldWorlds.fromOldStarSpace(home, old[0] + home.geometry().spacePlotSize(), old[1], old[2]));
		assertNull(OldWorlds.fromOldStarSpace(home, 100, 64, 100));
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
