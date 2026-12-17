package dev.outercraft.environment;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Terraforming: plant life grown on a lifeless world slowly gives it air. Each body keeps how much has
 * grown on it, counted in trees ({@link Growth}): trees grown from saplings above all, and a little for
 * grass spreading, crops ripening, and flowers and moss brought up with bone meal. Only what grows
 * counts, never blocks placed by hand. A world needs one grown tree for every {@link #BLOCKS_PER_TREE}
 * square blocks of its surface ({@link #treesNeeded}), and how far along it is ({@link #progress}, 0 to
 * 1) sets its air:
 * <ul>
 *   <li>an airless world's air turns thin at {@link #THIN_AT}, and so does a hothouse's, whose toxic
 *       haze thins away all along;</li>
 *   <li>from {@link #WET_AT} rain falls (a desert's storms bring rain, not dust);</li>
 *   <li>at 1 the air is breathable like Cradle's, under its blue sky; animals come to grass, and a
 *       frozen world's cold, easing all along, is gone.</li>
 * </ul>
 * Every world with ground can be terraformed: scorched, hothouse, desert and frozen worlds and all
 * moons; not gas giants, nor worlds already like Cradle. Saved with the world and sent to clients.
 */
public final class Terraforming {
	/** Square blocks of surface for each grown tree needed. */
	public static final double BLOCKS_PER_TREE = 2000;
	/** At least this many trees, however small the world. */
	static final double FEWEST = 10;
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

	/** Trees' worth grown on each body, by its number (home's as they always were): as last loaded or grown (server) or heard (client). */
	private static final Map<Integer, Double> GROWN = new ConcurrentHashMap<>();
	/** Bodies whose growth changed since clients were last told. */
	private static final Set<Integer> CHANGED = ConcurrentHashMap.newKeySet();
	/** Clients hear of changes this often at most, in ticks. */
	private static final int TELL_EVERY = 20;

	private Terraforming() {
	}

	/**
	 * What is saved with the world: trees' worth grown on each body, by its number (home's as they always were). A class of its own,
	 * loaded only on a server, so the rest stays loadable in unit tests.
	 */
	private static final class Saved extends SavedData {
		private static final Codec<Saved> CODEC = Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).xmap(Saved::new, Saved::saved);

		static final SavedDataType<Saved> TYPE = new SavedDataType<>(OuterCraft.id("terraforming"), Saved::new, CODEC,
				// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
				DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

		private final Map<Integer, Double> grown = new HashMap<>();

		private Saved() {
		}

		private Saved(Map<String, Double> saved) {
			saved.forEach((index, trees) -> {
				try {
					grown.put(Integer.parseInt(index), trees);
				} catch (NumberFormatException e) {
					OuterCraft.LOGGER.warn("Terraforming: skipping a body saved as {}", index);
				}
			});
		}

		private Map<String, Double> saved() {
			Map<String, Double> saved = new HashMap<>();
			grown.forEach((index, trees) -> saved.put(Integer.toString(index), trees));
			return saved;
		}
	}

	/** Whether a type of world can be terraformed: any with ground whose air is not already like Cradle's. */
	public static boolean terraformable(@Nullable PlanetType type) {
		return type != null && type != PlanetType.GAS_GIANT && type.air() != Air.BREATHABLE;
	}

	/** How many grown trees a world needs for breathable air: one per {@link #BLOCKS_PER_TREE} square blocks of its six faces. */
	public static double treesNeeded(BodySpec body) {
		double across = 2.0 * body.halfWidth();
		return Math.max(FEWEST, 6 * across * across / BLOCKS_PER_TREE);
	}

	/** Trees' worth grown on a body so far. */
	public static double grown(BodySpec body) {
		return GROWN.getOrDefault(body.number(), 0.0);
	}

	/** How far along a body is, 0 to 1: 0 for one that cannot be terraformed. */
	public static double progress(BodySpec body) {
		// Home galaxy's planets only, for now (Phase 7f): another's are as they were made.
		if (dev.outercraft.universe.Universe.layout().galaxy() != 0) {
			return 0;
		}

		Double trees = GROWN.get(body.number());
		return trees == null ? 0 : Math.min(1, trees / treesNeeded(body));
	}

	/** A world's air this far along. */
	public static Air air(PlanetType type, double progress) {
		if (!terraformable(type)) {
			return type.air();
		}

		if (progress >= 1) {
			return Air.BREATHABLE;
		}

		return progress >= THIN_AT ? Air.THIN : type.air();
	}

	/**
	 * How dense a world's air is this far along (see {@link Air#density}): an airless world's from thin
	 * once it has any, thin air thickening toward Cradle's and a hothouse's thinning toward it.
	 */
	public static double density(PlanetType type, double progress) {
		double own = type.air().density();

		if (!terraformable(type)) {
			return own;
		}

		double p = Math.clamp(progress, 0, 1);

		if (own == 0) {
			return p < THIN_AT ? 0 : Air.THIN.density() + (1 - Air.THIN.density()) * (p - THIN_AT) / (1 - THIN_AT);
		}

		return own + (1 - own) * p;
	}

	/** How much of a hothouse's toxic haze is left this far along: all of it at first, none once breathable; none elsewhere. */
	public static double haze(PlanetType type, double progress) {
		return type == PlanetType.HOTHOUSE ? 1 - Math.clamp(progress, 0, 1) : 0;
	}

	/**
	 * How far a hothouse's haze has cleared at a place in the universe dimension, 0 to 1: as far its
	 * orange sky, fog and clouds turn Cradle's colors. 0 anywhere else.
	 */
	public static double cleared(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);

		if (frame == null || !frame.isFace() || PlanetType.of(frame.body()) != PlanetType.HOTHOUSE) {
			return 0;
		}

		return 1 - haze(PlanetType.HOTHOUSE, progress(frame.body()));
	}

	/** Whether rain falls on a terraformed world this far along, wherever its ground's own climate has none. */
	public static boolean wet(PlanetType type, double progress) {
		return terraformable(type) && progress >= WET_AT;
	}

	/** How much of a frozen world's cold is left this far along. */
	public static double cold(double progress) {
		return 1 - Math.clamp(progress, 0, 1);
	}

	/** Whether animals come to a world this far along: one terraformed all the way. */
	public static boolean welcomesAnimals(PlanetType type, double progress) {
		return terraformable(type) && progress >= 1;
	}

	/** On the server: something grew at a place. It counts on a face of a world that can be terraformed. */
	public static void grew(ServerLevel level, BlockPos pos, Growth growth) {
		if (!UniverseDimension.isHome(level)) {
			return;
		}

		Frame frame = Universe.layout().frameAt(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);

		if (frame != null && frame.isFace()) {
			add(level.getServer(), frame.body(), growth.trees());
		}
	}

	/** On the server: adds trees' worth grown on a body (up to all it needs). */
	static void add(MinecraftServer server, BodySpec body, double trees) {
		PlanetType type = PlanetType.of(body);

		if (!terraformable(type)) {
			return;
		}

		double need = treesNeeded(body), before = grown(body);
		put(server, body, type, Math.min(need, before + trees));
	}

	/**
	 * On the server: sets how far along a body is, 0 to 1 (as {@code /oc terraform} does). False for a body
	 * that cannot be terraformed.
	 */
	public static boolean set(MinecraftServer server, BodySpec body, double progress) {
		PlanetType type = PlanetType.of(body);

		if (!terraformable(type)) {
			return false;
		}

		put(server, body, type, Math.clamp(progress, 0, 1) * treesNeeded(body));
		return true;
	}

	private static void put(MinecraftServer server, BodySpec body, PlanetType type, double trees) {
		double need = treesNeeded(body), before = grown(body);

		if (trees == before) {
			return;
		}

		Saved data = data(server);
		data.grown.put(body.number(), trees);
		data.setDirty();
		GROWN.put(body.number(), trees);
		CHANGED.add(body.number());
		String news = news(body.name(), type, before / need, trees / need);

		if (news != null) {
			Component message = Component.literal(news).withStyle(ChatFormatting.GREEN);
			server.getPlayerList().getPlayers().forEach(player -> player.sendSystemMessage(message));
		}
	}

	/** What everyone is told when a world's air passes a stage on the way up, or null if it passed none. */
	static @Nullable String news(String name, PlanetType type, double before, double after) {
		if (before < 1 && after >= 1) {
			return "Life on " + name + " has made its air breathable.";
		}

		if (before < WET_AT && after >= WET_AT) {
			return "The air life has made on " + name + " is thick enough for rain.";
		}

		if (before < THIN_AT && after >= THIN_AT && air(type, before) != Air.THIN) {
			return "Life on " + name + " has given it thin air.";
		}

		return null;
	}

	/** Once a server tick: tells every client what changed, once a second at most. */
	public static void tick(MinecraftServer server) {
		if (CHANGED.isEmpty() || server.getTickCount() % TELL_EVERY != 0) {
			return;
		}

		Map<Integer, Double> news = new HashMap<>();

		for (Integer index : Set.copyOf(CHANGED)) {
			CHANGED.remove(index);
			news.put(index, GROWN.getOrDefault(index, 0.0));
		}

		TerraformingPayload payload = new TerraformingPayload(news);
		server.getPlayerList().getPlayers().forEach(player -> ServerPlayNetworking.send(player, payload));
	}

	/** Everything grown so far, for a client arriving. */
	public static TerraformingPayload everything() {
		return new TerraformingPayload(Map.copyOf(GROWN));
	}

	/** On the client: what the server says has grown. */
	public static void heard(Map<Integer, Double> news) {
		GROWN.putAll(news);
	}

	/** When the server starts: picks up the saved state. */
	public static void load(MinecraftServer server) {
		forget();
		GROWN.putAll(data(server).grown);
	}

	/** When the server stops, or a client leaves it: forgets everything grown. */
	public static void forget() {
		GROWN.clear();
		CHANGED.clear();
	}

	private static Saved data(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(Saved.TYPE);
	}
}
