package dev.outercraft.worldgen;

import org.jspecify.annotations.Nullable;

/**
 * What a meteorite is made of, as pure math: a lumpy ball of one kind of ore (asked for on 2026-12-21: "made up of
 * individual types of ore each, so there could be an iron meteor or a copper crater"), iron, copper, gold or coal,
 * its core come through unmelted (raw blocks of its metal among its ore, or coal ore among coal blocks) inside a
 * rind the impact smelted and fused (blocks of its metal, or of coal, among magma, obsidian and blackstone). A coal
 * one now and then has diamond ore at its heart, and rarely a diamond block in the very middle.
 *
 * <p>Two kinds: live impacts (6c.3 milestone 4) bring down the rich kind; the ones buried under craters'
 * middles since the world began are leaner, worn down over the ages, most of their core plain ore with
 * only some raw blocks, less metal in their rind, and diamonds half as often (asked for on 2026-12-01:
 * Pebble's craters gave far too much).
 */
public final class Meteorite {
	/** The unsmelted core reaches this share of the radius. */
	static final double CORE = 0.6;
	/** A coal meteorite's diamond ore, when it has some, reaches this share of the radius. */
	static final double HEART = 0.28;
	/** How lumpy the ball is, as a share of its radius either way. */
	private static final double LUMPS = 0.12;
	/** The chance a live impact's coal meteorite has diamond ore at its heart; a diamond block in its middle. */
	static final double DIAMOND_ORE = 0.5, DIAMOND = 0.12;
	/** The same for a crater's buried one. */
	static final double BURIED_DIAMOND_ORE = 0.3, BURIED_DIAMOND = 0.05;

	/** What a meteorite is of: the share of meteorites of each (iron most, gold least). */
	public enum Kind {
		IRON(0.35),
		COPPER(0.3),
		COAL(0.23),
		GOLD(0.12);

		private final double share;

		Kind(double share) {
			this.share = share;
		}
	}

	public enum Material {
		RAW_IRON_BLOCK,
		RAW_COPPER_BLOCK,
		RAW_GOLD_BLOCK,
		IRON_ORE,
		COPPER_ORE,
		GOLD_ORE,
		COAL_ORE,
		IRON_BLOCK,
		COPPER_BLOCK,
		GOLD_BLOCK,
		COAL_BLOCK,
		MAGMA,
		OBSIDIAN,
		BLACKSTONE,
		DIAMOND_ORE,
		DIAMOND_BLOCK;

		/** Whether this is from the unsmelted core (diamonds aside). */
		public boolean raw() {
			return this == RAW_IRON_BLOCK || this == RAW_COPPER_BLOCK || this == RAW_GOLD_BLOCK || ore();
		}

		/** Whether this is plain ore (a buried meteorite's core, mostly; diamond ore aside). */
		public boolean ore() {
			return this == IRON_ORE || this == COPPER_ORE || this == GOLD_ORE || this == COAL_ORE;
		}

		/** Whether this is a block of metal, raw or smelted. */
		public boolean metal() {
			return this == RAW_IRON_BLOCK || this == RAW_COPPER_BLOCK || this == RAW_GOLD_BLOCK || this == IRON_BLOCK || this == COPPER_BLOCK || this == GOLD_BLOCK;
		}

		/** Whether this is a diamond, ore or block. */
		public boolean diamond() {
			return this == DIAMOND_ORE || this == DIAMOND_BLOCK;
		}

		/** Which kind of meteorite this is of (null for what every kind has: magma, obsidian, blackstone; and diamonds, a coal one's). */
		public @Nullable Kind kind() {
			return switch (this) {
				case RAW_IRON_BLOCK, IRON_ORE, IRON_BLOCK -> Kind.IRON;
				case RAW_COPPER_BLOCK, COPPER_ORE, COPPER_BLOCK -> Kind.COPPER;
				case RAW_GOLD_BLOCK, GOLD_ORE, GOLD_BLOCK -> Kind.GOLD;
				case COAL_ORE, COAL_BLOCK -> Kind.COAL;
				default -> null;
			};
		}
	}

	private Meteorite() {
	}

	/** Which kind a meteorite (or the crater it made) is, by its seed. */
	public static Kind kind(long seed) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed, 0x5EED, 1, 3));

		for (Kind kind : Kind.values()) {
			if (roll < kind.share) {
				return kind;
			}

			roll -= kind.share;
		}

		return Kind.GOLD;
	}

	/**
	 * What fills a block cell of a meteorite, or null where the cell is outside it.
	 *
	 * @param dx the cell's middle less the meteorite's middle
	 * @param radius the meteorite's radius
	 * @param seed the meteorite's own seed (which also says its kind, see {@link #kind})
	 * @param bx the cell (for the mix, which is fixed per cell)
	 * @param buried a crater's meteorite, there since the world began (the leaner kind), not a live impact's
	 */
	public static @Nullable Material at(double dx, double dy, double dz, double radius, long seed, int bx, int by, int bz, boolean buried) {
		long h = PlanetUnderground.hash(seed, bx, by, bz);
		double middle = Math.sqrt(dx * dx + dy * dy + dz * dz) / radius;
		double out = middle + LUMPS * (2 * PlanetUnderground.unit(h * 7 + 3) - 1);

		if (out > 1) {
			return null;
		}

		Kind kind = kind(seed);
		double roll = PlanetUnderground.unit(h);

		if (out < CORE) {
			if (kind == Kind.COAL) {
				// In the cell at the very heart, rarely a diamond block; round it, now and then, diamond ore.
				if (Math.abs(dx) <= 0.5 && Math.abs(dy) <= 0.5 && Math.abs(dz) <= 0.5 && PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0xD1A0_0D5L, 3, 5, 7)) < (buried ? BURIED_DIAMOND : DIAMOND)) {
					return Material.DIAMOND_BLOCK;
				}

				if (middle < HEART && PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0x0D1A_0DE5L, 11, 13, 17)) < (buried ? BURIED_DIAMOND_ORE : DIAMOND_ORE) && roll < 0.7) {
					return Material.DIAMOND_ORE;
				}

				return roll < (buried ? 0.15 : 0.45) ? Material.COAL_BLOCK : Material.COAL_ORE;
			}

			return roll < (buried ? 0.25 : 1) ? raw(kind) : ore(kind);
		}

		// The rind: melt, and its metal (or coal) smelted into blocks.
		double fused = buried ? 0.1 : 0.29;

		if (roll < fused) {
			return smelted(kind);
		}

		double rest = (roll - fused) / (1 - fused);
		return rest < 0.46 ? Material.BLACKSTONE : rest < 0.72 ? Material.OBSIDIAN : Material.MAGMA;
	}

	private static Material raw(Kind kind) {
		return switch (kind) {
			case IRON -> Material.RAW_IRON_BLOCK;
			case COPPER -> Material.RAW_COPPER_BLOCK;
			case GOLD -> Material.RAW_GOLD_BLOCK;
			case COAL -> Material.COAL_BLOCK;
		};
	}

	private static Material ore(Kind kind) {
		return switch (kind) {
			case IRON -> Material.IRON_ORE;
			case COPPER -> Material.COPPER_ORE;
			case GOLD -> Material.GOLD_ORE;
			case COAL -> Material.COAL_ORE;
		};
	}

	private static Material smelted(Kind kind) {
		return switch (kind) {
			case IRON -> Material.IRON_BLOCK;
			case COPPER -> Material.COPPER_BLOCK;
			case GOLD -> Material.GOLD_BLOCK;
			case COAL -> Material.COAL_BLOCK;
		};
	}
}
