package dev.outercraft.math;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3i;

/**
 * Converts between one face's stored map ("plot coordinates", the actual Minecraft world
 * coordinates where that face's blocks live) and the planet's body coordinates.
 *
 * <p>{@code body = localToBody * (plot - origin)}, where {@code origin} is where the planet's
 * center sits inside this face's plot. Because the rotation is a multiple of 90 degrees, whole
 * block cells map to whole block cells.
 */
public final class FaceTransform {
	private final CubeFace face;
	private final int originX, originY, originZ;

	/**
	 * @param face which face of the planet this map holds
	 * @param originX plot coordinates of the planet's center (a block corner, so integers)
	 */
	public FaceTransform(CubeFace face, int originX, int originY, int originZ) {
		this.face = face;
		this.originX = originX;
		this.originY = originY;
		this.originZ = originZ;
	}

	public CubeFace face() {
		return face;
	}

	public int originX() {
		return originX;
	}

	public int originY() {
		return originY;
	}

	public int originZ() {
		return originZ;
	}

	/** Position in this face's plot to position in body coordinates. Arguments may alias. */
	public Vector3d plotToBody(Vector3dc plot, Vector3d out) {
		out.set(plot.x() - originX, plot.y() - originY, plot.z() - originZ);
		return face.localToBody().apply(out, out);
	}

	/** Position in body coordinates to position in this face's plot. Arguments may alias. */
	public Vector3d bodyToPlot(Vector3dc body, Vector3d out) {
		face.bodyToLocal().apply(body, out);
		return out.add(originX, originY, originZ);
	}

	/** Rotates a direction (velocity, look vector) from this face's plot into body coordinates. */
	public Vector3d directionToBody(Vector3dc plotDirection, Vector3d out) {
		return face.localToBody().apply(plotDirection, out);
	}

	/** Rotates a direction from body coordinates into this face's plot. */
	public Vector3d directionToPlot(Vector3dc bodyDirection, Vector3d out) {
		return face.bodyToLocal().apply(bodyDirection, out);
	}

	/** Block cell in this face's plot to the block cell it occupies in body coordinates. */
	public Vector3i plotCellToBody(int x, int y, int z, Vector3i out) {
		return face.localToBody().applyCell(x - originX, y - originY, z - originZ, out);
	}

	/** Block cell in body coordinates to the block cell that stores it in this face's plot. */
	public Vector3i bodyCellToPlot(int bx, int by, int bz, Vector3i out) {
		face.bodyToLocal().applyCell(bx, by, bz, out);
		return out.add(originX, originY, originZ);
	}

	/**
	 * Whether this face owns the given block cell of its own plot. Cells it does not own belong to a
	 * neighboring face (or to nobody) and must stay air in this map.
	 */
	public boolean ownsPlotCell(int x, int y, int z) {
		Rot90 r = face.localToBody();
		// Rotate the cell center; no allocation because this runs for every block during world generation.
		double lx = x - originX + 0.5, ly = y - originY + 0.5, lz = z - originZ + 0.5;
		return CubeFace.owner(r.applyX(lx, ly, lz), r.applyY(lx, ly, lz), r.applyZ(lx, ly, lz)) == face;
	}

	/**
	 * Whether this face holds the given block cell of its own plot: owns it, or shares it with the face
	 * that does, the cell lying exactly on the boundary between them (see {@link CubeFace#holds}).
	 */
	public boolean holdsPlotCell(int x, int y, int z) {
		Rot90 r = face.localToBody();
		double lx = x - originX + 0.5, ly = y - originY + 0.5, lz = z - originZ + 0.5;
		return CubeFace.holds(face, r.applyX(lx, ly, lz), r.applyY(lx, ly, lz), r.applyZ(lx, ly, lz));
	}

	/** The rotation taking directions in this face's plot to directions in {@code other}'s plot. */
	public Rot90 rotationTo(FaceTransform other) {
		return face.localToBody().then(other.face.bodyToLocal());
	}

	/**
	 * Where a position in this face's plot appears in another face's plot (same planet). Used when an
	 * entity walks across a cube edge. Arguments may alias.
	 */
	public Vector3d plotToPlot(FaceTransform other, Vector3dc plot, Vector3d out) {
		return other.bodyToPlot(plotToBody(plot, out), out);
	}

	@Override
	public String toString() {
		return "FaceTransform[" + face + " origin=(" + originX + ", " + originY + ", " + originZ + ")]";
	}
}
