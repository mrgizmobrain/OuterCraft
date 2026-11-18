package dev.outercraft.math;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;

/**
 * A rotation by multiples of 90 degrees about the origin (one of the 24 rotations of a cube).
 *
 * <p>These are the only rotations OuterCraft needs between the faces of a planet. They are special
 * because they map the block grid onto itself: an axis-aligned box stays an axis-aligned box, and
 * a block cell lands exactly on another block cell. That is what keeps collision and block access
 * across a cube edge simple.
 *
 * <p>Stored as a signed permutation: {@code out[i] = sign[i] * in[src[i]]}.
 */
public final class Rot90 {
	public static final Rot90 IDENTITY = new Rot90(0, 1, 1, 1, 2, 1);

	private final int srcX, srcY, srcZ;
	private final int signX, signY, signZ;

	private Rot90(int srcX, int signX, int srcY, int signY, int srcZ, int signZ) {
		this.srcX = srcX;
		this.signX = signX;
		this.srcY = srcY;
		this.signY = signY;
		this.srcZ = srcZ;
		this.signZ = signZ;
	}

	/**
	 * Builds a rotation where each output axis is plus or minus one input axis.
	 *
	 * @param srcX which input axis (0 = x, 1 = y, 2 = z) feeds the output x, and so on
	 * @param signX +1 or -1
	 * @throws IllegalArgumentException if the result is not a proper rotation (for example a mirror)
	 */
	public static Rot90 of(int srcX, int signX, int srcY, int signY, int srcZ, int signZ) {
		Rot90 r = new Rot90(srcX, signX, srcY, signY, srcZ, signZ);

		if (!isAxis(srcX) || !isAxis(srcY) || !isAxis(srcZ) || srcX == srcY || srcY == srcZ || srcX == srcZ) {
			throw new IllegalArgumentException("Source axes must be a permutation of 0, 1, 2");
		}

		if (Math.abs(signX) != 1 || Math.abs(signY) != 1 || Math.abs(signZ) != 1) {
			throw new IllegalArgumentException("Signs must be +1 or -1");
		}

		if (r.determinant() != 1) {
			throw new IllegalArgumentException("Not a proper rotation (it mirrors space)");
		}

		return r;
	}

	private static boolean isAxis(int a) {
		return a >= 0 && a <= 2;
	}

	private static double pick(int axis, double x, double y, double z) {
		return axis == 0 ? x : axis == 1 ? y : z;
	}

	private static int pick(int axis, int x, int y, int z) {
		return axis == 0 ? x : axis == 1 ? y : z;
	}

	public double applyX(double x, double y, double z) {
		return signX * pick(srcX, x, y, z);
	}

	public double applyY(double x, double y, double z) {
		return signY * pick(srcY, x, y, z);
	}

	public double applyZ(double x, double y, double z) {
		return signZ * pick(srcZ, x, y, z);
	}

	/** Rotates a point or direction. {@code in} and {@code out} may be the same object. */
	public Vector3d apply(Vector3dc in, Vector3d out) {
		double x = in.x(), y = in.y(), z = in.z();
		return out.set(applyX(x, y, z), applyY(x, y, z), applyZ(x, y, z));
	}

	/**
	 * Rotates a block cell (the unit cube from the given integer corner to corner + 1) and returns the
	 * integer corner of the cell it lands on.
	 *
	 * <p>This is not the same as rotating the corner point: a cell at index {@code i} covers
	 * {@code [i, i + 1)}, so negating it gives the cell at index {@code -i - 1}.
	 */
	public Vector3i applyCell(int x, int y, int z, Vector3i out) {
		return out.set(cell(signX, pick(srcX, x, y, z)), cell(signY, pick(srcY, x, y, z)), cell(signZ, pick(srcZ, x, y, z)));
	}

	private static int cell(int sign, int v) {
		return sign > 0 ? v : -v - 1;
	}

	/** The rotation that undoes this one. */
	public Rot90 inverse() {
		int[] src = new int[3];
		int[] sign = new int[3];
		// out[i] = sign[i] * in[src[i]]  =>  in[src[i]] = sign[i] * out[i]
		src[srcX] = 0;
		sign[srcX] = signX;
		src[srcY] = 1;
		sign[srcY] = signY;
		src[srcZ] = 2;
		sign[srcZ] = signZ;
		return new Rot90(src[0], sign[0], src[1], sign[1], src[2], sign[2]);
	}

	/** Returns the rotation equal to applying {@code this} first and {@code next} second. */
	public Rot90 then(Rot90 next) {
		int[] src = {srcX, srcY, srcZ};
		int[] sign = {signX, signY, signZ};
		return new Rot90(
				src[next.srcX], next.signX * sign[next.srcX],
				src[next.srcY], next.signY * sign[next.srcY],
				src[next.srcZ], next.signZ * sign[next.srcZ]);
	}

	/** Images of the unit axes: column i of the returned array is where axis i ends up (x, y, z components). */
	public float[] toColumnMajor3x3() {
		return new float[] {
				(float) applyX(1, 0, 0), (float) applyY(1, 0, 0), (float) applyZ(1, 0, 0),
				(float) applyX(0, 1, 0), (float) applyY(0, 1, 0), (float) applyZ(0, 1, 0),
				(float) applyX(0, 0, 1), (float) applyY(0, 0, 1), (float) applyZ(0, 0, 1)};
	}

	/** +1 for a proper rotation, -1 for a mirror. */
	int determinant() {
		int[] src = {srcX, srcY, srcZ};
		int inversions = 0;

		for (int i = 0; i < 3; i++) {
			for (int j = i + 1; j < 3; j++) {
				if (src[i] > src[j]) {
					inversions++;
				}
			}
		}

		int permutationSign = (inversions % 2 == 0) ? 1 : -1;
		return permutationSign * signX * signY * signZ;
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof Rot90 r
				&& srcX == r.srcX && srcY == r.srcY && srcZ == r.srcZ
				&& signX == r.signX && signY == r.signY && signZ == r.signZ;
	}

	@Override
	public int hashCode() {
		return ((srcX * 3 + srcY) * 3 + srcZ) * 8 + (signX > 0 ? 4 : 0) + (signY > 0 ? 2 : 0) + (signZ > 0 ? 1 : 0);
	}

	@Override
	public String toString() {
		return "Rot90[x=" + term(signX, srcX) + ", y=" + term(signY, srcY) + ", z=" + term(signZ, srcZ) + "]";
	}

	private static String term(int sign, int src) {
		return (sign > 0 ? "+" : "-") + "xyz".charAt(src);
	}
}
