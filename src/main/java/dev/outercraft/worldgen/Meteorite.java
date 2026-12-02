package dev.outercraft.worldgen;

import org.jspecify.annotations.Nullable;

/**
 * What a meteorite is made of, as pure math: a lumpy ball whose core came through unmelted (raw iron,
 * copper and gold) inside a rind the impact smelted and fused (iron, copper and gold blocks and coal
 * blocks among magma, obsidian and blackstone), now and then with a diamond block at its heart.
 *
 * <p>Two kinds: live impacts (6c.3 milestone 4) bring down the rich kind; the ones buried under craters'
 * middles since the world began are leaner, worn down over the ages, most of their core plain ore with
 * only some blocks of raw metal, less metal in their rind, and a diamond at the heart half as often
 * (asked for on 2026-12-01: Pebble's craters gave far too much).
 */
public final class Meteorite {
	/** The unsmelted core reaches this share of the radius. */
	static final double CORE = 0.6;
	/** How lumpy the ball is, as a share of its radius either way. */
	private static final double LUMPS = 0.12;
	/** The chance a live impact's meteorite has a diamond block at its heart. */
	static final double DIAMOND = 0.2;
	/** The chance a crater's buried meteorite has one. */
	static final double BURIED_DIAMOND = 0.1;

	public enum Material {
		RAW_IRON_BLOCK,
		RAW_COPPER_BLOCK,
		RAW_GOLD_BLOCK,
		IRON_ORE,
		COPPER_ORE,
		GOLD_ORE,
		IRON_BLOCK,
		COPPER_BLOCK,
		GOLD_BLOCK,
		COAL_BLOCK,
		MAGMA,
		OBSIDIAN,
		BLACKSTONE,
		DIAMOND_BLOCK;

		/** Whether this is from the unsmelted core. */
		public boolean raw() {
			return this == RAW_IRON_BLOCK || this == RAW_COPPER_BLOCK || this == RAW_GOLD_BLOCK || ore();
		}

		/** Whether this is plain ore (a buried meteorite's core, mostly). */
		public boolean ore() {
			return this == IRON_ORE || this == COPPER_ORE || this == GOLD_ORE;
		}

		/** Whether this is a block of metal, raw or smelted. */
		public boolean metal() {
			return this == RAW_IRON_BLOCK || this == RAW_COPPER_BLOCK || this == RAW_GOLD_BLOCK || this == IRON_BLOCK || this == COPPER_BLOCK || this == GOLD_BLOCK;
		}
	}

	private Meteorite() {
	}

	/**
	 * What fills a block cell of a meteorite, or null where the cell is outside it.
	 *
	 * @param dx the cell's middle less the meteorite's middle
	 * @param radius the meteorite's radius
	 * @param seed the meteorite's own seed
	 * @param bx the cell (for the mix, which is fixed per cell)
	 * @param buried a crater's meteorite, there since the world began (the leaner kind), not a live impact's
	 */
	public static @Nullable Material at(double dx, double dy, double dz, double radius, long seed, int bx, int by, int bz, boolean buried) {
		long h = PlanetUnderground.hash(seed, bx, by, bz);
		double out = Math.sqrt(dx * dx + dy * dy + dz * dz) / radius + LUMPS * (2 * PlanetUnderground.unit(h * 7 + 3) - 1);

		if (out > 1) {
			return null;
		}

		double roll = PlanetUnderground.unit(h);

		if (out < CORE) {
			// In the cell at the very heart, sometimes a diamond block.
			if (Math.abs(dx) <= 0.5 && Math.abs(dy) <= 0.5 && Math.abs(dz) <= 0.5
					&& PlanetUnderground.unit(PlanetUnderground.hash(seed, 0, 0, 0)) < (buried ? BURIED_DIAMOND : DIAMOND)) {
				return Material.DIAMOND_BLOCK;
			}

			if (buried) {
				return roll < 0.15 ? Material.RAW_IRON_BLOCK : roll < 0.22 ? Material.RAW_COPPER_BLOCK : roll < 0.25 ? Material.RAW_GOLD_BLOCK
						: roll < 0.7 ? Material.IRON_ORE : roll < 0.88 ? Material.COPPER_ORE : Material.GOLD_ORE;
			}

			return roll < 0.62 ? Material.RAW_IRON_BLOCK : roll < 0.88 ? Material.RAW_COPPER_BLOCK : Material.RAW_GOLD_BLOCK;
		}

		if (buried) {
			return roll < 0.35 ? Material.BLACKSTONE : roll < 0.55 ? Material.OBSIDIAN : roll < 0.72 ? Material.MAGMA : roll < 0.9 ? Material.COAL_BLOCK
					: roll < 0.95 ? Material.IRON_BLOCK : roll < 0.98 ? Material.COPPER_BLOCK : Material.GOLD_BLOCK;
		}

		return roll < 0.33 ? Material.BLACKSTONE : roll < 0.51 ? Material.OBSIDIAN : roll < 0.66 ? Material.MAGMA : roll < 0.74 ? Material.COAL_BLOCK
				: roll < 0.87 ? Material.IRON_BLOCK : roll < 0.95 ? Material.COPPER_BLOCK : Material.GOLD_BLOCK;
	}
}
