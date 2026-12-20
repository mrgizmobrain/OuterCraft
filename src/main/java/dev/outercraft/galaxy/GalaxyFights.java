package dev.outercraft.galaxy;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.levelgen.feature.EndSpikeFeature;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.outercraft.OuterCraft;
import dev.outercraft.mixin.EnderDragonFightAccessor;
import dev.outercraft.universe.UniverseDimension;

/**
 * Each other galaxy's dragon, on its island in home's End (asked for on 2026-12-17: the islands that stand for other
 * galaxies, with their dragons, "within the normal end amongst the outer end islands"; see {@link GalaxyIslands}). Once
 * the ways are open ({@link GalaxyGate}, home's dragon dead), the first time anyone comes within {@link #WAKES} of a
 * galaxy's island its fight begins: the game's own ({@link EnderDragonFight}), centered on the island, its obsidian
 * spikes and crystals put up round it as round home's, its exit portal's frame at its middle and its dragon over it.
 * Killed, its exit portal opens, and leads into that galaxy (see EndPortalBlockMixin). Each fight is kept in home's End's
 * saved data, by its galaxy's number.
 *
 * <p>The game's fight is made for one dragon at the End's middle; for one elsewhere, it is told to keep its chunks,
 * count its crystals and find its dragon round its own middle (EnderDragonFightMixin), its dragon flies round there
 * (EnderDragonMixin), and it opens no End gateways.
 */
public final class GalaxyFights extends SavedData {
	/** How near a galaxy's island's middle (blocks, across) someone has to come for its fight to begin. */
	public static final double WAKES = 300;
	/** How near (blocks, across) its exit portal's a galaxy's End portal is taken to be. */
	public static final double PORTAL_REACH = 64;

	private static final Codec<GalaxyFights> CODEC = Codec.unboundedMap(Codec.STRING, EnderDragonFight.CODEC).xmap(map -> {
		GalaxyFights fights = new GalaxyFights();
		map.forEach((key, fight) -> fights.fights.put(Integer.parseInt(key), fight));
		return fights;
	}, fights -> {
		Map<String, EnderDragonFight> map = new HashMap<>();
		fights.fights.forEach((number, fight) -> map.put(Integer.toString(number), fight));
		return map;
	});

	public static final SavedDataType<GalaxyFights> TYPE = new SavedDataType<>(OuterCraft.id("galaxy_fights"), GalaxyFights::new, CODEC,
			// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	/** Each galaxy's fight, by its number, once begun. */
	private final Map<Integer, EnderDragonFight> fights = new HashMap<>();
	/** Those set going on this server (their level and middle given), since it started. */
	private final Set<Integer> going = new HashSet<>();

	private GalaxyFights() {
	}

	@Override
	public boolean isDirty() {
		// Each fight keeps whether it has changed itself.
		return super.isDirty() || fights.values().stream().anyMatch(SavedData::isDirty);
	}

	@Override
	public void setDirty(boolean dirty) {
		super.setDirty(dirty);

		if (!dirty) {
			fights.values().forEach(fight -> fight.setDirty(false));
		}
	}

	/** Each tick of home's End: fights begun where someone has come near, and those begun kept going. */
	public static void tick(ServerLevel level) {
		if (level.dimension() != Level.END || !UniverseDimension.is(level.getServer().overworld())) {
			return;
		}

		GalaxyFights data = of(level);
		long seed = Galaxies.shapeSeed(level.getServer().overworld().getSeed());

		if (level.getGameTime() % 20 == 0 && GalaxyGate.open(level.getServer())) {
			for (ServerPlayer player : level.players()) {
				int galaxy = GalaxyPlaces.islandNear(seed, player.getX(), player.getZ(), WAKES);

				if (galaxy > 0 && !player.isSpectator() && !data.fights.containsKey(galaxy)) {
					data.begin(level, seed, galaxy);
				}
			}
		}

		data.fights.forEach((galaxy, fight) -> {
			if (data.going.add(galaxy)) {
				fight.init(level, seed ^ galaxy, origin(seed, galaxy));
			}

			fight.tick();
		});
	}

	/** Galaxy {@code galaxy}'s fight's middle: its island's, at the bottom of the world (as the game's own is at 0, 0, 0). */
	public static BlockPos origin(long seed, int galaxy) {
		Vector3d place = GalaxyPlaces.place(seed, galaxy, new Vector3d());
		return new BlockPos((int) Math.round(place.x), 0, (int) Math.round(place.z));
	}

	/** Its fight begun: its spikes and crystals put up, its exit portal's frame laid, and (as it ticks) its dragon called. */
	private void begin(ServerLevel level, long seed, int galaxy) {
		BlockPos origin = origin(seed, galaxy);
		// Its middle's chunk made first: its exit portal is laid by the height there, and one not loaded has the world's bottom's.
		level.getChunk(origin.getX() >> 4, origin.getZ() >> 4);
		EnderDragonFight fight = new EnderDragonFight(false, false, false, Optional.empty(), 0, Optional.empty(), Optional.empty(), List.of(), List.of());
		fights.put(galaxy, fight);
		going.add(galaxy);
		fight.init(level, seed ^ galaxy, origin);
		spikes(level, origin);
		((EnderDragonFightAccessor) fight).outercraft$spawnExitPortal(false);
		setDirty();
		OuterCraft.LOGGER.info("Galaxy {}'s dragon wakes, on its island at {}", galaxy, origin.toShortString());
	}

	/** The game's own spikes round home's island, put up round another's middle, each with its crystal. */
	private static void spikes(ServerLevel level, BlockPos origin) {
		List<EndSpikeFeature.EndSpike> spikes = moved(EndSpikeFeature.getSpikesForLevel(level), origin);
		EndSpikeFeature feature = new EndSpikeFeature(spikes, false, Optional.empty());
		RandomSource random = RandomSource.create(level.getSeed() ^ origin.asLong());

		for (EndSpikeFeature.EndSpike spike : spikes) {
			feature.place(level, level.getChunkSource().getGenerator(), random, new BlockPos(spike.getCenterX(), 0, spike.getCenterZ()));
		}
	}

	/** Spikes as round the End's middle, moved to round {@code origin}. */
	public static List<EndSpikeFeature.EndSpike> moved(List<EndSpikeFeature.EndSpike> spikes, BlockPos origin) {
		if (origin.getX() == 0 && origin.getZ() == 0) {
			return spikes;
		}

		return spikes.stream().map(spike -> new EndSpikeFeature.EndSpike(spike.getCenterX() + origin.getX(), spike.getCenterZ() + origin.getZ(), spike.getRadius(),
				spike.getHeight(), spike.isGuarded())).toList();
	}

	/** The galaxy whose island an exit portal at {@code pos} in home's End is on, or 0 (home's own, or none). */
	public static int portalGalaxy(ServerLevel level, BlockPos pos) {
		if (level.dimension() != Level.END || !UniverseDimension.is(level.getServer().overworld())) {
			return 0;
		}

		long seed = Galaxies.shapeSeed(level.getServer().overworld().getSeed());
		return GalaxyPlaces.islandNear(seed, pos.getX(), pos.getZ(), PORTAL_REACH);
	}

	/** A galaxy's fight in home's End, if begun. */
	public static @Nullable EnderDragonFight fight(MinecraftServer server, int galaxy) {
		ServerLevel end = server.getLevel(Level.END);
		return end == null ? null : of(end).fights.get(galaxy);
	}

	/** Whether a galaxy's dragon has been killed (its exit portal open). */
	public static boolean killed(MinecraftServer server, int galaxy) {
		EnderDragonFight fight = fight(server, galaxy);
		return fight != null && fight.hasPreviouslyKilledDragon();
	}

	/**
	 * A dragon in home's End that knows no fight (as each is, loaded again with the world): its galaxy's, if it is one's,
	 * told its fight and where it is (neither is saved with it).
	 */
	public static void adopt(ServerLevel level, EnderDragon dragon) {
		if (level.dimension() != Level.END) {
			return;
		}

		UUID id = dragon.getUUID();
		long seed = Galaxies.shapeSeed(level.getServer().overworld().getSeed());

		of(level).fights.forEach((galaxy, fight) -> {
			if (id.equals(fight.dragonUUID())) {
				dragon.setDragonFight(fight);
				dragon.setFightOrigin(origin(seed, galaxy));
			}
		});
	}

	/** The fight whose island a place in home's End is on (for its crystals), or null. */
	public static @Nullable EnderDragonFight fightAt(ServerLevel level, double x, double z) {
		if (level.dimension() != Level.END || !UniverseDimension.is(level.getServer().overworld())) {
			return null;
		}

		int galaxy = GalaxyPlaces.islandNear(Galaxies.shapeSeed(level.getServer().overworld().getSeed()), x, z, WAKES);
		return galaxy > 0 ? of(level).fights.get(galaxy) : null;
	}

	private static GalaxyFights of(ServerLevel end) {
		return end.getDataStorage().computeIfAbsent(TYPE);
	}
}
