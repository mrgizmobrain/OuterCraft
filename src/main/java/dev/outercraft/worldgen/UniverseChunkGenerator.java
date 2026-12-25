package dev.outercraft.worldgen;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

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
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.RootSystemFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.BuiltinStructures;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.HarshStart;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;

/**
 * Generates the whole universe dimension.
 *
 * <p>Most of the dimension is empty. Where a chunk falls inside a planet face's plot, this fills in
 * that face's share of the planet: the blocks the face owns (its pyramid of the cube) and nothing
 * else. Each face is generated as an ordinary "Y is up" landscape, which is why everything vanilla
 * keeps working on it.
 *
 * <p>The ground's shape comes from {@link PlanetTerrain}, the biomes from {@link PlanetClimate}, caves,
 * ores and patches of other stone from {@link PlanetUnderground}. What block each cell is of all that is
 * {@link GroundColumn}'s to say; {@link TerrainBuilder} lays the blocks out, a chunk at a time. Trees,
 * plants, springs and the like are then added by the game's own biome decoration, except its ores, which
 * are placed for one fixed world height and would miss most planets; and {@link CavernDecoration} sees to
 * frozen worlds' caverns, which it does not reach. This class is what the game asks of a generator.
 */
public final class UniverseChunkGenerator extends ChunkGenerator {
	/**
	 * Saved with the world: its size ({@link WorldScale}), which worlds made before sizes could be
	 * chosen do not have and read as 1, and its orbit size ({@link WorldScale#ORBITS_DEFAULT}), 1 for worlds made
	 * before it could be chosen; and the rules its solar system was made by ({@link SystemGenerator#RULES_CURRENT}), the
	 * original ones for worlds made before rules were saved, so they keep the planets they have; and the layout it was
	 * made with ({@link #LAYOUT_CURRENT}), 0 for worlds made before the whole galaxy was the whole world; and whether its players
	 * begin on a harsh world ({@link HarshStart}). Worlds made before biomes also saved a "biome" field; it is ignored.
	 */
	public static final MapCodec<UniverseChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
			i -> i.group(RegistryOps.retrieveGetter(Registries.BIOME),
					Codec.doubleRange(WorldScale.MIN, WorldScale.MAX).optionalFieldOf("scale", 1.0).forGetter(UniverseChunkGenerator::scale),
					Codec.doubleRange(WorldScale.ORBITS_MIN, WorldScale.ORBITS_MAX).optionalFieldOf("orbits", WorldScale.ORBITS_DEFAULT).forGetter(UniverseChunkGenerator::orbits),
					Codec.INT.optionalFieldOf("rules", SystemGenerator.RULES_ORIGINAL).forGetter(UniverseChunkGenerator::rules),
					Codec.INT.optionalFieldOf("layout", 0).forGetter(UniverseChunkGenerator::layout),
					Codec.INT.optionalFieldOf("galaxy", 0).forGetter(UniverseChunkGenerator::galaxy),
					Codec.BOOL.optionalFieldOf("harsh_start", false).forGetter(UniverseChunkGenerator::harshStart))
					.apply(i, i.stable(UniverseChunkGenerator::new)));

	/** The layout of worlds made before Phase 7c.4: four quarters round (0, 0), between the stars in one of them. */
	public static final int LAYOUT_QUARTERS = 0;
	/** Since Phase 7c.4 (2026-12-15): the whole galaxy is the whole world, the blocks in its corners ({@link dev.outercraft.universe.PlotLayout}). */
	public static final int LAYOUT_GALAXY = 1;
	/** The layout new worlds are made with. */
	public static final int LAYOUT_CURRENT = LAYOUT_GALAXY;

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

	/** Whether its players begin on a harsh world of another star ({@link HarshStart}), not on Cradle. */
	private final boolean harshStart;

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
		this(biomes, scale, orbits, rules, layout, galaxy, false);
	}

	/** With a harsh start or not ({@link HarshStart}). */
	public UniverseChunkGenerator(HolderGetter<Biome> biomes, double scale, double orbits, int rules, int layout, int galaxy, boolean harshStart) {
		super(new PlanetBiomeSource(biomes));
		this.scale = scale;
		this.orbits = orbits;
		this.rules = rules;
		this.layout = layout;
		this.galaxy = galaxy;
		this.harshStart = harshStart;
	}

	/** Whether its players begin on a harsh world of another star ({@link HarshStart}), not on Cradle. */
	public boolean harshStart() {
		return harshStart;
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

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public CompletableFuture<ChunkAccess> buildTerrain(ChunkAccess chunk, Blender blender, RandomState randomState, StructureManager structureManager, BiomeManager biomeManager,
			@Nullable WorldGenRegion carverBiomeRegion, Set<Holder<Biome>> possibleBiomes) {
		Universe made = universe(randomState);
		return Universe.within(made, () -> {
			TerrainBuilder.build(chunk, made, structureManager);
			return CompletableFuture.completedFuture(chunk);
		});
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor heightAccessor, RandomState randomState) {
		return Universe.within(universe(randomState), () -> getBaseHeightIn(x, z, type, heightAccessor, randomState));
	}

	private int getBaseHeightIn(int x, int z, Heightmap.Types type, LevelHeightAccessor heightAccessor, RandomState randomState) {
		GroundColumn column = GroundColumn.at(universe(randomState), x, z);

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
		boolean countsWater = column.terrain().hasSeas() && !floor;
		int offset = countsWater ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground;

		// The lava in a volcano's crater, as the sea's water.
		if (!floor) {
			int lava = column.terrain().lavaTop(column.face(), column.localX(x), column.localZ(z), ground);
			offset = lava == PlanetTerrain.NO_GROUND ? offset : Math.max(offset, lava);
		}

		// Beside a valley or lake that runs over an edge, a column may hold none of it: its top is a
		// neighboring face's cell.
		if (column.body().halfWidth() + offset - 1 < PlanetTerrain.lowestHeld(column.localX(x), column.localZ(z))) {
			return heightAccessor.getMinY();
		}

		return column.transform().originY() + column.body().halfWidth() + offset;
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor heightAccessor, RandomState randomState) {
		Universe made = universe(randomState);
		return Universe.within(made, () -> new NoiseColumn(heightAccessor.getMinY(), GroundColumn.blocks(made, x, z, heightAccessor, false)));
	}

	/**
	 * Where the game looks for the world spawn: the middle of the home planet's top face, or with a harsh start a place on
	 * another star's planet. Vanilla then searches the chunks around this one for a safe block to stand on.
	 */
	@Override
	public ChunkPos getOrigin(RandomState randomState) {
		HarshStart.Place harsh = harshStart && galaxy == 0 ? HarshStart.of(universe()) : null;
		return harsh != null ? harsh.chunk() : middle();
	}

	/** The middle of the home planet's top face. */
	private ChunkPos middle() {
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
		return ChunkGeneratorStructureState.createForFlat(randomState, levelSeed, middle(), biomeSource, FacedStructures.sets(structureSets));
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
	public StructureStart fitted(Holder<Structure> structure, StructureStart start) {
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

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void spawnOriginalMobs(WorldGenRegion region) {
		Universe.within(universe(), () -> {
			spawnOriginalMobsIn(region);
			return null;
		});
	}

	/** Animals that come with new land (as the game's own generator does): whatever each biome lists. */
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
			GroundColumn column = GroundColumn.at(universe(), origin.getX(), origin.getZ());
			return column != null && (column.frozen() || column.world() != null && column.world().dry());
		}

		return isOre(feature);
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
		Universe.within(universe(), () -> {
			applyBiomeDecorationIn(level, chunk, structureManager);
			return null;
		});
	}

	/** The game's own decoration, then what it does not reach: what is built in orbit, and frozen worlds' caverns (see {@link CavernDecoration}). */
	private void applyBiomeDecorationIn(WorldGenLevel level, ChunkAccess chunk, StructureManager structureManager) {
		super.applyBiomeDecoration(level, chunk, structureManager);
		ChunkPos chunkPos = chunk.getPos();
		GroundColumn column = GroundColumn.at(universe(), chunkPos.getMinBlockX(), chunkPos.getMinBlockZ());

		// Satellites and space stations, block by block where they reach into this chunk, with their chests' loot.
		if (column == null) {
			OrbitingPlot plot = universe().plotAt(chunkPos.getMinBlockX(), chunkPos.getMinBlockZ());

			if (plot != null && plot.built()) {
				Stations.place(level, plot, chunkPos.getMinBlockX(), chunkPos.getMinBlockZ(),
						RandomSource.create(plot.seed() ^ chunkPos.pack()));
			}

			return;
		}

		if (column.caverns() != null) {
			CavernDecoration.growTrees(level, this, chunkPos, column, column.caverns());
			CavernDecoration.fillSea(level, this, chunkPos, column, column.caverns());
		}
	}

	/** Run with this generator's universe as {@link Universe#layout()} (Phase 7f: other galaxies are made on the same threads). */
	@Override
	public void createStructures(RegistryAccess registryAccess, ChunkGeneratorStructureState state, StructureManager structureManager, ChunkAccess chunk,
			StructureTemplateManager templates, ResourceKey<Level> dimension) {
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
			StructureTemplateManager templates, ResourceKey<Level> dimension) {
		super.createStructures(registryAccess, state, structureManager, chunk, templates, dimension);
		ChunkPos chunkPos = chunk.getPos();
		GroundColumn column = GroundColumn.at(universe(), chunkPos.getMinBlockX() + 8, chunkPos.getMinBlockZ() + 8);

		if (column == null || column.caverns() == null && (column.world() == null || !column.world().oceanWorld())) {
			return;
		}

		int lx = column.localX(chunkPos.getMinBlockX() + 8), lz = column.localZ(chunkPos.getMinBlockZ() + 8);
		BuriedMonuments.Site site = column.caverns() != null ? BuriedMonuments.site(column.body(), column.face(), BuriedMonuments.cellOf(lx), BuriedMonuments.cellOf(lz))
				: BuriedMonuments.oceanSite(column.body(), column.face(), BuriedMonuments.oceanCellOf(lx), BuriedMonuments.oceanCellOf(lz));

		if (site == null) {
			return;
		}

		int x = column.transform().originX() + site.x(), z = column.transform().originZ() + site.z();

		if (Math.floorDiv(x, 16) == chunkPos.x() && Math.floorDiv(z, 16) == chunkPos.z()) {
			WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
			random.setLargeFeatureSeed(state.getLevelSeed(), chunkPos.x(), chunkPos.z());
			Direction orientation = Direction.Plane.HORIZONTAL.getRandomDirection(random);
			StructurePiece building = BuriedMonuments.build(random, x - BuriedMonuments.HALF, z - BuriedMonuments.HALF, orientation,
					column.transform().originY() + site.baseCell());
			Structure monument = registryAccess.lookupOrThrow(Registries.STRUCTURE)
					.getValueOrThrow(BuiltinStructures.OCEAN_MONUMENT);
			structureManager.setStartForStructure(monument, new StructureStart(monument, chunkPos, 0,
					new PiecesContainer(List.of(building))), chunk);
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
		GroundColumn column = GroundColumn.at(universe(randomState), feetPos.getX(), feetPos.getZ());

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

		result.add("OuterCraft: " + column.body().name() + " face " + column.face()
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
