package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.DoubleFunction;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;

/** Down in the ground by an edge of a ball: what is right over and under one is drawn there, and nothing jumps. */
class UprightTest {
	private static final double R = 192;
	private static final RoundShape SHAPE = new RoundShape(R, EdgeHeights.LEVEL);

	@Test
	void whatIsOverAndUnderOneIsDrawnThere() {
		for (double deep : new double[] {1.5, 4, 10, 20, 45}) {
			for (double fromPlane : new double[] {6, 8, 15, 40}) {
				for (double along : new double[] {0, 100, 0.8 * (R - deep)}) {
					Vector3d feet = new Vector3d(R - deep - fromPlane, R - deep, along);
					RoundPicture picture = new RoundPicture(SHAPE, feet, CubeFace.POS_Y, 0, 1);

					for (double up = -Math.min(fromPlane, 5); up <= Math.min(deep, 5); up += 0.5) {
						Vector3d drawn = picture.place(feet.x, feet.y + up, feet.z, new Vector3d()).sub(feet);
						// (Within some 5 degrees. Without it columns lean by up to 55 there.)
						assertTrue(Math.hypot(drawn.x, drawn.z) <= 0.09 * Math.abs(up) + 1e-6, "what is " + up + " over " + feet + " is drawn at " + drawn);
						assertEquals(up, drawn.y, 0.1 * Math.abs(up), "from " + feet);
					}
				}
			}
		}
	}

	/** Up on the ground, and far from any edge, there is nothing to do. */
	@Test
	void elsewhereAllIsAsItWas() {
		assertNull(new RoundPicture(SHAPE, new Vector3d(R - 2, R, 0), CubeFace.POS_Y, 0, 1).upright());
		assertNull(new RoundPicture(SHAPE, new Vector3d(R - 5, R + 8, 0), CubeFace.POS_Y, 0, 1).upright());
		assertNull(new RoundPicture(SHAPE, new Vector3d(20, R - 10, -30), CubeFace.POS_Y, 0, 1).upright());
	}

	/** Walking along a tunnel over to the next face, and down a shaft, what is round one moves little by little; and the plane between the faces makes no difference. */
	@Test
	void itGoesOnEvenly() {
		// Out to the plane between two faces: what is beside one and overhead goes by hardly faster than one walks, and the more so the more layers it is up.
		for (double deep : new double[] {3, 6, 12, 40}) {
			for (double[] off : new double[][] {{-1, 0, 0}, {-4, 0.5, 0}, {-4, 2.5, 0}, {-7, 1.5, 2}, {2, 1, 0}, {-4, 4.6, 0}, {-4, 8, 0}, {-4, -3, 0}}) {
				Vector3d place = new Vector3d(R - deep + off[0], R - deep + off[1], 10 + off[2]);
				// (Out past the plane up is that way. As far as one goes in a step is by what is seen, so less far in the map where that is drawn wider.)
				evenly(place, 1.5 + 0.45 * Math.max(Math.max(off[0], off[1]), 0), 15, gone -> new Vector3d(new FlatFaces(CubeFace.POS_Y, R).fromFlat(R - 15 + gone, R - deep), R - deep, 10));
			}
		}

		// And straight down, where it begins to be upright: what is far under one, in the rock, may go by faster.
		for (double[] off : new double[][] {{1, 3, 0}, {-2, -3, 1}, {4, 1, -2}, {-6, 6, 3}}) {
			evenly(new Vector3d(R - 40 + off[0], R - 12 + off[1], 10 + off[2]), 5, 30, gone -> new Vector3d(R - 40, R - gone, 10));
		}

		Vector3d at = new Vector3d(R - 12, R - 12, 10);
		assertNull(new RoundPicture(SHAPE, at, CubeFace.POS_Y, 0, 1).upright());
		assertNull(new RoundPicture(SHAPE, at, CubeFace.POS_X, 0, 1).upright());
	}

	/** That a place never goes by faster than so many times as fast as one goes oneself. */
	private static void evenly(Vector3d place, double most, double way, DoubleFunction<Vector3d> feet) {
		double step = 0.01;
		Vector3d before = null;

		for (double gone = 0; gone < way; gone += step) {
			Vector3d at = feet.apply(gone), now = seen(CubeFace.POS_Y, at).place(place.x, place.y, place.z, new Vector3d()).sub(at);

			if (before != null) {
				assertTrue(now.distance(before) < most * step, place + " goes by at " + now.distance(before) / step + " times the speed at " + at);
			}

			before = now;
		}
	}

	/** Just before one goes over to the next face down there, and just after, all is drawn in the same place: with one's eyes straight over one's feet by the picture. */
	@Test
	void goingOverChangesNothingToBeSeen() {
		for (double deep : new double[] {1, 2.5, 8, 30}) {
			for (double z : new double[] {5, -90}) {
				Vector3d feet = new Vector3d(R - deep - 1e-4, R - deep, z), feetThere = new Vector3d(R - deep, R - deep - 1e-4, z);
				RoundPicture before = seen(CubeFace.POS_Y, feet), after = seen(CubeFace.POS_X, feetThere);

				for (double[] off : new double[][] {{0, 1.6, 0}, {1, 1, 0}, {3, 0.5, 1}, {0.5, 3, -1}, {-3, 2, 2}, {-4, -2, 0}, {-1, -5, 3}, {30, -10, 5}}) {
					Vector3d place = new Vector3d(R - deep + off[0], R - deep + off[1], z + off[2]);
					Vector3d was = before.place(place.x, place.y, place.z, new Vector3d()).sub(feet), is = after.place(place.x, place.y, place.z, new Vector3d()).sub(feetThere);
					// (Out on the one is down on the other.)
					assertEquals(0, was.distance(-is.y, is.x, is.z), 0.01 + 0.004 * was.length(), place + " from " + feet + ": " + was + " and " + is);
				}
			}
		}
	}

	/** What is at one's feet is drawn there, and what is before one's eyes too, wherever down there one is. */
	@Test
	void oneStandsStraightUnderOnesEyes() {
		for (double deep : new double[] {0.5, 1.7, 4, 12, 30}) {
			for (double fromPlane = 0; fromPlane < 30; fromPlane += 0.5) {
				Vector3d feet = new Vector3d(R - deep - fromPlane, R - deep, 20), drawn = seen(CubeFace.POS_Y, feet).place(feet.x, feet.y, feet.z, new Vector3d()).sub(feet);
				assertTrue(drawn.length() < 0.1, "the feet are drawn " + drawn + " off, " + deep + " deep and " + fromPlane + " from the next face");
			}
		}
	}

	/** For someone with their feet there. */
	private static RoundPicture seen(CubeFace face, Vector3d feet) {
		Vector3dc at = RoundPictures.laidAt(SHAPE, face, feet, 1.62);
		return new RoundPicture(SHAPE, at, at == feet ? feet : Upright.over(SHAPE, face, feet, at), face, 0, 1);
	}

	/** Far away the planet lies as it would without. */
	@Test
	void theRestOfThePlanetStaysWhereItIs() {
		Vector3d feet = new Vector3d(R - 25, R - 15, 0);
		RoundPicture picture = new RoundPicture(SHAPE, feet, CubeFace.POS_Y, 0, 1);
		assertTrue(picture.upright().most() > 5 && picture.upright().most() < 30, "at most " + picture.upright().most());

		for (Vector3d place : new Vector3d[] {new Vector3d(R - 25, R, 90), new Vector3d(0, R, 0), new Vector3d(R, 50, 0)}) {
			Vector3d as = SHAPE.find(place.x, place.y, place.z, new RoundShape.Spot()).at;
			assertEquals(0, picture.laid().transform(new Vector3d(as).sub(picture.drawnFeet())).add(feet).distance(picture.place(place.x, place.y, place.z, new Vector3d())), 1e-9);
		}
	}
}
