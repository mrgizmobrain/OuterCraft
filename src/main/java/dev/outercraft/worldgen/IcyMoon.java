package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;

/**
 * An icy moon, as pure math: a crust of ice crossed by cracks, an ocean hidden under it, and geysers
 * where the cracks reach down to the water.
 *
 * <p>The crust is {@link #THINNEST} to {@link #THICKEST} blocks of snow and ice, young and smooth,
 * with few craters (see {@link CraterField.Surface#ICY}). Long cracks run across it (lineae): each is
 * a groove between two low ridges, stained brown, where the crust split and closed again. The cracks
 * are where a noise crosses zero, in a few sets of different sizes, so they run on round the moon
 * and cross one another.
 *
 * <p>Under the crust is an ocean of water, down to a rocky floor with warm vents (chimneys of dark
 * rock and magma with bubbles streaming up out of them), outcrops of prismarine lit by sea lanterns,
 * and nodules of ore lying on it. Vents and outcrops are placed in each face's own share of the floor,
 * so each is wholly one face's.
 *
 * <p>Geysers stand on the cracks: a low mound of ice round a shaft that goes down through the crust to
 * the ocean. Each erupts now and then for a few seconds, at its own pace (see {@link Geyser#erupting});
 * while it does, it throws whatever is in or over its shaft high up.
 */
public final class IcyMoon {
	/** The crust is this many blocks thick at the least and the most. */
	public static final int THINNEST = 12, THICKEST = 20;
	/** How deep the ocean is under the thickest crust, as a share of the half-width, within these limits in blocks. */
	static final double OCEAN_SHARE = 0.3;
	static final int SHALLOWEST_OCEAN = 12, DEEPEST_OCEAN = 48;
	/** The floor rises and falls this many blocks either way. */
	static final double FLOOR_VARIES = 4;
	/** Sets of cracks, about how far apart, in blocks at 1x (√size times that in bigger worlds). */
	private static final double[] CRACK_SPACING = {80, 48};
	/** The finer set runs only where a noise is over this, so it breaks off now and then. */
	private static final double FINE_CRACKS_WHERE = 0.15;
	/**
	 * A crack's double ridge, at 1x (wider and higher in bigger worlds by the square root of the size):
	 * each ridge this high, this far out from the crack's middle and this wide; the groove between this deep and wide.
	 */
	static final double RIDGE_HEIGHT = 1.6, RIDGE_OUT = 1.8, RIDGE_WIDTH = 1.0, GROOVE_DEPTH = 1.0, GROOVE_WIDTH = 0.8;
	/** The brown stain reaches this far from the crack's middle, at 1x; past the ridges it fades into the snow. */
	static final double STAIN = 2.8;
	/** Geysers: tried in cells this share of the half-width across on each face, kept on a crack (this near its middle) with this chance. */
	static final double GEYSER_CELL = 0.45, ON_CRACK = 1.2, GEYSER_CHANCE = 0.75;
	/** A geyser's shaft reaches this far from its middle; its mound this far, at 1x, and stands this high at its middle. */
	public static final double SHAFT = 1.5;
	static final double MOUND_REACH = 5, MOUND_HEIGHT = 2.6;
	/** Geysers erupt every so many ticks, for so many, each its own. */
	static final int PERIOD_LEAST = 700, PERIOD_MOST = 1600, ERUPTION_LEAST = 100, ERUPTION_MOST = 160;
	/** Vents and outcrops on the floor: tried in cells this many blocks across on each face, kept with these chances. */
	static final int VENT_CELL = 14, OUTCROP_CELL = 10;
	static final double VENT_CHANCE = 0.55, OUTCROP_CHANCE = 0.45;
	/** The floor round a vent is warm this far out: magma among the sand. */
	static final double WARM_FLOOR = 4;
	/** The share of the floor's top two blocks that are nodules of ore. */
	static final double NODULES = 0.04;

	/** What a cell under the crust is. */
	public enum Cell {
		/** The ocean. */
		WATER,
		/** Water streaming up out of a vent: a column of rising bubbles. */
		BUBBLES,
		/** The floor's top block: sand, gravel and clay; round a vent warm with magma. */
		FLOOR,
		/** Just under it: gravel. */
		UNDER_FLOOR,
		/** A nodule of ore in the floor's top two blocks. */
		NODULE,
		/** A vent's chimney: dark rock and magma. */
		CHIMNEY,
		/** The top of a vent's chimney, where the bubbles come out: soul sand. */
		CHIMNEY_TOP,
		/** Magma on the warm floor round a vent. */
		WARM,
		/** A prismarine outcrop. */
		PRISMARINE,
		/** The moon's rock under the floor. */
		ROCK
	}

	/**
	 * A geyser: its face, the middle of its shaft in face-local blocks (a column's middle), its middle on
	 * the cube's surface in body coordinates, and when it erupts.
	 */
	public record Geyser(CubeFace face, double lx, double lz, double sx, double sy, double sz, int period, int duration, int phase) {
		/** Whether it is erupting at this game time. */
		public boolean erupting(long time) {
			return Math.floorMod(time + phase, period) < duration;
		}

		/** How far into an eruption it is at this game time, 0 to 1, or -1 when it is not erupting. */
		public double eruption(long time) {
			long into = Math.floorMod(time + phase, period);
			return into < duration ? into / (double) duration : -1;
		}

		/** Whether a face-local column is in its shaft. */
		public boolean inShaft(int lx, int lz) {
			double dx = lx + 0.5 - this.lx, dz = lz + 0.5 - this.lz;
			return dx * dx + dz * dz <= SHAFT * SHAFT;
		}
	}

	/** A vent or an outcrop on the floor: its face, its middle (face-local, a column's middle), how high and how wide it stands. */
	record Feature(double lx, double lz, double height, double radius, long seed) {}

	/** One column's crust: how thick, how near a crack's middle (blocks), and the geyser whose shaft or mound it is in (and how far from its middle), if any. */
	public record Column(int thickness, double crack, @Nullable Geyser geyser, double fromGeyser) {}

	private static final Map<BodySpec, IcyMoon> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final BodySpec body;
	private final int r;
	private final double size;
	private final Noise3[] cracks = new Noise3[CRACK_SPACING.length];
	private final Noise3 fineWhere, thickness, floor;
	private final long seed;
	private final double oceanDepth;
	private final List<Geyser> geysers;

	public static IcyMoon of(BodySpec body) {
		return CACHE.computeIfAbsent(body, IcyMoon::new);
	}

	IcyMoon(BodySpec body) {
		this.body = body;
		this.r = body.halfWidth();
		this.size = Math.sqrt(body.scale());
		this.seed = body.seed() ^ 0x1C7_0CEA_17L;

		for (int i = 0; i < cracks.length; i++) {
			cracks[i] = new Noise3(seed + 31L * i);
		}

		this.fineWhere = new Noise3(seed ^ 0xF1AE);
		this.thickness = new Noise3(seed ^ 0x7C1C);
		this.floor = new Noise3(seed ^ 0xF100);
		this.oceanDepth = Math.clamp(OCEAN_SHARE * r, SHALLOWEST_OCEAN, DEEPEST_OCEAN);
		this.geysers = placeGeysers();
	}

	public BodySpec body() {
		return body;
	}

	/** Every geyser on the moon. */
	public List<Geyser> geysers() {
		return geysers;
	}

	/**
	 * How far a point of the cube's surface is from the middle of the nearest crack, in blocks: where a
	 * crack set's noise crosses zero, its value over how fast it changes there.
	 */
	public double crack(double sx, double sy, double sz) {
		double nearest = Double.POSITIVE_INFINITY;

		for (int i = 0; i < cracks.length; i++) {
			double f = 1 / (CRACK_SPACING[i] * size);

			if (i == cracks.length - 1 && fineWhere.sample(sx * f * 0.6, sy * f * 0.6, sz * f * 0.6) < FINE_CRACKS_WHERE) {
				continue;
			}

			Noise3 n = cracks[i];
			double v = n.sample(sx * f, sy * f, sz * f);
			// Change per block, in the three directions (one is along the surface's normal, which only makes the estimate a little nearer).
			double gx = n.sample((sx + 1) * f, sy * f, sz * f) - v;
			double gy = n.sample(sx * f, (sy + 1) * f, sz * f) - v;
			double gz = n.sample(sx * f, sy * f, (sz + 1) * f) - v;
			double slope = Math.sqrt(gx * gx + gy * gy + gz * gz);
			nearest = Math.min(nearest, Math.abs(v) / Math.max(slope, 1e-6));
		}

		return nearest;
	}

	/**
	 * How much the cracks and geysers raise (or lower) the ground at a point of the cube's surface, in
	 * blocks: a crack's double ridge and the groove between, a geyser's mound.
	 */
	public double relief(double sx, double sy, double sz) {
		return ridge(crack(sx, sy, sz)) + mound(sx, sy, sz);
	}

	/** A crack's double ridge and groove, this many blocks from its middle. */
	double ridge(double d) {
		double out = (d - RIDGE_OUT * size) / (RIDGE_WIDTH * size), groove = d / (GROOVE_WIDTH * size);
		return RIDGE_HEIGHT * size * Math.exp(-out * out) - GROOVE_DEPTH * Math.exp(-groove * groove);
	}

	/** The mound round any geyser near a point of the cube's surface. */
	private double mound(double sx, double sy, double sz) {
		double reach = MOUND_REACH * size, most = 0;

		for (Geyser g : geysers) {
			double dx = sx - g.sx, dy = sy - g.sy, dz = sz - g.sz, d2 = dx * dx + dy * dy + dz * dz;

			if (d2 < reach * reach) {
				double t = 1 - Math.sqrt(d2) / reach;
				most = Math.max(most, MOUND_HEIGHT * size * t * Math.sqrt(t));
			}
		}

		return most;
	}

	/** How far the brown stain of a crack reaches from its middle. */
	public double stain() {
		return STAIN * size;
	}

	/** How thick the crust is under a point of the cube's surface, in blocks. */
	public int thicknessAt(double sx, double sy, double sz) {
		double f = 1 / (40.0 * size);
		double t = 0.5 + 0.5 * Math.clamp(thickness.fbm(sx * f, sy * f, sz * f, 2) * 1.6, -1, 1);
		return THINNEST + (int) Math.round(t * (THICKEST - THINNEST));
	}

	/** One column's crust, from its face-local position and the point of the cube's surface over it. */
	public Column column(CubeFace face, int lx, int lz, double sx, double sy, double sz) {
		Geyser near = null;
		double from = Double.POSITIVE_INFINITY;

		for (Geyser g : geysers) {
			if (g.face == face) {
				double dx = lx + 0.5 - g.lx, dz = lz + 0.5 - g.lz, d = Math.sqrt(dx * dx + dz * dz);

				if (d < MOUND_REACH * size && d < from) {
					near = g;
					from = d;
				}
			}
		}

		return new Column(thicknessAt(sx, sy, sz), crack(sx, sy, sz), near, from);
	}

	/** The floor's height (from the center, the cube's way) in the direction of a body point. */
	public double floorAt(double bx, double by, double bz) {
		double k = r / Math.max(CubeFace.height(bx, by, bz), 1e-9), f = 1 / (24.0 * size);
		double sx = bx * k, sy = by * k, sz = bz * k;
		return r - THICKEST - oceanDepth + FLOOR_VARIES * Math.clamp(floor.fbm(sx * f, sy * f, sz * f, 2) * 1.5, -1, 1);
	}

	/** The highest the floor rises anywhere: no caves above a little under it. */
	public double highestFloor() {
		return r - THICKEST - oceanDepth + FLOOR_VARIES;
	}

	/**
	 * What a cell under the crust is: the ocean, the floor and what stands on it, or the rock under it.
	 *
	 * @param face the face holding it, and its face-local column
	 * @param ly its height above the center
	 * @param bx its body cell
	 */
	public Cell under(CubeFace face, int lx, int ly, int lz, int bx, int by, int bz) {
		// The floor's height is the column's, taken in one direction for the whole column: deep inside a
		// small moon a column leans so much that its cells look out in quite different directions, and
		// the floor would rise and fall along the column itself.
		double floorTop = floorAt(face, lx + 0.5, lz + 0.5);

		// A vent's chimney, its bubbles and the warm floor round it.
		Feature vent = feature(face, lx, lz, VENT_CELL, VENT_CHANCE, 0x7E47, 3, 6, 2.3);

		if (vent != null) {
			double dx = lx + 0.5 - vent.lx, dz = lz + 0.5 - vent.lz, d = Math.sqrt(dx * dx + dz * dz);
			double base = firstWater(face, vent.lx, vent.lz);
			double up = ly - base;
			boolean middle = d < 0.5;

			if (up >= 0 && up < vent.height) {
				double reach = 0.5 + (vent.radius - 0.5) * (1 - up / vent.height);

				if (d <= reach) {
					return middle && up >= vent.height - 1 ? Cell.CHIMNEY_TOP : Cell.CHIMNEY;
				}
			}

			if (middle && up >= vent.height) {
				return ly + 0.5 > floorTop ? Cell.BUBBLES : Cell.ROCK;
			}

			if (d < WARM_FLOOR && ly + 0.5 < floorTop && ly + 1.5 >= floorTop
					&& PlanetUnderground.unit(PlanetUnderground.hash(seed + 3, bx, by, bz)) < 0.4 * (1 - d / WARM_FLOOR) + 0.15) {
				return Cell.WARM;
			}
		}

		// A prismarine outcrop: a low dome on the floor.
		Feature outcrop = feature(face, lx, lz, OUTCROP_CELL, OUTCROP_CHANCE, 0x9215, 2, 4, 3.5);

		if (outcrop != null) {
			double dx = (lx + 0.5 - outcrop.lx) / outcrop.radius, dz = (lz + 0.5 - outcrop.lz) / outcrop.radius;
			double base = firstWater(face, outcrop.lx, outcrop.lz) - 1, dy = (ly + 0.5 - base) / outcrop.height;

			if (dy >= 0 && dx * dx + dy * dy + dz * dz <= 1) {
				return Cell.PRISMARINE;
			}
		}

		if (ly + 0.5 >= floorTop) {
			return Cell.WATER;
		}

		if (ly + 2.5 >= floorTop) {
			if (PlanetUnderground.unit(PlanetUnderground.hash(seed + 4, bx, by, bz)) < NODULES) {
				return Cell.NODULE;
			}

			return ly + 1.5 >= floorTop ? Cell.FLOOR : Cell.UNDER_FLOOR;
		}

		return Cell.ROCK;
	}

	/** The floor's height in a face-local column (at its middle), from the direction the column has at the floor's usual height. */
	public double floorAt(CubeFace face, double lx, double lz) {
		Rot90 toBody = face.localToBody();
		double y = r - THICKEST - oceanDepth;
		return floorAt(toBody.applyX(lx, y, lz), toBody.applyY(lx, y, lz), toBody.applyZ(lx, y, lz));
	}

	/** The lowest cell over the floor (the first of the water) in a face-local column's middle, as {@link #under} finds it. */
	private int firstWater(CubeFace face, double lx, double lz) {
		return (int) Math.ceil(floorAt(face, lx, lz) - 0.5);
	}

	/**
	 * The vent or outcrop (one kind, by its cell size and salt) whose cell a face-local column is in,
	 * if the cell has one: somewhere in the cell, wholly inside the face's share of the floor.
	 */
	private @Nullable Feature feature(CubeFace face, int lx, int lz, int cell, double chance, int salt, double lowest, double highest, double widest) {
		int cx = Math.floorDiv(lx, cell), cz = Math.floorDiv(lz, cell);
		long h = PlanetUnderground.hash(seed ^ salt, face.ordinal(), cx, cz);

		if (PlanetUnderground.unit(h) >= chance) {
			return null;
		}

		double radius = 0.6 * widest + 0.4 * widest * PlanetUnderground.unit(h * 7 + 1);
		double margin = Math.ceil(radius) + 1;
		// The face holds the floor's cells within its height there of its middle.
		double inner = highestFloor() - FLOOR_VARIES * 2 - margin;
		double x0 = Math.max(cx * cell + margin, -inner), x1 = Math.min((cx + 1) * cell - margin, inner);
		double z0 = Math.max(cz * cell + margin, -inner), z1 = Math.min((cz + 1) * cell - margin, inner);

		if (x1 < x0 || z1 < z0) {
			return null;
		}

		double fx = Math.floor(x0 + (x1 - x0) * PlanetUnderground.unit(h * 13 + 2)) + 0.5, fz = Math.floor(z0 + (z1 - z0) * PlanetUnderground.unit(h * 17 + 3)) + 0.5;
		double height = lowest + Math.floor((highest - lowest + 1) * PlanetUnderground.unit(h * 19 + 4));
		double dx = lx + 0.5 - fx, dz = lz + 0.5 - fz;
		return dx * dx + dz * dz <= (radius + WARM_FLOOR) * (radius + WARM_FLOOR) ? new Feature(fx, fz, height, radius, h) : null;
	}

	/**
	 * Geysers: in cells over each face, the point of each nearest a crack's middle, kept if it is on the
	 * crack and the cell's chance allows, and only where its shaft is wholly the face's down to the
	 * ocean. If none is kept anywhere, the best of the top face's is.
	 */
	private List<Geyser> placeGeysers() {
		List<Geyser> placed = new ArrayList<>();
		double cell = GEYSER_CELL * r;
		// The face holds its columns' cells as far out as they are high; the shaft goes down past the thickest crust.
		double inner = r - THICKEST - MOUND_HEIGHT * size - 4 - SHAFT;
		int cells = Math.max(1, (int) Math.round(2 * inner / cell));
		double step = 2 * inner / cells;
		Geyser best = null;
		double bestCrack = Double.POSITIVE_INFINITY;

		for (CubeFace face : CubeFace.ALL) {
			Rot90 toBody = face.localToBody();

			for (int i = 0; i < cells; i++) {
				for (int j = 0; j < cells; j++) {
					long h = PlanetUnderground.hash(seed ^ 0x6E75E2, face.ordinal(), i, j);
					double nearest = Double.POSITIVE_INFINITY, gx = 0, gz = 0;

					for (int k = 0; k < 32; k++) {
						double lx = Math.floor(-inner + (i + PlanetUnderground.unit(h * 31 + 2 * k)) * step) + 0.5;
						double lz = Math.floor(-inner + (j + PlanetUnderground.unit(h * 37 + 2 * k + 1)) * step) + 0.5;
						double d = crack(toBody.applyX(lx, r, lz), toBody.applyY(lx, r, lz), toBody.applyZ(lx, r, lz));

						if (d < nearest) {
							nearest = d;
							gx = lx;
							gz = lz;
						}
					}

					Geyser g = geyser(face, gx, gz, h);

					if (nearest < ON_CRACK && PlanetUnderground.unit(h) < GEYSER_CHANCE && apart(placed, g)) {
						placed.add(g);
					}

					if (face == CubeFace.POS_Y && nearest < bestCrack) {
						bestCrack = nearest;
						best = g;
					}
				}
			}
		}

		if (placed.isEmpty() && best != null) {
			placed.add(best);
		}

		return Collections.unmodifiableList(placed);
	}

	/** Whether a geyser's mound is clear of every other's. */
	private boolean apart(List<Geyser> placed, Geyser g) {
		double room = 2 * MOUND_REACH * size;

		for (Geyser other : placed) {
			double dx = g.sx - other.sx, dy = g.sy - other.sy, dz = g.sz - other.sz;

			if (dx * dx + dy * dy + dz * dz < room * room) {
				return false;
			}
		}

		return true;
	}

	private Geyser geyser(CubeFace face, double lx, double lz, long h) {
		Rot90 toBody = face.localToBody();
		int period = PERIOD_LEAST + (int) ((PERIOD_MOST - PERIOD_LEAST) * PlanetUnderground.unit(h * 41 + 5));
		int duration = ERUPTION_LEAST + (int) ((ERUPTION_MOST - ERUPTION_LEAST) * PlanetUnderground.unit(h * 43 + 6));
		int phase = (int) (period * PlanetUnderground.unit(h * 47 + 7));
		return new Geyser(face, lx, lz, toBody.applyX(lx, r, lz), toBody.applyY(lx, r, lz), toBody.applyZ(lx, r, lz), period, duration, phase);
	}
}
