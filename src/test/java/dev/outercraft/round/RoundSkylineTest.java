package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;

/** Phase 10: what the ground is said to hide of itself on a planet drawn as a ball can't be seen. */
class RoundSkylineTest {
	private static final double BALL = 157;
	/** How far the eye may move. */
	private static final double ROOM = 0.5;
	/** Squares along a side of a face. */
	private static final int SQUARES = 16;

	/** Ground in squares: solid between two heights in each, and maybe a way through under that. */
	private static final class Ground {
		final double[] from = new double[6 * SQUARES * SQUARES], to = new double[from.length];
		final List<RoundSkyline.Part> parts = new ArrayList<>();

		Ground(Random random, double hills, double tunnels) {
			double[] waves = random.doubles(24, -1, 1).toArray();

			for (CubeFace face : CubeFace.ALL) {
				for (int i = 0; i < SQUARES; i++) {
					for (int j = 0; j < SQUARES; j++) {
						int at = (face.ordinal() * SQUARES + i) * SQUARES + j;
						Vector3d middle = way(face, i + 0.5, j + 0.5);
						double wave = 0;

						for (int k = 0; k < waves.length; k += 4) {
							wave += Math.sin((waves[k] * middle.x + waves[k + 1] * middle.y + waves[k + 2] * middle.z) * 9 + waves[k + 3] * 3) / 6;
						}

						to[at] = BALL + hills * wave;
						from[at] = random.nextDouble() < tunnels ? to[at] - 2 - 10 * random.nextDouble() : 0;
						double half = 0;

						for (int corner = 0; corner < 4; corner++) {
							half = Math.max(half, middle.angle(way(face, i + (corner & 1), j + (corner >> 1))));
						}

						parts.add(new RoundSkyline.Part((float) middle.x, (float) middle.y, (float) middle.z, (float) half + 1e-4f, (float) to[at], (float) to[at], (float) to[at]));
					}
				}
			}
		}

		void addTo(RoundSkyline skyline) {
			for (int at = 0; at < from.length; at++) {
				skyline.add(parts.get(at), from[at] == 0);
			}
		}

		static Vector3d way(CubeFace face, double i, double j) {
			return face.localToBody().apply(new Vector3d(Math.tan((i / SQUARES * 2 - 1) * Math.PI / 4), 1, Math.tan((j / SQUARES * 2 - 1) * Math.PI / 4)), new Vector3d()).normalize();
		}

		/** The square a place is over or under. */
		static int square(Vector3d place) {
			CubeFace face = CubeFace.owner(place.x, place.y, place.z);
			Vector3d local = face.bodyToLocal().apply(place, new Vector3d());
			return (face.ordinal() * SQUARES + along(local.x / local.y)) * SQUARES + along(local.z / local.y);
		}

		private static int along(double tan) {
			return Math.clamp((int) ((Math.atan(tan) * 4 / Math.PI + 1) / 2 * SQUARES), 0, SQUARES - 1);
		}

		boolean solid(Vector3d place) {
			double far = place.length();
			int at = square(place);
			return far >= from[at] && far <= to[at];
		}

		/** Whether nothing solid is on the way from one place to just before another, nor too long a way under the ground. */
		boolean open(Vector3d eye, Vector3d there) {
			double length = eye.distance(there), under = 0;
			Vector3d at = new Vector3d();

			for (double along = 0; along < length - 0.3; along += 0.25) {
				eye.lerp(there, along / length, at);
				under = at.length() < to[square(at)] ? under + 0.25 : 0;

				if (solid(at) || under > RoundSkyline.THROUGH) {
					return false;
				}
			}

			return true;
		}
	}

	/** For ground with such hills: with ways through under it, nothing is known to be ground everywhere. */
	private static void begin(RoundSkyline skyline, Vector3d eye, double hills, double tunnels) {
		skyline.begin(eye, ROOM, BALL, tunnels > 0 ? 0 : BALL - hills, BALL + hills);
	}

	private static Vector3d any(Random random) {
		return new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
	}

	@Test
	void nothingInSightIsHidden() {
		Random random = new Random(3);
		RoundSkyline skyline = new RoundSkyline();
		int hidden = 0, seen = 0, asked = 0;

		for (double[] kind : new double[][] {{0, 0}, {25, 0}, {25, 0.15}, {25, 0.8}, {3, 1}}) {
			for (int n = 0; n < 60; n++) {
				Ground ground = new Ground(random, kind[0], kind[1]);
				Vector3d eye = any(random);
				int under = Ground.square(eye);
				// Over the ground, high up or barely; or in a way through under it.
				eye.mul(ground.from[under] > 0 && n % 3 == 0 ? ground.from[under] - 1.6 : ground.to[under] + (n % 5 == 0 ? 200 : n % 2 == 0 ? 20 : 1.6));
				begin(skyline, eye, kind[0], kind[1]);
				ground.addTo(skyline);
				skyline.finish();
				Vector3d moved = any(random).mul(ROOM * 0.99).add(eye);

				for (int k = 0; k < 150; k++) {
					Vector3d way = any(random);
					RoundSkyline.Part part = ground.parts.get(Ground.square(way));
					asked++;

					if (skyline.hides(part)) {
						hidden++;
						assertFalse(ground.open(moved, way.mul(part.high())), "part " + part + " from " + moved + " with hills of " + kind[0] + ", ways through " + kind[1]);
					} else if (ground.open(moved, way.mul(part.high()))) {
						seen++;
					}
				}
			}
		}

		assertTrue(hidden > asked / 3 && seen > asked / 50, hidden + " hidden and " + seen + " seen of " + asked);
	}

	@Test
	void mostOfWhatCannotBeSeenIs() {
		Random random = new Random(4);
		RoundSkyline skyline = new RoundSkyline();
		int hidden = 0, seen = 0, asked = 0;

		for (int n = 0; n < 40; n++) {
			// (Half of them with ways through under all of the ground.)
			Ground ground = new Ground(random, 12, n % 2);
			Vector3d eye = any(random);
			eye.mul(ground.to[Ground.square(eye)] + 1.6);
			begin(skyline, eye, 12, n % 2);
			ground.addTo(skyline);
			skyline.finish();

			for (RoundSkyline.Part part : ground.parts) {
				asked++;
				hidden += skyline.hides(part) ? 1 : 0;
				seen += skyline.hides(part) || !ground.open(eye, new Vector3d(part.x(), part.y(), part.z()).mul(part.high())) ? 0 : 1;
			}
		}

		// (Standing on such hills, about a tenth of the ground is in sight.)
		assertTrue(hidden > asked * 0.6, hidden + " hidden and " + seen + " in sight of " + asked);
	}

	@Test
	void whatIsNotKnownHidesNothing() {
		Random random = new Random(5);
		Ground ground = new Ground(random, 10, 0);
		RoundSkyline skyline = new RoundSkyline();
		begin(skyline, new Vector3d(0, BALL + 12, 0), 10, 0);
		skyline.finish();

		for (RoundSkyline.Part part : ground.parts) {
			assertFalse(skyline.hides(part));
		}
	}
}
