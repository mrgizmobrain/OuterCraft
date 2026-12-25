package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.OrbitingPlot;

/**
 * The rocks of one of the asteroid belt's clusters: a handful of lumpy rocks of a few kinds, richer in
 * ore than any planet, some of ice, now and then one hollow with amethyst inside. Worked out from the
 * cluster's seed alone, in its own coordinates (offsets in blocks from its middle), with no Minecraft
 * types, so the client can draw the same rocks from afar.
 *
 * <p>Each rock's surface is a function of direction from its center ({@link #surface}), so a distant
 * model can follow it exactly.
 */
public final class AsteroidField {
	public enum Type {
		/** Gray stone with patches of andesite and tuff. */
		STONY,
		/** Basalt, smooth in patches, deepslate deep inside. */
		BASALTIC,
		/** Packed ice round a core of blue ice, flecked with stone; few ores. */
		ICY,
		/** Deepslate, twice as rich in metals. */
		METALLIC
	}

	/** What a cell of rock is made of. */
	public enum Material {
		STONE, ANDESITE, TUFF, BASALT, SMOOTH_BASALT, DEEPSLATE, PACKED_ICE, BLUE_ICE, CALCITE, AMETHYST, BUDDING_AMETHYST, HOLLOW,
		COAL_ORE, IRON_ORE, COPPER_ORE, GOLD_ORE, REDSTONE_ORE, LAPIS_ORE, DIAMOND_ORE,
		DEEPSLATE_COAL_ORE, DEEPSLATE_IRON_ORE, DEEPSLATE_COPPER_ORE, DEEPSLATE_GOLD_ORE, DEEPSLATE_REDSTONE_ORE, DEEPSLATE_LAPIS_ORE, DEEPSLATE_DIAMOND_ORE;

		public boolean isOre() {
			return ordinal() >= COAL_ORE.ordinal();
		}
	}

	/**
	 * One rock.
	 *
	 * @param x where its center is, from the cluster's middle
	 * @param radius its size before the lumps: its surface is between 0.7 and 1.3 times this from its center
	 * @param geode hollow, with amethyst inside
	 */
	public record Rock(double x, double y, double z, double radius, Type type, long seed, boolean geode) {
		/** Nothing of the rock is farther than this from its center. */
		public double bound() {
			return radius * (1 + ROUGHNESS) + 1;
		}
	}

	/** How lumpy rocks are: the surface is the radius times 1 ± this. */
	static final double ROUGHNESS = 0.3;
	/** How many lumps round a rock: the direction is sampled this far out in the noise. */
	private static final double LUMPINESS = 1.6;
	private static final int FEWEST_ROCKS = 6, MOST_ROCKS = 14;
	private static final double SMALLEST = 6, BIGGEST = 24;

	/** Ores sit in a grid of cubes this many blocks across, at most one blob per cube (finer than planets'). */
	private static final int ORE_CELL = 4;

	/** Ores with their chance per cube: about three times as much ore as the planets have. */
	private enum Ore {
		COAL(0.12, Material.COAL_ORE, Material.DEEPSLATE_COAL_ORE, false),
		COPPER(0.10, Material.COPPER_ORE, Material.DEEPSLATE_COPPER_ORE, true),
		IRON(0.15, Material.IRON_ORE, Material.DEEPSLATE_IRON_ORE, true),
		LAPIS(0.03, Material.LAPIS_ORE, Material.DEEPSLATE_LAPIS_ORE, false),
		GOLD(0.05, Material.GOLD_ORE, Material.DEEPSLATE_GOLD_ORE, true),
		REDSTONE(0.05, Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE, false),
		/** Only in the cores of big rocks. */
		DIAMOND(0.04, Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE, false);

		final double chance;
		final Material plain, deep;
		final boolean metal;

		Ore(double chance, Material plain, Material deep, boolean metal) {
			this.chance = chance;
			this.plain = plain;
			this.deep = deep;
			this.metal = metal;
		}
	}

	private static final Map<OrbitingPlot, AsteroidField> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final List<Rock> rocks;
	private final Noise3 shape, patches;
	private final long oreSeed;

	private AsteroidField(OrbitingPlot plot) {
		Random random = new Random(plot.seed());
		this.shape = new Noise3(random.nextLong());
		this.patches = new Noise3(random.nextLong());
		this.oreSeed = random.nextLong();
		double grow = Math.sqrt(plot.scale());
		int wanted = FEWEST_ROCKS + random.nextInt(MOST_ROCKS - FEWEST_ROCKS + 1);
		// About one cluster in four has a geode.
		boolean geode = random.nextDouble() < 0.25;
		List<Rock> placed = new ArrayList<>();

		for (int tries = 0; tries < 400 && placed.size() < wanted; tries++) {
			double radius = (SMALLEST + (BIGGEST - SMALLEST) * Math.pow(random.nextDouble(), 2)) * grow;
			double room = plot.buildRadius() - radius * (1 + ROUGHNESS) - 2;

			if (room <= 0) {
				continue;
			}

			// Anywhere in the sphere that leaves room for the whole rock.
			double x, y, z;

			do {
				x = random.nextDouble() * 2 - 1;
				y = random.nextDouble() * 2 - 1;
				z = random.nextDouble() * 2 - 1;
			} while (x * x + y * y + z * z > 1);

			x *= room;
			y *= room;
			z *= room;
			boolean crowded = false;

			// They may touch, as some real ones do, but not run into each other much.
			for (Rock other : placed) {
				double dx = x - other.x(), dy = y - other.y(), dz = z - other.z();

				if (Math.sqrt(dx * dx + dy * dy + dz * dz) < 0.85 * (radius + other.radius())) {
					crowded = true;
					break;
				}
			}

			if (crowded) {
				continue;
			}

			Type type = Type.values()[pick(random, new double[] {0.45, 0.25, 0.18, 0.12})];
			boolean hollow = geode && radius >= 10 * grow && type != Type.ICY;
			geode &= !hollow;
			placed.add(new Rock(x, y, z, radius, type, random.nextLong(), hollow));
		}

		this.rocks = List.copyOf(placed);
	}

	public static AsteroidField of(OrbitingPlot plot) {
		return CACHE.computeIfAbsent(plot, AsteroidField::new);
	}

	public List<Rock> rocks() {
		return rocks;
	}

	/**
	 * How far a rock's surface is from its center in a direction (a unit vector): its radius, made lumpy.
	 */
	public double surface(Rock rock, double dx, double dy, double dz) {
		double lumps = shape.fbm(dx * LUMPINESS + rock.x(), dy * LUMPINESS + rock.y(), dz * LUMPINESS + rock.z(), 3);
		return rock.radius() * (1 + ROUGHNESS * Math.clamp(lumps * 1.4, -1, 1));
	}

	/** What fills the cell whose lowest corner is this offset from the cluster's middle, or null for nothing. */
	public @Nullable Material at(int x, int y, int z) {
		double cx = x + 0.5, cy = y + 0.5, cz = z + 0.5;

		for (Rock rock : rocks) {
			double dx = cx - rock.x(), dy = cy - rock.y(), dz = cz - rock.z();
			double bound = rock.bound();

			if (Math.abs(dx) > bound || Math.abs(dy) > bound || Math.abs(dz) > bound) {
				continue;
			}

			Material found = at(rock, x, y, z, dx, dy, dz);

			if (found != null) {
				return found;
			}
		}

		return null;
	}

	/** {@link #at(int, int, int)} for one rock, with the cell's middle relative to its center. */
	public @Nullable Material at(Rock rock, int x, int y, int z, double dx, double dy, double dz) {
		double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
		double s = d < 1e-9 ? rock.radius() : surface(rock, dx / d, dy / d, dz / d);

		if (d > s) {
			return null;
		}

		double share = d / s;

		if (rock.geode()) {
			if (share < 0.35) {
				return Material.HOLLOW;
			} else if (share < 0.43) {
				return PlanetUnderground.unit(PlanetUnderground.hash(rock.seed(), x, y, z)) < 0.08 ? Material.BUDDING_AMETHYST : Material.AMETHYST;
			} else if (share < 0.52) {
				return Material.CALCITE;
			} else if (share < 0.6) {
				return Material.SMOOTH_BASALT;
			}
		}

		Material base = base(rock, x, y, z, share);
		Material ore = ore(rock, x, y, z, share, base);
		return ore != null ? ore : base;
	}

	private Material base(Rock rock, int x, int y, int z, double share) {
		double patch = patches.sample(x * 0.12, y * 0.12, z * 0.12);

		return switch (rock.type()) {
			case STONY -> patch > 0.3 ? Material.ANDESITE : patch < -0.35 ? Material.TUFF : Material.STONE;
			case BASALTIC -> share < 0.6 ? Material.DEEPSLATE : patch > 0.25 ? Material.SMOOTH_BASALT : Material.BASALT;
			case ICY -> share < 0.5 ? Material.BLUE_ICE : PlanetUnderground.unit(PlanetUnderground.hash(rock.seed(), x, y, z)) < 0.04 ? Material.STONE : Material.PACKED_ICE;
			case METALLIC -> Material.DEEPSLATE;
		};
	}

	private @Nullable Material ore(Rock rock, int x, int y, int z, double share, Material base) {
		if (base == Material.PACKED_ICE || base == Material.BLUE_ICE) {
			return null;
		}

		int cx = Math.floorDiv(x, ORE_CELL), cy = Math.floorDiv(y, ORE_CELL), cz = Math.floorDiv(z, ORE_CELL);
		long h = PlanetUnderground.hash(oreSeed, cx, cy, cz);
		double roll = PlanetUnderground.unit(h);
		Ore found = null;

		for (Ore ore : Ore.values()) {
			double chance = ore.chance * (rock.type() == Type.METALLIC && ore.metal ? 2 : 1);

			if (ore == Ore.DIAMOND && (share > 0.5 || rock.radius() < 12)) {
				chance = 0;
			}

			if (roll < chance) {
				found = ore;
				break;
			}

			roll -= chance;
		}

		if (found == null) {
			return null;
		}

		double radius = 0.9 + 0.6 * PlanetUnderground.unit(h * 31 + 7);
		double room = ORE_CELL - 2 * radius;
		double ox = cx * ORE_CELL + radius + room * PlanetUnderground.unit(h * 37 + 1);
		double oy = cy * ORE_CELL + radius + room * PlanetUnderground.unit(h * 41 + 2);
		double oz = cz * ORE_CELL + radius + room * PlanetUnderground.unit(h * 43 + 3);
		double dx = x + 0.5 - ox, dy = y + 0.5 - oy, dz = z + 0.5 - oz;

		if (dx * dx + dy * dy + dz * dz > radius * radius) {
			return null;
		}

		boolean deep = base == Material.DEEPSLATE || base == Material.BASALT || base == Material.SMOOTH_BASALT;
		return deep ? found.deep : found.plain;
	}

	private static int pick(Random random, double[] chances) {
		double roll = random.nextDouble();

		for (int i = 0; i < chances.length; i++) {
			roll -= chances[i];

			if (roll < 0) {
				return i;
			}
		}

		return chances.length - 1;
	}
}
