package dev.outercraft.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.physics.GravityField;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * Flying between bodies, worked out with the same math the game uses: gravity of whichever body's
 * region you are in, and a change of frame at each region's edge.
 */
class TravelTest {
	private static final Universe UNIVERSE = Universe.forSeed(0);
	private static final BodySpec CRADLE = UNIVERSE.home(), PEBBLE = UNIVERSE.body(1), STAR = UNIVERSE.star();

	/** Something coasting through space, kept in plot coordinates exactly as an entity would be. */
	private static final class Flight {
		Frame frame;
		final Vector3d position = new Vector3d(), velocity = new Vector3d();
		double t;

		Flight(Frame frame, Vector3d bodyPosition, Vector3d velocity, double t) {
			this.frame = frame;
			frame.transform().bodyToPlot(bodyPosition, position);
			this.velocity.set(velocity);
			this.t = t;
		}

		Vector3d bodyPosition() {
			return frame.transform().plotToBody(position, new Vector3d());
		}

		/** One tick: gravity of the current body, move, then change frame if a region's edge was crossed. */
		void step() {
			Vector3d p = bodyPosition();
			GravityField.step(frame.body(), p, velocity);
			frame.transform().bodyToPlot(p, position);
			t++;
			Frame next = Handoff.target(UNIVERSE, frame, position.x, position.y, position.z, t);

			if (next.id() != frame.id() || next.body() != frame.body()) {
				Handoff.Result r = Handoff.compute(UNIVERSE, frame, next, position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, 0, 0, t);
				position.set(r.x(), r.y(), r.z());
				velocity.set(r.vx(), r.vy(), r.vz());
				frame = next;
			}
		}

		/** Where it is relative to the star, for comparing across frames. */
		Vector3d absolute(Vector3d out) {
			UNIVERSE.stateOf(frame.body(), t, out, null);
			return out.add(bodyPosition());
		}

		Vector3d absoluteVelocity(Vector3d out) {
			UNIVERSE.stateOf(frame.body(), t, null, out);
			return out.add(velocity);
		}
	}

	@Test
	void changingRegionKeepsPositionAndVelocityRelativeToTheStar() {
		// Coast out of Cradle's reach, then fall back in, checking the switch both times.
		double reach = Universe.influenceRadius(CRADLE);
		Flight flight = new Flight(CRADLE.spaceFrame(), new Vector3d(reach - 3, 0, 0), new Vector3d(1.5, 0, 0.2), 5000);
		Vector3d before = new Vector3d(), after = new Vector3d(), vBefore = new Vector3d(), vAfter = new Vector3d();

		while (flight.frame.body() == CRADLE) {
			flight.absolute(before);
			flight.absoluteVelocity(vBefore);
			flight.step();
		}

		assertEquals(STAR, flight.frame.body());
		flight.absolute(after);
		flight.absoluteVelocity(vAfter);
		// One tick of travel apart, nothing more.
		assertEquals(vBefore.length(), after.distance(before), 0.05);
		assertEquals(0, vAfter.distance(vBefore), 0.01);
	}

	@Test
	void theMoonIsReachableFromALowOrbitWithLessThanOneRocket() {
		double r0 = CRADLE.ceilingRadius() + 32, mu = GravityField.mu(CRADLE);
		double transferAxis = (r0 + PEBBLE.orbit().semiMajorAxis()) / 2;
		double hohmann = Math.sqrt(mu * (2 / r0 - 1 / transferAxis)) - Math.sqrt(mu / r0);
		double travel = Math.PI * Math.sqrt(transferAxis * transferAxis * transferAxis / mu);
		// A basic rocket burns for at least 20 ticks.
		assertTrue(hohmann < 20 * SpacePhysics.ROCKET_THRUST, "the burn needs " + hohmann);

		Flight arrived = null;

		search:
		for (double lead = 1.0; lead <= 2.6; lead += 0.05) {
			for (double extra = 0.95; extra <= 1.1; extra += 0.025) {
				Flight flight = startInLowOrbit(r0, lead, 1000);
				Vector3d prograde = new Vector3d(flight.velocity).normalize();
				flight.velocity.fma(hohmann * extra, prograde);

				for (int i = 0; i < travel * 1.5; i++) {
					flight.step();

					if (flight.frame.body() == PEBBLE) {
						arrived = flight;
						break search;
					}
				}
			}
		}

		assertNotNull(arrived, "never reached Pebble");
		assertTrue(arrived.bodyPosition().length() < Universe.influenceRadius(PEBBLE));
	}

	@Test
	void everyOtherPlanetIsAFlightOfMinutesAtRocketSpeed() {
		// The star's pull is gentle (years are long), so out of Cradle's reach a flight at rocket speed
		// is nearly a straight line: aim at where the planet will be on arrival, and coast.
		double speed = SpacePhysics.MAX_ROCKET_SPEED, start = 5000;

		for (BodySpec target : UNIVERSE.bodies()) {
			if (target.kind() != BodySpec.Kind.PLANET || target == CRADLE) {
				continue;
			}

			Vector3d home = new Vector3d(), there = new Vector3d(), from = new Vector3d();
			UNIVERSE.stateOf(CRADLE, start, home, null);
			UNIVERSE.stateOf(target, start, there, null);
			double travel = 0;

			for (int i = 0; i < 8; i++) {
				from.set(there).sub(home).normalize().mul(Universe.influenceRadius(CRADLE) * 1.05).add(home);
				travel = from.distance(there) / speed;
				UNIVERSE.stateOf(target, start + travel, there, null);
			}

			Vector3d heading = new Vector3d(there).sub(from).normalize().mul(speed);
			Flight flight = new Flight(STAR.spaceFrame(), from, heading, start);
			boolean reached = false;

			for (int i = 0; i < travel * 1.3 && !reached; i++) {
				flight.step();
				reached = flight.frame.body() == target;
			}

			assertTrue(reached, "never reached " + target.name() + " (" + Math.round(from.distance(there)) + " blocks away)");
			assertTrue(flight.t - start < 30 * 60 * 20, target.name() + " took " + (flight.t - start) / 1200 + " minutes");
		}
	}

	/** In a circle round Cradle, in the plane of Pebble's orbit, {@code lead} radians behind Pebble. */
	private static Flight startInLowOrbit(double radius, double lead, double t) {
		Vector3d moon = new Vector3d(), moonSpeed = new Vector3d();
		UNIVERSE.relativeState(PEBBLE, CRADLE, t, moon, moonSpeed);
		Vector3d normal = moon.cross(moonSpeed, new Vector3d()).normalize();
		Vector3d start = new Vector3d(moon).normalize().rotateAxis(-lead, normal.x, normal.y, normal.z).mul(radius);
		Vector3d speed = normal.cross(start, new Vector3d()).normalize().mul(GravityField.circularSpeed(CRADLE, radius));
		return new Flight(CRADLE.spaceFrame(), start, speed, t);
	}
}
