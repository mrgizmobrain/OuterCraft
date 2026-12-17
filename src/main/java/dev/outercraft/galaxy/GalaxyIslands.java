package dev.outercraft.galaxy;

import org.joml.Vector3d;

import dev.outercraft.universe.Universe;

/**
 * Each other galaxy's island in home's End (asked for on 2026-12-17: "could the end islands that represent other
 * galaxies with ender dragons just be within the normal end amongst the outer end islands?"): at its place
 * ({@link GalaxyPlaces}), an island as big as the game's own main island, made as the End's islands are, by its
 * islands' height ({@code EndIslandFunction}, see EndIslandFunctionMixin): the game's main island's rise, round each
 * galaxy's place, wherever that is higher than the outer islands there. In OuterCraft's worlds only, as their End is
 * made (and in End chunks made from then on: those made before keep what they had).
 */
public final class GalaxyIslands {
	private GalaxyIslands() {
	}

	/**
	 * The islands' height at a place in the End, in the game's sections of 8 blocks: the game's main island's, round the
	 * nearest galaxy's place; -100 (none) far from any, or in a world that is not OuterCraft's.
	 */
	public static float height(int sectionX, int sectionZ) {
		Universe home = Universe.serverHome();

		if (home == null) {
			return -100;
		}

		double x = sectionX * 8.0 + 4, z = sectionZ * 8.0 + 4;
		int number = GalaxyPlaces.nearest(x, z);

		if (number <= 0) {
			return -100;
		}

		Vector3d place = GalaxyPlaces.place(home.shapeSeed(), number, new Vector3d());
		double dx = sectionX - place.x / 8, dz = sectionZ - place.z / 8;
		// As the game's main island: 100 at its middle, down 8 a section out, so some 100 blocks across its radius.
		return (float) Math.clamp(100 - Math.sqrt(dx * dx + dz * dz) * 8, -100, 80);
	}
}
