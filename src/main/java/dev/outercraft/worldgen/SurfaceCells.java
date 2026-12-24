package dev.outercraft.worldgen;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;

/**
 * Cells over the surface of a body's cube, square and in whole numbers along each face, with a point somewhere in each: what
 * landforms that stand here and there are placed by (towers, atolls), or the plates between them (columns, cells of ice). The
 * cells round a place near an edge are those of both its faces, and every point is one in space, so whichever face asks, a
 * landform carries on over the edge.
 *
 * <p>Pure math, safe from any thread.
 */
final class SurfaceCells {
	/** The most cells round a place: its own and those beside it. */
	static final int MOST = 9;

	private final int r, across;
	private final double size, jitter;
	private final long salt;

	/**
	 * @param size   about how wide each cell is, blocks (made to fit a whole number along a face)
	 * @param jitter how far from its middle a cell's point may be, as a share of the cell (0 the middle, 1 anywhere in it)
	 */
	SurfaceCells(int halfWidth, double size, double jitter, long salt) {
		this.r = halfWidth;
		this.across = Math.max(2, (int) Math.round(2 * halfWidth / size));
		this.size = 2.0 * halfWidth / across;
		this.jitter = jitter;
		this.salt = salt;
	}

	/**
	 * The cells round a point of the cube's surface (body coordinates): its own and those beside it, over an edge too.
	 *
	 * @param points filled with each one's point (three coordinates each), {@link #MOST} at most
	 * @param hashes filled with each one's own number, to roll by ({@link GroundDensity#unit}; rolls 1 and 2 place its point)
	 * @return how many there are: all but at the cube's corners, past which there is nothing
	 */
	int near(double sx, double sy, double sz, double[] points, long[] hashes) {
		CubeFace face = CubeFace.owner(sx, sy, sz);
		Rot90 toLocal = face.bodyToLocal(), toBody = face.localToBody();
		int iu = cell(toLocal.applyX(sx, sy, sz)), iv = cell(toLocal.applyZ(sx, sy, sz)), count = 0;

		for (int u = iu - 1; u <= iu + 1; u++) {
			for (int v = iv - 1; v <= iv + 1; v++) {
				boolean pastU = u < 0 || u >= across, pastV = v < 0 || v >= across;

				if (pastU && pastV) {
					continue;
				}

				if (!pastU && !pastV) {
					put(toBody, face, u, v, points, hashes, count++);
					continue;
				}

				// Past an edge: folded down it, onto the next face, whose cells begin there.
				double x = pastU ? u < 0 ? -r : r : middle(u), z = pastV ? v < 0 ? -r : r : middle(v), y = r - size / 2;
				double bx = toBody.applyX(x, y, z), by = toBody.applyY(x, y, z), bz = toBody.applyZ(x, y, z);
				CubeFace next = CubeFace.owner(bx, by, bz);
				Rot90 nextLocal = next.bodyToLocal();
				put(next.localToBody(), next, cell(nextLocal.applyX(bx, by, bz)), cell(nextLocal.applyZ(bx, by, bz)), points, hashes, count++);
			}
		}

		return count;
	}

	private int cell(double along) {
		return Math.clamp((int) Math.floor((along + r) / size), 0, across - 1);
	}

	private double middle(int cell) {
		return (cell + 0.5) * size - r;
	}

	private void put(Rot90 toBody, CubeFace face, int u, int v, double[] points, long[] hashes, int at) {
		long hash = GroundDensity.mix(salt ^ ((long) face.ordinal() << 48 | (long) u << 24 | v));
		double x = middle(u) + jitter * size * (GroundDensity.unit(hash, 1) - 0.5), z = middle(v) + jitter * size * (GroundDensity.unit(hash, 2) - 0.5);
		points[3 * at] = toBody.applyX(x, r, z);
		points[3 * at + 1] = toBody.applyY(x, r, z);
		points[3 * at + 2] = toBody.applyZ(x, r, z);
		hashes[at] = hash;
	}
}
