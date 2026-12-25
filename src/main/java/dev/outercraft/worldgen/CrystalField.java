package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;

/**
 * Phase 8f: a world rich in metals has fields of crystal on its ground ({@link PlanetTraits.Feature#CRYSTALS}). In some
 * cells of the cube's surface lies a round field, its ground calcite and amethyst, crystal spires standing in it
 * (amethyst, quartz, calcite or tinted glass, tallest toward its middle), glowing amethyst clusters on its ground and atop
 * its amethyst spires. The richer the world, the more fields.
 *
 * <p>Pure math, safe from any thread; the chunk generator places the blocks.
 */
public final class CrystalField {
	/** What a spire is of. */
	public enum Crystal {
		AMETHYST, QUARTZ, CALCITE, TINTED_GLASS
	}

	/** A field: its middle on the cube's surface (body coordinates), how wide, and its own seed. */
	public record Spot(double x, double y, double z, double radius, long seed) {
		/** How far in a point is, 1 at the middle, 0 at the edge. */
		double inside(double sx, double sy, double sz) {
			double dx = sx - x, dy = sy - y, dz = sz - z;
			return Math.max(0, 1 - Math.sqrt(dx * dx + dy * dy + dz * dz) / radius);
		}
	}

	/** The cells fields are in (blocks), the share of cells with one at Cradle's richness, and how wide fields are. */
	static final double CELL = 72, CHANCE = 0.3, NARROWEST = 10, WIDEST = 22;
	/** Spires: their cells (blocks), the share holding one at a field's middle, how wide and tall. */
	static final double SPIRE_CELL = 5, SPIRE_CHANCE = 0.45, SPIRE_NARROWEST = 0.8, SPIRE_WIDEST = 2.1, SPIRE_LOWEST = 3, SPIRE_TALLEST = 14;
	/** The share of a field's ground with a glowing cluster on it. */
	static final double CLUSTERS = 0.06;

	private static final Map<BodySpec, CrystalField> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final int r;
	private final long seed;
	private final double chance;

	/** A world's fields, the richer it is in metals ({@link PlanetTraits#metals}) the more of them. */
	public static CrystalField of(BodySpec body, PlanetTraits world) {
		return CACHE.computeIfAbsent(body, b -> new CrystalField(b, world.metals()));
	}

	CrystalField(BodySpec body, double metals) {
		this.r = body.halfWidth();
		this.seed = body.seed() ^ 0xC2_75_7A15L;
		this.chance = Math.clamp(CHANCE * (0.6 + 0.6 * (metals - 1)), 0.15, 0.65);
	}

	/** The field a point of the cube's surface is in, or null. */
	public @Nullable Spot spotAt(double sx, double sy, double sz) {
		for (long cell : GroundDensity.nearCells(sx, sy, sz, CELL)) {
			long hash = GroundDensity.mix(cell ^ seed);

			if (GroundDensity.unit(hash, 0) >= chance) {
				continue;
			}

			double[] c = GroundDensity.cellPoint(cell, hash, CELL, r);
			double radius = NARROWEST + (WIDEST - NARROWEST) * GroundDensity.unit(hash, 4);
			double dx = sx - c[0], dy = sy - c[1], dz = sz - c[2];

			if (dx * dx + dy * dy + dz * dz < radius * radius) {
				return new Spot(c[0], c[1], c[2], radius, hash);
			}
		}

		return null;
	}

	/** A spire over a point of a field: how many blocks tall (0 for none) and of what. */
	public record Spire(int height, Crystal crystal) {
		static final Spire NONE = new Spire(0, Crystal.AMETHYST);
	}

	/** The spire standing over a point of a field, if any (the tallest of those it is in). */
	public Spire spireAt(Spot spot, double sx, double sy, double sz) {
		double inside = spot.inside(sx, sy, sz);

		if (inside <= 0) {
			return Spire.NONE;
		}

		Spire best = Spire.NONE;

		for (long cell : GroundDensity.nearCells(sx, sy, sz, SPIRE_CELL)) {
			long hash = GroundDensity.mix(cell ^ spot.seed());
			double[] c = GroundDensity.cellPoint(cell, hash, SPIRE_CELL, r);
			double there = spot.inside(c[0], c[1], c[2]);

			if (GroundDensity.unit(hash, 0) >= SPIRE_CHANCE * there) {
				continue;
			}

			double wide = SPIRE_NARROWEST + (SPIRE_WIDEST - SPIRE_NARROWEST) * GroundDensity.unit(hash, 4);
			double dx = sx - c[0], dy = sy - c[1], dz = sz - c[2], d = Math.sqrt(dx * dx + dy * dy + dz * dz);

			if (d >= wide) {
				continue;
			}

			double tall = (SPIRE_LOWEST + (SPIRE_TALLEST - SPIRE_LOWEST) * GroundDensity.unit(hash, 5)) * (0.4 + 0.6 * there);
			// Tapering to a point.
			int height = (int) Math.round(tall * (1 - d / wide * 0.7));

			if (height > best.height()) {
				double roll = GroundDensity.unit(hash, 6);
				best = new Spire(height, roll < 0.45 ? Crystal.AMETHYST : roll < 0.7 ? Crystal.QUARTZ : roll < 0.85 ? Crystal.CALCITE : Crystal.TINTED_GLASS);
			}
		}

		return best;
	}

	/** A roll from 0 to 1 for one block cell of a field (for its ground's mix and its clusters). */
	public static double roll(Spot spot, int bx, int by, int bz, int which) {
		return GroundDensity.unit(GroundDensity.mix(spot.seed() ^ PlanetUnderground.hash(which, bx, by, bz)), which);
	}
}
