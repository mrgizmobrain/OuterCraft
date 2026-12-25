package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;

import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * Lays out a chunk's blocks before the game's decoration: a face's ground, column by column ({@link GroundColumn}), settled under
 * villages, with shards of ice and crystals standing on it; a star's sea of lava; a cluster's asteroids.
 */
public final class TerrainBuilder {
	/** For measuring: time spent laying out chunks' blocks ({@link #build}), and how many chunks. */
	public static final LongAdder NANOS = new LongAdder(), CHUNKS = new LongAdder();

	/** How far round a settled structure's piece the ground eases back to its own height, and the most it is raised or lowered. */
	private static final int SETTLE_REACH = 6, SETTLE_MOST = 16;
	/** A chunk's columns and the ring round them, along each side. */
	private static final int RING = 18;
	/** How the game stores block states, for sub-chunks this generator makes in one go. */
	private static final Strategy<BlockState> BLOCK_STATES = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

	private TerrainBuilder() {
	}

	/** Lays out a chunk of a universe (within it, see {@link Universe#within}). */
	static void build(ChunkAccess chunk, Universe universe, StructureManager structureManager) {
		long start = System.nanoTime();

		try {
			layOut(chunk, universe, structureManager);
		} finally {
			NANOS.add(System.nanoTime() - start);
			CHUNKS.increment();
		}
	}

	private static void layOut(ChunkAccess chunk, Universe universe, StructureManager structureManager) {
		ChunkPos chunkPos = chunk.getPos();
		int x0 = chunkPos.getMinBlockX(), z0 = chunkPos.getMinBlockZ();
		// A plot is a whole number of chunks, so one lookup covers the entire chunk.
		GroundColumn column = GroundColumn.at(universe, x0, z0);

		if (column == null) {
			BodySpec star = universe.starAt(x0, z0);

			if (star != null) {
				StarGround.fill(chunk, star, star.geometry().faceAt(x0));
				return;
			}

			OrbitingPlot plot = universe.plotAt(x0, z0);

			if (plot != null && plot.kind() == OrbitingPlot.Kind.ASTEROIDS) {
				fillAsteroids(chunk, plot, x0, z0);
			}

			return;
		}

		int r = column.body().halfWidth(), flare = r + column.terrain().pastEdge();
		int lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Past the face's square, columns have ground only where a hill reaches over the edge; skip
		// chunks farther out than any can.
		if (lx0 >= flare || lx0 + 16 <= -flare || lz0 >= flare || lz0 + 16 <= -flare) {
			return;
		}

		// The ground of every column of the chunk and of the ring round it, which says how steep each is.
		int[] grounds = new int[RING * RING];

		for (int i = 0; i < RING; i++) {
			for (int j = 0; j < RING; j++) {
				grounds[i * RING + j] = column.groundOffset(x0 + i - 1, z0 + j - 1);
			}
		}

		// Ground in 3D: what it is before the game's structures settle it (a settled column is one height, as the hand-made ground's).
		int[] natural = column.terrain().density() == null ? null : grounds.clone();
		settleUnderStructures(structureManager, chunkPos, column, x0, z0, grounds);

		boolean[] plain = fillPlainSections(chunk, column, x0, z0, grounds, natural);
		// Written straight into the sub-chunks, each locked once (as the game's own terrain is made), with
		// the heightmaps worked out once at the end rather than block by block.
		LevelChunkSection[] sections = chunk.getSections();

		for (LevelChunkSection section : sections) {
			section.acquire();
		}

		try {
			fillColumns(chunk, column, x0, z0, grounds, natural, plain, sections);
		} finally {
			for (LevelChunkSection section : sections) {
				section.release();
			}
		}

		Heightmap.primeHeightmaps(chunk, EnumSet.of(Heightmap.Types.OCEAN_FLOOR_WG, Heightmap.Types.WORLD_SURFACE_WG));

		if (column.frozen()) {
			addShards(chunk, column, x0, z0, grounds);
		}

		if (column.world() != null && column.world().has(PlanetTraits.Feature.CRYSTALS)) {
			addCrystals(chunk, column, x0, z0, grounds);
		}
	}

	/**
	 * The ground under the game's structures that sit on it (villages, pillager outposts), brought to
	 * each of their rigid pieces' floors, as the game's own generator does: so a house on a hillside
	 * neither stands out over the slope nor has the hill inside it. Round a piece the ground eases back
	 * to its own height over {@link #SETTLE_REACH} blocks; where several pieces are near a column, the
	 * nearest has its way. Only columns of the face's own square are moved, and none more than
	 * {@link #SETTLE_MOST} blocks.
	 */
	private static void settleUnderStructures(StructureManager structureManager, ChunkPos chunkPos, GroundColumn column, int x0, int z0, int[] grounds) {
		List<StructureStart> starts = structureManager.startsForStructure(chunkPos.x(), chunkPos.z(),
				s -> s.terrainAdaptation() == TerrainAdjustment.BEARD_THIN);

		if (starts.isEmpty()) {
			return;
		}

		List<int[]> floors = new ArrayList<>();

		for (var start : starts) {
			for (var piece : start.getPieces()) {
				if (piece instanceof PoolElementStructurePiece pool && piece.isCloseToChunk(chunkPos, SETTLE_REACH + 1)
						&& pool.getElement().getProjection() == StructureTemplatePool.Projection.RIGID) {
					var box = piece.getBoundingBox();
					floors.add(new int[] {box.minX(), box.minZ(), box.maxX(), box.maxZ(), box.minY() + pool.getGroundLevelDelta() - PlotLayout.SURFACE_Y});
				}
			}
		}

		if (floors.isEmpty()) {
			return;
		}

		int r = column.body().halfWidth();

		for (int i = 0; i < RING; i++) {
			for (int j = 0; j < RING; j++) {
				int x = x0 + i - 1, z = z0 + j - 1, ground = grounds[i * RING + j];
				int lx = column.localX(x), lz = column.localZ(z);

				if (ground == PlanetTerrain.NO_GROUND || Math.abs(lx + 0.5) >= r || Math.abs(lz + 0.5) >= r) {
					continue;
				}

				int nearest = Integer.MAX_VALUE, floor = ground;

				for (int[] f : floors) {
					int d = Math.max(Math.max(f[0] - x, x - f[2]), Math.max(f[1] - z, z - f[3]));

					if (Math.max(d, 0) < nearest) {
						nearest = Math.max(d, 0);
						floor = f[4];
					}
				}

				if (nearest > SETTLE_REACH || Math.abs(floor - ground) > SETTLE_MOST) {
					continue;
				}

				double t = 1 - nearest / (double) (SETTLE_REACH + 1);
				t = t * t * (3 - 2 * t);
				grounds[i * RING + j] = (int) Math.round(ground + (floor - ground) * t);
			}
		}
	}

	/** Every column of a chunk on a face, from the lowest cell it holds to the top of its ground (or sea), but for its plain sub-chunks. */
	private static void fillColumns(ChunkAccess chunk, GroundColumn column, int x0, int z0, int[] grounds, int @Nullable [] natural, boolean[] plain, LevelChunkSection[] sections) {
		Vector3i scratch = new Vector3i();
		Vector3d point = new Vector3d();
		int r = column.body().halfWidth(), originY = column.transform().originY();

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz;
				int ground = grounds[(dx + 1) * RING + dz + 1];

				if (ground == PlanetTerrain.NO_GROUND) {
					continue;
				}

				PlanetBiome biome = column.surfaceBiome(x, z, ground);
				boolean steep = steep(grounds, dx + 1, dz + 1);
				GroundColumn.Surface surface = column.surfaceOf(x, z, ground, point);
				int[] runs = natural == null || natural[(dx + 1) * RING + dz + 1] != ground ? null : column.runs(x, z);
				int top = column.terrain().columnTop(runs, ground);
				// Highest cell that can hold anything: the ground surface (or a ledge over it), the water surface, or lava in a crater.
				int topY = originY + r + surface.top(column.terrain().hasSeas() ? Math.max(top, PlanetTerrain.SEA_LEVEL_OFFSET) : top) - 1;
				// The column's cells below the lowest it can hold are a neighboring face's.
				int fromY = originY + Math.max(0, PlanetTerrain.lowestHeld(column.localX(x), column.localZ(z)) - 1);

				for (int y = fromY; y <= topY; y++) {
					int section = chunk.getSectionIndex(y);

					if (plain[section]) {
						y = chunk.getSectionYFromSectionIndex(section) * 16 + 15;
						continue;
					}

					BlockState state = column.stateAt(x, y, z, ground, runs, biome, steep, surface, scratch);

					// The chunk starts as plain air; caves are written as the game's own cave air.
					if (state != GroundBlocks.AIR) {
						sections[section].setBlockState(dx, y & 15, dz, state, false);
					}
				}
			}
		}
	}

	/**
	 * Fills every sub-chunk (16 blocks tall) of this chunk that is wholly plain deep rock (see
	 * {@link PlanetUnderground#PLAIN_BELOW}) with that one block, stored as a single value rather than
	 * 4096 blocks: on a big planet in a big world most of every chunk column is like this, and stored
	 * block by block it would not fit in memory. Returns which sub-chunks it filled.
	 */
	private static boolean[] fillPlainSections(ChunkAccess chunk, GroundColumn column, int x0, int z0, int[] grounds, int @Nullable [] natural) {
		LevelChunkSection[] sections = chunk.getSections();
		boolean[] filled = new boolean[sections.length];
		int r = column.body().halfWidth(), lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Only chunks wholly inside the face's square, where every column has ground.
		if (lx0 < -r || lx0 + 16 > r || lz0 < -r || lz0 + 16 > r) {
			return filled;
		}

		int lowestGround = Integer.MAX_VALUE;

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int ground = grounds[(dx + 1) * RING + dz + 1];
				// (Ground in 3D is all ground only up to under its lowest overhang.)
				lowestGround = Math.min(lowestGround, natural == null ? ground : Math.min(ground, column.terrain().solidTop(column.runs(x0 + dx, z0 + dz), natural[(dx + 1) * RING + dz + 1])));
			}
		}

		// Deepest plain cell everywhere in the chunk; widest the chunk reaches from the face's middle.
		int plainTop = r + lowestGround - 2 - PlanetUnderground.PLAIN_BELOW;

		// A gas giant's open sky and lava sea are never plain rock, nor the rich outer layer of its rocky core: only the core under that.
		if (column.clouds() != null) {
			plainTop = Math.min(plainTop, column.clouds().rockTop() - GiantClouds.RICH_LAYER - 1);
		}

		int reach = Math.max(Math.max(Math.abs(lx0), Math.abs(lx0 + 15)), Math.max(Math.abs(lz0), Math.abs(lz0 + 15))) + 1;
		int originY = column.transform().originY();

		for (int i = 0; i < sections.length; i++) {
			int y0 = chunk.getSectionYFromSectionIndex(i) * 16, ly0 = y0 - originY;
			// Above the core, inside the face's share of the planet (which narrows toward the center), deep
			// enough to be plain, and all deepslate or all stone.
			boolean plainRock = ly0 >= column.body().coreHalfWidth() && ly0 > reach && ly0 + 15 <= plainTop && (y0 + 15 < 0 || y0 >= 8) && noCavern(column, x0, y0, z0);

			if (plainRock) {
				BlockState rock = y0 < 0 || column.moon() != null && !column.moon().scorched() ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
				sections[i] = new LevelChunkSection(new PalettedContainer<>(rock, BLOCK_STATES), sections[i].getBiomes());
				filled[i] = true;
			}
		}

		return filled;
	}

	/** Whether no deep cavern comes into the sub-chunk from this corner, so it can be plain rock (see {@link PlanetUnderground#noCavernIn}). */
	private static boolean noCavern(GroundColumn column, int x0, int y0, int z0) {
		if (column.moon() != null || column.clouds() != null) {
			return true;
		}

		Vector3i a = column.transform().plotCellToBody(x0, y0, z0, new Vector3i()), b = column.transform().plotCellToBody(x0 + 15, y0 + 15, z0 + 15, new Vector3i());
		return column.underground().noCavernIn(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z), Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z));
	}

	/** Whether column (i, j) of a chunk's ring of ground heights is a crag (see {@link GroundTops#STEEP_RISE}). */
	private static boolean steep(int[] grounds, int i, int j) {
		int ground = grounds[i * RING + j];

		// Beaches and lake shores keep their sand.
		if (ground <= PlanetTerrain.SEA_LEVEL_OFFSET + 1) {
			return false;
		}

		int west = grounds[(i - 1) * RING + j], east = grounds[(i + 1) * RING + j], north = grounds[i * RING + j - 1], south = grounds[i * RING + j + 1];

		if (west == PlanetTerrain.NO_GROUND || east == PlanetTerrain.NO_GROUND || north == PlanetTerrain.NO_GROUND || south == PlanetTerrain.NO_GROUND) {
			return false;
		}

		return Math.abs(east - west) >= GroundTops.STEEP_RISE || Math.abs(south - north) >= GroundTops.STEEP_RISE;
	}

	/**
	 * The shards of ice and obsidian standing on a frozen world's ground (see {@link FrozenShards}),
	 * where they reach into this chunk. Each stands on the ground at its cluster's foot, sunk a little
	 * into it; obsidian ones only on land, ice ones on the frozen sea too.
	 */
	private static void addShards(ChunkAccess chunk, GroundColumn column, int x0, int z0, int[] grounds) {
		List<FrozenShards.Spike> spikes = FrozenShards.of(column.body()).near(column.face(), column.localX(x0), column.localZ(z0), 16);

		if (spikes.isEmpty()) {
			return;
		}

		int r = column.body().halfWidth(), originY = column.transform().originY();
		Map<Long, Integer> feet = new HashMap<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		long seed = column.body().seed() ^ 0x5A2D_0B51L;

		for (FrozenShards.Spike spike : spikes) {
			int foot = feet.computeIfAbsent(((long) spike.footX() << 32) ^ (spike.footZ() & 0xFFFFFFFFL), k -> column.terrain().groundOffset(column.face(), spike.footX(), spike.footZ()));

			if (foot == PlanetTerrain.NO_GROUND || spike.obsidian() && foot < PlanetTerrain.SEA_LEVEL_OFFSET) {
				continue;
			}

			// The top of the ground there, or of the sea's ice.
			int base = r + Math.max(foot, PlanetTerrain.SEA_LEVEL_OFFSET);

			for (int dx = 0; dx < 16; dx++) {
				for (int dz = 0; dz < 16; dz++) {
					int x = x0 + dx, z = z0 + dz, ground = grounds[(dx + 1) * RING + dz + 1];

					if (ground == PlanetTerrain.NO_GROUND) {
						continue;
					}

					double cx = column.localX(x) + 0.5, cz = column.localZ(z) + 0.5;
					// Only above this column's own ground (or ice): shards never replace it.
					int lowest = r + Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET);

					for (int ly = Math.max(lowest, (int) Math.floor(base - FrozenShards.BURIED)); ly < base + spike.height(); ly++) {
						int y = originY + ly;

						if (!spike.fills(cx, ly + 0.5 - base, cz) || !column.transform().holdsPlotCell(x, y, z)) {
							continue;
						}

						double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed, x, y, z));
						BlockState state = spike.obsidian() ? roll < 0.05 ? Blocks.CRYING_OBSIDIAN.defaultBlockState() : Blocks.OBSIDIAN.defaultBlockState()
								: roll < 0.22 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
						chunk.setBlockState(pos.set(x, y, z), state);
					}
				}
			}
		}
	}

	/**
	 * A metal-rich world's crystal fields (Phase 8f, see {@link CrystalField}), where they are in this chunk: the field's ground
	 * calcite, amethyst and budding amethyst; spires of crystal standing in it, an amethyst spire tipped with a cluster; glowing
	 * clusters strewn on its ground. Only on dry ground open to the sky (not under a sea, lava, or a ledge).
	 */
	private static void addCrystals(ChunkAccess chunk, GroundColumn column, int x0, int z0, int[] grounds) {
		CrystalField field = CrystalField.of(column.body(), column.world());
		int r = column.body().halfWidth(), originY = column.transform().originY();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		Vector3d point = new Vector3d();
		Direction up = Direction.UP;

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz, ground = grounds[(dx + 1) * RING + dz + 1];

				if (ground == PlanetTerrain.NO_GROUND || column.terrain().hasSeas() && ground < PlanetTerrain.SEA_LEVEL_OFFSET) {
					continue;
				}

				column.terrain().surfacePoint(column.face(), column.localX(x), column.localZ(z), ground, point);
				CrystalField.Spot spot = field.spotAt(point.x, point.y, point.z);

				if (spot == null) {
					continue;
				}

				int top = originY + r + ground - 1;

				if (!column.transform().holdsPlotCell(x, top, z) || !column.transform().holdsPlotCell(x, top + 1, z)
						|| !chunk.getBlockState(pos.set(x, top + 1, z)).isAir() || chunk.getBlockState(pos.set(x, top, z)).isAir()
						|| !chunk.getBlockState(pos).getFluidState().isEmpty()) {
					continue;
				}

				double groundRoll = CrystalField.roll(spot, x, top, z, 1);
				BlockState floor = groundRoll < 0.04 ? Blocks.BUDDING_AMETHYST.defaultBlockState() : groundRoll < 0.45 ? Blocks.AMETHYST_BLOCK.defaultBlockState()
						: groundRoll < 0.8 ? Blocks.CALCITE.defaultBlockState() : Blocks.SMOOTH_BASALT.defaultBlockState();
				chunk.setBlockState(pos.set(x, top, z), floor);
				CrystalField.Spire spire = field.spireAt(spot, point.x, point.y, point.z);
				int height = spire.height();

				for (int i = 1; i <= height; i++) {
					if (!column.transform().holdsPlotCell(x, top + i, z) || !chunk.getBlockState(pos.set(x, top + i, z)).isAir()) {
						height = i - 1;
						break;
					}

					chunk.setBlockState(pos, GroundBlocks.crystal(spire.crystal()));
				}

				// A cluster: atop an amethyst spire, or strewn on the field's ground.
				boolean tip = height > 0 && spire.crystal() == CrystalField.Crystal.AMETHYST;
				boolean strewn = height == 0 && CrystalField.roll(spot, x, top, z, 2) < CrystalField.CLUSTERS * (0.4 + spot.inside(point.x, point.y, point.z));
				int over = top + height + 1;

				if ((tip || strewn) && column.transform().holdsPlotCell(x, over, z) && chunk.getBlockState(pos.set(x, over, z)).isAir()) {
					chunk.setBlockState(pos, Blocks.AMETHYST_CLUSTER.defaultBlockState().setValue(AmethystClusterBlock.FACING, up));
				}
			}
		}
	}

	/** The rocks of an asteroid cluster that reach into a chunk, rock by rock (only their bounding boxes are visited). */
	private static void fillAsteroids(ChunkAccess chunk, OrbitingPlot plot, int x0, int z0) {
		AsteroidField field = AsteroidField.of(plot);
		FaceTransform middle = plot.transform();
		int ox = middle.originX(), oy = middle.originY(), oz = middle.originZ();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (AsteroidField.Rock rock : field.rocks()) {
			double bound = rock.bound();
			int minX = Math.max(x0, (int) Math.floor(ox + rock.x() - bound)), maxX = Math.min(x0 + 15, (int) Math.floor(ox + rock.x() + bound));
			int minZ = Math.max(z0, (int) Math.floor(oz + rock.z() - bound)), maxZ = Math.min(z0 + 15, (int) Math.floor(oz + rock.z() + bound));
			int minY = Math.max(chunk.getMinY(), (int) Math.floor(oy + rock.y() - bound)), maxY = Math.min(chunk.getMaxY(), (int) Math.floor(oy + rock.y() + bound));

			for (int x = minX; x <= maxX; x++) {
				for (int z = minZ; z <= maxZ; z++) {
					for (int y = minY; y <= maxY; y++) {
						int lx = x - ox, ly = y - oy, lz = z - oz;
						AsteroidField.Material material = field.at(rock, lx, ly, lz, lx + 0.5 - rock.x(), ly + 0.5 - rock.y(), lz + 0.5 - rock.z());

						// The first rock to claim a cell keeps it (rocks only touch at the edges).
						if (material != null && material != AsteroidField.Material.HOLLOW && chunk.getBlockState(pos.set(x, y, z)).isAir()) {
							chunk.setBlockState(pos, GroundBlocks.asteroid(material));
						}
					}
				}
			}
		}
	}
}
