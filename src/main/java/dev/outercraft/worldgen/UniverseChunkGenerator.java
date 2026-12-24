package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.LongAdder;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.AquaticFeatures;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.AmethystClusterBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.RootSystemFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.EndPortalCore;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SharedCells;
import dev.outercraft.universe.SystemGenerator;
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
	 * chosen do not have and read as 1, and its orbit size ({@link WorldScale#ORBITS_DEFAULT}), 1 for worlds made
	 * before it could be chosen; and the rules its solar system was made by ({@link SystemGenerator#RULES_CURRENT}), the
	 * original ones for worlds made before rules were saved, so they keep the planets they have; and the layout it was
	 * made with ({@link #LAYOUT_CURRENT}), 0 for worlds made before the whole galaxy was the whole world. Worlds made before
	 * biomes also saved a "biome" field; it is ignored.
	 */
	public static final MapCodec<UniverseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
			i -> i.group(RegistryOps.retrieveGetter(Registries.BIOME),
					Codec.doubleRange(WorldScale.MIN, WorldScale.MAX).optionalFieldOf("scale", 1.0).forGetter(UniverseChunkGenerator::scale),
					Codec.doubleRange(WorldScale.ORBITS_MIN, WorldScale.ORBITS_MAX).optionalFieldOf("orbits", WorldScale.ORBITS_DEFAULT).forGetter(UniverseChunkGenerator::orbits),
					Codec.INT.optionalFieldOf("rules", SystemGenerator.RULES_ORIGINAL).forGetter(UniverseChunkGenerator::rules),
					Codec.INT.optionalFieldOf("layout", 0).forGetter(UniverseChunkGenerator::layout),
					Codec.INT.optionalFieldOf("galaxy", 0).forGetter(UniverseChunkGenerator::galaxy))
					.apply(i, i.stable(UniverseChunkGenerator::new)));

	/** The layout of worlds made before Phase 7c.4: four quarters round (0, 0), between the stars in one of them. */
	public static final int LAYOUT_QUARTERS = 0;
	/** Since Phase 7c.4 (2026-12-15): the whole galaxy is the whole world, the blocks in its corners ({@link dev.outercraft.universe.PlotLayout}). */
	public static final int LAYOUT_GALAXY = 1;
	/** The layout new worlds are made with. */
	public static final int LAYOUT_CURRENT = LAYOUT_GALAXY;

	private static final BlockState AIR = Blocks.AIR.defaultBlockState();
	private static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();
	private static final BlockState[] BADLANDS_BANDS = {
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()};

	/** A hothouse's cliffs: bands of red rock. */
	private static final BlockState[] RED_BANDS = {
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(),
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(), Blocks.GRANITE.defaultBlockState()};
	/** A cold desert's cliffs: dark basalt and tuff between bands of rusty red stone. */
	private static final BlockState[] RUST_BANDS = {
			Blocks.BASALT.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.TUFF.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(),
			Blocks.SMOOTH_BASALT.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState()};
	/** On an ocean world's deep sea floor, the share of its top two blocks that are nodules of ore. */
	private static final double NODULES = 0.03;
	/** A gas giant's belts, in bands a few blocks thick: cream, tan, brown and orange, as a real giant's. */
	private static final BlockState[] BELT_BANDS = {
			Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(), Blocks.SMOOTH_SANDSTONE.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.LIGHT_GRAY).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()};
	/** The few flowers of frozen worlds' caverns. */
	private static final BlockState[] CAVERN_FLOWERS = {
			Blocks.BLUE_ORCHID.defaultBlockState(), Blocks.ALLIUM.defaultBlockState(), Blocks.LILY_OF_THE_VALLEY.defaultBlockState()};

	/** Set when the level starts up (see {@link #createState}); the bodies this generator builds. */
	private volatile @Nullable Universe universe;
	/** The game's own ore features, which planets replace with their own (see {@link PlanetUnderground}). */
	private volatile @Nullable Set<PlacedFeature> skippedFeatures;

	/** The world's size: every size and distance in its solar system is this many times the original. */
	private final double scale;

	/** How far apart its bodies are, as a share of the usual ({@link WorldScale#ORBITS_DEFAULT}). */
	private final double orbits;

	/** The rules its solar system is made by, saved with the world (see {@link SystemGenerator#RULES_CURRENT}). */
	private final int rules;

	/** The layout it was made with, saved with the world (see {@link #LAYOUT_CURRENT}). */
	private final int layout;

	/** Which galaxy of the world it makes (Phase 7f): 0 for home's, the world's own overworld; another's in a dimension of its own. */
	private final int galaxy;

	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale) {
		this(biomes, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** A new world's: made by the rules of now ({@link SystemGenerator#RULES_CURRENT}). */
	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale, double orbits) {
		this(biomes, scale, orbits, SystemGenerator.RULES_CURRENT);
	}

	/** A new world's, by these rules, laid out as now ({@link #LAYOUT_CURRENT}). */
	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale, double orbits, int rules) {
		this(biomes, scale, orbits, rules, LAYOUT_CURRENT);
	}

	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale, double orbits, int rules, int layout) {
		this(biomes, scale, orbits, rules, layout, 0);
	}

	/** Galaxy {@code galaxy}'s (Phase 7f): laid out as now, in a dimension of its own. */
	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale, double orbits, int rules, int layout, int galaxy) {
		super(new PlanetBiomeSource(biomes));
		this.scale = scale;
		this.orbits = orbits;
		this.rules = rules;
		this.layout = layout;
		this.galaxy = galaxy;
	}

	/** Which galaxy of the world it makes: 0 for home's. */
	public int galaxy() {
		return galaxy;
	}

	/** The layout it was made with (see {@link #LAYOUT_CURRENT}). */
	public int layout() {
		return layout;
	}

	/** The rules its solar system is made by (see {@link SystemGenerator#RULES_CURRENT}). */
	public int rules() {
		return rules;
	}

	public double orbits() {
		return orbits;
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
		return u != null ? u : Universe.forSeed(randomState.seed(), scale, orbits, rules);
	}

	@Override
	protected MapCodec<? extends ChunkGenerator> codec() {
		return CODEC;
	}

	/**
	 * One face of one body as seen from a block column, or {@code null} when the column is empty space.
	 *
	 * @param moon the cratered crust of a moon or a scorched world, else null
	 * @param look how the world looks: its ground's blocks (Phase 8e)
	 * @param frostGround what a frozen world's ground is of, where not snow, else null
	 */
	private record Column(BodySpec body, CubeFace face, FaceTransform transform, PlanetTerrain terrain, PlanetClimate climate, PlanetUnderground underground,
			@Nullable MoonGround moon, @Nullable PlanetTraits world, @Nullable FrozenCaverns caverns, @Nullable GiantClouds clouds, @Nullable SulfurCaves sulfur,
			int ux, int uy, int uz, WorldLook look, @Nullable FrostGround frostGround) {
		static @Nullable Column at(Universe universe, int blockX, int blockZ) {
			BodySpec body = universe.bodyAt(blockX, blockZ);

			// (A star's ground is its own: StarGround.)
			if (body == null || body.isStar()) {
				return null;
			}

			CubeFace face = body.geometry().faceAt(blockX);
			PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? PlanetTraits.of(universe, body) : null;
			return new Column(body, face, body.faceTransform(face), PlanetTerrain.of(body), PlanetClimate.of(universe, body), PlanetUnderground.of(body),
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

		/** @param runs the column's ground in 3D ({@link PlanetTerrain#column}), else null for one height per column */
		BlockState stateAt(int blockX, int blockY, int blockZ, int groundOffset, int @Nullable [] runs, PlanetBiome biome, boolean steep, Surface surface, Vector3i scratch) {
			int ly = localY(blockY);

			if (ly < 0 || !transform.holdsPlotCell(blockX, blockY, blockZ)) {
				return AIR;
			}

			Material material = terrain.materialAt(runs, localX(blockX), ly, localZ(blockZ), groundOffset);

			switch (material) {
				case AIR:
					// A volcano's lake of lava, in its crater.
					return surface.lavaTop() != PlanetTerrain.NO_GROUND && ly <= body.halfWidth() + surface.lavaTop() - 1 ? Blocks.LAVA.defaultBlockState() : AIR;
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
				return moonState(b, depth, ly, blockX, blockY, blockZ, underWater, surface);
			}

			VolcanoField volcanoes = terrain.volcanoes();

			// A hothouse's volcanoes: the chamber of magma under the biggest, and their rock.
			if (volcanoes != null) {
				VolcanoField.Block chamber = volcanoes.chamberAt(b.x, b.y, b.z);

				if (chamber != null) {
					return volcanoBlock(chamber);
				}
			}

			// A gas giant: a deck of cloud over a deep sky with islands in it, a lava sea, a small rocky core.
			if (clouds != null && ly >= clouds.rockTop()) {
				return giant(b, ly);
			}

			// The outer layer of a gas giant's rocky core, rich in metal, however deep it is.
			if (clouds != null && clouds.inRichCore(ly)) {
				return richCore(b, ly, blockY);
			}

			if (material == Material.ROCK && depth > PlanetUnderground.PLAIN_BELOW) {
				// The deep caverns: plain air (left unwritten, so a sub-chunk wholly inside one costs nothing).
				if (underground.isCavern(b.x, b.y, b.z, depth)) {
					return AIR;
				}

				return plainRock(blockY, b);
			}

			BlockState cavern = material == Material.ROCK ? cavernAt(b, ly, depth, blockX, blockZ, underWater, surface) : null;

			if (cavern != null) {
				return cavern;
			}

			if (surface.cavesAllowed() && underground.isCave(b.x, b.y, b.z, depth, ly, underWater)) {
				return caveFill(underground.fill(ly));
			}

			if (surface.volcano() != null) {
				VolcanoField.Block rock = volcanoes.blockAt(surface.volcano(), b.x, b.y, b.z, depth);

				if (rock != null) {
					return volcanoBlock(rock);
				}
			}

			// A hothouse's sulfur caves: their rock banded with sulfur and cinnabar, between the ores.
			if (sulfur != null && material == Material.ROCK && sulfur.contains(b.x + 0.5, b.y + 0.5, b.z + 0.5, depth)) {
				return sulfurRock(b, ly, blockY);
			}

			BlockState formed = surface.ground() == PlanetTerrain.Ground.PLAIN || material == Material.SHORE ? null : formed(surface.ground(), steep, depth, b);

			if (formed != null) {
				return look.swap(formed);
			}

			return material == Material.ROCK ? rock(b, ly, blockY) : look.swap(surface(biome.surface(), material, steep, depth, blockY, b, groundOffset, surface.ground()));
		}

		/** How deep under their tops basalt columns, cracks' ice, atolls' sand and towers' rock go. */
		private static final int COLUMNS_DEEP = 28, CRACKS_DEEP = 6, ATOLLS_DEEP = 5, TOWERS_DEEP = 60;

		/** What the newer landforms ({@link Landforms}) are made of; null where the ground is as elsewhere (a tower's green top, or deep under them). */
		private @Nullable BlockState formed(PlanetTerrain.Ground ground, boolean steep, int depth, Vector3i b) {
			return switch (ground) {
				case BASALT -> depth < COLUMNS_DEEP ? Blocks.BASALT.defaultBlockState() : null;
				case BLUE_ICE -> depth < CRACKS_DEEP ? PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 8, b.x >> 1, b.y >> 1, b.z >> 1)) < 0.7
						? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState() : null;
				case SAND -> depth < ATOLLS_DEEP ? depth < 3 ? Blocks.SAND.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState() : null;
				case LIMESTONE -> (steep || depth > 3) && depth < TOWERS_DEEP ? limestone(b) : null;
				default -> null;
			};
		}

		/** The rock of towers standing over wet land: gray and white, moss in its cracks. */
		private BlockState limestone(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 9, b.x >> 1, b.y, b.z >> 1));
			return roll < 0.42 ? Blocks.STONE.defaultBlockState() : roll < 0.66 ? Blocks.CALCITE.defaultBlockState() : roll < 0.8 ? Blocks.TUFF.defaultBlockState()
					: roll < 0.95 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState();
		}

		/** Rock in a hothouse's sulfur caves: any ore, else a band of sulfur or cinnabar, else the usual rock. */
		private BlockState sulfurRock(Vector3i b, int ly, int blockY) {
			PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, underground.depthShare(ly));

			if (ore != null) {
				return ore(ore, deep(blockY, b));
			}

			SulfurCaves.Band band = sulfur.band(b.x, b.y, b.z);

			if (band == null) {
				return rock(b, ly, blockY);
			}

			return band == SulfurCaves.Band.SULFUR ? Blocks.SULFUR.defaultBlockState() : Blocks.CINNABAR.defaultBlockState();
		}

		/** A gas giant's cell above its rocky core (see {@link GiantClouds}). */
		private BlockState giant(Vector3i b, int ly) {
			return switch (clouds.at(b.x + 0.5, b.y + 0.5, b.z + 0.5, ly)) {
				case SKY -> AIR;
				case CLOUD -> Blocks.POWDER_SNOW.defaultBlockState();
				case LAVA -> Blocks.LAVA.defaultBlockState();
				case ISLAND -> island(clouds.bandAt(ly, b.x, b.y, b.z), b, ly);
			};
		}

		/**
		 * The rich outer layer of a gas giant's rocky core: caves full of lava, and in the rock round them
		 * veins of raw iron and gold, and plenty of deep ore, in plain rock.
		 */
		private BlockState richCore(Vector3i b, int ly, int blockY) {
			if (underground.isCave(b.x, b.y, b.z, CORE_CAVE_DEPTH, ly, false)) {
				return Blocks.LAVA.defaultBlockState();
			}

			GiantClouds.Metal metal = clouds.metalAt(b.x, b.y, b.z);

			if (metal != null) {
				return metal == GiantClouds.Metal.RAW_GOLD ? Blocks.RAW_GOLD_BLOCK.defaultBlockState() : Blocks.RAW_IRON_BLOCK.defaultBlockState();
			}

			PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, GiantClouds.CORE_SHARE);
			return ore != null ? ore(ore, true) : plainRock(blockY, b);
		}

		/** An island's block, by its band: white ice, the belts' colors in bands, blue ice, or dark rock with embers; or the ore it holds. */
		private BlockState island(GiantClouds.Band band, Vector3i b, int ly) {
			GiantClouds.IslandOre ore = clouds.islandOre(band, b.x, b.y, b.z);

			if (ore != null) {
				return switch (ore) {
					case COPPER -> Blocks.COPPER_ORE.defaultBlockState();
					case GOLD -> Blocks.GOLD_ORE.defaultBlockState();
					case REDSTONE -> Blocks.REDSTONE_ORE.defaultBlockState();
					case LAPIS -> Blocks.LAPIS_ORE.defaultBlockState();
					case DIAMOND -> Blocks.DIAMOND_ORE.defaultBlockState();
					case GILDED_BLACKSTONE -> Blocks.GILDED_BLACKSTONE.defaultBlockState();
					case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
				};
			}

			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() ^ 0x15_1A_4DL, b.x, b.y, b.z));
			return switch (band) {
				case AMMONIA -> roll < 0.8 ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
				case BELTS -> BELT_BANDS[Math.floorMod(Math.floorDiv(ly, 3) * 7 + (int) (PlanetUnderground.unit(PlanetUnderground.hash(body.seed(), 0, Math.floorDiv(ly, 3), 0)) * 5),
						BELT_BANDS.length)];
				case WATER_ICE -> roll < 0.6 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.BLUE_ICE.defaultBlockState();
				case DEEP -> roll < 0.5 ? Blocks.BASALT.defaultBlockState() : roll < 0.85 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
			};
		}

		/**
		 * A cratered body's ground: a buried meteorite where there is one, caves, the crust
		 * {@link MoonGround} says, and below it a moon's deepslate with the usual ores, or a scorched
		 * world's rock as any planet's.
		 */
		private BlockState moonState(Vector3i b, int depth, int ly, int blockX, int blockY, int blockZ, boolean underWater, Surface surface) {
			MoonGround.Column column = surface.moon();
			VolcanoField volcanoes = terrain.volcanoes();

			// A volcanic moon's chambers of magma, under its biggest volcanoes.
			if (volcanoes != null) {
				VolcanoField.Block chamber = volcanoes.chamberAt(b.x, b.y, b.z);

				if (chamber != null) {
					return volcanoBlock(chamber);
				}
			}

			if (column != null && column.meteorite() != null) {
				CraterField.Crater crater = column.meteorite();
				Meteorite.Material found = Meteorite.at(b.x + 0.5 - column.mx(), b.y + 0.5 - column.my(), b.z + 0.5 - column.mz(), crater.meteorite(), moon.meteoriteSeed(crater),
						b.x, b.y, b.z, true);

				if (found != null) {
					return meteorite(found);
				}
			}

			if (depth > PlanetUnderground.PLAIN_BELOW) {
				return moon.scorched() ? plainRock(blockY, b) : Blocks.DEEPSLATE.defaultBlockState();
			}

			// A hollow scorched world's caverns. (Until 2026-12-24 such a world had none, for all that is told of it; saved worlds' stay so.)
			BlockState cavern = moon.varied() ? cavernAt(b, ly, depth, blockX, blockZ, underWater, surface) : null;

			if (cavern != null) {
				return cavern;
			}

			// An icy moon: its crust of ice, and under it the hidden ocean, its floor, and the rock below.
			IcyMoon.Column ice = column == null ? null : column.icy();

			if (ice != null && depth >= ice.thickness()) {
				return hiddenOcean(moon.icyMoon(), b, localX(blockX), ly, localZ(blockZ), depth, underWater);
			}

			if (ice == null && surface.cavesAllowed() && underground.isCave(b.x, b.y, b.z, depth, ly, underWater)) {
				return caveFill(underground.fill(ly));
			}

			if (surface.volcano() != null) {
				VolcanoField.Block rock = volcanoes.blockAt(surface.volcano(), b.x, b.y, b.z, depth);

				if (rock != null) {
					return volcanoBlock(rock);
				}
			}

			// A scorched world's landforms' own ground, but where a crater has been struck in it since.
			if (moon.varied() && surface.ground() != PlanetTerrain.Ground.PLAIN && (column == null || column.spot().zone() == CraterField.Zone.PLAIN)) {
				BlockState formed = surface.ground() == PlanetTerrain.Ground.SALT ? depth == 0 ? Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE).defaultBlockState()
						: depth < 4 ? Blocks.CALCITE.defaultBlockState() : null : formed(surface.ground(), false, depth, b);

				if (formed != null) {
					return look.swap(formed);
				}
			}

			MoonGround.Block crust = column == null ? null : moon.blockAt(column, b.x, b.y, b.z, depth);

			if (crust != null) {
				// (Of its look's blocks: a moon's by the newer rules, whose look is else the usual one, and a scorched world's by them.)
				return moon.scorched() && !moon.varied() ? moonBlock(crust) : look.swap(moonBlock(crust));
			}

			if (moon.scorched()) {
				return rock(b, ly, blockY);
			}

			PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, underground.depthShare(ly));
			return ore != null ? ore(ore, true) : Blocks.DEEPSLATE.defaultBlockState();
		}

		/** Caves come no nearer an icy moon's ocean floor than this many blocks under its highest. */
		private static final int UNDER_OCEAN = 8;

		/**
		 * Under an icy moon's crust (see {@link IcyMoon}): the ocean, bubbles rising from vents, the floor
		 * with its nodules, vents and outcrops, and the moon's deepslate under it, with caves only well below it.
		 */
		private BlockState hiddenOcean(IcyMoon icy, Vector3i b, int lx, int ly, int lz, int depth, boolean underWater) {
			long seed = body.seed() ^ 0x1C0_CEA4L;
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed, b.x, b.y, b.z));

			return switch (icy.under(face, lx, ly, lz, b.x, b.y, b.z)) {
				case WATER -> Blocks.WATER.defaultBlockState();
				case BUBBLES -> Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false);
				case FLOOR -> seaBed(b, seed);
				case UNDER_FLOOR -> Blocks.GRAVEL.defaultBlockState();
				case NODULE -> icyNodule(roll);
				case CHIMNEY -> roll < 0.45 ? Blocks.BLACKSTONE.defaultBlockState() : roll < 0.8 ? Blocks.BASALT.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
				case CHIMNEY_TOP -> Blocks.SOUL_SAND.defaultBlockState();
				case WARM -> Blocks.MAGMA_BLOCK.defaultBlockState();
				case PRISMARINE -> roll < 0.5 ? Blocks.PRISMARINE.defaultBlockState() : roll < 0.75 ? Blocks.PRISMARINE_BRICKS.defaultBlockState()
						: roll < 0.9 ? Blocks.DARK_PRISMARINE.defaultBlockState() : Blocks.SEA_LANTERN.defaultBlockState();
				case ROCK -> {
					if (ly < icy.highestFloor() - UNDER_OCEAN && underground.isCave(b.x, b.y, b.z, depth, ly, underWater)) {
						yield caveFill(underground.fill(ly));
					}

					PlanetUnderground.Ore ore = underground.oreAt(b.x, b.y, b.z, underground.depthShare(ly));
					yield ore != null ? ore(ore, true) : Blocks.DEEPSLATE.defaultBlockState();
				}
			};
		}

		/** A nodule of ore on an icy moon's ocean floor. */
		private static BlockState icyNodule(double roll) {
			double kind = roll * 997 % 1;
			return kind < 0.3 ? Blocks.IRON_ORE.defaultBlockState() : kind < 0.55 ? Blocks.COPPER_ORE.defaultBlockState()
					: kind < 0.7 ? Blocks.GOLD_ORE.defaultBlockState() : kind < 0.82 ? Blocks.LAPIS_ORE.defaultBlockState()
					: kind < 0.94 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
		}

		/**
		 * The game's deepslate starts at y 0 and blends in over the 8 blocks above; every face of every
		 * planet has its ground at the same height, so the same rule gives planets layers.
		 */
		private boolean deep(int blockY, Vector3i b) {
			return blockY < 0 || blockY < 8 && PlanetUnderground.unit(PlanetUnderground.hash(body.seed(), b.x, b.y, b.z)) * 8 < 8 - blockY;
		}

		/** Rock too deep for caves, ores or patches (see {@link PlanetUnderground#PLAIN_BELOW}), but for the deep caverns. */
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

			return deep ? Blocks.DEEPSLATE.defaultBlockState() : look.swap(Blocks.STONE.defaultBlockState());
		}

		private BlockState surface(PlanetBiome.Surface surface, Material material, boolean steep, int depth, int blockY, Vector3i b, int groundOffset,
				PlanetTerrain.Ground ground) {
			// Phase 8d's landforms: salt plains white (a crust over calcite), the hills in them dark, mesas' walls banded.
			if (ground == PlanetTerrain.Ground.SALT && material != Material.SHORE) {
				return material == Material.TOP && !steep ? Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE).defaultBlockState() : Blocks.CALCITE.defaultBlockState();
			}

			if (ground == PlanetTerrain.Ground.DARK_HILL && material != Material.SHORE) {
				return steep ? Blocks.BASALT.defaultBlockState() : Blocks.TUFF.defaultBlockState();
			}

			if (ground == PlanetTerrain.Ground.MESA && steep && material != Material.SHORE) {
				return BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
			}

			// A hothouse: the beds of its lava seas are dark rock, and sulfur crusts its shores and vents.
			if (sulfur != null && surface == PlanetBiome.Surface.RED_DUST) {
				if (material == Material.SHORE && groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET) {
					return lavaSeaBed(b);
				}

				if (material == Material.TOP || material == Material.SHORE) {
					SulfurCaves.Crust crust = sulfur.crust(b.x, b.y, b.z, groundOffset);

					if (crust != null) {
						return crust == SulfurCaves.Crust.SULFUR ? Blocks.SULFUR.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
					}

					if (material == Material.SHORE) {
						return lavaSeaBed(b);
					}
				}
			}

			// An ocean world's deep sea floor, with nodules of ore in its top two blocks.
			if (world != null && world.oceanWorld() && material == Material.SHORE && depth <= 1 && groundOffset < -PlanetClimate.DEEP_SEA * body.terrainAmplitude()) {
				BlockState nodule = nodule(b);

				if (nodule != null) {
					return nodule;
				}
			}

			// Cliffs and crags are bare: no soil or snow holds on them.
			if (steep && material != Material.SHORE) {
				return switch (surface) {
					case SAND -> Blocks.SANDSTONE.defaultBlockState();
					case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
					case RED_DUST -> RED_BANDS[Math.floorMod(blockY, RED_BANDS.length)];
					case RUST -> RUST_BANDS[Math.floorMod(blockY, RUST_BANDS.length)];
					case FROST -> frostGround != null ? frostBlock(frostGround.cragAt(b.x, b.y, b.z)) : frostRock(b);
					case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
					default -> bareRock(b);
				};
			}

			return switch (material) {
				case TOP -> switch (surface) {
					case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState();
					case PODZOL -> Blocks.PODZOL.defaultBlockState();
					case SNOW, CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
					case SAND -> Blocks.SAND.defaultBlockState();
					case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
					case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
					// Bare rock, strewn with gravel.
					case STONE -> PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 1, b.x, b.y, b.z)) < 0.25
							? Blocks.GRAVEL.defaultBlockState() : Blocks.STONE.defaultBlockState();
					case ROCK -> bareRock(b);
					case RED_DUST -> redDust(b);
					case RUST -> rust(b);
					case FROST -> frostGround != null ? frostBlock(frostGround.topAt(b.x, b.y, b.z, groundOffset)) : frost(b);
					case MYCELIUM -> Blocks.MYCELIUM.defaultBlockState();
					case NYLIUM -> nylium(b);
				};
				case FILLER -> switch (surface) {
					case GRASS, PODZOL, SNOW, MYCELIUM -> Blocks.DIRT.defaultBlockState();
					case NYLIUM -> depth <= 2 && nylium(b).getBlock() != Blocks.MYCELIUM ? Blocks.NETHERRACK.defaultBlockState() : Blocks.DIRT.defaultBlockState();
					case SAND -> depth <= 2 ? Blocks.SAND.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
					case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
					case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
					case STONE, ROCK -> Blocks.STONE.defaultBlockState();
					case RED_DUST -> depth <= 2 ? Blocks.RED_SAND.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState();
					case RUST -> depth <= 1 ? Blocks.RED_SAND.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState();
					case FROST -> frostGround != null ? frostBlock(frostGround.underAt(b.x, b.y, b.z, depth))
							: depth <= 1 ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
					case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
				};
				// The waterline and lake beds.
				default -> switch (surface) {
					case GRAVEL, STONE, ROCK, FROST -> Blocks.GRAVEL.defaultBlockState();
					case RED_SAND, RED_DUST, RUST -> Blocks.RED_SAND.defaultBlockState();
					case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
					default -> Blocks.SAND.defaultBlockState();
				};
			};
		}

		/** A fungal forest's ground: crimson and warped nylium in wide patches, mycelium between them (where giant mushrooms grow). */
		private BlockState nylium(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 7, b.x >> 3, b.y >> 3, b.z >> 3));
			return roll < 0.42 ? Blocks.CRIMSON_NYLIUM.defaultBlockState() : roll < 0.8 ? Blocks.WARPED_NYLIUM.defaultBlockState() : Blocks.MYCELIUM.defaultBlockState();
		}

		/** Bare mountain rock: stone, with clumps of andesite and a little calcite. */
		private BlockState bareRock(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 2, b.x >> 1, b.y >> 1, b.z >> 1));
			return roll < 0.08 ? Blocks.CALCITE.defaultBlockState() : roll < 0.22 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
		}

		/** A hothouse's ground: red dust, strewn with stones of terracotta and granite. */
		private BlockState redDust(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 3, b.x, b.y, b.z));
			return roll < 0.06 ? Blocks.TERRACOTTA.defaultBlockState() : roll < 0.09 ? Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState()
					: roll < 0.12 ? Blocks.GRANITE.defaultBlockState() : Blocks.RED_SAND.defaultBlockState();
		}

		/** A cold desert's ground: rusty red sand, with a few patches of gravel and dark rock and terracotta, in clumps. */
		private BlockState rust(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 7, b.x >> 1, b.y >> 1, b.z >> 1));
			return roll < 0.05 ? Blocks.GRAVEL.defaultBlockState() : roll < 0.08 ? Blocks.BASALT.defaultBlockState()
					: roll < 0.1 ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.RED_SAND.defaultBlockState();
		}

		/**
		 * On an ocean world's deep sea floor, a nodule of ore now and then among its sand and gravel, as
		 * metal-rich nodules lie strewn over real abyssal plains; else null.
		 */
		private @Nullable BlockState nodule(Vector3i b) {
			long h = PlanetUnderground.hash(body.seed() ^ 0x0D_0E5L, b.x, b.y, b.z);

			if (PlanetUnderground.unit(h) >= NODULES) {
				return null;
			}

			double kind = PlanetUnderground.unit(h * 31 + 7);
			return kind < 0.32 ? Blocks.IRON_ORE.defaultBlockState() : kind < 0.57 ? Blocks.COPPER_ORE.defaultBlockState()
					: kind < 0.72 ? Blocks.GOLD_ORE.defaultBlockState() : kind < 0.84 ? Blocks.LAPIS_ORE.defaultBlockState()
					: kind < 0.95 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
		}

		/** The bed and bare shores of a hothouse's lava seas: basalt and blackstone, with magma glowing through. */
		private BlockState lavaSeaBed(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 6, b.x, b.y, b.z));
			return roll < 0.5 ? Blocks.BASALT.defaultBlockState() : roll < 0.85 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
		}

		/** A frozen world's ground: snow, scoured down to packed and blue ice in patches. */
		private BlockState frost(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 4, b.x >> 1, b.y >> 1, b.z >> 1));
			return roll < 0.16 ? Blocks.PACKED_ICE.defaultBlockState() : roll < 0.21 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.SNOW_BLOCK.defaultBlockState();
		}

		/** A frozen world's crags: packed ice over bare rock. */
		private BlockState frostRock(Vector3i b) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() + 5, b.x >> 1, b.y >> 1, b.z >> 1));
			return roll < 0.45 ? Blocks.PACKED_ICE.defaultBlockState() : bareRock(b);
		}

		/** What a frozen or a hollow world's caverns have at a cell under its ground, or null for rock like any other. */
		private @Nullable BlockState cavernAt(Vector3i b, int ly, int depth, int blockX, int blockZ, boolean underWater, Surface surface) {
			FrozenCaverns.Cell cell = caverns == null ? null : caverns.at(b.x + 0.5, b.y + 0.5, b.z + 0.5, ux, uy, uz, ly, depth);
			return cell == null ? null : cavern(cell, caverns, b, ly, depth, blockX, blockZ, surface.cavesAllowed(), underWater);
		}

		/**
		 * One cell of a frozen world's caverns (see {@link FrozenCaverns}), or null where it is plain
		 * rock after all (the ceiling, but for its lights).
		 */
		private @Nullable BlockState cavern(FrozenCaverns.Cell cell, FrozenCaverns caverns, Vector3i b, int ly, int depth, int blockX, int blockZ, boolean caves,
				boolean underWater) {
			long seed = body.seed() ^ 0xCA7E_2A11L;

			return switch (cell) {
				case WATER -> Blocks.WATER.defaultBlockState();
				case ON_FLOOR -> plant(b, seed);
				case OPEN -> vine(caverns, b, ly, depth, blockX, blockZ, seed, caves, underWater);
				// Grass and moss in wide patches.
				case FLOOR -> PlanetUnderground.unit(PlanetUnderground.hash(seed + 1, b.x >> 3, b.y >> 3, b.z >> 3)) < 0.5
						? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
				case LAKE_BED -> caverns.seaToward(b.x + 0.5, b.y + 0.5, b.z + 0.5) > 0.5 ? seaBed(b, seed)
						: PlanetUnderground.unit(PlanetUnderground.hash(seed + 2, b.x, b.y, b.z)) < 0.6 ? Blocks.CLAY.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
				// Warm lights in the ceiling, in clumps: on a hollow world more of them, froglights among them, to light its great caverns.
				// None where a cave cuts through the ceiling, which left them floating (reported on 2026-12-22): the cave is cut there.
				case CEILING -> caves && underground.isCave(b.x, b.y, b.z, depth, ly, underWater) ? null : ceilingLight(caverns, b.x, b.y, b.z, seed);
			};
		}

		/** A cavern ceiling's light at a body cell, or null for plain rock. */
		private static @Nullable BlockState ceilingLight(FrozenCaverns caverns, int bx, int by, int bz, long seed) {
			return ceilingLight(caverns.hollow(), PlanetUnderground.unit(PlanetUnderground.hash(seed + 3, bx >> 1, by >> 1, bz >> 1)));
		}

		/** A cavern ceiling's light for a roll of its clump, or null for plain rock. */
		private static @Nullable BlockState ceilingLight(boolean hollow, double roll) {
			if (!hollow) {
				return roll < 0.06 ? Blocks.SHROOMLIGHT.defaultBlockState() : null;
			}

			return roll < 0.07 ? Blocks.SHROOMLIGHT.defaultBlockState() : roll < 0.095 ? Blocks.OCHRE_FROGLIGHT.defaultBlockState()
					: roll < 0.12 ? Blocks.VERDANT_FROGLIGHT.defaultBlockState() : roll < 0.14 ? Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState() : null;
		}

		/** The buried sea's floor: sand, with patches of gravel and clay. */
		private static BlockState seaBed(Vector3i b, long seed) {
			double patch = PlanetUnderground.unit(PlanetUnderground.hash(seed + 5, b.x >> 2, b.y >> 2, b.z >> 2));
			return patch < 0.18 ? Blocks.GRAVEL.defaultBlockState() : patch < 0.32 ? Blocks.CLAY.defaultBlockState() : Blocks.SAND.defaultBlockState();
		}

		/** What grows on a cavern's floor: grass, ferns, moss, azaleas, a few flowers, or nothing. */
		private BlockState plant(Vector3i b, long seed) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 4, b.x, b.y, b.z));
			return roll < 0.22 ? Blocks.SHORT_GRASS.defaultBlockState() : roll < 0.3 ? Blocks.FERN.defaultBlockState()
					: roll < 0.36 ? Blocks.MOSS_CARPET.defaultBlockState() : roll < 0.4 ? Blocks.AZALEA.defaultBlockState()
					: roll < 0.43 ? Blocks.FLOWERING_AZALEA.defaultBlockState() : roll < 0.45 ? CAVERN_FLOWERS[(int) (roll * 1000) % CAVERN_FLOWERS.length]
					: CAVE_AIR;
		}

		/** Whether a block column of a cavern has a glow berry vine hanging under its ceiling (if there is room for one). */
		private boolean vineHangs(FrozenCaverns caverns, int blockX, int blockZ) {
			return PlanetUnderground.unit(PlanetUnderground.hash((body.seed() ^ 0xCA7E_2A11L) + 5, blockX, 0, blockZ)) < (caverns.hollow() ? 0.1 : 0.06);
		}

		/** Longest a cavern's vines hang, and how far above the floor they stop. */
		private static final int LONGEST_VINE = 8, VINE_CLEARANCE = 3;

		/**
		 * A cavern's open air, or one cell of a glow berry vine hanging from its ceiling. Vines hang
		 * straight down a face's block column, so they are chosen by the column.
		 */
		private BlockState vine(FrozenCaverns caverns, Vector3i b, int ly, int depth, int blockX, int blockZ, long seed, boolean caves, boolean underWater) {
			long vine = PlanetUnderground.hash(seed + 5, blockX, 0, blockZ);

			if (!vineHangs(caverns, blockX, blockZ)) {
				return CAVE_AIR;
			}

			int length = 1 + (int) (((caverns.hollow() ? 2 : 1) * LONGEST_VINE - 1) * PlanetUnderground.unit(vine * 3 + 1));
			double x = b.x + 0.5, y = b.y + 0.5, z = b.z + 0.5;
			// How far below the ceiling this cell is.
			int down = caverns.openAbove(x, y, z, ux, uy, uz, ly, depth, length);

			if (down >= length) {
				return CAVE_AIR;
			}

			int clear = caverns.openBelow(x, y, z, ux, uy, uz, ly, depth, VINE_CLEARANCE + 1);

			if (clear < VINE_CLEARANCE) {
				return CAVE_AIR;
			}

			// None where a cave cuts away the rock it would hang from, which left vines floating (reported on 2026-12-21).
			int up = down + 1, cx = b.x + up * ux, cy = b.y + up * uy, cz = b.z + up * uz;

			if (caves && underground.isCave(cx, cy, cz, depth - up, ly + up, underWater)) {
				return CAVE_AIR;
			}

			boolean berries = PlanetUnderground.unit(PlanetUnderground.hash(seed + 6, b.x, b.y, b.z)) < 0.35;
			// The lowest cell of a vine is its growing tip.
			BlockState state = down == length - 1 || clear == VINE_CLEARANCE ? Blocks.CAVE_VINES.defaultBlockState() : Blocks.CAVE_VINES_PLANT.defaultBlockState();
			return state.setValue(CaveVines.BERRIES, berries);
		}
	}

	private static BlockState frostBlock(FrostGround.Block block) {
		return switch (block) {
			case SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case BROWN -> Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState();
			case RED_BROWN -> Blocks.TERRACOTTA.defaultBlockState();
			case MUD -> Blocks.PACKED_MUD.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
		};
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
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE_ORE -> Blocks.REDSTONE_ORE.defaultBlockState();
			case LAPIS_ORE -> Blocks.LAPIS_ORE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
			case EMERALD_ORE -> Blocks.EMERALD_ORE.defaultBlockState();
			case AIR -> AIR;
			case SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case TERRACOTTA -> Blocks.TERRACOTTA.defaultBlockState();
			case BROWN_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState();
			case SULFUR -> Blocks.SULFUR.defaultBlockState();
			case CINNABAR -> Blocks.CINNABAR.defaultBlockState();
			case WHITE_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState();
			case YELLOW_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState();
			case ORANGE_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState();
			case RED_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState();
			case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
		};
	}

	/** A volcano's blocks (on volcanic moons and hothouses alike). */
	private static BlockState volcanoBlock(VolcanoField.Block block) {
		return switch (block) {
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
			case SULFUR -> Blocks.SULFUR.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
			case LAVA -> Blocks.LAVA.defaultBlockState();
		};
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

	/** The depth a gas giant's core's caves are found as if at: deep enough for big caverns as well as tunnels. */
	private static final int CORE_CAVE_DEPTH = 100;

	/** What a cave cell holds: the game's cave air, an ocean world's flooding water, or the deepest caves' lava. */
	private static BlockState caveFill(PlanetUnderground.Fill fill) {
		return switch (fill) {
			case AIR -> CAVE_AIR;
			case WATER -> Blocks.WATER.defaultBlockState();
			case LAVA -> Blocks.LAVA.defaultBlockState();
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
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case COAL_BLOCK -> Blocks.COAL_BLOCK.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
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
			case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
		};
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState randomState, StructureManager structureManager, BiomeManager biomeManager,
			@Nullable WorldGenRegion carverBiomeRegion, Set<Holder<Biome>> possibleBiomes) {
		return Universe.within(universe(randomState), () -> buildTerrainIn(chunk, blender, randomState, structureManager, biomeManager, carverBiomeRegion, possibleBiomes));
	}

	private CompletableFuture<ChunkAccess> buildTerrainIn(
			ChunkAccess chunk,
			Blender blender,
			RandomState randomState,
			StructureManager structureManager,
			BiomeManager biomeManager,
			@Nullable WorldGenRegion carverBiomeRegion,
			Set<Holder<Biome>> possibleBiomes) {
		long start = System.nanoTime();

		try {
			return buildTerrain(chunk, randomState, structureManager);
		} finally {
			TERRAIN_NANOS.add(System.nanoTime() - start);
			TERRAIN_CHUNKS.increment();
		}
	}

	/** For measuring: time spent laying out chunks' blocks (see {@link #buildTerrain}), and how many chunks. */
	public static final LongAdder TERRAIN_NANOS = new LongAdder(), TERRAIN_CHUNKS = new LongAdder();

	private CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, RandomState randomState, StructureManager structureManager) {
		ChunkPos chunkPos = chunk.getPos();
		int x0 = chunkPos.getMinBlockX(), z0 = chunkPos.getMinBlockZ();
		// A plot is a whole number of chunks, so one lookup covers the entire chunk.
		Column column = Column.at(universe(randomState), x0, z0);

		if (column == null) {
			BodySpec star = universe(randomState).starAt(x0, z0);

			if (star != null) {
				StarGround.fill(chunk, star, star.geometry().faceAt(x0));
				return CompletableFuture.completedFuture(chunk);
			}

			OrbitingPlot plot = universe(randomState).plotAt(x0, z0);

			if (plot != null && plot.kind() == OrbitingPlot.Kind.ASTEROIDS) {
				fillAsteroids(chunk, plot, x0, z0);
			}

			return CompletableFuture.completedFuture(chunk);
		}

		int r = column.body.halfWidth(), flare = r + column.terrain.pastEdge();
		int lx0 = column.localX(x0), lz0 = column.localZ(z0);

		// Past the face's square, columns have ground only where a hill reaches over the edge; skip
		// chunks farther out than any can.
		if (lx0 >= flare || lx0 + 16 <= -flare || lz0 >= flare || lz0 + 16 <= -flare) {
			return CompletableFuture.completedFuture(chunk);
		}

		// The ground of every column of the chunk and of the ring round it, which says how steep each is.
		int[] grounds = new int[RING * RING];

		for (int i = 0; i < RING; i++) {
			for (int j = 0; j < RING; j++) {
				grounds[i * RING + j] = column.groundOffset(x0 + i - 1, z0 + j - 1);
			}
		}

		// Ground in 3D: what it is before the game's structures settle it (a settled column is one height, as the hand-made ground's).
		int[] natural = column.terrain.density() == null ? null : grounds.clone();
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

		return CompletableFuture.completedFuture(chunk);
	}

	/** How far round a settled structure's piece the ground eases back to its own height, and the most it is raised or lowered. */
	static final int SETTLE_REACH = 6, SETTLE_MOST = 16;

	/**
	 * The ground under the game's structures that sit on it (villages, pillager outposts), brought to
	 * each of their rigid pieces' floors, as the game's own generator does: so a house on a hillside
	 * neither stands out over the slope nor has the hill inside it. Round a piece the ground eases back
	 * to its own height over {@link #SETTLE_REACH} blocks; where several pieces are near a column, the
	 * nearest has its way. Only columns of the face's own square are moved, and none more than
	 * {@link #SETTLE_MOST} blocks.
	 */
	private static void settleUnderStructures(StructureManager structureManager, ChunkPos chunkPos, Column column, int x0, int z0, int[] grounds) {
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

		int r = column.body.halfWidth();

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
	private static void fillColumns(ChunkAccess chunk, Column column, int x0, int z0, int[] grounds, int @Nullable [] natural, boolean[] plain, LevelChunkSection[] sections) {
		Vector3i scratch = new Vector3i();
		Vector3d point = new Vector3d();
		int r = column.body.halfWidth(), originY = column.transform.originY();

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz;
				int ground = grounds[(dx + 1) * RING + dz + 1];

				if (ground == PlanetTerrain.NO_GROUND) {
					continue;
				}

				PlanetBiome biome = column.surfaceBiome(x, z, ground);
				boolean steep = steep(grounds, dx + 1, dz + 1);
				Surface surface = column.surfaceOf(x, z, ground, point);
				int[] runs = natural == null || natural[(dx + 1) * RING + dz + 1] != ground ? null : column.runs(x, z);
				int top = column.terrain.columnTop(runs, ground);
				// Highest cell that can hold anything: the ground surface (or a ledge over it), the water surface, or lava in a crater.
				int topY = originY + r + surface.top(column.terrain.hasSeas() ? Math.max(top, PlanetTerrain.SEA_LEVEL_OFFSET) : top) - 1;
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
					if (state != AIR) {
						sections[section].setBlockState(dx, y & 15, dz, state, false);
					}
				}
			}
		}
	}

	/**
	 * The shards of ice and obsidian standing on a frozen world's ground (see {@link FrozenShards}),
	 * where they reach into this chunk. Each stands on the ground at its cluster's foot, sunk a little
	 * into it; obsidian ones only on land, ice ones on the frozen sea too.
	 */
	private static void addShards(ChunkAccess chunk, Column column, int x0, int z0, int[] grounds) {
		List<FrozenShards.Spike> spikes = FrozenShards.of(column.body).near(column.face, column.localX(x0), column.localZ(z0), 16);

		if (spikes.isEmpty()) {
			return;
		}

		int r = column.body.halfWidth(), originY = column.transform.originY();
		Map<Long, Integer> feet = new HashMap<>();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		long seed = column.body.seed() ^ 0x5A2D_0B51L;

		for (FrozenShards.Spike spike : spikes) {
			int foot = feet.computeIfAbsent(((long) spike.footX() << 32) ^ (spike.footZ() & 0xFFFFFFFFL), k -> column.terrain.groundOffset(column.face, spike.footX(), spike.footZ()));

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

						if (!spike.fills(cx, ly + 0.5 - base, cz) || !column.transform.holdsPlotCell(x, y, z)) {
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
	private static void addCrystals(ChunkAccess chunk, Column column, int x0, int z0, int[] grounds) {
		CrystalField field = CrystalField.of(column.body, column.world());
		int r = column.body.halfWidth(), originY = column.transform.originY();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		Vector3d point = new Vector3d();
		Direction up = Direction.UP;

		for (int dx = 0; dx < 16; dx++) {
			for (int dz = 0; dz < 16; dz++) {
				int x = x0 + dx, z = z0 + dz, ground = grounds[(dx + 1) * RING + dz + 1];

				if (ground == PlanetTerrain.NO_GROUND || column.terrain.hasSeas() && ground < PlanetTerrain.SEA_LEVEL_OFFSET) {
					continue;
				}

				column.terrain.surfacePoint(column.face, column.localX(x), column.localZ(z), ground, point);
				CrystalField.Spot spot = field.spotAt(point.x, point.y, point.z);

				if (spot == null) {
					continue;
				}

				int top = originY + r + ground - 1;

				if (!column.transform.holdsPlotCell(x, top, z) || !column.transform.holdsPlotCell(x, top + 1, z)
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
					if (!column.transform.holdsPlotCell(x, top + i, z) || !chunk.getBlockState(pos.set(x, top + i, z)).isAir()) {
						height = i - 1;
						break;
					}

					chunk.setBlockState(pos, crystal(spire.crystal()));
				}

				// A cluster: atop an amethyst spire, or strewn on the field's ground.
				boolean tip = height > 0 && spire.crystal() == CrystalField.Crystal.AMETHYST;
				boolean strewn = height == 0 && CrystalField.roll(spot, x, top, z, 2) < CrystalField.CLUSTERS * (0.4 + spot.inside(point.x, point.y, point.z));
				int over = top + height + 1;

				if ((tip || strewn) && column.transform.holdsPlotCell(x, over, z) && chunk.getBlockState(pos.set(x, over, z)).isAir()) {
					chunk.setBlockState(pos, Blocks.AMETHYST_CLUSTER.defaultBlockState().setValue(AmethystClusterBlock.FACING, up));
				}
			}
		}
	}

	/** The block a crystal spire is made of. */
	private static BlockState crystal(CrystalField.Crystal crystal) {
		return switch (crystal) {
			case AMETHYST -> Blocks.AMETHYST_BLOCK.defaultBlockState();
			case QUARTZ -> Blocks.QUARTZ_BLOCK.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case TINTED_GLASS -> Blocks.TINTED_GLASS.defaultBlockState();
		};
	}

	/** A chunk's columns and the ring round them, along each side. */
	private static final int RING = 18;
	/** Dry ground rising or falling at least this much across the two columns either side is a crag: bare rock. */
	public static final int STEEP_RISE = 3;

	/**
	 * What tops the columns of one face of a body, as this generator makes them (before the game's decoration adds plants,
	 * trees and snow): for drawing the ground far off. One thread's.
	 */
	public static final class Tops {
		private final @Nullable Column column;
		private final int x0, z0, surfaceY;
		private final Vector3i cell = new Vector3i();
		private final Vector3d point = new Vector3d();
		private @Nullable BlockState under;

		public Tops(Universe universe, BodySpec body, CubeFace face) {
			FaceTransform transform = body.faceTransform(face);
			x0 = transform.originX();
			z0 = transform.originZ();
			surfaceY = transform.originY() + body.halfWidth();
			Column found = Column.at(universe, x0, z0);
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
			Surface surface = column.surfaceOf(x, z, groundOffset, point);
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
			return column == null ? stone : column.look.swap(stone);
		}

		/** Whether a sea's top is ice where its surface has this biome, whatever the weather there (see {@link Column#iced}). */
		public boolean iced(@Nullable PlanetBiome biome) {
			return column != null && column.iced(biome);
		}

		/** Whether all its seas are: a frozen world's. */
		public boolean frozen() {
			return column != null && column.frozen();
		}
	}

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
	private static boolean[] fillPlainSections(ChunkAccess chunk, Column column, int x0, int z0, int[] grounds, int @Nullable [] natural) {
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
				int ground = grounds[(dx + 1) * RING + dz + 1];
				// (Ground in 3D is all ground only up to under its lowest overhang.)
				lowestGround = Math.min(lowestGround, natural == null ? ground : Math.min(ground, column.terrain.solidTop(column.runs(x0 + dx, z0 + dz), natural[(dx + 1) * RING + dz + 1])));
			}
		}

		// Deepest plain cell everywhere in the chunk; widest the chunk reaches from the face's middle.
		int plainTop = r + lowestGround - 2 - PlanetUnderground.PLAIN_BELOW;

		// A gas giant's open sky and lava sea are never plain rock, nor the rich outer layer of its rocky core: only the core under that.
		if (column.clouds != null) {
			plainTop = Math.min(plainTop, column.clouds.rockTop() - GiantClouds.RICH_LAYER - 1);
		}
		int reach = Math.max(Math.max(Math.abs(lx0), Math.abs(lx0 + 15)), Math.max(Math.abs(lz0), Math.abs(lz0 + 15))) + 1;
		int originY = column.transform.originY();

		for (int i = 0; i < sections.length; i++) {
			int y0 = chunk.getSectionYFromSectionIndex(i) * 16, ly0 = y0 - originY;
			// Above the core, inside the face's share of the planet (which narrows toward the center), deep
			// enough to be plain, and all deepslate or all stone.
			boolean plainRock = ly0 >= column.body.coreHalfWidth() && ly0 > reach && ly0 + 15 <= plainTop && (y0 + 15 < 0 || y0 >= 8) && noCavern(column, x0, y0, z0);

			if (plainRock) {
				BlockState rock = y0 < 0 || column.moon != null && !column.moon.scorched() ? Blocks.DEEPSLATE.defaultBlockState() : Blocks.STONE.defaultBlockState();
				sections[i] = new LevelChunkSection(new PalettedContainer<>(rock, BLOCK_STATES), sections[i].getBiomes());
				filled[i] = true;
			}
		}

		return filled;
	}

	/** Whether no deep cavern comes into the sub-chunk from this corner, so it can be plain rock (see {@link PlanetUnderground#noCavernIn}). */
	private static boolean noCavern(Column column, int x0, int y0, int z0) {
		if (column.moon != null || column.clouds != null) {
			return true;
		}

		Vector3i a = column.transform.plotCellToBody(x0, y0, z0, new Vector3i()), b = column.transform.plotCellToBody(x0 + 15, y0 + 15, z0 + 15, new Vector3i());
		return column.underground.noCavernIn(Math.min(a.x, b.x), Math.min(a.y, b.y), Math.min(a.z, b.z), Math.max(a.x, b.x), Math.max(a.y, b.y), Math.max(a.z, b.z));
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor heightAccessor, RandomState randomState) {
		return Universe.within(universe(randomState), () -> getBaseHeightIn(x, z, type, heightAccessor, randomState));
	}

	private int getBaseHeightIn(int x, int z, Heightmap.Types type, LevelHeightAccessor heightAccessor, RandomState randomState) {
		Column column = Column.at(universe(randomState), x, z);

		if (column == null) {
			BodySpec star = universe(randomState).starAt(x, z);

			if (star != null) {
				CubeFace face = star.geometry().faceAt(x);
				FaceTransform transform = star.faceTransform(face);
				return StarGround.SEA + 1 + StarGround.outcrop(star, face, x + 0.5 - transform.originX(), z + 0.5 - transform.originZ());
			}

			return heightAccessor.getMinY();
		}

		int ground = column.groundOffset(x, z);

		if (ground == PlanetTerrain.NO_GROUND) {
			return heightAccessor.getMinY();
		}

		boolean floor = type == Heightmap.Types.OCEAN_FLOOR || type == Heightmap.Types.OCEAN_FLOOR_WG;
		boolean countsWater = column.terrain.hasSeas() && !floor;
		int offset = countsWater ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground;

		// The lava in a volcano's crater, as the sea's water.
		if (!floor) {
			int lava = column.terrain.lavaTop(column.face, column.localX(x), column.localZ(z), ground);
			offset = lava == PlanetTerrain.NO_GROUND ? offset : Math.max(offset, lava);
		}

		// Beside a valley or lake that runs over an edge, a column may hold none of it: its top is a
		// neighboring face's cell.
		if (column.body.halfWidth() + offset - 1 < PlanetTerrain.lowestHeld(column.localX(x), column.localZ(z))) {
			return heightAccessor.getMinY();
		}

		return column.transform.originY() + column.body.halfWidth() + offset;
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor heightAccessor, RandomState randomState) {
		return Universe.within(universe(randomState), () -> getBaseColumnIn(x, z, heightAccessor, randomState));
	}

	private NoiseColumn getBaseColumnIn(int x, int z, LevelHeightAccessor heightAccessor, RandomState randomState) {
		return new NoiseColumn(heightAccessor.getMinY(), columnOf(universe(randomState), x, z, heightAccessor, false));
	}

	/** One column's blocks from the bottom up, as this generator makes them before the game's decoration; on a crag if {@code steep}. Run within its universe. */
	static BlockState[] columnOf(Universe universe, int x, int z, LevelHeightAccessor heightAccessor, boolean steep) {
		BlockState[] states = new BlockState[heightAccessor.getHeight()];
		Column column = Column.at(universe, x, z);
		int ground = column == null ? PlanetTerrain.NO_GROUND : column.groundOffset(x, z);
		PlanetBiome biome = ground == PlanetTerrain.NO_GROUND ? null : column.surfaceBiome(x, z, ground);
		Surface surface = biome == null ? Surface.PLAIN : column.surfaceOf(x, z, ground, new Vector3d());
		int[] runs = biome == null ? null : column.runs(x, z);
		Vector3i scratch = new Vector3i();

		for (int i = 0; i < states.length; i++) {
			states[i] = biome == null ? AIR : column.stateAt(x, heightAccessor.getMinY() + i, z, ground, runs, biome, steep, surface, scratch);
		}

		return states;
	}

	/**
	 * Where the game looks for the world spawn: the middle of the home planet's top face. Vanilla then
	 * searches the chunks around this one for a safe grass block to stand on.
	 */
	@Override
	public ChunkPos getOrigin(RandomState randomState) {
		return new ChunkPos(universe().geometry().originX(0, CubeFace.POS_Y) >> 4, universe().geometry().originZ(0) >> 4);
	}

	@Override
	public int getSpawnHeight(LevelHeightAccessor heightAccessor) {
		// Only a fallback for when vanilla's search finds no safe block; above any possible hill.
		return PlotLayout.SURFACE_Y + 32;
	}

	/**
	 * Called once when the level starts, with the world seed: the moment this generator learns which
	 * universe it is building. Also hands over the game's structure sets, spaced for planets' small
	 * faces (see {@link FacedStructures}).
	 */
	@Override
	public ChunkGeneratorStructureState createState(HolderLookup<StructureSet> structureSets, RandomState randomState, long levelSeed) {
		this.universe = Universe.forSeed(levelSeed, scale, orbits, rules, galaxy);

		// Only home's galaxy is the one played in when nothing else is said (another's is only round its own levels and chunks).
		if (galaxy == 0) {
			Universe.setServerHome(this.universe, Thread.currentThread());
		}

		((PlanetBiomeSource) biomeSource).setUniverse(this.universe);
		return ChunkGeneratorStructureState.createForFlat(randomState, levelSeed, getOrigin(randomState), biomeSource, FacedStructures.sets(structureSets));
	}

	/**
	 * Whether the game may try a structure starting in this chunk: only on a body (not in space or an
	 * orbiting plot), and only where its world allows it (see {@link FacedStructures#allows}).
	 */
	public boolean mayStartStructure(Holder<Structure> structure, ChunkPos chunkPos) {
		BodySpec body = universe().bodyAt(chunkPos.getMiddleBlockX(), chunkPos.getMiddleBlockZ());
		return body != null && !body.isStar() && FacedStructures.allows(structure, PlanetTraits.of(universe(), body), scale);
	}

	/** Where a structure the game puts at a fixed height starts in this chunk's body (see {@link FacedStructures#deepStart}). */
	public int deepStart(int height, ChunkPos chunkPos) {
		BodySpec body = universe().bodyAt(chunkPos.getMiddleBlockX(), chunkPos.getMiddleBlockZ());
		return body == null ? height : FacedStructures.deepStart(height, body.halfWidth());
	}

	/**
	 * A structure the game has laid out, fitted to the face it starts on: one that must be whole
	 * ({@link FacedStructures#whole}) is kept only if all of it fits; others, made of many pieces
	 * (villages, mineshafts, ocean ruins), are kept if their first piece (their middle) fits, without the
	 * pieces that do not. INVALID if it is not kept.
	 */
	public StructureStart fitted(Holder<Structure> structure,
			StructureStart start) {
		var invalid = StructureStart.INVALID_START;

		if (FacedStructures.whole(structure)) {
			return fitsFace(start.getBoundingBox()) ? start : invalid;
		}

		List<StructurePiece> pieces = start.getPieces();

		if (!fitsFace(pieces.getFirst().getBoundingBox())) {
			return invalid;
		}

		List<StructurePiece> kept = pieces.stream().filter(piece -> fitsFace(piece.getBoundingBox())).toList();
		return kept.size() == pieces.size() ? start : new StructureStart(start.getStructure(), start.getChunkPos(),
				start.getReferences(), new PiecesContainer(kept));
	}

	/**
	 * Whether a box lies wholly inside one face (see {@link FacedStructures#fits}). Some structures
	 * (shipwrecks, ocean ruins) are laid out at a height of the game's choosing and settle onto the
	 * ground only when built, so the ground under each corner must be this face's own, and the face's
	 * wedge must still hold the box down there, a little sunk in ({@link FacedStructures#SETTLE}).
	 */
	private boolean fitsFace(BoundingBox box) {
		if (!FacedStructures.fits(universe(), box)) {
			return false;
		}

		LevelHeightAccessor heights = LevelHeightAccessor.create(getMinY(), getGenDepth());
		int lowest = box.minY();

		for (int x : new int[] {box.minX() - FacedStructures.MARGIN, box.maxX() + FacedStructures.MARGIN}) {
			for (int z : new int[] {box.minZ() - FacedStructures.MARGIN, box.maxZ() + FacedStructures.MARGIN}) {
				int ground = getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, heights, null);

				if (ground <= getMinY()) {
					return false;
				}

				lowest = Math.min(lowest, ground - FacedStructures.SETTLE);
			}
		}

		return lowest >= box.minY()
				|| FacedStructures.fits(universe(), new BoundingBox(box.minX(), lowest, box.minZ(), box.maxX(), box.maxY(), box.maxZ()));
	}

	/** Animals that come with new land (as the game's own generator does): whatever each biome lists. */
	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void spawnOriginalMobs(WorldGenRegion region) {
		Universe.within(universe(), () -> {
			spawnOriginalMobsIn(region);
			return null;
		});
	}

	private void spawnOriginalMobsIn(WorldGenRegion region) {
		ChunkPos center = region.getCenter();
		BlockPos source = center.getWorldPosition().atY(region.getMaxY());
		WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
		random.setDecorationSeed(region.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
		NaturalSpawner.spawnMobsForChunkGeneration(region, source, center, random);
	}

	/**
	 * Whether biome decoration should leave out this feature here: the game's ores (and the other
	 * blobs placed with them), which are spread over fixed world heights, as planets have their own;
	 * and on frozen and desert worlds the azaleas rooted in lush caves' ceilings, which push their roots
	 * up through the rock and grow on the ground above, where nothing lives or nothing so green could.
	 */
	public boolean skipsFeature(PlacedFeature feature, BlockPos origin) {
		if (feature.feature().value() instanceof RootSystemFeature) {
			Column column = Column.at(universe(), origin.getX(), origin.getZ());
			return column != null && (column.frozen() || column.world() != null && column.world().dry());
		}

		return isOre(feature);
	}

	/** Trees per chunk tried on the floors of frozen worlds' caverns, and the chance each grows. */
	private static final int CAVERN_TREE_TRIES = 10;
	private static final double CAVERN_TREE_CHANCE = 0.7;
	/** Room a cavern tree needs over the floor, and the most worth looking for. */
	private static final int TREE_ROOM = 7, AZALEA_ROOM = 9, TALL_TREE_ROOM = 14;

	/** The game's own decoration, then trees on the floors of a frozen world's caverns, and its buried sea's reef and treasure. */
	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
		Universe.within(universe(), () -> {
			applyBiomeDecorationIn(level, chunk, structureManager);
			return null;
		});
	}

	private void applyBiomeDecorationIn(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
		super.applyBiomeDecoration(level, chunk, structureManager);
		ChunkPos chunkPos = chunk.getPos();
		Column column = Column.at(universe(), chunkPos.getMinBlockX(), chunkPos.getMinBlockZ());

		// Satellites and space stations, block by block where they reach into this chunk, with their chests' loot.
		if (column == null) {
			OrbitingPlot plot = universe().plotAt(chunkPos.getMinBlockX(), chunkPos.getMinBlockZ());

			if (plot != null && plot.built()) {
				Stations.place(level, plot, chunkPos.getMinBlockX(), chunkPos.getMinBlockZ(),
						RandomSource.create(plot.seed() ^ chunkPos.pack()));
			}

			return;
		}

		if (column.caverns != null) {
			growCavernTrees(level, chunkPos, column, column.caverns);
			decorateBuriedSea(level, chunkPos, column, column.caverns);
		}
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void createStructures(RegistryAccess registryAccess, ChunkGeneratorStructureState state, StructureManager structureManager, ChunkAccess chunk,
			StructureTemplateManager templates,
			ResourceKey<Level> dimension) {
		Universe.within(universe(), () -> {
			createStructuresIn(registryAccess, state, structureManager, chunk, templates, dimension);
			return null;
		});
	}

	/**
	 * The game's structures, then the ocean monuments sunk in frozen worlds' buried seas and those in
	 * ocean worlds' open seas (see {@link BuriedMonuments}): a monument's start goes in the chunk holding its middle, made as
	 * the game makes one there, so it is made the same again if reloaded before it is finished.
	 */
	private void createStructuresIn(RegistryAccess registryAccess, ChunkGeneratorStructureState state, StructureManager structureManager, ChunkAccess chunk,
			StructureTemplateManager templates,
			ResourceKey<Level> dimension) {
		super.createStructures(registryAccess, state, structureManager, chunk, templates, dimension);
		ChunkPos chunkPos = chunk.getPos();
		Column column = Column.at(universe(), chunkPos.getMinBlockX() + 8, chunkPos.getMinBlockZ() + 8);

		if (column == null || column.caverns == null && (column.world() == null || !column.world().oceanWorld())) {
			return;
		}

		int lx = column.localX(chunkPos.getMinBlockX() + 8), lz = column.localZ(chunkPos.getMinBlockZ() + 8);
		BuriedMonuments.Site site = column.caverns != null ? BuriedMonuments.site(column.body, column.face, BuriedMonuments.cellOf(lx), BuriedMonuments.cellOf(lz))
				: BuriedMonuments.oceanSite(column.body, column.face, BuriedMonuments.oceanCellOf(lx), BuriedMonuments.oceanCellOf(lz));

		if (site == null) {
			return;
		}

		int x = column.transform.originX() + site.x(), z = column.transform.originZ() + site.z();

		if (Math.floorDiv(x, 16) == chunkPos.x() && Math.floorDiv(z, 16) == chunkPos.z()) {
			WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
			random.setLargeFeatureSeed(state.getLevelSeed(), chunkPos.x(), chunkPos.z());
			Direction orientation = Direction.Plane.HORIZONTAL.getRandomDirection(random);
			StructurePiece building = BuriedMonuments.build(random, x - BuriedMonuments.HALF, z - BuriedMonuments.HALF, orientation,
					column.transform.originY() + site.baseCell());
			Structure monument = registryAccess.lookupOrThrow(Registries.STRUCTURE)
					.getValueOrThrow(BuiltinStructures.OCEAN_MONUMENT);
			structureManager.setStartForStructure(monument, new StructureStart(monument, chunkPos, 0,
					new PiecesContainer(List.of(building))), chunk);
		}
	}

	/** Tries a chunk at the floors of a frozen world's buried sea and lakes, for reef, kelp and seagrass. */
	private static final int REEF_TRIES = 36;
	/** Water at least this deep (in cells over the floor) for coral, and the second for kelp; lakes and shallows get only seagrass. */
	private static final int REEF_DEPTH = 5, KELP_DEPTH = 8;
	/** The chance a chunk of the buried sea has a chest of sunken treasure on its floor. */
	static final double TREASURE_CHANCE = 1 / 30.0;
	/** Seeds the buried sea floor's tries, with the body's seed. */
	private static final long SEA_FLOOR_SEED = 0x5EA5_EEF5L;

	/**
	 * Where a chunk of a frozen world's buried sea has its chest of sunken treasure, as block x and z,
	 * if its roll comes up (else null). The chest is only there if that spot is warm ocean at least
	 * three blocks deep, on sand, gravel or clay.
	 */
	public static int @Nullable [] treasureSpot(BodySpec body, int chunkX, int chunkZ) {
		long h = PlanetUnderground.hash(body.seed() ^ SEA_FLOOR_SEED, chunkX, REEF_TRIES, chunkZ);
		return PlanetUnderground.unit(h * 11 + 7) < TREASURE_CHANCE ? floorTry(h, chunkX, chunkZ) : null;
	}

	/** Where one of a chunk's tries on the buried sea floor is, as block x and z, from its hash. */
	private static int[] floorTry(long h, int chunkX, int chunkZ) {
		return new int[] {chunkX * 16 + 2 + (int) (12 * PlanetUnderground.unit(h * 3 + 1)), chunkZ * 16 + 2 + (int) (12 * PlanetUnderground.unit(h * 5 + 2))};
	}

	/**
	 * The buried sea's floor: the game's own coral (trees, claws and mounds, with sea pickles among
	 * them), kelp and seagrass, and now and then a chest of sunken treasure (the game's buried treasure,
	 * always with a Heart of the Sea). Lakes get a little seagrass. The game's own features for these
	 * are placed by heightmaps, which find the surface far above, so they are placed here at the floor.
	 */
	private void decorateBuriedSea(WorldGenLevel level, ChunkPos chunkPos, Column column, FrozenCaverns caverns) {
		int waterTop = column.transform.originY() + caverns.topWaterCell(), bottom = column.transform.originY() + caverns.lowestCell();
		var features = level.registryAccess().lookupOrThrow(Registries.FEATURE);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		long seed = column.body.seed() ^ SEA_FLOOR_SEED;

		for (int i = 0; i <= REEF_TRIES; i++) {
			long h = PlanetUnderground.hash(seed, chunkPos.x(), i, chunkPos.z());
			int[] spot = floorTry(h, chunkPos.x(), chunkPos.z());
			int x = spot[0], z = spot[1];
			int floor = seaFloor(level, pos, x, z, waterTop, bottom);

			if (floor == Integer.MIN_VALUE) {
				continue;
			}

			int depth = waterTop - floor;
			BlockPos at = new BlockPos(x, floor + 1, z);
			WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(h));
			boolean sea = level.getBiome(at).is(Biomes.WARM_OCEAN);

			// The last try is for treasure.
			if (i == REEF_TRIES) {
				if (sea && depth >= 3 && treasureSpot(column.body, chunkPos.x(), chunkPos.z()) != null) {
					sinkTreasure(level, at, random);
				}

				continue;
			}

			double roll = PlanetUnderground.unit(h * 7 + 3);
			ResourceKey<Feature> feature = !sea || depth < REEF_DEPTH ? (roll < 0.5 ? AquaticFeatures.SEAGRASS_SHORT : null)
					: roll < 0.32 ? AquaticFeatures.WARM_OCEAN_VEGETATION : roll < 0.55 && depth >= KELP_DEPTH ? AquaticFeatures.KELP
					: roll < 0.9 ? AquaticFeatures.SEAGRASS_MID : AquaticFeatures.SEA_PICKLE;

			if (feature != null) {
				features.get(feature).ifPresent(f -> f.value().place(level, this, random, at));
			}
		}
	}

	/**
	 * The top of a sea or lake floor in a column of a frozen world's cavern layer: the highest sand,
	 * gravel or clay under water that reaches up to the water line; or {@link Integer#MIN_VALUE} where
	 * there is no such water over the column.
	 */
	private static int seaFloor(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int waterTop, int bottom) {
		if (!level.getBlockState(pos.set(x, waterTop, z)).is(Blocks.WATER)) {
			return Integer.MIN_VALUE;
		}

		for (int y = waterTop - 1; y > bottom; y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));

			if (!state.is(Blocks.WATER)) {
				return state.is(Blocks.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY) ? y : Integer.MIN_VALUE;
			}
		}

		return Integer.MIN_VALUE;
	}

	/** A chest of sunken treasure, waterlogged on the sea floor, with the game's buried treasure in it. */
	private static void sinkTreasure(WorldGenLevel level, BlockPos at, RandomSource random) {
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.Plane.HORIZONTAL.getRandomDirection(random))
				.setValue(ChestBlock.WATERLOGGED, true);
		level.setBlock(at, chest, Block.UPDATE_CLIENTS);
		RandomizableContainer.setBlockEntityLootTable(level, random, at, BuiltInLootTables.BURIED_TREASURE);
	}

	/**
	 * A few trees on the grass and moss of a frozen world's caverns, where there is room over the
	 * floor: azaleas, oaks and birches, and big oaks where the ceiling is high.
	 */
	private void growCavernTrees(WorldGenLevel level, ChunkPos chunkPos, Column column, FrozenCaverns caverns) {
		int originY = column.transform.originY();
		int top = originY + caverns.highestCell(), bottom = originY + caverns.lowestCell();
		var features = level.registryAccess().lookupOrThrow(Registries.FEATURE);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < CAVERN_TREE_TRIES; i++) {
			long h = PlanetUnderground.hash(column.body.seed() ^ 0x7EE5_CA7EL, chunkPos.x(), i, chunkPos.z());

			if (PlanetUnderground.unit(h) >= CAVERN_TREE_CHANCE) {
				continue;
			}

			// Well inside the chunk, so the crown stays in reach of the decoration.
			int x = chunkPos.getMinBlockX() + 3 + (int) (10 * PlanetUnderground.unit(h * 3 + 1));
			int z = chunkPos.getMinBlockZ() + 3 + (int) (10 * PlanetUnderground.unit(h * 5 + 2));

			for (int y = top; y > bottom; y--) {
				BlockState floor = level.getBlockState(pos.set(x, y, z));

				if (!floor.is(Blocks.GRASS_BLOCK) && !floor.is(Blocks.MOSS_BLOCK)) {
					continue;
				}

				int room = 0;

				while (room < TALL_TREE_ROOM) {
					BlockState above = level.getBlockState(pos.set(x, y + 1 + room, z));

					if (!above.isAir() && !above.canBeReplaced()) {
						break;
					}

					room++;
				}

				// Moss on a ceiling (the game's own lush cave decoration puts it there), or a floor with
				// too little room: look lower.
				if (room < TREE_ROOM) {
					continue;
				}

				double roll = PlanetUnderground.unit(h * 7 + 3);
				ResourceKey<Feature> tree = room >= TALL_TREE_ROOM && roll < 0.15 ? TreeFeatures.FANCY_OAK
						: roll < 0.5 && room >= AZALEA_ROOM ? TreeFeatures.AZALEA_TREE : roll < 0.75 ? TreeFeatures.OAK : TreeFeatures.BIRCH;
				WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(h));
				BlockPos at = new BlockPos(x, y + 1, z);
				features.get(tree).ifPresent(feature -> feature.value().place(level, this, random, at));
				break;
			}
		}
	}

	/** Whether a feature is one of the game's ores (or the blobs placed with them), which planets replace with their own. */
	private boolean isOre(PlacedFeature feature) {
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
				result.add(String.format(Locale.ROOT, "OuterCraft: %s (weightless), at %.0f %.0f %.0f, %.0f from its middle", plot.name(), x, y, z,
						Math.sqrt(x * x + y * y + z * z)));
				return;
			}

			BodySpec orbited = universe(randomState).spaceBodyAt(feetPos.getX(), feetPos.getY(), feetPos.getZ());

			if (orbited == null) {
				result.add("OuterCraft: empty space");
			} else {
				FaceTransform space = orbited.spaceTransform();
				double x = feetPos.getX() - space.originX(), y = feetPos.getY() - space.originY(), z = feetPos.getZ() - space.originZ();
				result.add(String.format(Locale.ROOT, "OuterCraft: space around %s, at %.0f %.0f %.0f, %.0f from center", orbited.name(), x, y, z, Math.sqrt(x * x + y * y + z * z)));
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
