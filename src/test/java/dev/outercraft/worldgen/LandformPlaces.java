package dev.outercraft.worldgen;

import java.util.EnumSet;
import java.util.Set;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.TerrainRecipe.Landform;

/** Finds worlds with a landform ({@link Landforms}), and where on them it is, for drawing and checking it. */
public final class LandformPlaces {
	/** A place on a face, from its middle, and how high the ground is there. */
	public record Place(Universe system, BodySpec body, CubeFace face, int lx, int lz, int ground) {
	}

	private LandformPlaces() {
	}

	/** Of the worlds near home with a landform, the one with this many before it, and the place on it where the landform changes the land most; null if there are not so many. */
	public static @Nullable Place find(Universe home, Landform landform, int before, int systems) {
		for (int n = 0; n <= systems; n++) {
			Universe system = n == 0 ? home : home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? system.traits(body) : null;

				if (world != null && world.terrain() != null && world.terrain().has(landform) && before-- == 0) {
					return Universe.within(system, () -> on(system, body, landform));
				}
			}
		}

		return null;
	}

	/** The world with this many before it whose frozen ground is of this kind, seen at the middle of its top. */
	public static @Nullable Place frozen(Universe home, TerrainRecipe.Frost frost, int before, int systems) {
		for (int n = 1; n <= systems; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? system.traits(body) : null;

				if (world != null && world.frozen() && world.terrain() != null && world.terrain().variety() != null && world.terrain().variety().frost() == frost && before-- == 0) {
					return Universe.within(system, () -> new Place(system, body, CubeFace.POS_Y, 0, 0, PlanetTerrain.of(body).groundOffset(CubeFace.POS_Y, 0, 0)));
				}
			}
		}

		return null;
	}

	/** A world's landform alone. */
	static @Nullable Landforms alone(BodySpec body, PlanetTerrain terrain, TerrainRecipe recipe, Landform landform) {
		TerrainRecipe only = new TerrainRecipe(recipe.source(), recipe.strength(), recipe.broad(), recipe.climate(), recipe.stretch(), recipe.continents(), EnumSet.of(landform), recipe.variety());
		return Landforms.of(body, only, terrain.hasSeas(), terrain.maxDepth());
	}

	private static final Set<Landform> LOW = EnumSet.of(Landform.YARDANGS, Landform.CREVASSES, Landform.ICE_CELLS, Landform.COLUMNS);

	private static Place on(Universe system, BodySpec body, Landform landform) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		Landforms alone = alone(body, terrain, system.traits(body).terrain(), landform);
		int r = body.halfWidth(), step = Math.max(6, r / 24);
		Place best = new Place(system, body, CubeFace.POS_Y, 0, 0, terrain.groundOffset(CubeFace.POS_Y, 0, 0));
		double most = 0;
		Vector3d at = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			for (int lx = -r + 2 * step; lx < r - 2 * step && alone != null; lx += step) {
				for (int lz = -r + 2 * step; lz < r - 2 * step; lz += step) {
					double sum = 0;

					int ground = terrain.groundOffset(face, lx, lz);

					// (On land, but for rings in the sea; the smaller ones on low ground.)
					if (terrain.hasSeas() && landform != Landform.ATOLLS && ground < PlanetTerrain.SEA_LEVEL_OFFSET + 2 || LOW.contains(landform) && ground > 0.9 * body.terrainAmplitude()) {
						continue;
					}

					for (int k = 0; k < 9; k++) {
						face.localToBody().apply(at.set(lx + (k % 3 - 1) * step * 0.7, r, lz + (k / 3 - 1) * step * 0.7), at);
						double land = terrain.density() != null && terrain.density().isVanilla() ? terrain.density().plainAt(at.x, at.y, at.z)
								: terrain.hasSeas() ? landform == Landform.ATOLLS ? -30 : 8 : 4;
						sum += Math.abs(alone.over(at.x, at.y, at.z, land) - land);
					}

					// (Not at a face's edge, where there is little to see round it.)
					sum *= 1.3 - 0.6 * Math.max(Math.abs(lx), Math.abs(lz)) / r;

					if (sum > most) {
						most = sum;
						best = new Place(system, body, face, lx, lz, terrain.groundOffset(face, lx, lz));
					}
				}
			}
		}

		return best;
	}
}
