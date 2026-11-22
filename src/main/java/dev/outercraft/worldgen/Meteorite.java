package dev.outercraft.worldgen;

import org.jspecify.annotations.Nullable;

/**
 * What a meteorite is made of, as pure math: a lumpy ball whose core came through unmelted (raw iron,
 * copper and gold) inside a rind the impact smelted and fused (iron, copper and gold blocks among
 * magma, obsidian and blackstone), now and then with a diamond block at its heart. Craters buried
 * ones under their middles; live impacts (6c.3 milestone 4) leave the same kind.
 */
public final class Meteorite {
	/** The unsmelted core reaches this share of the radius. */
	static final double CORE = 0.6;
	/** How lumpy the ball is, as a share of its radius either way. */
	private static final double LUMPS = 0.12;
	/** The chance a meteorite has a diamond block at its heart. */
	static final double DIAMOND = 0.2;

	public enum Material {
		RAW_IRON_BLOCK,
		RAW_COPPER_BLOCK,
		RAW_GOLD_BLOCK,
		IRON_BLOCK,
		COPPER_BLOCK,
		GOLD_BLOCK,
		MAGMA,
		OBSIDIAN,
		BLACKSTONE,
		DIAMOND_BLOCK;

		/** Whether this is from the unsmelted core. */
		public boolean raw() {
			return this == RAW_IRON_BLOCK || this == RAW_COPPER_BLOCK || this == RAW_GOLD_BLOCK;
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
	 */
	public static @Nullable Material at(double dx, double dy, double dz, double radius, long seed, int bx, int by, int bz) {
		long h = PlanetUnderground.hash(seed, bx, by, bz);
		double out = Math.sqrt(dx * dx + dy * dy + dz * dz) / radius + LUMPS * (2 * PlanetUnderground.unit(h * 7 + 3) - 1);

		if (out > 1) {
			return null;
		}

		double roll = PlanetUnderground.unit(h);

		if (out < CORE) {
			// In the cell at the very heart, sometimes a diamond block.
			if (Math.abs(dx) <= 0.5 && Math.abs(dy) <= 0.5 && Math.abs(dz) <= 0.5 && PlanetUnderground.unit(PlanetUnderground.hash(seed, 0, 0, 0)) < DIAMOND) {
				return Material.DIAMOND_BLOCK;
			}

			return roll < 0.62 ? Material.RAW_IRON_BLOCK : roll < 0.88 ? Material.RAW_COPPER_BLOCK : Material.RAW_GOLD_BLOCK;
		}

		return roll < 0.33 ? Material.BLACKSTONE : roll < 0.53 ? Material.OBSIDIAN : roll < 0.71 ? Material.MAGMA : roll < 0.86 ? Material.IRON_BLOCK
				: roll < 0.95 ? Material.COPPER_BLOCK : Material.GOLD_BLOCK;
	}
}
