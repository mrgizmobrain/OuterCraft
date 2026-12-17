package dev.outercraft.galaxy;

/**
 * The galaxies of a world (Phase 7f, asked for on 2026-12-10: "The end dimension, you will be able to go between
 * different galaxies"): home's, number 0, in the world's own dimensions, and endlessly many others, each in dimensions
 * of its own made the first time anyone reaches it through the End.
 */
public final class Galaxies {
	private Galaxies() {
	}

	/** A galaxy's three dimensions: its stars' and planets' (the universe), its Nether, and its End. */
	public enum Part {
		UNIVERSE("universe"), NETHER("nether"), END("end");

		private final String path;

		Part(String path) {
			this.path = path;
		}
	}

	/** What a dimension is: which galaxy's (0 home's) and which of its parts; null for a dimension of no galaxy. */
	public record Place(int galaxy, Part part) {
	}

	/** The dimension of a galaxy's part: home's the game's own three; another's {@code outercraft:galaxy_<n>/<part>}. */
	public static net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key(int galaxy, Part part) {
		if (galaxy == 0) {
			return switch (part) {
				case UNIVERSE -> net.minecraft.world.level.Level.OVERWORLD;
				case NETHER -> net.minecraft.world.level.Level.NETHER;
				case END -> net.minecraft.world.level.Level.END;
			};
		}

		return net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dev.outercraft.OuterCraft.id("galaxy_" + galaxy + "/" + part.path));
	}

	/** Which galaxy and part a dimension is (on the server and on clients alike), or null. */
	public static @org.jspecify.annotations.Nullable Place place(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
		if (dimension == net.minecraft.world.level.Level.OVERWORLD) {
			return new Place(0, Part.UNIVERSE);
		}

		if (dimension == net.minecraft.world.level.Level.NETHER) {
			return new Place(0, Part.NETHER);
		}

		if (dimension == net.minecraft.world.level.Level.END) {
			return new Place(0, Part.END);
		}

		net.minecraft.resources.Identifier id = dimension.identifier();
		String path = id.getPath();
		int slash = path.indexOf('/');

		if (!id.getNamespace().equals(dev.outercraft.OuterCraft.MOD_ID) || !path.startsWith("galaxy_") || slash < 0) {
			return null;
		}

		try {
			int galaxy = Integer.parseInt(path.substring("galaxy_".length(), slash));
			String rest = path.substring(slash + 1);

			for (Part part : Part.values()) {
				if (part.path.equals(rest)) {
					return galaxy > 0 ? new Place(galaxy, part) : null;
				}
			}
		} catch (NumberFormatException e) {
			return null;
		}

		return null;
	}

	/** Which galaxy a level is in: 0 for home's (and for any level of none). */
	public static int number(net.minecraft.world.level.@org.jspecify.annotations.Nullable Level level) {
		Place place = level == null ? null : place(level.dimension());
		return place == null ? 0 : place.galaxy();
	}

	/** Whether a level is some galaxy's Nether (home's, the game's own, or another's). */
	public static boolean isNether(net.minecraft.world.level.@org.jspecify.annotations.Nullable Level level) {
		Place place = level == null ? null : place(level.dimension());
		return place != null && place.part() == Part.NETHER;
	}

	/** Whether a level is some galaxy's End. */
	public static boolean isEnd(net.minecraft.world.level.@org.jspecify.annotations.Nullable Level level) {
		Place place = level == null ? null : place(level.dimension());
		return place != null && place.part() == Part.END;
	}

	/** The seed every galaxy's shape in a world comes from ({@link GalaxyShape#of}), from the world's seed. */
	public static long shapeSeed(long worldSeed) {
		return mix(worldSeed ^ 0x5348415045534545L);
	}

	/** The seed galaxy {@code number}'s arrival system is made from, as home's is from the world's seed; home's is the world's. */
	public static long systemSeed(long worldSeed, int number) {
		return number == 0 ? worldSeed : mix(worldSeed + 0x9E3779B97F4A7C15L * number);
	}

	/**
	 * The universe of the galaxy a level is in, for what runs in it: a universe dimension's own; null for any other
	 * level of home's galaxy (its Nether and End), whose universe is the one played in.
	 */
	public static dev.outercraft.universe.@org.jspecify.annotations.Nullable Universe universeOf(net.minecraft.world.level.@org.jspecify.annotations.Nullable Level level) {
		dev.outercraft.universe.Universe own = dev.outercraft.universe.UniverseDimension.of(level);

		if (own != null || level == null) {
			return own;
		}

		Place place = place(level.dimension());

		if (place == null) {
			return null;
		}

		int galaxy = place.galaxy();

		if (level instanceof net.minecraft.server.level.ServerLevel server) {
			net.minecraft.server.level.ServerLevel universe = server.getServer().getLevel(key(galaxy, Part.UNIVERSE));
			return universe == null ? null : dev.outercraft.universe.UniverseDimension.of(universe);
		}

		// A client in another galaxy's Nether or End: the universe it was told of.
		dev.outercraft.universe.Universe told = dev.outercraft.universe.Universe.layout();
		return told.galaxy() == galaxy ? told : null;
	}

	private static long mix(long seed) {
		long z = seed;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}
}
