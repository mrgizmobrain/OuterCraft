package dev.outercraft.worldgen;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.StructureSet;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain.Material;

/**
 * Generates the whole universe dimension.
 *
 * <p>Most of the dimension is empty. Where a chunk falls inside a planet face's plot, this fills in
 * that face's share of the planet: the blocks the face owns (its pyramid of the cube) and nothing
 * else. Each face is generated as an ordinary "Y is up" landscape, which is why everything vanilla
 * keeps working on it.
 *
 * <p>All the actual shape decisions live in {@link PlanetTerrain}; this class only translates between
 * Minecraft chunks and that maths.
 */
public final class UniverseChunkGenerator extends ChunkGenerator {
	public static final MapCodec<UniverseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
			i -> i.group(Biome.CODEC.fieldOf("biome").forGetter(g -> g.biome)).apply(i, i.stable(UniverseChunkGenerator::new)));

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	private final Holder<Biome> biome;
	/** Set when the level starts up (see {@link #createState}); the bodies this generator builds. */
	private volatile @Nullable Universe universe;

	public UniverseChunkGenerator(Holder<Biome> biome) {
		super(new FixedBiomeSource(biome));
		this.biome = biome;
	}

	@SuppressWarnings("deprecation")
	private Universe universe(RandomState randomState) {
		Universe u = universe;
		// createState always runs first in a real level. The deprecated seed lookup is only a safety
		// net for callers that use the generator without one (tools, tests).
		return u != null ? u : Universe.forSeed(randomState.seed());
	}

	@Override
	protected MapCodec<? extends ChunkGenerator> codec() {
		return CODEC;
	}

	/** One face of one body as seen from a block column, or {@code null} when the column is empty space. */
	private record Column(BodySpec body, CubeFace face, FaceTransform transform, PlanetTerrain terrain) {
		static @Nullable Column at(Universe universe, int blockX, int blockZ) {
			BodySpec body = universe.bodyAt(blockX, blockZ);

			if (body == null) {
				return null;
			}

			CubeFace face = PlotLayout.faceAt(blockX);
			return new Column(body, face, body.faceTransform(face), PlanetTerrain.of(body));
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

		BlockState stateAt(int blockX, int blockY, int blockZ, int groundOffset) {
			int ly = localY(blockY);

			if (ly < 0 || !transform.ownsPlotCell(blockX, blockY, blockZ)) {
				return AIR;
			}

			return blockFor(terrain.materialAt(localX(blockX), ly, localZ(blockZ), groundOffset));
		}
	}

	private static BlockState blockFor(Material material) {
		return switch (material) {
			case AIR -> AIR;
			case WATER -> Blocks.WATER.defaultBlockState();
			case TOP -> Blocks.GRASS_BLOCK.defaultBlockState();
			case FILLER -> Blocks.DIRT.defaultBlockState();
			case SHORE -> Blocks.SAND.defaultBlockState();
			case ROCK -> Blocks.STONE.defaultBlockState();
			case CORE -> Blocks.BEDROCK.defaultBlockState();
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
			return CompletableFuture.completedFuture(chunk);
		}

		int r = column.body.halfWidth();
		int lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Only columns inside the face's square have any ground; skip chunks wholly outside it.
		if (lx0 >= r || lx0 + 16 <= -r || lz0 >= r || lz0 + 16 <= -r) {
			return CompletableFuture.completedFuture(chunk);
		}

		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int originY = column.transform.originY();

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz;
				int ground = column.groundOffset(x, z);

				if (ground == PlanetTerrain.NO_GROUND) {
					continue;
				}

				// Highest cell that can hold anything: the ground surface or the water surface.
				int topY = originY + r + Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) - 1;

				for (int y = originY; y <= topY; y++) {
					BlockState state = column.stateAt(x, y, z, ground);

					if (!state.isAir()) {
						chunk.setBlockState(pos.set(x, y, z), state);
					}
				}
			}
		}

		return CompletableFuture.completedFuture(chunk);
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

		boolean countsWater = type != Heightmap.Types.OCEAN_FLOOR && type != Heightmap.Types.OCEAN_FLOOR_WG;
		int offset = countsWater ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground;
		return column.transform.originY() + column.body.halfWidth() + offset;
	}

	@Override
	public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor heightAccessor, RandomState randomState) {
		BlockState[] states = new BlockState[heightAccessor.getHeight()];
		Column column = Column.at(universe(randomState), x, z);
		int ground = column == null ? PlanetTerrain.NO_GROUND : column.groundOffset(x, z);

		for (int i = 0; i < states.length; i++) {
			states[i] = ground == PlanetTerrain.NO_GROUND ? AIR : column.stateAt(x, heightAccessor.getMinY() + i, z, ground);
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
	 * universe it is building. Also declares that there are no vanilla structures yet (they arrive
	 * with the full terrain pipeline).
	 */
	@Override
	public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structureSets, RandomState randomState, long levelSeed) {
		this.universe = Universe.forSeed(levelSeed);
		Universe.setCurrent(this.universe);
		return ChunkGeneratorStructureState.createForFlat(randomState, levelSeed, getOrigin(randomState), biomeSource, Stream.empty());
	}

	/** No trees, ores or other features yet: they need the block-ownership guard to stay inside their face. */
	@Override
	public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
	}

	@Override
	public void spawnOriginalMobs(WorldGenRegion region) {
	}

	@Override
	public void addDebugScreenInfo(List<String> result, RandomState randomState, BlockPos feetPos, SamplerContext samplerContext) {
		Column column = Column.at(universe(randomState), feetPos.getX(), feetPos.getZ());

		if (column == null) {
			BodySpec orbited = universe(randomState).spaceBodyAt(feetPos.getX(), feetPos.getZ());

			if (orbited == null) {
				result.add("OuterCraft: empty space");
			} else {
				FaceTransform space = orbited.spaceTransform();
				double x = feetPos.getX() - space.originX(), y = feetPos.getY() - space.originY(), z = feetPos.getZ() - space.originZ();
				result.add(String.format(java.util.Locale.ROOT, "OuterCraft: space around %s, at %.0f %.0f %.0f, %.0f from centre", orbited.name(), x, y, z, Math.sqrt(x * x + y * y + z * z)));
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
		return PlotLayout.MIN_Y;
	}

	@Override
	public int getGenDepth() {
		return PlotLayout.MAX_Y - PlotLayout.MIN_Y;
	}
}
