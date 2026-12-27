package dev.outercraft.math;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * One of the six faces of a cube planet.
 *
 * <p>Two coordinate systems meet here:
 * <ul>
 *   <li><b>Body coordinates</b>: origin at the planet's center, axes fixed to the planet.</li>
 *   <li><b>Face-local coordinates</b>: also centered on the planet, but turned so that local +Y points
 *       out of this face. Each face's blocks are stored in a normal "Y is up" Minecraft map laid out
 *       in these coordinates (shifted to that face's plot).</li>
 * </ul>
 *
 * <p>{@link #localToBody()} is the rotation between them. Every face uses a proper rotation, never a
 * mirror, so blocks are never flipped.
 */
public enum CubeFace {
	// Each rotation is written as "body x, body y, body z" in terms of the local axes.
	// For example POS_X is: body x = +local y, body y = -local x, body z = +local z.
	POS_Y("top", 1, +1, Rot90.IDENTITY),
	NEG_Y("bottom", 1, -1, Rot90.of(0, +1, 1, -1, 2, -1)),
	POS_X("east", 0, +1, Rot90.of(1, +1, 0, -1, 2, +1)),
	NEG_X("west", 0, -1, Rot90.of(1, -1, 0, +1, 2, +1)),
	POS_Z("south", 2, +1, Rot90.of(0, +1, 2, -1, 1, +1)),
	NEG_Z("north", 2, -1, Rot90.of(0, +1, 2, +1, 1, -1));

	/**
	 * All six faces, in order: one shared array, as {@code values()} makes a new one at every call (billions of them,
	 * from the lookups of which face a block is on, a good share of what the client threw away; found on 2026-12-02).
	 * Not to be changed.
	 */
	public static final CubeFace[] ALL = values();
	private static final CubeFace[] VALUES = ALL;

	private final String friendlyName;
	private final int axis;
	private final int sign;
	private final Rot90 localToBody;
	private final Rot90 bodyToLocal;

	CubeFace(String friendlyName, int axis, int sign, Rot90 localToBody) {
		this.friendlyName = friendlyName;
		this.axis = axis;
		this.sign = sign;
		this.localToBody = localToBody;
		this.bodyToLocal = localToBody.inverse();
	}

	/** Player-facing name: top, bottom, east, west, south or north. */
	public String friendlyName() {
		return friendlyName;
	}

	/** Short axis label such as {@code +y} or {@code -x}. */
	public String axisLabel() {
		return (sign > 0 ? "+" : "-") + "xyz".charAt(axis);
	}

	/** Finds a face by friendly name ({@code top}) or axis label ({@code +y}); {@code null} if unknown. */
	public static CubeFace parse(String text) {
		for (CubeFace face : VALUES) {
			if (face.friendlyName.equalsIgnoreCase(text) || face.axisLabel().equalsIgnoreCase(text)) {
				return face;
			}
		}

		return null;
	}

	/** The body axis this face is perpendicular to: 0 = x, 1 = y, 2 = z. */
	public int axis() {
		return axis;
	}

	/** +1 if the face points along the positive body axis, -1 otherwise. */
	public int sign() {
		return sign;
	}

	public int normalX() {
		return axis == 0 ? sign : 0;
	}

	public int normalY() {
		return axis == 1 ? sign : 0;
	}

	public int normalZ() {
		return axis == 2 ? sign : 0;
	}

	public Rot90 localToBody() {
		return localToBody;
	}

	public Rot90 bodyToLocal() {
		return bodyToLocal;
	}

	public CubeFace opposite() {
		return VALUES[ordinal() ^ 1];
	}

	/**
	 * Which face "owns" a point given in body coordinates: the face whose axis has the largest
	 * absolute coordinate. This carves space into six pyramids meeting at the planet's center, and it
	 * is the single source of truth for which map a block lives in and which way gravity points.
	 *
	 * <p>Exact ties (points on a 45-degree boundary) go to Y first, then X, then Z, so that every block
	 * cell has exactly one owner.
	 */
	public static CubeFace owner(double bx, double by, double bz) {
		double ax = Math.abs(bx), ay = Math.abs(by), az = Math.abs(bz);

		if (ay >= ax && ay >= az) {
			return by >= 0 ? POS_Y : NEG_Y;
		} else if (ax >= az) {
			return bx >= 0 ? POS_X : NEG_X;
		} else {
			return bz >= 0 ? POS_Z : NEG_Z;
		}
	}

	/**
	 * Whether a face holds a point given in body coordinates: it owns it, or ties for it with the face
	 * that does (a point exactly on a 45-degree boundary is held by every face it lies between). A
	 * cell held by more than one face is kept in each of their maps, the same in all of them.
	 */
	public static boolean holds(CubeFace face, double bx, double by, double bz) {
		double along = face.sign * (face.axis == 0 ? bx : face.axis == 1 ? by : bz);
		double across = face.axis == 0 ? Math.max(Math.abs(by), Math.abs(bz)) : face.axis == 1 ? Math.max(Math.abs(bx), Math.abs(bz)) : Math.max(Math.abs(bx), Math.abs(by));
		return along > 0 && along >= across;
	}

	/**
	 * A direction in this face's map folded over the edge into a neighboring face's map, as something kept upright on the ground
	 * goes over it: level stays level, and the way across the edge toward it becomes the way on away from it; along the edge, and up,
	 * are as the quarter turn between the maps has them. (The quarter turn alone would turn going across the edge into going straight
	 * down.) To a face that shares no edge with this one it is that turn. Arguments may alias.
	 */
	public Vector3d foldTo(CubeFace to, Vector3dc direction, Vector3d out) {
		Rot90 rotation = localToBody().then(to.bodyToLocal());
		// Toward the edge in this map is the other face's up; on away from it in that one's is opposite this face's up.
		Vector3d toward = rotation.inverse().apply(new Vector3d(0, 1, 0), new Vector3d());
		Vector3d away = rotation.apply(new Vector3d(0, 1, 0), new Vector3d()).negate();

		if (Math.abs(toward.y) > 0.5) {
			return rotation.apply(direction, out);
		}

		double across = direction.dot(toward), up = direction.y();
		Vector3d along = new Vector3d(direction).fma(-across, toward);
		along.y = 0;
		rotation.apply(along, out);
		return out.fma(across, away).add(0, up, 0);
	}

	/** Owner of the block cell whose minimum corner is the given integer body position. */
	public static CubeFace ownerOfCell(int bx, int by, int bz) {
		return owner(bx + 0.5, by + 0.5, bz + 0.5);
	}

	/**
	 * Distance from the planet's center measured along the owning face's axis (the largest absolute
	 * coordinate). Subtract the planet's half-width to get altitude above the nominal surface.
	 */
	public static double height(double bx, double by, double bz) {
		return Math.max(Math.abs(bx), Math.max(Math.abs(by), Math.abs(bz)));
	}
}
