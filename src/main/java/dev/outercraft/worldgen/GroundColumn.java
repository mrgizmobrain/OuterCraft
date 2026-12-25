package dev.outercraft.worldgen;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain.Material;

/**
 * One face of one body as seen from a block column, and the block of each of its cells ({@link #stateAt}). What is particular to one kind
 * of world is in classes of its own: {@link SurfaceBlocks}, {@link CavernBlocks}, {@link MoonBlocks} and {@link GiantBlocks}.
 *
 * @param moon the cratered crust of a moon or a scorched world, else null
 * @param look how the world looks: its ground's blocks (Phase 8e)
 * @param frostGround what a frozen world's ground is of, where not snow, else null
 */
record GroundColumn(BodySpec body, CubeFace face, FaceTransform transform, PlanetTerrain terrain, PlanetClimate climate, PlanetUnderground underground,
		@Nullable MoonGround moon, @Nullable PlanetTraits world, @Nullable FrozenCaverns caverns, @Nullable GiantClouds clouds, @Nullable SulfurCaves sulfur,
		int ux, int uy, int uz, WorldLook look, @Nullable FrostGround frostGround) {
	/** The column at a place, or null where it is empty space (or a star's). */
	static @Nullable GroundColumn at(Universe universe, int blockX, int blockZ) {
		BodySpec body = universe.bodyAt(blockX, blockZ);

		// (A star's ground is its own: StarGround.)
		if (body == null || body.isStar()) {
			return null;
		}

		CubeFace face = body.geometry().faceAt(blockX);
		PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? PlanetTraits.of(universe, body) : null;
		return new GroundColumn(body, face, body.faceTransform(face), PlanetTerrain.of(body), PlanetClimate.of(universe, body), PlanetUnderground.of(body),
				body.kind() == BodySpec.Kind.MOON || world != null && world.cratered() ? MoonGround.of(body) : null, world,
				world != null && world.has(PlanetTraits.Feature.FROZEN_CAVERNS) ? FrozenCaverns.of(body, world.has(PlanetTraits.Feature.HOLLOW)) : null,
				world != null && world.giant() ? GiantClouds.of(body) : null,
				world != null && world.has(PlanetTraits.Feature.SULFUR_CAVES) ? SulfurCaves.of(body) : null, (int) Math.round(face.localToBody().applyX(0, 1, 0)),
				(int) Math.round(face.localToBody().applyY(0, 1, 0)), (int) Math.round(face.localToBody().applyZ(0, 1, 0)), universe.look(body),
				FrostGround.of(body, world));
	}

	/** Whether this is a frozen world, where water under the open sky is ice. */
	boolean frozen() {
		return world != null && world.frozen();
	}

	/**
	 * Whether a sea's top is ice here: a frozen world's seas are where they meet the open sky, and so are frozen oceans and
	 * polar caps' seas anywhere (the game ices its frozen oceans in surface rules this does not run).
	 */
	boolean iced(@Nullable PlanetBiome biome) {
		return frozen() || biome == PlanetBiome.FROZEN_OCEAN || biome == PlanetBiome.DEEP_FROZEN_OCEAN || biome == PlanetBiome.ICE_SPIKES;
	}

	/**
	 * What a column's surface is: on a moon or a scorched world, where it is among its craters and seas
	 * (and on an icy moon its crust); on a volcano, where it is on it, and the top of any lava in its crater.
	 */
	Surface surfaceOf(int blockX, int blockZ, int groundOffset, Vector3d scratch) {
		VolcanoField volcanoes = terrain.volcanoes();
		boolean grounds = terrain.hasGrounds();

		if (moon == null && volcanoes == null && !grounds) {
			return Surface.PLAIN;
		}

		int lx = localX(blockX), lz = localZ(blockZ);
		terrain.surfacePoint(face, lx, lz, groundOffset, scratch);
		PlanetTerrain.Ground ground = grounds ? terrain.groundAt(scratch.x, scratch.y, scratch.z) : PlanetTerrain.Ground.PLAIN;

		if (moon == null && volcanoes == null) {
			return ground == PlanetTerrain.Ground.PLAIN ? Surface.PLAIN : new Surface(null, null, PlanetTerrain.NO_GROUND, ground);
		}

		MoonGround.Column moonColumn = moon == null ? null : moon.column(face, lx, lz, scratch.x, scratch.y, scratch.z);
		int lavaTop = terrain.lavaTop(face, lx, lz, groundOffset);
		VolcanoField.Spot volcano = volcanoes == null ? null : volcanoes.spotAt(scratch.x, scratch.y, scratch.z, lavaTop != PlanetTerrain.NO_GROUND && groundOffset < lavaTop);
		return new Surface(moonColumn, volcano, lavaTop, ground);
	}

	int localX(int blockX) {
		return blockX - transform.originX();
	}

	int localY(int blockY) {
		return blockY - transform.originY();
	}

	int localZ(int blockZ) {
		return blockZ - transform.originZ();
	}

	int groundOffset(int blockX, int blockZ) {
		return terrain.groundOffset(face, localX(blockX), localZ(blockZ));
	}

	/** The column's ground in 3D ({@link PlanetTerrain#column}), else null. */
	int @Nullable [] runs(int blockX, int blockZ) {
		return terrain.column(face, localX(blockX), localZ(blockZ));
	}

	PlanetBiome surfaceBiome(int blockX, int blockZ, int groundOffset) {
		return climate.surfaceBiome(face, localX(blockX), localZ(blockZ), groundOffset);
	}

	/**
	 * What a cell of the column is, before the game's decoration.
	 *
	 * @param runs the column's ground in 3D ({@link PlanetTerrain#column}), else null for one height per column
	 */
	BlockState stateAt(int blockX, int blockY, int blockZ, int groundOffset, int @Nullable [] runs, PlanetBiome biome, boolean steep, Surface surface, Vector3i scratch) {
		int ly = localY(blockY);

		if (ly < 0 || !transform.holdsPlotCell(blockX, blockY, blockZ)) {
			return GroundBlocks.AIR;
		}

		Material material = terrain.materialAt(runs, localX(blockX), ly, localZ(blockZ), groundOffset);

		switch (material) {
			case AIR:
				// A volcano's lake of lava, in its crater.
				return surface.lavaTop() != PlanetTerrain.NO_GROUND && ly <= body.halfWidth() + surface.lavaTop() - 1 ? Blocks.LAVA.defaultBlockState() : GroundBlocks.AIR;
			case CORE: {
				// The hollow core: a weightless chamber of open space; in the home moon's, the End portal frame floating.
				// An ocean world's core is under its water, as its caves are.
				if (underground.isFlooded(ly)) {
					return Blocks.WATER.defaultBlockState();
				}

				// The home moon's: the Orrery round the End portal frame, laid out in the body's terms and turned to this face's.
				if (EndPortalCore.holdsIt(body)) {
					transform.plotCellToBody(blockX, blockY, blockZ, scratch);
					BlockState room = EditableStructures.orreryAt(body, scratch.x, scratch.y, scratch.z);

					if (room != null) {
						return SharedCells.turned(room, face.bodyToLocal());
					}
				}

				return Blocks.CAVE_AIR.defaultBlockState();
			}
			case WATER:
				if (terrain.seasAreLava()) {
					return Blocks.LAVA.defaultBlockState();
				}

				return iced(biome) && ly == body.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET - 1 ? Blocks.ICE.defaultBlockState() : Blocks.WATER.defaultBlockState();
			default:
				break;
		}

		int depth = terrain.depthBelow(runs, ly, groundOffset);
		boolean underWater = terrain.hasSeas() && groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET;
		Vector3i b = transform.plotCellToBody(blockX, blockY, blockZ, scratch);

		if (moon != null) {
			return MoonBlocks.at(this, b, depth, ly, blockX, blockY, blockZ, underWater, surface);
		}

		VolcanoField volcanoes = terrain.volcanoes();

		// A hothouse's volcanoes: the chamber of magma under the biggest, and their rock.
		if (volcanoes != null) {
			VolcanoField.Block chamber = volcanoes.chamberAt(b.x, b.y, b.z);

			if (chamber != null) {
				return GroundBlocks.volcano(chamber);
			}
		}

		// A gas giant: a deck of cloud over a deep sky with islands in it, a lava sea, a small rocky core.
		if (clouds != null && ly >= clouds.rockTop()) {
			return GiantBlocks.at(this, b, ly);
		}

		// The outer layer of a gas giant's rocky core, rich in metal, however deep it is.
		if (clouds != null && clouds.inRichCore(ly)) {
			return GiantBlocks.core(this, b, ly, blockY);
		}

		if (material == Material.ROCK && depth > PlanetUnderground.PLAIN_BELOW) {
			// The deep caverns: plain air (left unwritten, so a sub-chunk wholly inside one costs nothing).
			if (underground.isCavern(b.x, b.y, b.z, depth)) {
				return GroundBlocks.AIR;
			}

			return plainRock(blockY, b);
		}

		BlockState cavern = material == Material.ROCK ? CavernBlocks.at(this, b, ly, depth, blockX, blockZ, underWater, surface) : null;

		if (cavern != null) {
			return cavern;
		}

		if (surface.cavesAllowed() && underground.isCave(b.x, b.y, b.z, depth, ly, underWater)) {
			return GroundBlocks.cave(underground.fill(ly));
		}

		if (surface.volcano() != null) {
			VolcanoField.Block rock = volcanoes.blockAt(surface.volcano(), b.x, b.y, b.z, depth);

			if (rock != null) {
				return GroundBlocks.volcano(rock);
			}
		}

		// A hothouse's sulfur caves: their rock banded with sulfur and cinnabar, between the ores.
		if (sulfur != null && material == Material.ROCK && sulfur.contains(b.x + 0.5, b.y + 0.5, b.z + 0.5, depth)) {
			return sulfurRock(b, ly, blockY);
		}

		BlockState formed = surface.ground() == PlanetTerrain.Ground.PLAIN || material == Material.SHORE ? null : SurfaceBlocks.formed(this, surface.ground(), steep, depth, b);

		if (formed != null) {
			return look.swap(formed);
		}

		return material == Material.ROCK ? rock(b, ly, blockY) : look.swap(SurfaceBlocks.at(this, biome.surface(), material, steep, depth, blockY, b, groundOffset, surface.ground()));
	}

	/** One column's blocks from the bottom up, as the generator makes them before the game's decoration; on a crag if {@code steep}. Run within its universe. */
	static BlockState[] blocks(Universe universe, int x, int z, LevelHeightAccessor heightAccessor, boolean steep) {
		BlockState[] states = new BlockState[heightAccessor.getHeight()];
		GroundColumn column = GroundColumn.at(universe, x, z);
		int ground = column == null ? PlanetTerrain.NO_GROUND : column.groundOffset(x, z);
		PlanetBiome biome = ground == PlanetTerrain.NO_GROUND ? null : column.surfaceBiome(x, z, ground);
		Surface surface = biome == null ? Surface.PLAIN : column.surfaceOf(x, z, ground, new Vector3d());
		int[] runs = biome == null ? null : column.runs(x, z);
		Vector3i scratch = new Vector3i();

		for (int i = 0; i < states.length; i++) {
			states[i] = biome == null ? GroundBlocks.AIR : column.stateAt(x, heightAccessor.getMinY() + i, z, ground, runs, biome, steep, surface, scratch);
		}

		return states;
	}

	// --- Rock ----------------------------------------------------------------------------------------

	/**
	 * The game's deepslate starts at y 0 and blends in over the 8 blocks above; every face of every
	 * planet has its ground at the same height, so the same rule gives planets layers.
	 */
	boolean deep(int blockY, Vector3i b) {
		return blockY < 0 || blockY < 8 && PlanetUnderground.unit(PlanetUnderground.hash(body.seed(), b.x, b.y, b.z)) * 8 < 8 - blockY;
	}

	/** Rock too deep for caves, ores or patches (see {@link PlanetUnderground#PLAIN_BELOW}), but for the deep caverns. */
	BlockState plainRock(int blockY, Vector3i b) {
		return deep(blockY, b) ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
	}

	/** Rock with its ores, and patches of other stone (see {@link PlanetUnderground}). */
	BlockState rock(Vector3i b, int ly, int blockY) {
		boolean deep = deep(blockY, b);
		double share = underground.depthShare(ly);
		PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, share);

		if (ore != null) {
			return GroundBlocks.ore(ore, deep);
		}

		PlanetUnderground.Patch patch = underground.patchAt(b.x, b.y, b.z, share);

		if (patch != null) {
			BlockState patchState = switch (patch) {
				case DIRT -> deep ? null : Blocks.DIRT.defaultBlockState();
				case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
				case GRANITE -> deep ? null : Blocks.GRANITE.defaultBlockState();
				case DIORITE -> deep ? null : Blocks.DIORITE.defaultBlockState();
				case ANDESITE -> deep ? null : Blocks.ANDESITE.defaultBlockState();
				case TUFF -> Blocks.TUFF.defaultBlockState();
			};

			if (patchState != null) {
				return patchState;
			}
		}

		return deep ? Blocks.DEEPSLATE.defaultBlockState() : look.swap(Blocks.STONE.defaultBlockState());
	}

	/** Rock in a hothouse's sulfur caves: any ore, else a band of sulfur or cinnabar, else the usual rock. */
	private BlockState sulfurRock(Vector3i b, int ly, int blockY) {
		PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, underground.depthShare(ly));

		if (ore != null) {
			return GroundBlocks.ore(ore, deep(blockY, b));
		}

		SulfurCaves.Band band = sulfur.band(b.x, b.y, b.z);

		if (band == null) {
			return rock(b, ly, blockY);
		}

		return band == SulfurCaves.Band.SULFUR ? Blocks.SULFUR.defaultBlockState() : Blocks.CINNABAR.defaultBlockState();
	}

	/**
	 * What one column's surface is, beyond its ground's height: on a moon or a scorched world its place
	 * among the craters and seas (see {@link MoonGround}); on a volcano where on it, and the top of the
	 * lava in its crater ({@link PlanetTerrain#lavaTop}, or {@link PlanetTerrain#NO_GROUND}).
	 */
	record Surface(MoonGround.@Nullable Column moon, VolcanoField.@Nullable Spot volcano, int lavaTop, PlanetTerrain.Ground ground) {
		static final Surface PLAIN = new Surface(null, null, PlanetTerrain.NO_GROUND, PlanetTerrain.Ground.PLAIN);

		/**
		 * Whether caves may open in this column: not in or round a volcano's crater, so its lava stays in
		 * it, nor where the column holds lava.
		 */
		boolean cavesAllowed() {
			return lavaTop == PlanetTerrain.NO_GROUND
					&& (volcano == null || volcano.zone() != VolcanoField.Zone.LAKE_BED && volcano.zone() != VolcanoField.Zone.CRATER && volcano.zone() != VolcanoField.Zone.RIM);
		}

		/** The highest offset (as {@link PlanetTerrain#groundOffset} measures) that holds anything: the ground, or the lava over it. */
		int top(int ground) {
			return lavaTop == PlanetTerrain.NO_GROUND ? ground : Math.max(ground, lavaTop);
		}
	}
}
