package dev.outercraft.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;

/** Going from the star's space into one of the asteroid belt's clusters and back out. */
class ClusterHandoffTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261120L, 1.5);
	private static final BodySpec STAR = UNIVERSE.star();
	private static final OrbitingPlot CLUSTER = UNIVERSE.plots().get(2);
	private static final Frame SPACE = STAR.spaceFrame(), INSIDE = Frame.of(STAR, CLUSTER);
	private static final double T = 123_456.5;

	/** A point in the star's space plot this far from the cluster's middle, in a slanting direction. */
	private static Vector3d inSpace(double distance) {
		Vector3d at = CLUSTER.offset(STAR, T, new Vector3d()).add(new Vector3d(2, -1, 0.5).normalize(distance));
		return STAR.spaceTransform().bodyToPlot(at, at);
	}

	/** The same thing in the cluster's own plot. */
	private static Vector3d inCluster(double distance) {
		return CLUSTER.transform().bodyToPlot(new Vector3d(2, -1, 0.5).normalize(distance), new Vector3d());
	}

	@Test
	void comingWithinReachGoesInAndGoingPastItComesOut() {
		Vector3d near = inSpace(CLUSTER.reach() - Handoff.PLOT_HYSTERESIS - 0.1);
		Frame in = Handoff.target(UNIVERSE, SPACE, near.x, near.y, near.z, T);
		assertTrue(in.isPlot() && in.plot().equals(CLUSTER) && in.body() == STAR, "in: " + in);

		// Just past the reach, but not by enough, nothing happens either way.
		Vector3d edge = inSpace(CLUSTER.reach() - 1);
		assertTrue(Handoff.target(UNIVERSE, SPACE, edge.x, edge.y, edge.z, T).isSpace());
		Vector3d inEdge = inCluster(CLUSTER.reach() + 1);
		assertTrue(Handoff.target(UNIVERSE, INSIDE, inEdge.x, inEdge.y, inEdge.z, T).isPlot());

		Vector3d far = inCluster(CLUSTER.reach() + Handoff.PLOT_HYSTERESIS + 0.1);
		Frame out = Handoff.target(UNIVERSE, INSIDE, far.x, far.y, far.z, T);
		assertTrue(out.isSpace() && out.body() == STAR, "out: " + out);
	}

	@Test
	void goingInAndStraightBackOutChangesNothing() {
		Vector3d at = inSpace(CLUSTER.reach() - 3);
		Handoff.Result in = Handoff.compute(UNIVERSE, SPACE, INSIDE, at.x, at.y, at.z, 1.5, -0.25, 2, 37, -12, T);
		Handoff.Result out = Handoff.compute(UNIVERSE, INSIDE, SPACE, in.x(), in.y(), in.z(), in.vx(), in.vy(), in.vz(), in.yaw(), in.pitch(), T);
		assertEquals(at.x, out.x(), 1e-6);
		assertEquals(at.y, out.y(), 1e-6);
		assertEquals(at.z, out.z(), 1e-6);
		assertEquals(1.5, out.vx(), 1e-9);
		assertEquals(-0.25, out.vy(), 1e-9);
		assertEquals(2, out.vz(), 1e-9);
		assertEquals(37, out.yaw(), 1e-4);
		assertEquals(-12, out.pitch(), 1e-4);
	}

	@Test
	void somethingMovingWithTheClusterArrivesAtRestWithoutTurning() {
		Vector3d at = inSpace(CLUSTER.reach() - 3);
		Vector3d v = CLUSTER.velocity(STAR, T, new Vector3d());
		assertTrue(v.length() > 0.1, "clusters move: " + v.length());
		Handoff.Result in = Handoff.compute(UNIVERSE, SPACE, INSIDE, at.x, at.y, at.z, v.x, v.y, v.z, 37, -12, T);
		assertEquals(0, new Vector3d(in.vx(), in.vy(), in.vz()).length(), 1e-9);
		assertEquals(37, in.yaw(), 1e-4);
		assertEquals(-12, in.pitch(), 1e-4);

		// At the same distance from its middle, in the same direction.
		Vector3d fromMiddle = CLUSTER.transform().plotToBody(new Vector3d(in.x(), in.y(), in.z()), new Vector3d());
		assertEquals(CLUSTER.reach() - 3, fromMiddle.length(), 1e-6);
		assertEquals(0, fromMiddle.normalize().distance(new Vector3d(2, -1, 0.5).normalize()), 1e-9);
	}

	@Test
	void neitherSideHandsStraightBack() {
		Vector3d at = inSpace(CLUSTER.reach() - Handoff.PLOT_HYSTERESIS - 0.01);
		Handoff.Result in = Handoff.compute(UNIVERSE, SPACE, INSIDE, at.x, at.y, at.z, 0, 0, 0, 0, 0, T);
		assertTrue(Handoff.target(UNIVERSE, INSIDE, in.x(), in.y(), in.z(), T).isPlot());

		Vector3d inside = inCluster(CLUSTER.reach() + Handoff.PLOT_HYSTERESIS + 0.01);
		Handoff.Result out = Handoff.compute(UNIVERSE, INSIDE, SPACE, inside.x, inside.y, inside.z, 0, 0, 0, 0, 0, T);
		assertTrue(Handoff.target(UNIVERSE, SPACE, out.x(), out.y(), out.z(), T).isSpace());
	}

	@Test
	void aClusterOnlyEverMeetsTheSpaceItGoesRound() {
		BodySpec home = UNIVERSE.home();
		Frame other = Frame.of(STAR, UNIVERSE.plots().get(3));
		assertTrue(Handoff.plausible(UNIVERSE, SPACE, INSIDE));
		assertTrue(Handoff.plausible(UNIVERSE, INSIDE, SPACE));
		assertFalse(Handoff.plausible(UNIVERSE, INSIDE, home.spaceFrame()));
		assertFalse(Handoff.plausible(UNIVERSE, home.spaceFrame(), INSIDE));
		assertFalse(Handoff.plausible(UNIVERSE, INSIDE, home.frame(CubeFace.POS_Y)));
		assertFalse(Handoff.plausible(UNIVERSE, INSIDE, other));
		assertFalse(Handoff.plausible(UNIVERSE, INSIDE, INSIDE));

		// What was plausible before still is.
		assertTrue(Handoff.plausible(UNIVERSE, home.frame(CubeFace.POS_Y), home.frame(CubeFace.POS_X)));
		// Since 6d, a face and the one on the far side too: through the hollow core.
		assertTrue(Handoff.plausible(UNIVERSE, home.frame(CubeFace.POS_Y), home.frame(CubeFace.NEG_Y)));
		assertTrue(Handoff.plausible(UNIVERSE, home.frame(CubeFace.NEG_Z), home.spaceFrame()));
		assertTrue(Handoff.plausible(UNIVERSE, home.spaceFrame(), SPACE));
		assertFalse(Handoff.plausible(UNIVERSE, SPACE, SPACE));
	}

	@Test
	void framesOfClustersAreFoundByTheirId() {
		assertEquals(INSIDE, Frame.byId(UNIVERSE, STAR, INSIDE.id()));
		assertEquals(null, Frame.byId(UNIVERSE, UNIVERSE.home(), INSIDE.id()));
		assertEquals(SPACE.id(), Frame.byId(UNIVERSE, STAR, Frame.SPACE_ID).id());
	}
}
