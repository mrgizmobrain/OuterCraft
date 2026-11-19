package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

class GravityFieldTest {
	private static final BodySpec HOME = Universe.layout().home();
	private static final BodySpec MOON = Universe.layout().body(1);
	private static final int R = HOME.halfWidth();

	@Test
	void physicsIsUntouchedEverywhereNearTheGround() {
		// On the ground in the middle of a face, on a hill, at an edge, at a corner, and a tall build at a corner.
		assertEquals(0, GravityField.blend(HOME, 0, R, 0));
		assertEquals(0, GravityField.blend(HOME, 10, R + HOME.terrainAmplitude(), -30));
		assertEquals(0, GravityField.blend(HOME, R, R, 0));
		assertEquals(0, GravityField.blend(HOME, R, R, R));
		assertEquals(0, GravityField.blend(HOME, R + 15, R + 15, R + 15));
		// And for a good way up above the middle of a face.
		assertEquals(0, GravityField.blend(HOME, 0, R + 100, 0));
	}

	@Test
	void physicsIsFullyOrbitalAtTheCeilingAndChangesSmoothlyBelowIt() {
		double ceiling = HOME.ceilingRadius();
		assertEquals(1, GravityField.blend(HOME, 0, ceiling, 0));
		assertEquals(1, GravityField.blend(HOME, ceiling, 0, 0));
		assertEquals(1, GravityField.blend(HOME, 400, 400, 400));

		double previous = 0;

		for (double d = HOME.blendStartRadius(); d <= ceiling; d += 1) {
			double blend = GravityField.blend(HOME, 0, 0, d);
			assertTrue(blend >= previous && blend - previous < 0.04, "blend jumps at " + d);
			previous = blend;
		}

		assertEquals(1, previous, 0.02);
	}

	@Test
	void ceilingsFitInsideTheWorldAndLeaveRoomToBuild() {
		for (BodySpec body : Universe.layout().bodies()) {
			assertTrue(body.blendStartRadius() > Math.sqrt(3) * body.halfWidth(), "blend must start outside the cube's corners");
			assertTrue(body.buildRadius() < body.ceilingRadius());
			assertTrue(body.buildRadius() - body.halfWidth() > 64, "at least 64 blocks of build height above a face");
			assertTrue(body.buildRadius() - Math.sqrt(3) * body.halfWidth() >= 32, "at least 32 blocks of build height above a corner");
		}
	}

	@Test
	void gravityIsNormalNearTheGroundAndOnlyHalfFadedAtTheBuildLimit() {
		for (BodySpec body : Universe.layout().bodies()) {
			// Normal right up to a little above the cube's corners, so everywhere on the ground.
			double corner = (Math.sqrt(3) * body.halfWidth() + 8) / Math.sqrt(3);
			assertEquals(0, GravityField.blend(body, corner, corner, corner), 1e-9, body.name());
			assertEquals(0, GravityField.blend(body, 0, body.halfWidth() + 32, 0), 1e-9, body.name());
			// And all the way up to 24 blocks under the build limit.
			assertEquals(0, GravityField.blend(body, 0, body.buildRadius() - 24, 0), 1e-9, body.name());

			// Lighter at the top of the build height, but not so light that a jump leaves you floating.
			double atLimit = GravityField.blend(body, 0, body.buildRadius(), 0);
			assertTrue(atLimit > 0.2 && atLimit < 0.65, body.name() + ": fade at the build limit " + atLimit);
		}
	}

	@Test
	void insideABodyGravityTapersToNothingAtItsCenter() {
		BodySpec star = Universe.layout().star();
		double surface = GravityField.acceleration(star, new Vector3d(star.halfWidth(), 0, 0), new Vector3d()).length();
		double half = GravityField.acceleration(star, new Vector3d(star.halfWidth() / 2.0, 0, 0), new Vector3d()).length();
		double center = GravityField.acceleration(star, new Vector3d(0.001, 0, 0), new Vector3d()).length();
		assertEquals(surface / 2, half, surface * 1e-9);
		assertTrue(center < surface * 1e-3, "gravity at the center should be near nothing, is " + center);

		// Falling straight through the star from its edge comes out the other side no faster than it went in.
		Vector3d p = new Vector3d(star.scorchRadius(), 0, 0), v = new Vector3d();
		double fastest = 0;

		for (int tick = 0; tick < 2000 && p.x > -star.scorchRadius(); tick++) {
			GravityField.step(star, p, v);
			fastest = Math.max(fastest, v.length());
		}

		assertTrue(fastest < 40, "falling through the star reached " + fastest + " blocks a tick");
	}

	@Test
	void gravityPointsAtTheCenterAndWeakensWithTheSquareOfDistance() {
		Vector3d near = GravityField.acceleration(HOME, new Vector3d(0, 500, 0), new Vector3d());
		Vector3d far = GravityField.acceleration(HOME, new Vector3d(0, 1000, 0), new Vector3d());
		assertEquals(0, near.x, 1e-12);
		assertTrue(near.y < 0);
		assertEquals(4, near.y / far.y, 1e-9);

		Vector3d diagonal = GravityField.acceleration(HOME, new Vector3d(300, -400, 0), new Vector3d());
		assertEquals(near.length(), diagonal.length(), 1e-12);
		assertEquals(-0.6, diagonal.x / diagonal.length(), 1e-12);
		assertEquals(0.8, diagonal.y / diagonal.length(), 1e-12);
	}

	@Test
	void aLowOrbitIsWithinReachOfRockets() {
		// About 20 blocks a second round the home planet, and laps that take minutes rather than hours.
		assertEquals(1.0, GravityField.circularSpeed(HOME, HOME.ceilingRadius()), 1e-9);
		assertTrue(GravityField.period(HOME, HOME.ceilingRadius()) < 20 * 60 * 3);
		assertTrue(GravityField.circularSpeed(MOON, MOON.ceilingRadius()) < 1.0);
		// Escaping takes about 1.4 times orbital speed; several rockets' worth, but not out of reach.
		assertTrue(Math.sqrt(2) * GravityField.circularSpeed(HOME, HOME.ceilingRadius()) < SpacePhysics.MAX_ROCKET_SPEED);
	}

	@Test
	void aCircularOrbitHoldsItsRadiusForTwentyLaps() {
		for (BodySpec body : Universe.layout().bodies()) {
			// Round the star, at the home planet's distance: nothing survives close enough to skim it.
			double radius = body.isStar() ? GravityField.HOME_ORBIT_RADIUS : body.ceilingRadius() + 32;
			Vector3d position = new Vector3d(radius, 0, 0);
			Vector3d velocity = new Vector3d(0, 0, GravityField.circularSpeed(body, radius));
			int ticks = (int) Math.round(20 * GravityField.period(body, radius));
			double min = radius, max = radius;

			for (int i = 0; i < ticks; i++) {
				GravityField.step(body, position, velocity);
				min = Math.min(min, position.length());
				max = Math.max(max, position.length());
			}

			assertTrue(min > radius * 0.995 && max < radius * 1.005, body.name() + " orbit wandered between " + min + " and " + max + " (wanted " + radius + ")");
			assertEquals(0, position.y, 1e-9, "orbit left its plane");
			// A pull straight at the center can never change how much the orbit "swings round".
			assertEquals(radius * GravityField.circularSpeed(body, radius), position.cross(velocity, new Vector3d()).length(), 1e-6);
		}
	}

	@Test
	void anEllipticalOrbitKeepsItsLowAndHighPoints() {
		// 20% faster than circular at the low point: an ellipse whose high point follows from energy and
		// angular momentum being conserved.
		double low = HOME.ceilingRadius() + 32;
		double speed = 1.2 * GravityField.circularSpeed(HOME, low);
		double mu = GravityField.mu(HOME);
		double semiMajor = 1 / (2 / low - speed * speed / mu);
		double high = 2 * semiMajor - low;

		Vector3d position = new Vector3d(0, low, 0);
		Vector3d velocity = new Vector3d(speed, 0, 0);
		double min = low, max = low;
		int ticks = (int) Math.round(10 * 2 * Math.PI * Math.sqrt(semiMajor * semiMajor * semiMajor / mu));

		for (int i = 0; i < ticks; i++) {
			GravityField.step(HOME, position, velocity);
			min = Math.min(min, position.length());
			max = Math.max(max, position.length());
		}

		assertEquals(low, min, low * 0.01);
		assertEquals(high, max, high * 0.01);
	}
}
