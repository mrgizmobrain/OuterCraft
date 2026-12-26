package dev.outercraft.environment;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.advancement.Milestone;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Terraforming: plant life grown on a lifeless world slowly gives it air. Each body keeps how much has
 * grown on it, counted in trees ({@link Growth}): trees grown from saplings above all, and a little for
 * grass spreading, crops ripening, and flowers and moss brought up with bone meal. Only what grows
 * counts, never blocks placed by hand. A world needs {@link #TREES_PER_PATCH} grown trees for every
 * {@link #BLOCKS_PER_TREE} square blocks of its surface ({@link #treesNeeded}; three since 2026-12-21, when it was
 * asked to take about three times as much), and how far along it is ({@link #progress}, 0 to 1) sets its air:
 * <ul>
 *   <li>an airless world's air turns thin at {@link #THIN_AT}, and so does a hothouse's, whose toxic
 *       haze thins away all along;</li>
 *   <li>from {@link #WET_AT} rain falls (a desert's storms bring rain, not dust);</li>
 *   <li>at 1 the air is breathable like Cradle's, under its blue sky; animals come to grass, and a
 *       frozen world's cold, easing all along, is gone.</li>
 * </ul>
 * Every world with ground can be terraformed: scorched, hothouse, desert and frozen worlds and all
 * moons; not gas giants, nor worlds already like Cradle. Saved with the world and sent to clients.
 *
 * <p>Each galaxy's bodies are kept apart (Phase 7f): a body is known by its galaxy's number and its own
 * ({@link #key}), and what is asked of a body is asked of the galaxy being run ({@link Universe#layout()}: on a
 * server the level being ticked or the command's, on a client the one it is in).
 */
public final class Terraforming {
	/** Square blocks of surface for each grown tree needed. */
	public static final double BLOCKS_PER_TREE = 2000;
	/** Trees needed for every {@link #BLOCKS_PER_TREE} square blocks (one until 2026-12-21). */
	public static final double TREES_PER_PATCH = 3;
	/** At least this many trees, however small the world. */
	static final double FEWEST = 30;
	/** How far along an airless or toxic world's air turns thin, and rain starts to fall. */
	public static final double THIN_AT = 0.3, WET_AT = 0.5;

	/** What grows, and how many trees it counts as. */
	public enum Growth {
		/** A tree from a sapling (or an azalea, or a mangrove propagule). */
		TREE(1),
		/** A big tree from four saplings. */
		BIG_TREE(4),
		/** Grass (or mycelium) spreading onto a block of dirt: grass over all the ground one tree stands for counts as that tree. */
		GRASS(1 / BLOCKS_PER_TREE),
		/** A crop ripening, or a melon or pumpkin growing by its stem. */
		CROP(0.01),
		/** Flowers and grass, or moss, brought up by bone meal. */
		BLOOM(0.01);

		private final double trees;

		Growth(double trees) {
			this.trees = trees;
		}

		/** How many trees it counts as. */
		public double trees() {
			return trees;
		}
	}

	/** Trees' worth grown on each body, by its {@link #key} (home's as their numbers, as they always were): as last loaded or grown (server) or heard (client). */
	private static final Map<Long, Double> GROWN = new ConcurrentHashMap<>();
	/** Bodies whose growth changed since clients were last told. */
	private static final Set<Long> CHANGED = ConcurrentHashMap.newKeySet();
	/** Clients hear of changes this often at most, in ticks. */
	private static final int TELL_EVERY = 20;

	static {
		WorldMemory.ofWorld(Terraforming::forget);
	}

	private Terraforming() {
	}

	/** A body known apart from every other galaxy's: its galaxy's number in the top half, its own number in the bottom; home's is its number. */
	public static long key(int galaxy, int number) {
		return (long) galaxy << 32 | number & 0xFFFF_FFFFL;
	}

	/** The galaxy of a body's {@link #key}. */
	static int galaxyOf(long key) {
		return (int) (key >>> 32);
	}

	/**
	 * What is saved with the world: trees' worth grown on each body, home's by its number (as they always were), another
	 * galaxy's as {@code galaxy:number}. A class of its own, loaded only on a server, so the rest stays loadable in unit tests.
	 */
	private static final class Saved extends SavedData {
		private static final Codec<Saved> CODEC = Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).xmap(Saved::new, Saved::saved);

		static final SavedDataType<Saved> TYPE = new SavedDataType<>(OuterCraft.id("terraforming"), Saved::new, CODEC,
				// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
				DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

		private final Map<Long, Double> grown = new HashMap<>();

		private Saved() {
		}

		private Saved(Map<String, Double> saved) {
			saved.forEach((name, trees) -> {
				Long key = parse(name);

				if (key == null) {
					OuterCraft.LOGGER.warn("Terraforming: skipping a body saved as {}", name);
				} else {
					grown.put(key, trees);
				}
			});
		}

		private Map<String, Double> saved() {
			Map<String, Double> saved = new HashMap<>();
			grown.forEach((key, trees) -> saved.put(name(key), trees));
			return saved;
		}
	}

	/** What a body is saved as: home's by its number, another galaxy's as {@code galaxy:number}. */
	static String name(long key) {
		int galaxy = galaxyOf(key), number = (int) key;
		return galaxy == 0 ? Integer.toString(number) : galaxy + ":" + number;
	}

	/** A body's {@link #key} from what it was saved as, or null if it is not one. */
	static @Nullable Long parse(String name) {
		try {
			int colon = name.indexOf(':');
			return colon < 0 ? key(0, Integer.parseInt(name)) : key(Integer.parseInt(name.substring(0, colon)), Integer.parseInt(name.substring(colon + 1)));
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** Whether a world can be terraformed: any with ground whose air is not already like Cradle's. */
	public static boolean terraformable(@Nullable PlanetTraits world) {
		return world != null && !world.giant() && world.air() != Air.BREATHABLE;
	}

	/** Whether a kind of world can be terraformed, as worlds of that type were before Phase 8. */
	public static boolean terraformable(@Nullable PlanetType type) {
		return type != null && terraformable(type.traits());
	}

	/** How many grown trees a world needs for breathable air: {@link #TREES_PER_PATCH} per {@link #BLOCKS_PER_TREE} square blocks of its six faces. */
	public static double treesNeeded(BodySpec body) {
		double across = 2.0 * body.halfWidth();
		return Math.max(FEWEST, TREES_PER_PATCH * 6 * across * across / BLOCKS_PER_TREE);
	}

	/** Trees' worth grown on a body of the galaxy being run so far. */
	public static double grown(BodySpec body) {
		return grown(Universe.layout().galaxy(), body);
	}

	/** Trees' worth grown on a body of a galaxy so far. */
	public static double grown(int galaxy, BodySpec body) {
		return GROWN.getOrDefault(key(galaxy, body.number()), 0.0);
	}

	/** How far along a body of the galaxy being run is, 0 to 1: 0 for one that cannot be terraformed. */
	public static double progress(BodySpec body) {
		return progress(Universe.layout().galaxy(), body);
	}

	/** How far along a body of a galaxy is, 0 to 1. */
	public static double progress(int galaxy, BodySpec body) {
		Double trees = GROWN.get(key(galaxy, body.number()));
		return trees == null ? 0 : Math.min(1, trees / treesNeeded(body));
	}

	/** A world's air this far along. */
	public static Air air(PlanetTraits world, double progress) {
		if (!terraformable(world)) {
			return world.air();
		}

		if (progress >= 1) {
			return Air.BREATHABLE;
		}

		return progress >= THIN_AT ? Air.THIN : world.air();
	}

	/** {@link #air(PlanetTraits, double)} of a kind of world. */
	public static Air air(PlanetType type, double progress) {
		return air(type.traits(), progress);
	}

	/**
	 * How dense a world's air is this far along (see {@link Air#density}): an airless world's from thin
	 * once it has any, thin air thickening toward Cradle's and a hothouse's thinning toward it.
	 */
	public static double density(PlanetTraits world, double progress) {
		double own = world.airDensity();

		if (!terraformable(world)) {
			return own;
		}

		double p = Math.clamp(progress, 0, 1);

		if (own == 0) {
			return p < THIN_AT ? 0 : Air.THIN.density() + (1 - Air.THIN.density()) * (p - THIN_AT) / (1 - THIN_AT);
		}

		return own + (1 - own) * p;
	}

	/** {@link #density(PlanetTraits, double)} of a kind of world. */
	public static double density(PlanetType type, double progress) {
		return density(type.traits(), progress);
	}

	/**
	 * How much of a world's toxic haze is left this far along: as poisonous as its air is at first (all of a
	 * hothouse's), none once breathable; none where its air is clean.
	 */
	public static double haze(@Nullable PlanetTraits world, double progress) {
		return world == null ? 0 : world.toxicity() * (1 - Math.clamp(progress, 0, 1));
	}

	/** {@link #haze(PlanetTraits, double)} of a kind of world. */
	public static double haze(PlanetType type, double progress) {
		return haze(type.traits(), progress);
	}

	/**
	 * How far a hazy world's haze has cleared at a place in the universe dimension, 0 to 1: as far its
	 * orange sky, fog and clouds turn Cradle's colors. 0 anywhere else.
	 */
	public static double cleared(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);
		PlanetTraits world = frame == null || !frame.isFace() ? null : PlanetTraits.of(frame.body());

		if (world == null || !world.hazy()) {
			return 0;
		}

		return Math.clamp(progress(frame.body()), 0, 1);
	}

	/** Whether rain falls on a terraformed world this far along, wherever its ground's own climate has none. */
	public static boolean wet(@Nullable PlanetTraits world, double progress) {
		return terraformable(world) && progress >= WET_AT;
	}

	/** {@link #wet(PlanetTraits, double)} of a kind of world. */
	public static boolean wet(PlanetType type, double progress) {
		return wet(type.traits(), progress);
	}

	/** How much of a frozen world's cold is left this far along. */
	public static double cold(double progress) {
		return 1 - Math.clamp(progress, 0, 1);
	}

	/** Whether animals come to a world this far along: one terraformed all the way. */
	public static boolean welcomesAnimals(@Nullable PlanetTraits world, double progress) {
		return terraformable(world) && progress >= 1;
	}

	/** {@link #welcomesAnimals(PlanetTraits, double)} of a kind of world. */
	public static boolean welcomesAnimals(PlanetType type, double progress) {
		return welcomesAnimals(type.traits(), progress);
	}

	/** On the server: something grew at a place. It counts on a face of a world that can be terraformed. */
	public static void grew(ServerLevel level, BlockPos pos, Growth growth) {
		Universe universe = UniverseDimension.of(level);

		if (universe == null) {
			return;
		}

		Frame frame = universe.frameAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);

		if (frame != null && frame.isFace() && terraformable(PlanetTraits.of(frame.body()))) {
			add(level.getServer(), universe.galaxy(), frame.body(), growth.trees());

			if (growth == Growth.TREE || growth == Growth.BIG_TREE) {
				Milestones.reachOn(level.getServer(), universe.galaxy(), frame.body(), Milestone.TREE_GROWN);
			}
		}
	}

	/** On the server: adds trees' worth grown on a body of a galaxy (up to all it needs). */
	static void add(MinecraftServer server, int galaxy, BodySpec body, double trees) {
		PlanetTraits world = PlanetTraits.of(body);

		if (world == null || !terraformable(world)) {
			return;
		}

		double need = treesNeeded(body), before = grown(galaxy, body);
		put(server, galaxy, body, world, Math.min(need, before + trees));
	}

	/**
	 * On the server: sets how far along a body of the galaxy being run is, 0 to 1 (as {@code /oc terraform} does). False
	 * for a body that cannot be terraformed.
	 */
	public static boolean set(MinecraftServer server, BodySpec body, double progress) {
		return set(server, Universe.layout().galaxy(), body, progress);
	}

	/** On the server: sets how far along a body of a galaxy is, 0 to 1. False for a body that cannot be terraformed. */
	public static boolean set(MinecraftServer server, int galaxy, BodySpec body, double progress) {
		PlanetTraits world = PlanetTraits.of(body);

		if (world == null || !terraformable(world)) {
			return false;
		}

		put(server, galaxy, body, world, Math.clamp(progress, 0, 1) * treesNeeded(body));
		return true;
	}

	private static void put(MinecraftServer server, int galaxy, BodySpec body, PlanetTraits world, double trees) {
		double need = treesNeeded(body), before = grown(galaxy, body);

		if (trees == before) {
			return;
		}

		long key = key(galaxy, body.number());
		Saved data = data(server);
		data.grown.put(key, trees);
		data.setDirty();
		GROWN.put(key, trees);
		CHANGED.add(key);
		Component news = news(body.name(), world, before / need, trees / need);

		if (news != null) {
			// Told to those in that galaxy (its universe, Nether and End), whose worlds they are.
			server.getPlayerList().getPlayers().stream().filter(player -> Galaxies.number(player.level()) == galaxy)
					.forEach(player -> player.sendSystemMessage(news));
		}

		if (before < WET_AT * need && trees >= WET_AT * need) {
			Milestones.reachOn(server, galaxy, body, Milestone.RAIN_MADE);
		}

		if (before < need && trees >= need) {
			Milestones.reachOn(server, galaxy, body, Milestone.GOOD_AIR_MADE);
		}
	}

	/** What everyone is told when a world's air passes a stage on the way up, or null if it passed none. */
	static @Nullable Component news(String name, PlanetTraits world, double before, double after) {
		String stage = before < 1 && after >= 1 ? "breathable" : before < WET_AT && after >= WET_AT ? "rain"
				: before < THIN_AT && after >= THIN_AT && air(world, before) != Air.THIN ? "thin" : null;
		return stage == null ? null : Component.translatable("outercraft.terraformed." + stage, name).withStyle(ChatFormatting.GREEN);
	}

	/** {@link #news(String, PlanetTraits, double, double)} of a kind of world. */
	static @Nullable Component news(String name, PlanetType type, double before, double after) {
		return news(name, type.traits(), before, after);
	}

	/** Once a server tick: tells every client what changed, once a second at most. */
	public static void tick(MinecraftServer server) {
		if (CHANGED.isEmpty() || server.getTickCount() % TELL_EVERY != 0) {
			return;
		}

		Map<Long, Double> news = new HashMap<>();

		for (Long key : Set.copyOf(CHANGED)) {
			CHANGED.remove(key);
			news.put(key, GROWN.getOrDefault(key, 0.0));
		}

		TerraformingPayload payload = new TerraformingPayload(news);
		server.getPlayerList().getPlayers().forEach(player -> ServerPlayNetworking.send(player, payload));
	}

	/** Everything grown so far, for a client arriving. */
	public static TerraformingPayload everything() {
		return new TerraformingPayload(Map.copyOf(GROWN));
	}

	/** On the client: what the server says has grown, by body {@link #key}. */
	public static void heard(Map<Long, Double> news) {
		GROWN.putAll(news);
	}

	/** When the server starts: picks up the saved state. */
	public static void load(MinecraftServer server) {
		forget();
		GROWN.putAll(data(server).grown);
	}

	public static void forget() {
		GROWN.clear();
		CHANGED.clear();
	}

	private static Saved data(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(Saved.TYPE);
	}
}
