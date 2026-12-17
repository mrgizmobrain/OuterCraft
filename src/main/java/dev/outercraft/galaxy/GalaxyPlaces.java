package dev.outercraft.galaxy;

import org.joml.Vector3d;

/**
 * Where every other galaxy is in the End, the space between galaxies (Phase 7f, chosen on 2026-12-16: "fly toward
 * one", "elytra and islands", endlessly many): home's island at the End's middle, and round it, out among the outer
 * islands, an island for each other galaxy with its own dragon (since 2026-12-17: "could the end islands that represent
 * other galaxies with ender dragons just be within the normal end amongst the outer end islands?"), its galaxy's glow
 * high over it, on a lattice {@link #APART} blocks apart (each nudged a little off it by the world), numbered outward in
 * rings from 1. Once its dragon is dead, its exit portal leads into its galaxy (see GalaxyFights).
 */
public final class GalaxyPlaces {
	/** How far apart galaxies' glows are in the End, blocks (the lattice's spacing). */
	public static final double APART = 4000;
	/** How far off its lattice point a glow may be nudged, at most, blocks. */
	static final double NUDGE = 700;
	/** How wide a glow is (its middle's reach, blocks). */
	public static final double ZONE = 200;
	/** How high in the End the glows' middles are: well over their islands. */
	public static final double HEIGHT = 330;
	/** How far a galaxy's island reaches from its middle, blocks (as the game's own main island, round home's dragon). */
	public static final double ISLAND = 100;

	private GalaxyPlaces() {
	}

	/** Where galaxy {@code number}'s glow is in the End ({@code number} 1 and up), in a world whose galaxies come from {@code seed}. */
	public static Vector3d place(long seed, int number, Vector3d into) {
		int[] cell = cell(number);
		return into.set(cell[0] * APART + nudge(seed, cell, 0), HEIGHT, cell[1] * APART + nudge(seed, cell, 1));
	}

	/** The galaxy whose glow a place in the End is within {@link #ZONE} of, or 0 for none. */
	public static int within(long seed, double x, double y, double z) {
		int i = (int) Math.round(x / APART), j = (int) Math.round(z / APART);
		int number = number(i, j);

		if (number <= 0) {
			return 0;
		}

		Vector3d place = place(seed, number, new Vector3d());
		return place.distanceSquared(x, y, z) <= ZONE * ZONE ? number : 0;
	}

	/** The galaxy whose island's middle is within {@code reach} (blocks, across) of a place in the End, or 0 for none. */
	public static int islandNear(long seed, double x, double z, double reach) {
		int number = nearest(x, z);

		if (number <= 0) {
			return 0;
		}

		Vector3d place = place(seed, number, new Vector3d());
		return Math.hypot(place.x - x, place.z - z) <= reach ? number : 0;
	}

	/** The galaxy whose glow is nearest a place in the End (by its lattice), or 0 at home's island. */
	public static int nearest(double x, double z) {
		return Math.max(0, number((int) Math.round(x / APART), (int) Math.round(z / APART)));
	}

	/** The lattice cell of galaxy {@code number}: ring k holds 8k cells, numbered round from its east side. */
	static int[] cell(int number) {
		if (number < 1) {
			throw new IllegalArgumentException("Galaxy " + number + " has no place in the End");
		}

		int k = 1;

		while ((2L * k + 1) * (2L * k + 1) - 1 < number) {
			k++;
		}

		int at = number - ((2 * k - 1) * (2 * k - 1) - 1) - 1, side = at / (2 * k), along = at % (2 * k);

		return switch (side) {
			case 0 -> new int[] {k, -k + 1 + along};
			case 1 -> new int[] {k - 1 - along, k};
			case 2 -> new int[] {-k, k - 1 - along};
			default -> new int[] {-k + 1 + along, -k};
		};
	}

	/** The number of the galaxy at a lattice cell; 0 for home's, at the middle. */
	public static int number(int i, int j) {
		int k = Math.max(Math.abs(i), Math.abs(j));

		if (k == 0) {
			return 0;
		}

		int before = (2 * k - 1) * (2 * k - 1) - 1, along;

		if (i == k && j > -k) {
			along = j + k - 1;
		} else if (j == k) {
			along = 2 * k + (k - 1 - i);
		} else if (i == -k) {
			along = 4 * k + (k - 1 - j);
		} else {
			along = 6 * k + (i + k - 1);
		}

		return before + along + 1;
	}

	private static double nudge(long seed, int[] cell, int axis) {
		long h = seed ^ (cell[0] * 0x9E3779B97F4A7C15L) ^ (cell[1] * 0xC2B2AE3D27D4EB4FL) ^ (axis * 0x165667B19E3779F9L);
		h = (h ^ (h >>> 31)) * 0xBF58476D1CE4E5B9L;
		h = (h ^ (h >>> 29)) * 0x94D049BB133111EBL;
		h ^= h >>> 32;
		return ((h >>> 11) * 0x1.0p-53 * 2 - 1) * NUDGE;
	}
}
