package dev.outercraft.round;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;

/**
 * A planet's faces round one of its edges as they are to who walks there while the planet is drawn as a ball ({@link RoundShape}): laid
 * out flat, one beside the other, with the room over the edge between them left out as it is drawn. There one goes over the edge as if
 * there were none, up a hill that lies across it, past a wall built on it or through the air.
 *
 * <p>Places are those of a face's own map, from the body's middle: x and z along the ground, y up. A place past the edge is as far past
 * it as the next face's is that lies there.
 */
public final class FlatFaces {
	private final CubeFace face;
	private final double width;

	/** @param width how far from the body's middle the ground at the edge is taken to be ({@link RoundShape.Spot#width()}) */
	public FlatFaces(CubeFace face, double width) {
		this.face = face;
		this.width = width;
	}

	/** The same from another face. */
	public FlatFaces from(CubeFace other) {
		return new FlatFaces(other, width);
	}

	public CubeFace face() {
		return face;
	}

	/** How far from the body's middle the ground at the edges is taken to be. */
	public double width() {
		return width;
	}

	/** Where a place of the map lies flat. */
	public Vector3d toFlat(Vector3dc place, Vector3d out) {
		return out.set(toFlat(place.x(), place.y()), place.y(), toFlat(place.z(), place.y()));
	}

	/** Along the ground, one way: at this height. */
	public double toFlat(double along, double height) {
		return Math.copySign(width - RoundShape.pastEdge(width - Math.abs(along), height - width, width), along);
	}

	/** The same of a block's side: under the edge's height no farther than that, over it as far out as it stands ({@link #standsOut}). */
	public double sideToFlat(double along, double height) {
		double flat = toFlat(along, height);
		return height < width ? Math.clamp(flat, -width, width) : flat;
	}

	/** How far past the edge, at most, the face has blocks at a height: out over the next one's, where they are drawn. */
	public double standsOut(double height) {
		return Math.max(height - width, 0);
	}

	/** The place of the map that lies here flat. */
	public Vector3d fromFlat(Vector3dc flat, Vector3d out) {
		return out.set(fromFlat(flat.x(), flat.y()), flat.y(), fromFlat(flat.z(), flat.y()));
	}

	/** Along the ground, one way: at this height. */
	public double fromFlat(double along, double height) {
		return Math.copySign(width - RoundShape.toEdge(width - Math.abs(along), height - width, width), along);
	}

	/** How far from the nearest edge what lies here flat is; less than nothing past it. */
	public double inside(Vector3dc flat) {
		return width - Math.max(Math.abs(flat.x()), Math.abs(flat.z()));
	}

	/** How far from an edge, at a height, the map is not as it lies flat. */
	public double band(double height) {
		return RoundShape.band(height - width, width);
	}

	/** How much wider than it is what stands here is to be taken for what it runs into: where the map lies stretched, as much as that. */
	public double wider(double along, double height) {
		return height < width ? RoundShape.wider(RoundShape.toEdge(Math.abs(width - Math.abs(along)), height - width, width), width - height, width) : 1;
	}

	/** The face what lies here flat is over, by more than so much past the edge between them; null for this one. */
	public @Nullable CubeFace past(Vector3dc flat, double by) {
		double x = Math.abs(flat.x()), z = Math.abs(flat.z());

		if (Math.max(x, z) - width <= by) {
			return null;
		}

		Vector3d way = x >= z ? new Vector3d(Math.signum(flat.x()), 0, 0) : new Vector3d(0, 0, Math.signum(flat.z()));
		face.localToBody().apply(way, way);
		return CubeFace.owner(way.x, way.y, way.z);
	}

	/**
	 * Where in another face's map, also out past its edge, what is drawn in the same place is as a place of this one's: exactly, by how high the ground at the
	 * edges is taken to be in either. (That goes up and down along the ground. By one height for both, what stands out over an edge was up to a third of a
	 * block from where it is drawn.)
	 */
	public static Vector3d drawnThere(RoundShape shape, CubeFace face, Vector3dc place, CubeFace there, Vector3d out) {
		RoundShape.Spot spot = new RoundShape.Spot();
		Vector3d inBody = face.localToBody().apply(place, new Vector3d());
		FlatFaces faces = new FlatFaces(face, shape.findPast(face, inBody.x, inBody.y, inBody.z, spot).width());
		Vector3d flat = faces.over(there, faces.toFlat(place, new Vector3d()), new Vector3d());
		double width = faces.width;

		for (int i = 0;; i++) {
			double wide = width / faces.width;
			new FlatFaces(there, width).fromFlat(out.set(flat.x * wide, flat.y, flat.z * wide), out);

			if (i == 3) {
				return out;
			}

			there.localToBody().apply(out, inBody);
			width = shape.findPast(there, inBody.x, inBody.y, inBody.z, spot).width();
		}
	}

	/** Where what lies here flat lies as the next face has it, flat too. */
	public Vector3d over(CubeFace to, Vector3dc flat, Vector3d out) {
		Vector3d toward = face.bodyToLocal().apply(new Vector3d(to.normalX(), to.normalY(), to.normalZ()), new Vector3d());
		Vector3d back = to.bodyToLocal().apply(new Vector3d(face.normalX(), face.normalY(), face.normalZ()), new Vector3d());
		return face.foldTo(to, new Vector3d(flat).fma(-width, toward), out).fma(width, back);
	}
}
