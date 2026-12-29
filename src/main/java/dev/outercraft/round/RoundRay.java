package dev.outercraft.round;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;

/**
 * A straight line out from an eye as it is seen on a body drawn as a ball: where in the maps of its faces it runs, piece by piece. What
 * is under the crosshair is what it comes to first.
 *
 * <p>It is looked for on the faces as they lie flat beside each other ({@link FlatFaces}), which are drawn without a kink: in the maps
 * themselves the room over an edge, drawn all but closed, is gone through in no time.
 */
public final class RoundRay {
	/** How long a piece is, as it is seen, and how long at most in a map (blocks): so short it is as good as straight. */
	private static final double PIECE = 0.5, MAP_PIECE = 0.75;
	/** Pieces are not cut shorter than this, as they are seen: so near an edge is taken to be, too. */
	private static final double LEAST = 0.01;
	/** How near a place is looked for (blocks), and how near is near enough if it comes no nearer. */
	private static final double EXACT = 1e-5, NEAR_ENOUGH = 1e-3;

	/** What is told of each piece. */
	@FunctionalInterface
	public interface Taker {
		/**
		 * @param from where it runs from and {@code to} where to, in the map of {@code face}, from the body's middle
		 * @param at how far from the eye that is, and {@code until} to how far, as it is seen
		 * @return whether to go on
		 */
		boolean take(CubeFace face, Vector3dc from, Vector3dc to, double at, double until);
	}

	private final RoundPicture picture;
	private final Vector3dc eye, way;
	private final Taker taker;
	private final RoundShape.Spot spot = new RoundShape.Spot();
	/** The face whose map it is in, where in that it is, and how far out the edges are there. */
	private CubeFace face;
	private Vector3d place;
	private double width;
	/** Which way on it is, flat, for one on in the picture. */
	private final Matrix3d back = new Matrix3d();

	private RoundRay(RoundPicture picture, CubeFace face, Vector3dc eye, Vector3dc way, Taker taker) {
		this.picture = picture;
		this.face = face;
		this.eye = eye;
		this.way = way;
		this.taker = taker;
	}

	/**
	 * Follows one.
	 *
	 * @param face the face whose map the viewer's feet are in
	 * @param eye where it starts, as it is drawn, in the body's coordinates: near the viewer's feet that is where it is
	 * @param way which way it goes, one long
	 */
	public static void follow(RoundPicture picture, CubeFace face, Vector3dc eye, Vector3dc way, double range, Taker taker) {
		RoundRay ray = new RoundRay(picture, face, eye, way, taker);

		if (ray.start()) {
			int pieces = (int) Math.ceil(range / PIECE);

			for (int i = 0; i < pieces && ray.go(range * i / pieces, range * (i + 1) / pieces); i++) {
			}
		}
	}

	/** Finds the eye in the maps, from where the feet are. */
	private boolean start() {
		place = face.bodyToLocal().apply(picture.atFeet(), new Vector3d());
		drawn(place);
		width = spot.width();
		FlatFaces faces = new FlatFaces(face, width);
		Vector3d over = face.bodyToLocal().apply(new Vector3d(eye).sub(picture.feet()), new Vector3d());
		faces.fromFlat(faces.toFlat(place, new Vector3d()).add(over), place);
		slope();
		return find(0) && goOver(0);
	}

	/** Goes on from so far from the eye to so far, as it is seen, and tells of that: in parts, where a map is gone through fast or an edge gone over. */
	private boolean go(double at, double until) {
		CubeFace on = face;
		Vector3d from = place;
		double was = width;
		place = new Vector3d(from);

		if (!find(until)) {
			return false;
		}

		boolean over = past() != null;

		if (until - at > LEAST && (over || place.distanceSquared(from) > MAP_PIECE * MAP_PIECE)) {
			place = from;
			width = was;
			double middle = (at + until) / 2;
			return go(at, middle) && go(middle, until);
		}

		if (!over) {
			return taker.take(face, from, place, at, until);
		}

		// Up to the edge in this face's map, and from there on in the next one's.
		FlatFaces faces = new FlatFaces(on, width);
		Vector3d start = faces.toFlat(from, new Vector3d()), edge = faces.toFlat(place, new Vector3d());
		double inside = Math.max(faces.inside(start), 0), cut = inside / (inside - faces.inside(edge)), there = at + (until - at) * cut;
		start.lerp(edge, cut, edge);
		Vector3d here = faces.fromFlat(edge, new Vector3d());
		CubeFace next = past();
		Vector3d beyond = faces.from(next).fromFlat(faces.over(next, edge, edge), edge);
		return taker.take(on, from, here, at, there) && goOver(until) && taker.take(face, beyond, place, there, until);
	}

	/** The next face, if it is past an edge. */
	private @Nullable CubeFace past() {
		FlatFaces faces = new FlatFaces(face, width);
		return faces.past(faces.toFlat(place, new Vector3d()), 0);
	}

	/** Past an edge it goes on in the next face's map: finds the same place there. */
	private boolean goOver(double at) {
		CubeFace next = past();

		if (next == null) {
			return true;
		}

		FlatFaces faces = new FlatFaces(face, width);
		Vector3d flat = faces.over(next, faces.toFlat(place, new Vector3d()), new Vector3d());
		place = faces.from(next).fromFlat(flat, flat);
		face = next;
		slope();
		return find(at);
	}

	/** Where a place of the map, or past the face's edge, is drawn. */
	private Vector3d drawn(Vector3dc place) {
		return picture.placePast(face, place, spot, new Vector3d());
	}

	/** Works out which way on it is here for each way on in the picture. */
	private void slope() {
		FlatFaces faces = new FlatFaces(face, width);
		Vector3d flat = faces.toFlat(place, new Vector3d());
		double e = 1e-3;

		for (int k = 0; k < 3; k++) {
			Vector3d step = new Vector3d().setComponent(k, e), on = new Vector3d(flat).add(step), off = new Vector3d(flat).sub(step);
			back.setColumn(k, drawn(faces.fromFlat(on, on)).sub(drawn(faces.fromFlat(off, off))).div(2 * e));
		}

		back.invert();
	}

	/** Goes to what is drawn so far from the eye, from near there. */
	private boolean find(double at) {
		Vector3d wanted = new Vector3d(way).mul(at).add(eye), off = drawn(place).sub(wanted).negate();
		FlatFaces faces = new FlatFaces(face, width);
		Vector3d flat = faces.toFlat(place, new Vector3d());
		double far = off.length();

		for (int k = 0; k < 20 && far > EXACT; k++) {
			back.transform(off);

			if (!(off.lengthSquared() < 4)) {
				off.normalize(2);
			}

			// (Beside an edge how it runs changes at once: a step that leads farther off is taken by halves.)
			double before = far;
			Vector3d there = new Vector3d(), next = new Vector3d();

			for (int half = 0; half < 6; half++, off.mul(0.5)) {
				faces.fromFlat(flat.add(off, there), next);
				Vector3d left = drawn(next).sub(wanted).negate();
				far = left.length();

				if (far < before || half == 5) {
					off = left;
					break;
				}
			}

			flat.set(there);
			place.set(next);

			if (far > before / 4) {
				slope();
			}
		}

		// (Written into by the last place looked at, and by those round it.)
		drawn(place);
		width = spot.width();
		return far < NEAR_ENOUGH;
	}
}
