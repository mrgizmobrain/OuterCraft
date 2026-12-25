package dev.outercraft.worldgen;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * What tops the columns of one face of a body, as the generator makes them (before the game's decoration adds plants,
 * trees and snow): for drawing the ground far off. One thread's.
 */
public final class GroundTops {
	/** Dry ground rising or falling at least this much across the two columns either side is a crag: bare rock. */
	public static final int STEEP_RISE = 3;

	private final @Nullable GroundColumn column;
	private final int x0, z0, surfaceY;
	private final Vector3i cell = new Vector3i();
	private final Vector3d point = new Vector3d();
	private @Nullable BlockState under;

	public GroundTops(Universe universe, BodySpec body, CubeFace face) {
		FaceTransform transform = body.faceTransform(face);
		x0 = transform.originX();
		z0 = transform.originZ();
		surfaceY = transform.originY() + body.halfWidth();
		GroundColumn found = GroundColumn.at(universe, x0, z0);
		column = found != null && found.body().equals(body) && found.face() == face ? found : null;
	}

	/**
	 * The block on top of a column's ground (under a sea of water, of its floor; a sea of lava's, the lava); where a cave opens
	 * there, what is below it. Null where the column holds nothing.
	 *
	 * @param groundOffset the column's {@link PlanetTerrain#groundOffset}
	 * @param biome the biome of its surface ({@link PlanetClimate#surfaceBiome})
	 * @param steep whether the column is a crag (see {@link #STEEP_RISE})
	 * @param exact whether its caves and overhangs count, for columns one block wide; else only its ground's height does, which costs much less
	 */
	public @Nullable BlockState at(int lx, int lz, int groundOffset, PlanetBiome biome, boolean steep, boolean exact) {
		under = null;

		if (column == null || groundOffset == PlanetTerrain.NO_GROUND) {
			return null;
		}

		int x = x0 + lx, z = z0 + lz, y = surfaceY + (column.terrain().seasAreLava() ? Math.max(groundOffset, PlanetTerrain.SEA_LEVEL_OFFSET) : groundOffset) - 1;
		GroundColumn.Surface surface = column.surfaceOf(x, z, groundOffset, point);
		int[] runs = exact ? column.runs(x, z) : null;

		for (int down = 0; down < 8; down++) {
			BlockState state = column.stateAt(x, y - down, z, groundOffset, runs, biome, steep, surface, cell);

			if (!state.isAir()) {
				under = column.stateAt(x, y - down - 1, z, groundOffset, runs, biome, steep, surface, cell);
				return state;
			}
		}

		return null;
	}

	/** The block under the one last asked for (itself where there is none): what shows on a slope's side below it. */
	public @Nullable BlockState under() {
		return under == null || under.isAir() ? null : under;
	}

	/** The world's rock, as its look has it: what the sides of a rock floating over the ground show. */
	public BlockState rock() {
		BlockState stone = Blocks.STONE.defaultBlockState();
		return column == null ? stone : column.look().swap(stone);
	}

	/** Whether a sea's top is ice where its surface has this biome, whatever the weather there (see {@link GroundColumn#iced}). */
	public boolean iced(@Nullable PlanetBiome biome) {
		return column != null && column.iced(biome);
	}

	/** Whether all its seas are: a frozen world's. */
	public boolean frozen() {
		return column != null && column.frozen();
	}
}
