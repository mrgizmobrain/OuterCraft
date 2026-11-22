package dev.outercraft.worldgen;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.StructureSet;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetTerrain.Material;

/**
 * Generates the whole universe dimension.
 *
 * <p>Most of the dimension is empty. Where a chunk falls inside a planet face's plot, this fills in
 * that face's share of the planet: the blocks the face owns (its pyramid of the cube) and nothing
 * else. Each face is generated as an ordinary "Y is up" landscape, which is why everything vanilla
 * keeps working on it.
 *
 * <p>The ground's shape comes from {@link PlanetTerrain}, the biomes from {@link PlanetClimate}, caves,
 * ores and patches of other stone from {@link PlanetUnderground}; this class turns those into blocks.
 * Trees, plants, springs and the like are then added by the game's own biome decoration, except its
 * ores, which are placed for one fixed world height and would miss most planets.
 */
public final class UniverseChunkGenerator extends ChunkGenerator {
	/**
	 * Saved with the world: its size ({@link WorldScale}), which worlds made before sizes could be
	 * chosen do not have and read as 1. Worlds made before biomes also saved a "biome" field; it is ignored.
	 */
	public static final MapCodec<UniverseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
			i -> i.group(RegistryOps.retrieveGetter(Registries.BIOME),
					Codec.doubleRange(WorldScale.MIN, WorldScale.MAX).optionalFieldOf("scale", 1.0).forGetter(UniverseChunkGenerator::scale))
					.apply(i, i.stable(UniverseChunkGenerator::new)));

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();
	private static final BlockState[] BADLANDS_BANDS = {
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()};

	/** Set when the level starts up (see {@link #createState}); the bodies this generator builds. */
	private volatile @Nullable Universe universe;
	/** The game's own ore features, which planets replace with their own (see {@link PlanetUnderground}). */
	private volatile @Nullable Set<PlacedFeature> skippedFeatures;

	/** The world's size: every size and distance in its solar system is this many times the original. */
	private final double scale;

	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale) {
		super(new PlanetBiomeSource(biomes));
		this.scale = scale;
	}

	public double scale() {
		return scale;
	}

	/** The universe this generator builds; before its level has started, the one being played. */
	public Universe universe() {
		Universe u = universe;
		return u != null ? u : Universe.layout();
	}

	@SuppressWarnings("deprecation")
	private Universe universe(RandomState randomState) {
		Universe u = universe;
		// createState always runs first in a real level. The deprecated seed lookup is only a safety
		// net for callers that use the generator without one (tools, tests).
		return u != null ? u : Universe.forSeed(randomState.seed(), scale);
	}

	@Override
	protected MapCodec<? extends ChunkGenerator> codec() {
		return CODEC;
	}

	/** One face of one body as seen from a block column, or {@code null} when the column is empty space. */
	private record Column(BodySpec body, CubeFace face, FaceTransform transform, PlanetTerrain terrain, PlanetClimate climate, PlanetUnderground underground,
			@Nullable MoonGround moon) {
		static @Nullable Column at(Universe universe, int blockX, int blockZ) {
			BodySpec body = universe.bodyAt(blockX, blockZ);

			if (body == null) {
				return null;
			}

			CubeFace face = PlotLayout.faceAt(blockX);
			return new Column(body, face, body.faceTransform(face), PlanetTerrain.of(body), PlanetClimate.of(universe, body), PlanetUnderground.of(body),
					body.kind() == BodySpec.Kind.MOON ? MoonGround.of(body) : null);
		}

		/** On a moon, what a column's surface is (among its craters and seas); else null. */
		MoonGround.@Nullable Column moonColumn(int blockX, int blockZ, int groundOffset, org.joml.Vector3d scratch) {
			if (moon == null) {
				return null;
			}

			terrain.surfacePoint(face, localX(blockX), localZ(blockZ), groundOffset, scratch);
			return moon.column(scratch.x, scratch.y, scratch.z);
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

		PlanetBiome surfaceBiome(int blockX, int blockZ, int groundOffset) {
			return climate.surfaceBiome(face, localX(blockX), localZ(blockZ), groundOffset);
		}

		BlockState stateAt(int blockX, int blockY, int blockZ, int groundOffset, PlanetBiome biome, boolean steep, MoonGround.@Nullable Column moonColumn, Vector3i scratch) {
			int ly = localY(blockY);

			if (ly < 0 || !transform.ownsPlotCell(blockX, blockY, blockZ)) {
				return AIR;
			}

			Material material = terrain.materialAt(localX(blockX), ly, localZ(blockZ), groundOffset);

			switch (material) {
				case AIR:
					return AIR;
				case CORE:
					return Blocks.BEDROCK.defaultBlockState();
				case WATER:
					return Blocks.WATER.defaultBlockState();
				default:
					break;
			}

			int depth = body.halfWidth() + groundOffset - 1 - ly;
			boolean underWater = terrain.hasSeas() && groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET;
			Vector3i b = transform.plotCellToBody(blockX, blockY, blockZ, scratch);

			if (moon != null) {
				return moonState(b, depth, ly, moonColumn);
			}

			if (material == Material.ROCK && depth > PlanetUnderground.PLAIN_BELOW) {
				return plainRock(blockY, b);
			}

			if (underground.isCave(b.x, b.y, b.z, depth, ly, underWater)) {
				return underground.isLavaLevel(ly) ? Blocks.LAVA.defaultBlockState() : CAVE_AIR;
			}

			return material == Material.ROCK ? rock(b, ly, blockY) : surface(biome.surface(), material, steep, depth, blockY, b);
		}

		/**
		 * A moon's ground: a buried meteorite where there is one, caves, the crust {@link MoonGround}
		 * says, and below it deepslate with the usual ores.
		 */
		private BlockState moonState(Vector3i b, int depth, int ly, MoonGround.@Nullable Column column) {
			if (column != null && column.meteorite() != null) {
				CraterField.Crater crater = column.meteorite();
				Meteorite.Material found = Meteorite.at(b.x + 0.5 - column.mx(), b.y + 0.5 - column.my(), b.z + 0.5 - column.mz(), crater.meteorite(), moon.meteoriteSeed(crater),
						b.x, b.y, b.z);

				if (found != null) {
					return meteorite(found);
				}
			}

			if (depth > PlanetUnderground.PLAIN_BELOW) {
				return Blocks.DEEPSLATE.defaultBlockState();
			}

			if (underground.isCave(b.x, b.y, b.z, depth, ly, false)) {
				return underground.isLavaLevel(ly) ? Blocks.LAVA.defaultBlockState() : CAVE_AIR;
			}

			MoonGround.Block crust = column == null ? null : moon.blockAt(column, b.x, b.y, b.z, depth);

			if (crust != null) {
				return moonBlock(crust);
			}

			PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, underground.depthShare(ly));
			return ore != null ? ore(ore, true) : Blocks.DEEPSLATE.defaultBlockState();
		}

		/**
		 * The game's deepslate starts at y 0 and blends in over the 8 blocks above; every face of every
		 * planet has its ground at the same height, so the same rule gives planets layers.
		 */
		private boolean deep(int blockY, Vector3i b) {
			return blockY < 0 || blockY < 8 && PlanetUnderground.unit(PlanetUnderground.hash(body.seed(), b.x, b.y, b.z)) * 8 < 8 - blockY;
		}

		/** Rock too deep for caves, ores or patches (see {@link PlanetUnderground#PLAIN_BELOW}). */
		private BlockState plainRock(int blockY, Vector3i b) {
			return deep(blockY, b) ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
		}

		private BlockState rock(Vector3i b, int ly, int blockY) {
			boolean deep = deep(blockY, b);
			double share = underground.depthShare(ly);
			PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, share);

			if (ore != null) {
				return ore(ore, deep);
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

			return deep ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
		}

		private BlockState surface(PlanetBiome.Surface surface, Material material, boolean steep, int depth, int blockY, Vector3i b) {
			// Cliffs and crags are bare: no soil or snow holds on them.
			if (steep && material != Material.SHORE) {
				return switch (surface) {
					case SAND -> Blocks.SANDSTONE.defaultBlockState();
					case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
					default -> bareRock(b);
				};
			}

			return switch (material) {
				case TOP -> switch (surface) {
					case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState();
					case PODZOL -> Blocks.PODZOL.defaultBlockState();
					case SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
					case SAND -> Blocks.SAND.defaultBlockState();
					case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
					case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
					// Bare rock, strewn with gravel.
					case STONE -> PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 1, b.x, b.y, b.z)) < 0.25
							? Blocks.GRAVEL.defaultBlockState() : Blocks.STONE.defaultBlockState();
					case ROCK -> bareRock(b);
				};
				case FILLER -> switch (surface) {
					case GRASS, PODZOL, SNOW -> Blocks.DIRT.defaultBlockState();
					case SAND -> depth <= 2 ? Blocks.SAND.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
					case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
					case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
					case STONE, ROCK -> Blocks.STONE.defaultBlockState();
				};
				// The waterline and lake beds.
				default -> switch (surface) {
					case GRAVEL, STONE, ROCK -> Blocks.GRAVEL.defaultBlockState();
					case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
					default -> Blocks.SAND.defaultBlockState();
				};
			};
		}

		/** Bare mountain rock: stone, with clumps of andesite and a little calcite. */
		private BlockState bareRock(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 2, b.x >> 1, b.y >> 1, b.z >> 1));
			return roll < 0.08 ? Blocks.CALCITE.defaultBlockState() : roll < 0.22 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
		}
	}

	private static BlockState moonBlock(MoonGround.Block block) {
		return switch (block) {
			case STONE -> Blocks.STONE.defaultBlockState();
			case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE_ORE -> Blocks.REDSTONE_ORE.defaultBlockState();
			case LAPIS_ORE -> Blocks.LAPIS_ORE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
		};
	}

	/** A meteorite's blocks (the same for craters' buried ones and live impacts'). */
	public static BlockState meteorite(Meteorite.Material material) {
		return switch (material) {
			case RAW_IRON_BLOCK -> Blocks.RAW_IRON_BLOCK.defaultBlockState();
			case RAW_COPPER_BLOCK -> Blocks.RAW_COPPER_BLOCK.defaultBlockState();
			case RAW_GOLD_BLOCK -> Blocks.RAW_GOLD_BLOCK.defaultBlockState();
			case IRON_BLOCK -> Blocks.IRON_BLOCK.defaultBlockState();
			case COPPER_BLOCK -> Blocks.COPPER_BLOCK.weathering().unaffected().defaultBlockState();
			case GOLD_BLOCK -> Blocks.GOLD_BLOCK.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case DIAMOND_BLOCK -> Blocks.DIAMOND_BLOCK.defaultBlockState();
		};
	}

	private static BlockState ore(PlanetUnderground.Ore ore, boolean deep) {
		return switch (ore) {
			case COAL -> deep ? Blocks.DEEPSLATE_COAL_ORE.defaultBlockState() : Blocks.COAL_ORE.defaultBlockState();
			case COPPER -> deep ? Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState() : Blocks.COPPER_ORE.defaultBlockState();
			case IRON -> deep ? Blocks.DEEPSLATE_IRON_ORE.defaultBlockState() : Blocks.IRON_ORE.defaultBlockState();
			case LAPIS -> deep ? Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState() : Blocks.LAPIS_ORE.defaultBlockState();
			case GOLD -> deep ? Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState() : Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE -> deep ? Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState() : Blocks.REDSTONE_ORE.defaultBlockState();
			case DIAMOND -> deep ? Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
		};
	}

	@Override
	public CompletableFuture<ChunkAccess> buildTerrain(
			ChunkAccess chunk,
			Blender blender,
			RandomState randomState,
			StructureManager structureManager,
			BiomeManager biomeManager,
			@Nullable WorldGenRegion carverBiomeRegion,
			Set<Holder<Biome>> possibleBiomes) {
		ChunkPos chunkPos = chunk.getPos();
		int x0 = chunkPos.getMinBlockX(), z0 = chunkPos.getMinBlockZ();
		// A plot is a whole number of chunks, so one lookup covers the entire chunk.
		Column column = Column.at(universe(randomState), x0, z0);

		if (column == null) {
			OrbitingPlot plot = universe(randomState).plotAt(x0, z0);

			if (plot != null && plot.kind() == OrbitingPlot.Kind.ASTEROIDS) {
				fillAsteroids(chunk, plot, x0, z0);
			}

			return CompletableFuture.completedFuture(chunk);
		}

		int r = column.body.halfWidth(), flare = r + column.terrain.maxRise();
		int lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Past the face's square, columns have ground only where a hill reaches over the edge; skip
		// chunks farther out than any can.
		if (lx0 >= flare || lx0 + 16 <= -flare || lz0 >= flare || lz0 + 16 <= -flare) {
			return CompletableFuture.completedFuture(chunk);
		}

		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		Vector3i scratch = new Vector3i();
		org.joml.Vector3d point = new org.joml.Vector3d();
		int originY = column.transform.originY();
		// The ground of every column of the chunk and of the ring round it, which says how steep each is.
		int[] grounds = new int[RING * RING];

		for (int i = 0; i < RING; i++) {
			for (int j = 0; j < RING; j++) {
				grounds[i * RING + j] = column.groundOffset(x0 + i - 1, z0 + j - 1);
			}
		}

		boolean[] plain = fillPlainSections(chunk, column, x0, z0, grounds);

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz;
				int ground = grounds[(dx + 1) * RING + dz + 1];

				if (ground == PlanetTerrain.NO_GROUND) {
					continue;
				}

				PlanetBiome biome = column.surfaceBiome(x, z, ground);
				boolean steep = steep(grounds, dx + 1, dz + 1);
				MoonGround.Column moonColumn = column.moonColumn(x, z, ground, point);
				// Highest cell that can hold anything: the ground surface or the water surface.
				int topY = originY + r + (column.terrain.hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground) - 1;
				// The column's cells below the lowest it can hold are a neighboring face's.
				int fromY = originY + Math.max(0, PlanetTerrain.lowestHeld(column.localX(x), column.localZ(z)) - 1);

				for (int y = fromY; y <= topY; y++) {
					int section = chunk.getSectionIndex(y);

					if (plain[section]) {
						y = chunk.getSectionYFromSectionIndex(section) * 16 + 15;
						continue;
					}

					BlockState state = column.stateAt(x, y, z, ground, biome, steep, moonColumn, scratch);

					// The chunk starts as plain air; caves are written as the game's own cave air.
					if (state != AIR) {
						chunk.setBlockState(pos.set(x, y, z), state);
					}
				}
			}
		}

		return CompletableFuture.completedFuture(chunk);
	}

	/** A chunk's columns and the ring round them, along each side. */
	private static final int RING = 18;
	/** Dry ground rising or falling at least this much across the two columns either side is a crag: bare rock. */
	private static final int STEEP_RISE = 3;

	/** Whether column (i, j) of a chunk's ring of ground heights is a crag (see {@link #STEEP_RISE}). */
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

		return Math.abs(east - west) >= STEEP_RISE || Math.abs(south - north) >= STEEP_RISE;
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
							chunk.setBlockState(pos, asteroid(material));
						}
					}
				}
			}
		}
	}

	private static BlockState asteroid(AsteroidField.Material material) {
		return switch (material) {
			case STONE -> Blocks.STONE.defaultBlockState();
			case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case DEEPSLATE -> Blocks.DEEPSLATE.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case AMETHYST -> Blocks.AMETHYST_BLOCK.defaultBlockState();
			case BUDDING_AMETHYST -> Blocks.BUDDING_AMETHYST.defaultBlockState();
			case HOLLOW -> AIR;
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE_ORE -> Blocks.REDSTONE_ORE.defaultBlockState();
			case LAPIS_ORE -> Blocks.LAPIS_ORE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
			case DEEPSLATE_COAL_ORE -> Blocks.DEEPSLATE_COAL_ORE.defaultBlockState();
			case DEEPSLATE_IRON_ORE -> Blocks.DEEPSLATE_IRON_ORE.defaultBlockState();
			case DEEPSLATE_COPPER_ORE -> Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState();
			case DEEPSLATE_GOLD_ORE -> Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState();
			case DEEPSLATE_REDSTONE_ORE -> Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState();
			case DEEPSLATE_LAPIS_ORE -> Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState();
			case DEEPSLATE_DIAMOND_ORE -> Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState();
		};
	}

	/** How the game stores block states, for sub-chunks this generator makes in one go. */
	private static final Strategy<BlockState> BLOCK_STATES = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);

	/**
	 * Fills every sub-chunk (16 blocks tall) of this chunk that is wholly plain deep rock (see
	 * {@link PlanetUnderground#PLAIN_BELOW}) with that one block, stored as a single value rather than
	 * 4096 blocks: on a big planet in a big world most of every chunk column is like this, and stored
	 * block by block it would not fit in memory. Returns which sub-chunks it filled.
	 */
	private static boolean[] fillPlainSections(ChunkAccess chunk, Column column, int x0, int z0, int[] grounds) {
		LevelChunkSection[] sections = chunk.getSections();
		boolean[] filled = new boolean[sections.length];
		int r = column.body.halfWidth(), lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Only chunks wholly inside the face's square, where every column has ground.
		if (lx0 < -r || lx0 + 16 > r || lz0 < -r || lz0 + 16 > r) {
			return filled;
		}

		int lowestGround = Integer.MAX_VALUE;

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				lowestGround = Math.min(lowestGround, grounds[(dx + 1) * RING + dz + 1]);
			}
		}

		// Deepest plain cell everywhere in the chunk; widest the chunk reaches from the face's middle.
		int plainTop = r + lowestGround - 2 - PlanetUnderground.PLAIN_BELOW;
		int reach = Math.max(Math.max(Math.abs(lx0), Math.abs(lx0 + 15)), Math.max(Math.abs(lz0), Math.abs(lz0 + 15))) + 1;
		int originY = column.transform.originY();

		for (int i = 0; i < sections.length; i++) {
			int y0 = chunk.getSectionYFromSectionIndex(i) * 16, ly0 = y0 - originY;
			// Above the core, inside the face's share of the planet (which narrows toward the center), deep
			// enough to be plain, and all deepslate or all stone.
			boolean plainRock = ly0 >= column.body.coreHalfWidth() && ly0 > reach && ly0 + 15 <= plainTop && (y0 + 15 < 0 || y0 >= 8);

			if (plainRock) {
				BlockState rock = y0 < 0 || column.moon != null ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
				sections[i] = new LevelChunkSection(new PalettedContainer<>(rock, BLOCK_STATES), sections[i].getBiomes());
				filled[i] = true;
			}
		}

		return filled;
	}

	@Override
	public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor heightAccessor, RandomState randomState) {
		Column column = Column.at(universe(randomState), x, z);

		if (column == null) {
			return heightAccessor.getMinY();
		}

		int ground = column.groundOffset(x, z);

		if (ground == PlanetTerrain.NO_GROUND) {
			return heightAccessor.getMinY();
		}

		boolean countsWater = column.terrain.hasSeas() && type != Heightmap.Types.OCEAN_FLOOR && type != Heightmap.Types.OCEAN_FLOOR_WG;
		int offset = countsWater ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground;

		// Beside a valley or lake that runs over an edge, a column may hold none of it: its top is a
		// neighboring face's cell.
		if (column.body.halfWidth() + offset - 1 < PlanetTerrain.lowestHeld(column.localX(x), column.localZ(z))) {
			return heightAccessor.getMinY();
		}

		return column.transform.originY() + column.body.halfWidth() + offset;
	}

	@Override
	public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor heightAccessor, RandomState randomState) {
		BlockState[] states = new BlockState[heightAccessor.getHeight()];
		Column column = Column.at(universe(randomState), x, z);
		int ground = column == null ? PlanetTerrain.NO_GROUND : column.groundOffset(x, z);
		PlanetBiome biome = ground == PlanetTerrain.NO_GROUND ? null : column.surfaceBiome(x, z, ground);
		MoonGround.Column moonColumn = biome == null ? null : column.moonColumn(x, z, ground, new org.joml.Vector3d());
		Vector3i scratch = new Vector3i();

		for (int i = 0; i < states.length; i++) {
			states[i] = biome == null ? AIR : column.stateAt(x, heightAccessor.getMinY() + i, z, ground, biome, false, moonColumn, scratch);
		}

		return new NoiseColumn(heightAccessor.getMinY(), states);
	}

	/**
	 * Where the game looks for the world spawn: the middle of the home planet's top face. Vanilla then
	 * searches the chunks around this one for a safe grass block to stand on.
	 */
	@Override
	public ChunkPos getOrigin(RandomState randomState) {
		return new ChunkPos(PlotLayout.originX(0, CubeFace.POS_Y) >> 4, PlotLayout.originZ(0) >> 4);
	}

	@Override
	public int getSpawnHeight(LevelHeightAccessor heightAccessor) {
		// Only a fallback for when vanilla's search finds no safe block; above any possible hill.
		return PlotLayout.SURFACE_Y + 32;
	}

	/**
	 * Called once when the level starts, with the world seed: the moment this generator learns which
	 * universe it is building. Also declares that there are no vanilla structures yet (they need
	 * fitting to a face).
	 */
	@Override
	public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structureSets, RandomState randomState, long levelSeed) {
		this.universe = Universe.forSeed(levelSeed, scale);
		Universe.setCurrent(this.universe);
		((PlanetBiomeSource) biomeSource).setUniverse(this.universe);
		return ChunkGeneratorStructureState.createForFlat(randomState, levelSeed, getOrigin(randomState), biomeSource, Stream.empty());
	}

	/** Animals that come with new land (as the game's own generator does): whatever each biome lists. */
	@Override
	public void spawnOriginalMobs(WorldGenRegion region) {
		ChunkPos center = region.getCenter();
		BlockPos source = center.getWorldPosition().atY(region.getMaxY());
		WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
		random.setDecorationSeed(region.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
		NaturalSpawner.spawnMobsForChunkGeneration(region, source, center, random);
	}

	/**
	 * Whether biome decoration should leave out this feature: the game's ores (and the other blobs
	 * placed with them), which are spread over fixed world heights; planets have their own.
	 */
	public boolean skipsFeature(PlacedFeature feature) {
		Set<PlacedFeature> skipped = skippedFeatures;

		if (skipped == null) {
			skipped = Collections.newSetFromMap(new IdentityHashMap<>());
			int step = GenerationStep.Decoration.UNDERGROUND_ORES.ordinal();

			for (Holder<Biome> biome : biomeSource.possibleBiomes()) {
				List<HolderSet<PlacedFeature>> steps = biome.value().getGenerationSettings().features();

				if (step < steps.size()) {
					for (Holder<PlacedFeature> placed : steps.get(step)) {
						skipped.add(placed.value());
					}
				}
			}

			skippedFeatures = skipped;
		}

		return skipped.contains(feature);
	}

	@Override
	public void addDebugScreenInfo(List<String> result, RandomState randomState, BlockPos feetPos, SamplerContext samplerContext) {
		Column column = Column.at(universe(randomState), feetPos.getX(), feetPos.getZ());

		if (column == null) {
			OrbitingPlot plot = universe(randomState).plotAt(feetPos.getX(), feetPos.getZ());

			if (plot != null) {
				FaceTransform middle = plot.transform();
				double x = feetPos.getX() - middle.originX(), y = feetPos.getY() - middle.originY(), z = feetPos.getZ() - middle.originZ();
				result.add(String.format(java.util.Locale.ROOT, "OuterCraft: %s (weightless), at %.0f %.0f %.0f, %.0f from its middle", plot.name(), x, y, z,
						Math.sqrt(x * x + y * y + z * z)));
				return;
			}

			BodySpec orbited = universe(randomState).spaceBodyAt(feetPos.getX(), feetPos.getZ());

			if (orbited == null) {
				result.add("OuterCraft: empty space");
			} else {
				FaceTransform space = orbited.spaceTransform();
				double x = feetPos.getX() - space.originX(), y = feetPos.getY() - space.originY(), z = feetPos.getZ() - space.originZ();
				result.add(String.format(java.util.Locale.ROOT, "OuterCraft: space around %s, at %.0f %.0f %.0f, %.0f from center", orbited.name(), x, y, z, Math.sqrt(x * x + y * y + z * z)));
			}

			return;
		}

		result.add("OuterCraft: " + column.body.name() + " face " + column.face
				+ " local " + column.localX(feetPos.getX()) + " " + column.localY(feetPos.getY()) + " " + column.localZ(feetPos.getZ()));
	}

	@Override
	public int getSeaLevel() {
		// Vanilla convention: the highest water block sits one below "sea level".
		return PlotLayout.SURFACE_Y + PlanetTerrain.SEA_LEVEL_OFFSET;
	}

	@Override
	public int getMinY() {
		return WorldScale.band(scale).minY();
	}

	@Override
	public int getGenDepth() {
		return WorldScale.band(scale).height();
	}
}
