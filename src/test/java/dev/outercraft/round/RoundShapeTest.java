package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/** Phase 10: where a planet's places are drawn when it is shown as a ball, and how that is laid against the map at a player's feet. */
class RoundShapeTest {
	private static final double R = 192;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Made-up hills along the edges, steeper than any planet's. */
	static EdgeHeights hills(long seed, double r) {
		Random random = new Random(seed);
		float[][] ground = new float[EdgeHeights.EDGES][EdgeHeights.STEPS * 4 + 1];

		for (float[] edge : ground) {
			double from = random.nextDouble() * 10;

			for (int k = 0; k < edge.length; k++) {
				edge[k] = (float) (r / 24 + r / 20 * Math.sin(from + k * 0.2));
			}
		}

		return EdgeHeights.smoothed(ground);
	}

	private static Vector3d drawn(RoundShape shape, double x, double y, double z) {
		return new Vector3d(shape.find(x, y, z, new RoundShape.Spot()).at);
	}

	@Test
	void theEdgesCloseWithoutAGap() {
		Random random = new Random(1);

		for (EdgeHeights edges : new EdgeHeights[] {EdgeHeights.LEVEL, hills(2, R)}) {
			RoundShape shape = new RoundShape(R, edges);

			for (int n = 0; n < 60000; n++) {
				// Each side of the plane between two faces, along any of the twelve edges, from deep down to far out.
				double h = 60 + random.nextDouble() * 900, along = (random.nextDouble() * 2 - 1) * h, e = 1e-7;
				int axis = random.nextInt(3);
				double[] a = new double[3], b = new double[3];
				a[axis] = b[axis] = along;
				double one = random.nextBoolean() ? 1 : -1, other = random.nextBoolean() ? 1 : -1;
				a[(axis + 1) % 3] = one * (h + e);
				a[(axis + 2) % 3] = other * (h - e);
				b[(axis + 1) % 3] = one * (h - e);
				b[(axis + 2) % 3] = other * (h + e);
				assertTrue(drawn(shape, a[0], a[1], a[2]).distance(drawn(shape, b[0], b[1], b[2])) < 1e-4, "a gap " + h + " out at " + along);
				RoundShape.Spot spot = new RoundShape.Spot();
				Vector3d thing = new Vector3d(shape.findThing(a[0], a[1], a[2], spot).at);
				assertTrue(thing.distance(shape.findThing(b[0], b[1], b[2], spot).at) < 1e-4, "something jumps on its way over the edge " + h + " out at " + along);
			}
		}
	}

	@Test
	void whatStandsAtAnEdgeIsAsWideAsAnywhere() {
		// (Asked for on 2026-12-28: an ice spike by an edge was a blade.)
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);
		Random random = new Random(17);
		RoundShape.Spot spot = new RoundShape.Spot();

		for (int n = 0; n < 5000; n++) {
			double z = (random.nextDouble() * 2 - 1) * 0.4 * R, up = R + 52 * random.nextDouble();
			double w = shape.findPast(CubeFace.POS_Y, R, up, z, spot).width();

			if (up < w) {
				continue;
			}

			// From where this face reaches farthest out over the next one to well inside.
			double x = w + (up - w) - random.nextDouble() * 30;
			Vector3d here = new Vector3d(shape.findPast(CubeFace.POS_Y, x, up, z, spot).at), beside = new Vector3d(shape.findPast(CubeFace.POS_Y, x - 1, up, z, spot).at),
					above = new Vector3d(shape.findPast(CubeFace.POS_Y, x, up + 1, z, spot).at);
			assertEquals(1, here.distance(beside), 0.2, "a block's width " + (w - x) + " from the edge, " + (up - w) + " up");
			assertEquals(1, here.distance(above), 0.2, "a block's height " + (w - x) + " from the edge, " + (up - w) + " up");
			assertEquals(90, Math.toDegrees(beside.sub(here).angle(above.sub(here))), 9, "it leans " + (w - x) + " from the edge, " + (up - w) + " up");
		}
	}

	@Test
	void groundLowerThanTheEdgeHasNoGapInIt() {
		// (Found on 2026-12-28: by an edge one saw into the planet through a gap as wide as a block.) A block on the boundary belongs to one face, and
		// is drawn as that one's: with its sides where those of the blocks beside it are, on this face and the next one.
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);
		RoundShape.Spot spot = new RoundShape.Spot();

		for (double deep = 1; deep <= 60; deep++) {
			double top = R - deep + 1, foot = R - deep;

			for (double z = -100; z <= 100; z += 25) {
				Vector3d corner = new Vector3d(shape.findOfBlock(CubeFace.POS_Y, top, foot, z, spot).at), beside = new Vector3d(shape.findOfBlock(CubeFace.POS_X, top, foot, z, spot).at);
				assertEquals(0, corner.distance(beside), 1e-9, "a gap past the edge, " + deep + " under it");
				Vector3d here = new Vector3d(shape.findOfBlock(CubeFace.POS_Y, foot, top, z, spot).at), own = drawn(shape, foot, top, z);
				assertEquals(0, here.distance(own), 1e-9, "a gap before the edge, " + deep + " under it");
				// The whole of it is no wider than two of the blocks beside it are.
				assertTrue(corner.distance(here) < 7, "the block on the boundary is " + corner.distance(here) + " wide " + deep + " under the edge");
			}
		}
	}

	@Test
	void underAnEdgeBlocksAreSpreadEvenly() {
		// (Asked for on 2026-12-28: "blocks get warped a ton especially when underwater".) How much wider than they are, one way, at most, and how far in:
		// never by leaps from one block to the next.
		for (double[] most : new double[][] {{2, 1.55, 11}, {6, 1.55, 31}, {20, 1.55, 101}, {40, 1.55, R}}) {
			double deep = most[0], last = 0;

			for (double s = deep; s < R; s += 1) {
				double wide = RoundShape.pastEdge(s + 1, -deep, R) - RoundShape.pastEdge(s, -deep, R);
				assertTrue(wide >= 0.999 && wide < most[1], "a block is " + wide + " wide " + deep + " under the edge, " + (s - deep) + " in");
				assertTrue(last == 0 || last - wide < 0.36, "blocks are " + last + " and " + wide + " wide side by side, " + deep + " under the edge");
				assertTrue(wide < 1.001 || s < most[2], "a block " + s + " from the edge is " + wide + " wide " + deep + " under it");
				last = wide;
			}
		}
	}

	@Test
	void theGroundRunsOnOverAnEdge() {
		// Just under the ground on one side and on the other: as far apart as they are when walked, with no crease to speak of.
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);

		for (double z = -180; z <= 180; z += 7.5) {
			Vector3d edge = drawn(shape, R, R, z), here = drawn(shape, R - 0.1, R, z), there = drawn(shape, R, R - 0.1, z);
			assertEquals(here.distance(edge), there.distance(edge), 1e-6);
			assertTrue(here.sub(edge).angle(edge.sub(there)) < Math.toRadians(0.5), "a crease at " + z);
		}
	}

	@Test
	void blocksOnTheGroundAreNearSquare() {
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);
		double least = 9, most = 0, leaning = 0;

		for (double x = 0.5; x < R; x += 8) {
			for (double z = 0.5; z < R; z += 8) {
				Vector3d at = drawn(shape, x, R, z), along = drawn(shape, x + 0.01, R, z).sub(at).div(0.01), beside = drawn(shape, x, R, z + 0.01).sub(at).div(0.01),
						up = drawn(shape, x, R + 0.01, z).sub(at).div(0.01);
				least = Math.min(least, Math.min(along.length(), Math.min(beside.length(), up.length())));
				most = Math.max(most, Math.max(along.length(), Math.max(beside.length(), up.length())));
				leaning = Math.max(leaning, Math.abs(90 - Math.toDegrees(along.angle(beside))));
				assertTrue(up.angle(at) < Math.toRadians(0.1), "columns lean at " + x + " " + z);
			}
		}

		// Whole in the middle, three quarters at the corners, where a square leans over by some 16 degrees.
		assertTrue(most < 1.01 && least > 0.68, "blocks from " + least + " to " + most);
		assertTrue(leaning < 17, "leaning " + leaning);
	}

	@Test
	void inSpaceEverythingIsWhereItIs() {
		RoundShape shape = new RoundShape(R, hills(3, R));
		Random random = new Random(4);

		for (int n = 0; n < 1000; n++) {
			Vector3d at = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize(R * (3.1 + random.nextDouble() * 20));
			assertEquals(0, drawn(shape, at.x, at.y, at.z).distance(at), 1e-9);
		}
	}

	@Test
	void theFartherUpTheFartherOut() {
		RoundShape shape = new RoundShape(R, hills(5, R));
		Random random = new Random(6);

		for (int n = 0; n < 300; n++) {
			double a = random.nextDouble() * 1.9 - 0.95, b = random.nextDouble() * 1.9 - 0.95;
			double last = 0;

			// (Straight up from the ground of a face: always farther from the middle, in steps that never jump.)
			for (double y = R; y < 5 * R; y += 1) {
				double far = drawn(shape, a * R, y, b * R).length();
				assertTrue(far > last && (last == 0 || far - last < 4), "from " + last + " to " + far + " at " + a + " " + y / R + " " + b);
				last = far;
			}
		}
	}

	@Test
	void realPlanetsEdgesAreGentle() {
		int bodies = 0;

		for (BodySpec body : Universe.forSeed(20261224L, 1).bodies()) {
			EdgeHeights edges = EdgeHeights.of(body);
			bodies++;

			for (int edge = 0; edge < EdgeHeights.EDGES; edge++) {
				for (int step = 0; step <= EdgeHeights.STEPS; step++) {
					assertTrue(Math.abs(edges.height(edge, step)) < 0.3 * body.halfWidth(), body.name() + ": " + edges.height(edge, step));
				}
			}

			for (int corner = 0; corner < 8; corner++) {
				boolean x = (corner & 1) != 0, y = (corner & 2) != 0, z = (corner & 4) != 0;
				double one = edges.along(EdgeHeights.edge(0, y, z), x ? 1 : -1);
				assertEquals(one, edges.along(EdgeHeights.edge(1, z, x), y ? 1 : -1), 1e-6);
				assertEquals(one, edges.along(EdgeHeights.edge(2, x, y), z ? 1 : -1), 1e-6);
			}
		}

		assertTrue(bodies > 4);
	}

	// ---- Laid against the map at the feet ----

	@Test
	void whatIsAtTheFeetIsWhereItIs() {
		RoundShape shape = new RoundShape(R, hills(7, R));
		Random random = new Random(8);

		for (int n = 0; n < 200; n++) {
			Vector3d feet = new Vector3d((random.nextDouble() * 2 - 1) * 0.95 * R, R + random.nextDouble() * 30, (random.nextDouble() * 2 - 1) * 0.95 * R);
			RoundPicture picture = new RoundPicture(shape, feet, CubeFace.POS_Y, 0, 1);
			assertEquals(0, picture.place(feet.x, feet.y, feet.z, new Vector3d()).distance(feet), 1e-9);
			Quaterniond turned = new Quaterniond();
			Vector3d at = new Vector3d();
			assertEquals(1, picture.thing(feet.x, feet.y, feet.z, turned, at), 1e-9);
			assertTrue(turned.angle() < 1e-4 || Math.abs(turned.angle() - 2 * Math.PI) < 1e-4, "turned by " + turned.angle());
			// What is under the feet is straight under them. (As good as: a little lower than the ground is at an edge it leans a bit.)
			Vector3d below = picture.place(feet.x, feet.y - 2, feet.z, new Vector3d()).sub(feet);
			assertTrue(below.angle(new Vector3d(0, -1, 0)) < Math.toRadians(10), "below leans by " + Math.toDegrees(below.angle(new Vector3d(0, -1, 0))));
		}
	}

	@Test
	void crossingAnEdgeChangesNothingToBeSeen() {
		RoundShape shape = new RoundShape(R, hills(9, R));
		Random random = new Random(10);

		for (int n = 0; n < 300; n++) {
			double h = R + random.nextDouble() * 250, z = (random.nextDouble() * 2 - 1) * 0.98 * R, fade = random.nextBoolean() ? 0 : random.nextDouble();
			// (Over the ground the room over the edge is left out, up high one goes over in the middle of it.)
			double w = shape.find(R + 10, R + 10, z, new RoundShape.Spot()).width(), out = w + RoundShape.left(h - w, w);

			for (int k = 0; k < 30; k++) {
				w = shape.findPast(CubeFace.POS_Y, out, h, z, new RoundShape.Spot()).width();
				out = w + RoundShape.left(h - w, w);
			}

			if (out < h && new Vector3d(out, h, z).length() > 2.12 * R) {
				continue; // (Where only the corners are so near space: there it is a little of both.)
			}

			Vector3d feet = new Vector3d(out, h, z), feetThere = new Vector3d(h, out, z);
			RoundPicture before = new RoundPicture(shape, feet, CubeFace.POS_Y, fade, 1), after = new RoundPicture(shape, feetThere, CubeFace.POS_X, fade, 1);
			// How a view turns with the crossing: up to up, and on over the edge.
			Matrix3d over = new Matrix3d(after.turn()).mul(new Matrix3d(before.turn()).transpose());

			if (fade == 0) {
				assertEquals(0, over.transform(new Vector3d(0, 1, 0)).distance(1, 0, 0), 0.002);
				assertEquals(0, over.transform(new Vector3d(1, 0, 0)).distance(0, -1, 0), 0.002);
			}

			for (int k = 0; k < 20; k++) {
				Vector3d place = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize(R * (0.8 + random.nextDouble()));
				Vector3d one = before.place(place.x, place.y, place.z, new Vector3d()).sub(feet), other = after.place(place.x, place.y, place.z, new Vector3d()).sub(feetThere);
				assertEquals(0, over.transform(one).distance(other), 0.0005 * one.length() + 0.01, "from " + feet);
			}
		}
	}

	@Test
	void nearTheFeetThereIsNoSeamInThePicture() {
		RoundShape shape = new RoundShape(R, hills(11, R));
		Random random = new Random(12);

		for (int n = 0; n < 100; n++) {
			Vector3d feet = new Vector3d((random.nextDouble() * 2 - 1) * R, R + 5 + random.nextDouble() * 40, (random.nextDouble() * 2 - 1) * R);
			RoundPicture picture = new RoundPicture(shape, feet, CubeFace.POS_Y, 0, 1);
			Vector3d way = new Vector3d(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).normalize(), last = new Vector3d(feet);

			for (double far = 0.25; far < 24; far += 0.25) {
				Vector3d at = picture.place(feet.x + way.x * far, feet.y + way.y * far, feet.z + way.z * far, new Vector3d());
				assertTrue(at.distance(last) < 0.7, "torn " + far + " from the feet at " + feet + ": " + at.distance(last));
				last = at;
			}
		}
	}

	@Test
	void climbingToSpaceNothingJumps() {
		BodySpec cradle = Universe.forSeed(1).bodies().getFirst();
		double r = cradle.halfWidth(), from = cradle.blendStartRadius(), ceiling = cradle.ceilingRadius();
		RoundShape shape = new RoundShape(r, hills(15, r));

		for (double[] way : new double[][] {{0, 0}, {0.5, 0.2}, {0.7, -0.4}, {0.95, 0.95}}) {
			Quaterniond view = null;
			Vector3d lastMiddle = null, lastUp = null;

			for (double h = r; h < 4 * r; h += 0.5) {
				Vector3d feet = new Vector3d(way[0] * r, h, way[1] * r);
				double fade = RoundShape.smooth((feet.length() - from) / (ceiling - from));
				RoundPicture picture = new RoundPicture(shape, feet, feet.length() > ceiling ? null : CubeFace.POS_Y, fade, 1);
				Vector3d up = new Vector3d(0, 1, 0).lerp(new Vector3d(feet).normalize(), fade).normalize();
				Vector3d middle = picture.middle(new Vector3d()).sub(feet);
				// The ball is straight below, as up goes there, all the way.
				assertTrue(middle.angle(new Vector3d(up).negate()) < Math.toRadians(4), "the ball is " + Math.toDegrees(middle.angle(new Vector3d(up).negate())) + " degrees from below " + (h - r) + " up");

				if (lastMiddle != null) {
					// For a viewer who turns with up, it goes down below evenly.
					new Quaterniond().rotationTo(lastUp, up).transform(lastMiddle);
					assertTrue(lastMiddle.distance(middle) < 2.5, "the ball moves by " + lastMiddle.distance(middle) + " " + (h - r) + " up");
				}

				lastMiddle = middle;
				lastUp = up;
				view = picture.turn().getNormalizedRotation(new Quaterniond());
			}

			assertTrue(view.angle() < 1e-4 || view.angle() > 2 * Math.PI - 1e-4, "turned in space by " + view.angle());
		}
	}
}
