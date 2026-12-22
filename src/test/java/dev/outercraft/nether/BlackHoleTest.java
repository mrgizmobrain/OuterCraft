package dev.outercraft.nether;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

/** The black hole at the galaxy's center, in the Nether's band (Phase 7e). */
class BlackHoleTest {
	@AfterEach
	void backToTheDefault() {
		Universe.setCurrent(null);
	}

	@Test
	void liesTowardTheCenterPastEveryGateway() {
		for (double scale : new double[] {1, 10}) {
			Universe home = Universe.forSeed(0x7E_B1ACL, scale, 1, SystemGenerator.RULES_CURRENT);
			Universe.setCurrent(home);
			NetherGateways gateways = NetherGateways.of(home);
			Vector3dc hole = gateways.blackHole();
			Interstellar map = Interstellar.of(home);
			Vector3d center = map.toWorld(new Vector3d(), new Vector3d()).sub(map.place(0));
			Vector3d gate = gateways.place(0, new Vector3d());
			double way = Math.atan2(center.z, center.x), placed = Math.atan2(hole.z() - gate.z, hole.x() - gate.x);
			assertEquals(0, Math.IEEEremainder(way - placed, 2 * Math.PI), 1e-3, "toward the galaxy's center from home's gateway");
			assertEquals(NetherGateways.MIDDLE, hole.y(), 1e-9);
			assertTrue(NetherLayers.layerAt(hole.z()) == NetherLayers.Layer.BAND, "in the band's area");

			Vector3d at = new Vector3d();
			double nearest = Double.MAX_VALUE;

			for (int system = 0; system < gateways.count(); system++) {
				nearest = Math.min(nearest, gateways.place(system, at).distance(hole));
			}

			assertTrue(nearest > BlackHole.REACH, scale + "x: clear of every gateway, past its pull: " + nearest + ", home's gateway " + gate + ", hole " + hole);
			assertTrue(hole.distance(gate) < 60_000, "near enough to reach: " + hole.distance(gate));
		}
	}

	@Test
	void noOrbitIsStableWithinItsInnermost() {
		// A circular orbit is stable where its speed's square, r * pull(r), grows outward (the angular momentum grows).
		double inside = BlackHole.INNERMOST * 0.8, outside = BlackHole.INNERMOST * 1.5;
		assertTrue(angularMomentum(inside * 1.01) < angularMomentum(inside) + 1e-9, "unstable within");
		assertTrue(angularMomentum(outside * 1.01) > angularMomentum(outside), "stable outside");
	}

	/** The square of a circular orbit's angular momentum at r, with no cap on the pull: r³ GM / (r - horizon)². */
	private static double angularMomentum(double r) {
		return r * r * r * BlackHole.GM / ((r - BlackHole.HORIZON) * (r - BlackHole.HORIZON));
	}

	@Test
	void pullsHarderNearerAndPastPaddlingNearIt() {
		assertEquals(0, BlackHole.pull(BlackHole.REACH + 1));
		double last = 0;

		for (double d = BlackHole.REACH; d >= 1; d /= 1.5) {
			double pull = BlackHole.pull(d);
			assertTrue(pull >= last, "harder nearer");
			last = pull;
		}

		// Real gravity, scaled (asked for on 2026-12-16, a third weaker on 2026-12-20): plain paddling (0.02 blocks a tick²)
		// cannot get away within 206 blocks, and it outpulls the game's gravity (0.08) within 106, a little past the floor's
		// ground right under it (some 98 blocks below it), so that one standing there is lifted off slowly.
		assertEquals(0.02, BlackHole.pull(206), 1e-4);
		assertEquals(0.08, BlackHole.pull(106), 1e-4);
		assertTrue(BlackHole.pull(97) > 0.09 && BlackHole.pull(97) < 0.11);
		// Sprint-paddling (0.03) within about 170.
		assertTrue(BlackHole.pull(160) > 0.03 && BlackHole.pull(180) < 0.03);
		// The inverse square of the distance past the horizon far out, faded to nothing at its reach.
		assertEquals(4, BlackHole.pull(406) / BlackHole.pull(806), 0.01);
		assertTrue(BlackHole.pull(BlackHole.REACH - 1) < 1e-6);
		// Held at its innermost orbit's within it.
		assertEquals(BlackHole.pull(BlackHole.INNERMOST), BlackHole.pull(BlackHole.HORIZON + 1), 1e-12);
		assertTrue(BlackHole.DISK_OUTER < (NetherLayers.ROOF_BOTTOM - NetherLayers.FLOOR_TOP) / 2.0 / Math.sin(Math.toRadians(20)) && BlackHole.CLEARING > BlackHole.DISK_OUTER);
	}
}
