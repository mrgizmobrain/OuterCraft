package dev.outercraft.round;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;

/** Phase 10: a planet's faces as who walks over its edges has them while it is drawn as a ball. */
class FlatFacesTest {
	private static final double R = 192;

	private static Vector3d body(CubeFace face, Vector3d place) {
		return face.localToBody().apply(place, new Vector3d());
	}

	/** Somewhere near where one goes over an edge of a face, in its own map: up to so far from there, over or under its ground, and by no corner. */
	private static Vector3d nearAnEdge(Random random, RoundShape shape, CubeFace face, double from) {
		double along = (random.nextDouble() * 2 - 1) * (R - 60), over = random.nextDouble() * 40 - 10, off = (random.nextDouble() * 2 - 1) * from, one = random.nextBoolean() ? 1 : -1, width = R;
		boolean next = random.nextBoolean();
		Vector3d place = new Vector3d();

		for (int k = 0; k < 6; k++) {
			double height = width + over, out = one * (width + RoundShape.left(over, width) + (k < 5 ? 0 : off));
			place.set(next ? out : along, height, next ? along : out);
			Vector3d at = body(face, place);
			width = shape.findPast(face, at.x, at.y, at.z, new RoundShape.Spot()).width();
		}

		return place;
	}

	@Test
	void thereAndBackIsTheSamePlace() {
		Random random = new Random(1);
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);

		for (int n = 0; n < 20000; n++) {
			FlatFaces flat = new FlatFaces(CubeFace.ALL[random.nextInt(6)], R + random.nextDouble() * 20 - 5);
			Vector3d place = nearAnEdge(random, shape, flat.face(), 30);
			Vector3d back = flat.fromFlat(flat.toFlat(place, new Vector3d()), new Vector3d());
			assertTrue(back.distance(place) < 1e-6, place + " came back as " + back);
		}
	}

	@Test
	void pastTheEdgeIsTheNextFace() {
		Random random = new Random(2);

		for (EdgeHeights edges : new EdgeHeights[] {EdgeHeights.LEVEL, RoundShapeTest.hills(3, R)}) {
			RoundShape shape = new RoundShape(R, edges);
			// (Along steep hills the edge's height is not quite the same at both places: a step past it, then.)
			boolean level = edges == EdgeHeights.LEVEL;
			int crossed = 0;

			for (int n = 0; n < 20000; n++) {
				CubeFace face = CubeFace.ALL[random.nextInt(6)];
				Vector3d place = nearAnEdge(random, shape, face, level ? 3 : 0.3), at = body(face, place);
				RoundShape.Spot spot = shape.findPast(face, at.x, at.y, at.z, new RoundShape.Spot());
				FlatFaces here = new FlatFaces(face, spot.width());
				Vector3d flat = here.toFlat(place, new Vector3d());
				CubeFace next = here.past(flat, 0);

				if (next == null) {
					assertTrue(here.inside(flat) >= 0);
					continue;
				}

				crossed++;
				FlatFaces there = here.from(next);
				Vector3d over = there.fromFlat(here.over(next, flat, new Vector3d()), new Vector3d());
				assertEquals(place.y, over.y, 1e-9, "as high on the next face");
				Vector3d overAt = body(next, over);
				assertEquals(next, CubeFace.owner(overAt.x, overAt.y, overAt.z), "a place of the next face's own");
				// Drawn at the same place from either map.
				assertTrue(shape.find(overAt.x, overAt.y, overAt.z, new RoundShape.Spot()).at.distance(spot.at) < (level ? 1e-6 : 0.06), "drawn elsewhere from the next face: " + place + " by " + spot.at.distance(shape.find(overAt.x, overAt.y, overAt.z, new RoundShape.Spot()).at));
				// And over it again to where it was.
				assertTrue(here.fromFlat(there.over(face, there.toFlat(over, new Vector3d()), new Vector3d()), new Vector3d()).distance(place) < 1e-6);
			}

			assertTrue(crossed > 5000, "only " + crossed + " went over an edge");
		}
	}

	@Test
	void aStepIsDrawnAsLongAsItIs() {
		// Any step by an edge or over it, taken flat: as long in the picture as it is, wherever no corner is near.
		Random random = new Random(3);
		RoundShape shape = new RoundShape(R, EdgeHeights.LEVEL);

		for (int n = 0; n < 5000; n++) {
			CubeFace face = CubeFace.ALL[random.nextInt(6)];
			Vector3d place = nearAnEdge(random, shape, face, 10), at = body(face, place);
			FlatFaces faces = new FlatFaces(face, R);
			RoundPicture picture = new RoundPicture(shape, at, face, 0, 1);
			Vector3d flat = faces.toFlat(place, new Vector3d());
			// (Under the ground's height only along the ground: up and down it goes by the map there, see UprightTest.)
			Vector3d step = new Vector3d(random.nextDouble() - 0.5, place.y < R ? 0 : random.nextDouble() - 0.5, random.nextDouble() - 0.5).normalize(0.2), there = new Vector3d(flat).add(step);
			CubeFace on = faces.past(there, 0);
			Vector3d end = on == null ? body(face, faces.fromFlat(there, there)) : body(on, faces.from(on).fromFlat(faces.over(on, there, there), there));
			Vector3d drawn = picture.placeOfBlock(on == null ? face : on, end.x, end.y, end.z, new Vector3d()).sub(at);
			// (By the way it goes as well: on in the picture as it was taken in the map.)
			assertTrue(drawn.distance(body(face, step)) < 0.2 * 0.14, "a step of " + step + " at " + place + " is drawn as one of " + face.bodyToLocal().apply(drawn, drawn));
		}
	}

	@Test
	void theViewStaysLevelOverAnEdge() {
		// The ball lies the same way for who comes to an edge as for who has gone over it, but for the way the maps lie.
		Random random = new Random(4);
		RoundShape shape = new RoundShape(R, RoundShapeTest.hills(5, R));

		for (int n = 0; n < 2000; n++) {
			CubeFace face = CubeFace.ALL[random.nextInt(6)];
			Vector3d place = nearAnEdge(random, shape, face, 0.02), at = body(face, place);
			FlatFaces here = new FlatFaces(face, shape.findPast(face, at.x, at.y, at.z, new RoundShape.Spot()).width());
			Vector3d flat = here.toFlat(place, new Vector3d());
			CubeFace next = here.past(flat, 0);

			if (next == null) {
				continue;
			}

			Vector3d over = here.from(next).fromFlat(here.over(next, flat, new Vector3d()), new Vector3d());
			Matrix3d was = new Matrix3d(new RoundPicture(shape, at, face, 0, 1).turn()), is = new Matrix3d(new RoundPicture(shape, body(next, over), next, 0, 1).turn());
			Matrix3d turned = is.mul(was.transpose());

			for (Vector3d way : new Vector3d[] {new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1)}) {
				Vector3d folded = body(next, face.foldTo(next, way, new Vector3d()));
				assertTrue(turned.transform(body(face, way)).distance(folded) < 1e-3, way + " at " + place + " turns otherwise than over the edge");
			}
		}
	}
}
