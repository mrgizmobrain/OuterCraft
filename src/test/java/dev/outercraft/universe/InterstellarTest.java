package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;

class InterstellarTest {
	private static final long[] SEEDS = {0, 1, -987654321L, 0x5EED_CAFE_F00DL, 42, 7_777_777L};

	@Test
	void everyStarThatCanBeFlownToIsInsideTheQuarterAndTheHeightsAllowed() {
		for (long seed : SEEDS) {
			Galaxy galaxy = Galaxy.of(Galaxy.seedFor(seed), Galaxy.systemCount(1));
			Interstellar map = Interstellar.of(galaxy, galaxy.systems().size());
			Vector3d p = new Vector3d();
			double edge = map.edge();
			int reachable = 0;

			assertTrue(map.reachable(0), "home");
			assertEquals(0, map.place(0, p).distance(Interstellar.HOME_X, Interstellar.HOME_Y, Interstellar.HOME_Z), 1e-6);

			for (Galaxy.StarSystem system : galaxy.systems()) {
				if (!map.reachable(system.index())) {
					continue;
				}

				reachable++;
				map.place(system.index(), p);
				assertTrue(p.x + edge < -400_000 && p.z + edge < -400_000, seed + ": " + system + " at " + p);
				assertTrue(p.x - edge > -29_600_000 && p.z - edge > -29_600_000, seed + ": " + system + " at " + p);
				assertTrue(p.y - edge > 1_000_000 && p.y + edge < 19_500_000, seed + ": " + system + " at " + p);
				assertTrue(Interstellar.isIn(p.x, p.z));
			}

			System.out.printf("seed %d: %d of %d stars can be flown to%n", seed, reachable, galaxy.systems().size());
			assertTrue(reachable > 1000, seed + ": only " + reachable);
		}
	}

	@Test
	void noTwoSystemsSpheresMeet() {
		for (long seed : SEEDS) {
			Galaxy galaxy = Galaxy.of(Galaxy.seedFor(seed), Galaxy.systemCount(1));
			Interstellar map = Interstellar.of(galaxy, galaxy.systems().size());
			java.util.List<Vector3d> places = new java.util.ArrayList<>();

			for (int i = 0; i < galaxy.systems().size(); i++) {
				if (map.reachable(i)) {
					places.add(map.place(i, new Vector3d()));
				}
			}

			double closest = Double.POSITIVE_INFINITY;

			for (int i = 0; i < places.size(); i++) {
				for (int j = i + 1; j < places.size(); j++) {
					closest = Math.min(closest, places.get(i).distance(places.get(j)));
				}
			}

			System.out.printf("seed %d: the closest two systems' places %.0f blocks apart (edges at %.0f)%n", seed, closest, map.edge());
			assertTrue(closest > 2 * map.edge() + 2 * Interstellar.BAND, seed + ": " + closest);
		}
	}

	@Test
	void theGalaxyAndInterstellarSpaceMapBothWays() {
		Galaxy galaxy = Galaxy.of(Galaxy.seedFor(1), Galaxy.systemCount(1));
		Interstellar map = Interstellar.of(galaxy, galaxy.systems().size());

		for (Galaxy.StarSystem system : galaxy.systems().subList(0, 200)) {
			Vector3d world = map.place(system.index(), new Vector3d());
			Vector3d back = map.galaxyAt(world.x, world.y, world.z, new Vector3d());
			assertTrue(back.distance(system.position(new Vector3d())) < 1e-6, system + " came back at " + back);
		}
	}

	@Test
	void neighborsAreHundredsOfThousandsOfBlocksApart() {
		for (long seed : SEEDS) {
			Galaxy galaxy = Galaxy.of(Galaxy.seedFor(seed), Galaxy.systemCount(1));
			Interstellar map = Interstellar.of(galaxy, galaxy.systems().size());
			Vector3d home = map.place(0, new Vector3d()), p = new Vector3d();
			double nearest = Double.POSITIVE_INFINITY;

			for (int i = 1; i < galaxy.systems().size(); i++) {
				if (map.reachable(i)) {
					nearest = Math.min(nearest, map.place(i, p).distance(home));
				}
			}

			System.out.printf("seed %d: Lantern's nearest neighbor %.0f blocks off, %.0f past both edges%n", seed, nearest, nearest - 2 * map.edge());
			assertTrue(nearest > 2 * map.edge() && nearest < 3_000_000, seed + ": nearest " + nearest);
		}
	}

	@Test
	void withinAndNearestAgreeWithLookingAtEveryStar() {
		Galaxy galaxy = Galaxy.of(Galaxy.seedFor(0x5EED_CAFE_F00DL), Galaxy.systemCount(1));
		Interstellar map = Interstellar.of(galaxy, 4000);
		java.util.Random random = new java.util.Random(3);
		Vector3d p = new Vector3d(), star = new Vector3d();

		for (int k = 0; k < 400; k++) {
			int s = random.nextInt(4000);
			double spread = 0.7 * map.edge();
			map.place(s, p).add(random.nextGaussian() * spread, random.nextGaussian() * spread, random.nextGaussian() * spread);
			int best = -1;
			double nearest = Double.POSITIVE_INFINITY;

			for (int i = 0; i < 4000; i++) {
				if (!map.reachable(i)) {
					continue;
				}

				double d = map.place(i, star).distance(p);

				if (d < nearest) {
					nearest = d;
					best = i;
				}
			}

			assertEquals(best, map.nearest(p.x, p.y, p.z));
			assertEquals(nearest < map.edge() - Interstellar.BAND ? best : -1, map.within(p.x, p.y, p.z));
		}
	}

	@Test
	void leavingAndComingStraightBackLandsWhereOneLeft() {
		Universe home = Universe.forSeed(5, 1, WorldScale.ORBITS_DEFAULT, 0);
		Interstellar map = Interstellar.of(home);
		BodySpec star = home.star();
		double edge = PlotLayout.geometry().spaceRadius();
		Vector3d outward = new Vector3d(0.3, -0.5, 0.8).normalize();
		// Just past the edge: out here as far from its place, full size; not far enough in to go back.
		Vector3d leftFrom = new Vector3d(outward).mul(edge + 1);
		Vector3d out = map.outOf(0, leftFrom, new Vector3d());
		Vector3d place = map.place(0, new Vector3d());
		assertEquals(edge + 1, out.distance(place), 1e-6);
		assertEquals(0, new Vector3d(out).sub(place).normalize().distance(outward), 1e-9);
		assertEquals(-1, map.within(out.x, out.y, out.z));

		// Going in is the same, undone: exactly where one was.
		Vector3d again = Interstellar.into(star, new Vector3d(out).sub(place), new Vector3d());
		Vector3d left = star.spaceTransform().bodyToPlot(leftFrom, new Vector3d());
		assertEquals(0, again.distance(left), 1e-6);

		// Turned round, past the band inside the sphere: in just inside the edge, on the same side.
		Vector3d back = new Vector3d(outward).mul(edge - Interstellar.BAND - 0.1).add(place);
		assertEquals(0, map.within(back.x, back.y, back.z));
		Vector3d in = Interstellar.into(star, new Vector3d(back).sub(place), new Vector3d());
		Frame frame = home.frameAt(in.x, in.z);
		assertTrue(frame != null && frame.isSpace() && frame.body().equals(star), "in " + frame);
		double inAt = frame.transform().plotToBody(in, new Vector3d()).length();
		assertEquals(edge - Interstellar.BAND - 0.1, inAt, 1e-6);
		assertTrue(!Interstellar.pastEdge(frame, in.x, in.y, in.z) && Interstellar.pastEdge(frame, left.x, left.y, left.z));
	}

	@Test
	void aStarsSpaceHasSpacesOwnAxes() {
		// Nothing turns crossing between a star's space and interstellar space, which is laid out in space's axes.
		Universe home = Universe.forSeed(5, 1, WorldScale.ORBITS_DEFAULT, 0);
		Frame frame = home.star().spaceFrame();
		Vector3d d = frame.directionToSpace(new Vector3d(0.2, 0.7, -0.4), 1234, new Vector3d());
		assertTrue(d.distance(new Vector3d(0.2, 0.7, -0.4)) < 1e-12, "turned to " + d);
		assertEquals(CubeFace.POS_Y, home.star().spaceTransform().face());
	}

	@Test
	void aNearStarInOnesSightsIsNamedBeforeAFarOneOnTheCrosshair() {
		Galaxy galaxy = Galaxy.of(Galaxy.seedFor(1), Galaxy.systemCount(1));
		Interstellar map = Interstellar.of(galaxy, galaxy.systems().size());
		Vector3d lantern = map.place(0, new Vector3d());
		int near = -1, far = -1;
		double nearest = Double.POSITIVE_INFINITY, farthest = 0;

		for (int i = 1; i < map.room(); i++) {
			if (!map.reachable(i)) {
				continue;
			}

			double d = map.place(i, new Vector3d()).distance(lantern);

			if (d < nearest) {
				nearest = d;
				near = i;
			}

			if (d > farthest) {
				farthest = d;
				far = i;
			}
		}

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
