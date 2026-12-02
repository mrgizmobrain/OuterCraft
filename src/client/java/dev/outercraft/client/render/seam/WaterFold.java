package dev.outercraft.client.render.seam;

import net.minecraft.core.Direction;

/**
 * Water lying exactly on a cube edge, its own face's sky above it and the neighboring face's sky on one
 * side (see {@link SeamMeshing#waterFold}), folded over the edge as the solid blocks there are, so the two
 * faces' surfaces meet. Left alone, the side toward the neighbor's sky is drawn as a side (flowing, and up
 * to the cell's top, a ninth of a block above the neighbor's water's surface): seen from that face, a strip
 * of water flowing sideways, standing out of its sea along the edge. Instead, the cell's top is drawn flat
 * at its own height and stops where the neighbor's surface is, that side is left out, and in its place the
 * top is drawn again, mirrored over the edge: the neighbor's surface, as level as its own water's.
 *
 * <p>Positions are within the cell, 0 to 1 each way, in its own face's directions.
 */
public final class WaterFold {
	/** What a quad of the cell's water is, as far as folding goes. */
	public enum Part {
		/** The side toward the neighbor's sky: left out. */
		FOLDED_SIDE,
		/** Its top (or the top's underside): folded, and drawn again mirrored. */
		TOP,
		/** Anything else: folded. */
		OTHER
	}

	private final Direction side;
	private final int axis;
	private final boolean positive;
	private final float height;

	/**
	 * @param side which way the neighbor's sky is, in the cell's own face's directions
	 * @param height the height of the water's top in the cell
	 */
	WaterFold(Direction side, float height) {
		this.side = side;
		this.axis = side.getAxis() == Direction.Axis.X ? 0 : 2;
		this.positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
		this.height = height;
	}

	/** Which way the neighbor's sky is, in the cell's own face's directions. */
	public Direction side() {
		return side;
	}

	/** What the quad with these corners (x, y, z four times) is. */
	public Part classify(float[] corners) {
		boolean onSide = true;
		float minX = 1, maxX = 0, minY = 1, minZ = 1, maxZ = 0;

		for (int i = 0; i < 4; i++) {
			float along = corners[i * 3 + axis];
			onSide &= positive ? along > 0.99f : along < 0.01f;
			minX = Math.min(minX, corners[i * 3]);
			maxX = Math.max(maxX, corners[i * 3]);
			minY = Math.min(minY, corners[i * 3 + 1]);
			minZ = Math.min(minZ, corners[i * 3 + 2]);
			maxZ = Math.max(maxZ, corners[i * 3 + 2]);
		}

		if (onSide) {
			return Part.FOLDED_SIDE;
		}

		return maxX - minX > 0.5f && maxZ - minZ > 0.5f && minY > 0.01f ? Part.TOP : Part.OTHER;
	}

	/** Folds one corner (x, y, z at {@code at} in {@code corners}): anything above the bottom goes to the top's height, nothing past the neighbor's surface. */
	public void fold(float[] corners, int at) {
		if (corners[at + 1] > 0.01f) {
			corners[at + 1] = height;
		}

		float along = corners[at + axis];
		corners[at + axis] = positive ? Math.min(along, height) : Math.max(along, 1 - height);
	}

	/** Folds all four corners of a quad. */
	public void fold(float[] corners) {
		for (int i = 0; i < 4; i++) {
			fold(corners, i * 3);
		}
	}

	/**
	 * Mirrors the folded top's four corners over the edge, onto where the neighbor's surface is. A mirror
	 * turns the quad's front to its back: write its corners in the opposite order to keep it facing out.
	 */
	public void mirror(float[] corners) {
		for (int i = 0; i < 4; i++) {
			float up = corners[i * 3 + 1], along = corners[i * 3 + axis];
			corners[i * 3 + axis] = positive ? up : 1 - up;
			corners[i * 3 + 1] = positive ? along : 1 - along;
		}
	}
}
