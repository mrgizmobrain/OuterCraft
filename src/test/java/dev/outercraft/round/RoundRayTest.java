package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;

/** Phase 10: a line of sight on a planet drawn as a ball is where in the maps what is drawn along it is. */
class RoundRayTest {
	private static final double R = 192;

	private static Vector3d body(CubeFace face, double along, double up, double across) {
		return face.localToBody().apply(new Vector3d(along, up, across), new Vector3d());
	}

	/** What is found of a line: how far it was followed, on how many faces, and how far off the picture the worst of it was. */
	private static final class Found {
		double until, worst;
		int faces, pieces;
		CubeFace on;
		Vector3d last;
	}

	private static Found follow(RoundPicture picture, CubeFace face, Vector3d eye, Vector3d way, double range) {
		Found found = new Found();
		RoundRay.follow(picture, face, eye, way, range, (on, from, to, at, until) -> {
			Vector3d starts = on.localToBody().apply(from, new Vector3d()), ends = on.localToBody().apply(to, new Vector3d());
			assertEquals(found.until, at, 1e-9, "it goes on where it was");

			// (Over an edge it goes on where the next face's ground is, not where the last one's would.)
			if (found.on == on) {
				assertTrue(starts.distance(found.last) < 1e-6, "from " + found.last + " on at " + starts);
			}

			assertTrue(from.distance(to) < 1.5, "a piece " + from.distance(to) + " long");
			found.worst = Math.max(found.worst, picture.place(ends.x, ends.y, ends.z, new Vector3d()).distance(new Vector3d(way).mul(until).add(eye)));
			found.faces += on == found.on ? 0 : 1;
			found.on = on;
			found.last = ends;
			found.until = until;
			found.pieces++;
			return true;
		});
		return found;
	}

	@Test
	void itRunsWhereThingsAreDrawnAlongIt() {
		Random random = new Random(1);
		int over = 0;
		long pieces = 0;

		for (EdgeHeights edges : new EdgeHeights[] {EdgeHeights.LEVEL, RoundShapeTest.hills(3, R)}) {
			RoundShape shape = new RoundShape(R, edges);

			for (int n = 0; n < 4000; n++) {
				CubeFace face = CubeFace.ALL[random.nextInt(6)];
				// Anywhere on a face, half of the time by an edge, on the ground there or up to some blocks over it.
				double along = (random.nextDouble() * 2 - 1) * (R - 12), up = R + random.nextDouble() * 6;
				double out = random.nextBoolean() ? along * random.nextDouble() : R - random.nextDouble() * 5;
				Vector3d feet = body(face, out, up, along);
				RoundShape.Spot spot = shape.findPast(face, feet.x, feet.y, feet.z, new RoundShape.Spot());
				up = Math.max(up, spot.width() + random.nextDouble() * 3);
				feet = body(face, Math.min(out, up), up, along);
				RoundPicture picture = new RoundPicture(shape, feet, face, 0, 1);
				Vector3d eye = body(face, 0, 1.62, 0).add(feet), way = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize();
				Found found = follow(picture, face, eye, way, 6);
				String where = "from " + feet + " toward " + way;
				assertEquals(6, found.until, 1e-9, where + " it stops");
				assertTrue(found.worst < 0.02, where + " it is " + found.worst + " off");
				over += found.faces > 1 ? 1 : 0;
				pieces += found.pieces;
			}
		}

		assertTrue(over > 500, "only " + over + " went over an edge");
		assertTrue(pieces / 8000 < 60, pieces / 8000 + " pieces each");
	}

	/** Where the ground at an edge goes up and down, or lies lower than what stands there, what the next face has standing out over it is where the line comes to it, too. */
	@Test
	void whatStandsOutOverAnEdgeIsWhereItIsDrawn() {
		Random random = new Random(2);
		int looked = 0;

		for (double[] kind : new double[][] {{0, 0}, {-3, 0}, {-6, 0}, {-3, 6}}) {
			float[][] ground = new float[EdgeHeights.EDGES][EdgeHeights.STEPS * 4 + 1];

			for (float[] edge : ground) {
				for (int k = 0; k < edge.length; k++) {
					edge[k] = (float) (kind[0] + kind[1] * Math.sin(k * 0.35));
				}
			}

			RoundShape shape = new RoundShape(R, EdgeHeights.smoothed(ground));

			for (int n = 0; n < 3000; n++) {
				double along = random.nextDouble() * 200 - 100, up = R + random.nextDouble() * 6;
				Vector3d place = new Vector3d(R - 14 + random.nextDouble() * 14, up, along), there = FlatFaces.drawnThere(shape, CubeFace.POS_Y, place, CubeFace.POS_X, new Vector3d());
				Vector3d here = CubeFace.POS_Y.localToBody().apply(place, new Vector3d()), theirs = CubeFace.POS_X.localToBody().apply(there, new Vector3d());
				double off = shape.findPast(CubeFace.POS_Y, here.x, here.y, here.z, new RoundShape.Spot()).at.distance(shape.findPast(CubeFace.POS_X, theirs.x, theirs.y, theirs.z, new RoundShape.Spot()).at);
				assertTrue(off < 0.003, place + " is " + off + " from " + there + " on the next face, by ground " + kind[0] + " high");
				looked++;
			}
		}

		assertEquals(12000, looked);
	}

	@Test
	void byAnEdgeItIsStillStraightOnTheGround() {
		// Level over an edge at the height of a hand: as far past it as it goes, at that height.
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);
		CubeFace face = CubeFace.POS_Y;
		Vector3d feet = body(face, R - 2, R, 10);
		RoundPicture picture = new RoundPicture(shape, feet, face, 0, 1);
		Found found = follow(picture, face, body(face, R - 2, R + 1, 10), body(face, 1, 0, 0), 5);
		assertEquals(2, found.faces);
		Vector3d end = found.on.bodyToLocal().apply(found.last, new Vector3d());
		assertEquals(R + 1, end.y, 0.1, "as high");
		assertEquals(R - 3, Math.max(Math.abs(end.x), Math.abs(end.z)), 0.1, "three blocks past the edge");
	}
}
