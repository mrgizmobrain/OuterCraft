package dev.outercraft.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongSet;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.pack.FlightReadout;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.tracking.ForeignViews;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/** With no top speed in space: crossings found along a whole tick's path, what lies ahead, crashes, re-entry and preloading the ground. */
class FastFlightTest {
	private static final Universe UNIVERSE = Universe.forSeed(42);
	private static final BodySpec CRADLE = UNIVERSE.home(), PEBBLE = UNIVERSE.body(1);
	private static final double T = 1000;

	@Test
	void aPathIsFoundToGoIntoABallWhereItFirstReachesIt() {
		Vector3d center = new Vector3d(100, 0, 0);
		assertEquals(0.45, Handoff.entry(new Vector3d(0, 0, 0), new Vector3d(200, 0, 0), center, 10), 1e-9);
		assertEquals(Double.POSITIVE_INFINITY, Handoff.entry(new Vector3d(0, 0, 0), new Vector3d(200, 50, 0), center, 10), "it passes by");
		assertEquals(Double.POSITIVE_INFINITY, Handoff.entry(new Vector3d(0, 0, 0), new Vector3d(50, 0, 0), center, 10), "it stops short");
		assertEquals(Double.POSITIVE_INFINITY, Handoff.entry(new Vector3d(95, 0, 0), new Vector3d(200, 0, 0), center, 10), "it starts inside");
	}

	/** Passing right through a moon's whole region of influence within one tick still goes into it, where the path does. */
	@Test
	void aTickThatPassesThroughAMoonsRegionGoesIntoIt() {
		Frame space = CRADLE.spaceFrame();
		Vector3d moon = new Vector3d();
		UNIVERSE.relativeState(PEBBLE, CRADLE, T, moon, null);
		double region = Universe.influenceRadius(PEBBLE);
		Vector3d across = new Vector3d(moon).normalize().cross(0, 1, 0).normalize();

		if (across.lengthSquared() < 0.5) {
			across.set(1, 0, 0);
		}

		Vector3d start = new Vector3d(moon).fma(-2 * region, across), end = new Vector3d(moon).fma(2 * region, across);
		FaceTransform plot = CRADLE.spaceTransform();
		Vector3d a = plot.bodyToPlot(start, new Vector3d()), b = plot.bodyToPlot(end, new Vector3d());

		// Where the tick ends, it is past the moon's region altogether: only the path shows it went through.
		assertEquals(space.id(), Handoff.target(UNIVERSE, space, b.x, b.y, b.z, T).id());
		Handoff.Arrival arrival = Handoff.arrive(UNIVERSE, space, a.x, a.y, a.z, b.x, b.y, b.z, start.distance(end), T);
		assertEquals(PEBBLE, arrival.to().body());
		assertTrue(arrival.to().isSpace());
		Vector3d at = plot.plotToBody(new Vector3d(arrival.x(), arrival.y(), arrival.z()), new Vector3d());
		assertEquals(region * (1 - Handoff.INFLUENCE_HYSTERESIS), at.distance(moon), 0.1, "it goes in at the edge of the region");
	}

	/** A tick that would end deep inside a planet comes down through its ceiling instead, where it reaches it. */
	@Test
	void aTickThatWouldEndInsideAPlanetComesInAtItsCeiling() {
		Frame space = CRADLE.spaceFrame();
		FaceTransform plot = CRADLE.spaceTransform();
		double ceiling = CRADLE.ceilingRadius();
		Vector3d a = plot.bodyToPlot(new Vector3d(0, ceiling + 100, 0), new Vector3d()), b = plot.bodyToPlot(new Vector3d(0, 10, 0), new Vector3d());
		Handoff.Arrival arrival = Handoff.arrive(UNIVERSE, space, a.x, a.y, a.z, b.x, b.y, b.z, ceiling + 90, T);
		assertTrue(arrival.to().isFace() && arrival.to().body() == CRADLE, "into one of Cradle's faces: " + arrival.to());
		assertEquals(ceiling - Handoff.CEILING_HYSTERESIS, plot.plotToBody(new Vector3d(arrival.x(), arrival.y(), arrival.z()), new Vector3d()).length(), 0.1);
	}

	@Test
	void slowOrTeleportedThingsAreJudgedWhereTheyAre() {
		Frame space = CRADLE.spaceFrame();
		FaceTransform plot = CRADLE.spaceTransform();
		double ceiling = CRADLE.ceilingRadius();
		Vector3d a = plot.bodyToPlot(new Vector3d(0, ceiling + 1, 0), new Vector3d()), b = plot.bodyToPlot(new Vector3d(0, ceiling - 2, 0), new Vector3d());
		// Slow: as ever, by where it ends up (inside, so a face, at its own position).
		Handoff.Arrival slow = Handoff.arrive(UNIVERSE, space, a.x, a.y, a.z, b.x, b.y, b.z, 3, T);
		assertTrue(slow.to().isFace());
		assertEquals(b.y, slow.y(), 1e-9);
		// A start much farther away than its speed could have taken it: not a path at all.
		Vector3d far = plot.bodyToPlot(new Vector3d(0, ceiling + 5000, 0), new Vector3d());
		Handoff.Arrival jumped = Handoff.arrive(UNIVERSE, space, far.x, far.y, far.z, b.x, b.y, b.z, 3, T);
		assertEquals(b.y, jumped.y(), 1e-9);
	}

	@Test
	void aPilotIsToldWhatIsAheadAndHowFar() {
		Frame space = CRADLE.spaceFrame();
		FaceTransform plot = CRADLE.spaceTransform();
		double ceiling = CRADLE.ceilingRadius();
		Vector3d at = plot.bodyToPlot(new Vector3d(0, ceiling + 1000, 0), new Vector3d());
		Handoff.Ahead ahead = Handoff.ahead(UNIVERSE, space, at.x, at.y, at.z, 0, -5, 0, T);
		assertNotNull(ahead);
		assertEquals(CRADLE.name(), ahead.name());
		assertEquals(1000, ahead.distance(), 1);
		assertNull(Handoff.ahead(UNIVERSE, space, at.x, at.y, at.z, 0, 5, 0, T), "heading away, nothing is ahead");
		assertEquals(5000, FlightReadout.stoppingDistance(20, 0.04), 1e-9);
	}

	@Test
	void crashesHurtLikeFlyingIntoAWallAndFastReentryBurns() {
		assertEquals(0, SpacePhysics.crashDamage(0.3));
		assertEquals(7, SpacePhysics.crashDamage(1), 1e-6);
		assertTrue(SpacePhysics.crashDamage(40) > 100, "a crash at 40 blocks a tick kills");
		assertEquals(0, SpacePhysics.reentryFireTicks(3, 3.5));
		assertTrue(SpacePhysics.reentryFireTicks(5, 3.5) > 0);
		assertTrue(SpacePhysics.reentryFireTicks(10, 3.5) > SpacePhysics.reentryFireTicks(5, 3.5), "longer the faster");
		assertEquals(400, SpacePhysics.reentryFireTicks(1000, 3.5), "but not for ever");
	}

	/** Diving fast at a planet from its space, the ground where the path will reach it is sent ahead: chunks of its face maps. */
	@Test
	void theGroundAheadIsSentBeforeAFastDiveReachesIt() {
		FaceTransform plot = CRADLE.spaceTransform();
		double ceiling = CRADLE.ceilingRadius();
		Vector3d at = plot.bodyToPlot(new Vector3d(0, ceiling + 500, 0), new Vector3d());
		LongSet fast = ForeignViews.compute(UNIVERSE, at.x, at.y, at.z, 0, -40, 0, 8, T);
		assertTrue(fast.size() >= 25, "a patch round where it comes down, got " + fast.size());

		for (long packed : fast) {
			int cx = (int) packed, cz = (int) (packed >> 32);
			assertEquals(CRADLE, UNIVERSE.bodyAt(cx * 16 + 8, cz * 16 + 8), "every chunk sent ahead is Cradle's ground");
		}

		// (Not far above it, the ground below is sent all the same, moving or not: see the next test.)
		LongSet still = ForeignViews.compute(UNIVERSE, at.x, at.y, at.z, 0, 0, 0, 8, T);
		assertEquals(still, ForeignViews.compute(UNIVERSE, at.x, at.y, at.z, 0, -2, 0, 8, T), "slow, it loads in time after the crossing, as always");
		assertEquals(still, ForeignViews.compute(UNIVERSE, at.x, at.y, at.z, 0, 40, 0, 8, T), "heading away, nothing more");
		assertTrue(fast.size() > still.size());
	}

	/** Not far above a planet, in its space, the ground below is sent (for what is on it); farther out, nothing. */
	@Test
	void theGroundBelowIsSentFromNearOrbit() {
		FaceTransform plot = CRADLE.spaceTransform();
		double ceiling = CRADLE.ceilingRadius();
		// Over the middle of the face under it, a little above the ceiling.
		Vector3d below = CRADLE.spin().toSpace(new Vector3d(0, 1, 0), T, new Vector3d());
		Vector3d at = plot.bodyToPlot(new Vector3d(below).mul(ceiling + 50), new Vector3d());
		LongSet near = ForeignViews.compute(UNIVERSE, at.x, at.y, at.z, 6, T);
		FaceTransform top = CRADLE.faceTransform(CubeFace.POS_Y);
		assertTrue(near.contains(ForeignViews.pack(Math.floorDiv(top.originX(), 16), Math.floorDiv(top.originZ(), 16))), "the chunk right under them");
		// A circle of six chunks round it: about 113 chunks.
		assertTrue(near.size() > 90 && near.size() < 160, "got " + near.size());

		for (long packed : near) {
			int cx = (int) packed, cz = (int) (packed >> 32);
			assertEquals(CRADLE, UNIVERSE.bodyAt(cx * 16 + 8, cz * 16 + 8));
		}

		Vector3d far = plot.bodyToPlot(new Vector3d(below).mul(ForeignViews.GROUND_FROM_SPACE * ceiling + 50), new Vector3d());
		assertTrue(ForeignViews.compute(UNIVERSE, far.x, far.y, far.z, 6, T).isEmpty(), "too high: its far model stands in");
	}
}
