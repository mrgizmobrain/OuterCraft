package dev.outercraft.galaxy;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import it.unimi.dsi.fastutil.ints.IntSortedSet;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import xyz.nucleoid.fantasy.Fantasy;
import xyz.nucleoid.fantasy.RuntimeLevelConfig;

import dev.outercraft.OuterCraft;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Other galaxies' dimensions on a server (Phase 7f): made the first time anyone reaches a galaxy ({@link #level}), with
 * NucleoidMC's Fantasy, and saved with the world; the galaxies made are listed in the world's saved data, so they are
 * opened again when it is loaded ({@link #reopen}). Each galaxy has two: its universe (a universe dimension of its
 * own, laid out as home's) and its Nether (the game's Nether, laid out in layers round its own map). Its End is home's:
 * its island and dragon are among the outer islands there (since 2026-12-17; see GalaxyFights). (Ends made for
 * galaxies before then are left on disk, unopened.)
 */
public final class GalaxyWorlds extends SavedData {
	private static final Codec<GalaxyWorlds> CODEC = com.mojang.serialization.codecs.RecordCodecBuilder.create(instance -> instance.group(
			Codec.INT.listOf().fieldOf("made").forGetter(worlds -> java.util.List.copyOf(worlds.made)),
			Codec.BOOL.optionalFieldOf("opened", false).forGetter(worlds -> worlds.opened)).apply(instance, (list, opened) -> {
				GalaxyWorlds worlds = new GalaxyWorlds();
				worlds.made.addAll(list);
				worlds.opened = opened;
				return worlds;
			}));

	public static final SavedDataType<GalaxyWorlds> TYPE = new SavedDataType<>(OuterCraft.id("galaxies"), GalaxyWorlds::new, CODEC,
			// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	/** The galaxies made in this world, by number. */
	private final IntSortedSet made = new IntRBTreeSet();
	/** Whether the ways into other galaxies were opened by command (else they open with home's dragon's death). */
	private boolean opened;

	/** This server's other galaxies' levels, by number and part, once opened. */
	private static final Map<Integer, Map<Galaxies.Part, ServerLevel>> OPEN = new ConcurrentHashMap<>();

	private GalaxyWorlds() {
	}

	/**
	 * A galaxy's part's level: home's the game's own; another's, opened (and the first time, made) if it is not yet.
	 * Null in a world that is not OuterCraft's, or for a part the game has not got (a world without a Nether or End).
	 */
	public static @Nullable ServerLevel level(MinecraftServer server, int galaxy, Galaxies.Part part) {
		if (part == Galaxies.Part.END) {
			return server.getLevel(net.minecraft.world.level.Level.END);
		}

		ServerLevel level = server.getLevel(Galaxies.key(galaxy, part));

		if (level != null || galaxy == 0) {
			return level;
		}

		Map<Galaxies.Part, ServerLevel> opened = open(server, galaxy);
		return opened == null ? null : opened.get(part);
	}

	/** Whether a galaxy's dimensions are open on this server now (home's always). */
	public static boolean isOpen(int galaxy) {
		return galaxy == 0 || OPEN.containsKey(galaxy);
	}

	/** Whether a galaxy's dimensions have been made in this world. */
	public static boolean made(MinecraftServer server, int galaxy) {
		return galaxy == 0 || data(server).made.contains(galaxy);
	}

	/** Every galaxy whose dimensions have been made in this world, other than home's. */
	public static IntSortedSet allMade(MinecraftServer server) {
		return new IntRBTreeSet(data(server).made);
	}

	/** Whether the ways into other galaxies were opened by command. */
	static boolean opened(MinecraftServer server) {
		return data(server).opened;
	}

	/** Opens the ways into other galaxies, whatever home's End's dragon is doing. */
	static void open(MinecraftServer server) {
		GalaxyWorlds data = data(server);

		if (!data.opened) {
			data.opened = true;
			data.setDirty();
		}
	}

	/** When the server starts: the galaxies made before, opened again. */
	public static void reopen(MinecraftServer server) {
		if (!(server.overworld().getChunkSource().getGenerator() instanceof UniverseChunkGenerator)) {
			return;
		}

		for (int galaxy : allMade(server)) {
			open(server, galaxy);
		}
	}

	/** When the server stops: forgets its levels (Fantasy closes them). */
	public static void forget() {
		OPEN.clear();
	}

	private static synchronized @Nullable Map<Galaxies.Part, ServerLevel> open(MinecraftServer server, int galaxy) {
		Map<Galaxies.Part, ServerLevel> known = OPEN.get(galaxy);

		if (known != null) {
			return known;
		}

		ServerLevel overworld = server.overworld();

		if (!(overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator home)) {
			return null;
		}

		long seed = overworld.getSeed();
		Fantasy fantasy = Fantasy.get(server);
		Map<Galaxies.Part, ServerLevel> levels = new EnumMap<>(Galaxies.Part.class);
		UniverseChunkGenerator stars = new UniverseChunkGenerator(server.registryAccess().lookupOrThrow(Registries.BIOME), home.scale(), home.orbits(), home.rules(),
				home.layout(), galaxy);
		levels.put(Galaxies.Part.UNIVERSE, open(fantasy, galaxy, Galaxies.Part.UNIVERSE, overworld.dimensionTypeRegistration(), stars, seed));

		for (Galaxies.Part part : new Galaxies.Part[] {Galaxies.Part.NETHER}) {
			ServerLevel own = server.getLevel(Galaxies.key(0, part));

			if (own != null) {
				levels.put(part, open(fantasy, galaxy, part, own.dimensionTypeRegistration(), own.getChunkSource().getGenerator(), Galaxies.systemSeed(seed, galaxy)));
			}
		}

		OPEN.put(galaxy, levels);
		GalaxyWorlds data = data(server);

		if (data.made.add(galaxy)) {
			data.setDirty();
			OuterCraft.LOGGER.info("Galaxy {} made: {}, {} parsecs across its radius", galaxy, GalaxyShape.of(Galaxies.shapeSeed(seed), galaxy).type().withArticle(),
					Math.round(GalaxyShape.of(Galaxies.shapeSeed(seed), galaxy).radius()));
		}

		return levels;
	}

	private static ServerLevel open(Fantasy fantasy, int galaxy, Galaxies.Part part, Holder<DimensionType> type, ChunkGenerator generator, long seed) {
		RuntimeLevelConfig config = new RuntimeLevelConfig().setDimensionType(type).setGenerator(generator).setSeed(seed);
		return fantasy.getOrOpenPersistentLevel(Galaxies.key(galaxy, part).identifier(), config).asLevel();
	}

	private static GalaxyWorlds data(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}
}
