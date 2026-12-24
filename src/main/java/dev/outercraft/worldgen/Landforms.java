package dev.outercraft.worldgen;

import java.util.Set;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.worldgen.PlanetTerrain.Ground;
import dev.outercraft.worldgen.TerrainRecipe.Landform;

/**
 * The landforms that give a world a face of its own (worlds made since 2026-12-23,
 * {@link dev.outercraft.universe.SystemGenerator#RULES_VARIED}): a few of them on each ({@link TerrainRecipe}), shaped over the land it
 * has, be it the game's own ({@link GroundDensity}) or the planet's ({@link PlanetTerrain}). Four are seen from space: a rift a
 * third of the way round the world or more, the scar of a great impact, one mountain over all others, and land in steps. The
 * rest are places to walk through: a maze of valleys, towers of rock, rings of sand in the sea, ridges the wind has cut,
 * cracked ice, plains of ice in cells, and ground in columns of basalt.
 *
 * <p>Each is a function of the point on the cube's surface and of the land's height there, in body space, so it runs on over the
 * faces' edges. Heights are in blocks above the nominal surface, before they are eased in under the world's limits; those of
 * landforms go by the world's hills ({@link BodySpec#terrainAmplitude}), and widths by its size.
 *
 * <p>Pure math, safe from any thread.
 */
final class Landforms {
	/** Those made here (the rest are {@link PlanetTerrain}'s and {@link GroundDensity}'s). */
	static final Set<Landform> OURS = Set.of(Landform.RIFT, Landform.BASIN, Landform.GREAT_PEAK, Landform.KARST, Landform.ATOLLS, Landform.TERRACES, Landform.LABYRINTH,
			Landform.YARDANGS, Landform.CREVASSES, Landform.ICE_CELLS, Landform.COLUMNS);

	/** The sea's top, blocks above the nominal surface. */
	private static final double SEA = PlanetTerrain.SEA_LEVEL_OFFSET;
	/** The spin axis's direction, one coordinate of it: the wind blows round it. */
	private static final double AXIS = 1 / Math.sqrt(3);

	/** A rift: half its width at its rim and how far it wanders, in half-widths; how deep, in hills' heights; and how far round the world it runs, half of it, in radians. */
	static final double RIFT_NARROWEST = 0.1, RIFT_WIDEST = 0.16, RIFT_WANDER = 0.3, RIFT_SHALLOWEST = 1.8, RIFT_DEEPEST = 2.7, RIFT_SHORTEST = 1.05, RIFT_LONGEST = 2.2;
	/** Where the land is too low over the sea for one, it is lifted: how high (hills' heights), and out to how many of its half-widths. */
	private static final double RIFT_SWELL = 1.25, SWELL_WIDTH = 4;
	/** A great impact: its ring's radius (half-widths), how high the ring and the peak in its middle stand, and how deep its floor is (hills' heights). */
	static final double BASIN_SMALLEST = 0.42, BASIN_BIGGEST = 0.62, BASIN_RING = 1.7, BASIN_PEAK = 1.7, BASIN_DEEP = 1.1, BASIN_LAKE = 0.6;
	/** A great peak: how wide its foot is (half-widths), and how high it stands against that: the wider the higher, three to five hills' heights. */
	static final double PEAK_NARROWEST = 0.6, PEAK_WIDEST = 0.85, PEAK_LOWEST = 0.72, PEAK_HIGHEST = 0.92;
	/** Towers of rock: their cells at 1x (blocks), the share holding one, and how wide (blocks at 1x) and tall (hills' heights) they are. */
	static final double TOWER_CELL = 17, TOWER_CHANCE = 0.55, TOWER_NARROWEST = 3.4, TOWER_WIDEST = 6.5, TOWER_LOWEST = 0.6, TOWER_TALLEST = 1.6;
	/** Atolls: their cells at 1x (blocks), the share holding one, the ring's radius at 1x, and how deep the lagoon is. */
	static final double ATOLL_CELL = 90, ATOLL_CHANCE = 0.6, ATOLL_SMALLEST = 12, ATOLL_BIGGEST = 26, LAGOON = 5;
	/** Terraces: how high each step is, in hills' heights. */
	private static final double STEP = 0.42;
	/** A labyrinth's blocks of high land: how wide at 1x, how wide the valleys between at 1x, and how high over them (hills' heights). */
	private static final double BLOCK = 34, VALLEY = 3.2, BLOCK_HEIGHT = 1.05;
	/** The wind's ridges: how far apart at 1x, how long they run, and how high (hills' heights; blocks, at the least). */
	private static final double RIDGES = 16, RIDGE_LENGTH = 60, RIDGE_HEIGHT = 0.4, RIDGE_LOWEST = 6;
	/** Cracks in ice: how far apart at 1x, how wide (in their noise's units), and how deep (hills' heights). */
	private static final double CRACKS = 27, CRACK_WIDTH = 0.085, CRACK_DEPTH = 0.75;
	/** Cells of ice: how wide at 1x, how high each is domed and how deep the trough round it is, blocks at 1x. */
	private static final double ICE_CELL = 26, ICE_DOME = 3.4, ICE_TROUGH = 4.2;
	/** Columns of basalt: how wide (blocks), how many steps of a block they differ by, and how high their fields stand over the land (hills' heights). */
	private static final double COLUMN = 5.4, COLUMN_STEPS = 6, COLUMN_FIELD = 0.5;

	private final int r;
	/** The world's hills' height, its size and that size's square root, how deep its land may go. */
	private final double amplitude, scale, size, deepest;
	private final boolean seas;
	private final boolean rift, basin, peak, karst, atolls, terraces, labyrinth, yardangs, crevasses, iceCells, columns;
	/** Where the smaller ones are, how the big ones wander, and fine and finer detail. */
	private final Noise3 places, wander, detail, cracks;
	private final @Nullable SurfaceCells towers, rings, blocks, cells, pillars;
	private final long seed;

	/** The rift's plane through the world's middle, and two directions in it: toward the rift's own middle, and a quarter round from there. */
	private double nx, ny, nz, ax, ay, az, bx, by, bz;
	private double riftWide, riftDeep, riftLong;
	/** The rift is dry, its floor over the sea, the land round it lifted for that; else the sea is in it where it is low. */
	private boolean riftDry;
	/** The great impact's middle and its ring's radius; the great peak's middle, foot and height. */
	private double cx, cy, cz, ringRadius, px, py, pz, foot, height;
	/** The way most cracks in the ice run. */
	private final double dx, dy, dz;

	/** A world's landforms, or null if it has none of these. @param deepest how far below the nominal surface its land may go, blocks */
	static @Nullable Landforms of(BodySpec body, TerrainRecipe recipe, boolean seas, double deepest) {
		return recipe.landforms().stream().noneMatch(OURS::contains) ? null : new Landforms(body, recipe, seas, deepest);
	}

	private Landforms(BodySpec body, TerrainRecipe recipe, boolean seas, double deepest) {
		this.r = body.halfWidth();
		this.amplitude = Math.max(1, body.terrainAmplitude());
		this.scale = body.scale();
		this.size = Math.sqrt(scale);
		this.deepest = deepest;
		this.seas = seas;
		this.seed = body.seed() ^ 0x1A_4DF0_23L;
		this.rift = recipe.has(Landform.RIFT);
		this.basin = recipe.has(Landform.BASIN);
		this.peak = recipe.has(Landform.GREAT_PEAK);
		this.karst = recipe.has(Landform.KARST);
		this.atolls = recipe.has(Landform.ATOLLS);
		this.terraces = recipe.has(Landform.TERRACES);
		this.labyrinth = recipe.has(Landform.LABYRINTH);
		this.yardangs = recipe.has(Landform.YARDANGS);
		this.crevasses = recipe.has(Landform.CREVASSES);
		this.iceCells = recipe.has(Landform.ICE_CELLS);
		this.columns = recipe.has(Landform.COLUMNS);
		this.places = new Noise3(seed ^ 0x1L);
		this.wander = new Noise3(seed ^ 0x2L);
		this.detail = new Noise3(seed ^ 0x3L);
		this.cracks = new Noise3(seed ^ 0x4L);
		this.towers = karst ? new SurfaceCells(r, TOWER_CELL * size, 0.6, seed ^ 0x5L) : null;
		this.rings = atolls ? new SurfaceCells(r, ATOLL_CELL * size, 0.5, seed ^ 0x6L) : null;
		this.blocks = labyrinth ? new SurfaceCells(r, BLOCK * size, 0.75, seed ^ 0x7L) : null;
		this.cells = iceCells ? new SurfaceCells(r, ICE_CELL * size, 0.6, seed ^ 0x8L) : null;
		this.pillars = columns ? new SurfaceCells(r, COLUMN, 0.6, seed ^ 0x9L) : null;

		double up = 2 * unit(80) - 1, turn = 2 * Math.PI * unit(81), flat = Math.sqrt(1 - up * up);
		this.dx = flat * Math.cos(turn);
		this.dy = up;
		this.dz = flat * Math.sin(turn);

		if (rift) {
			placeRift();
		}

		if (basin) {
			double[] middle = nearMiddle(60, 0.3);
			cx = middle[0];
			cy = middle[1];
			cz = middle[2];
			ringRadius = r * (BASIN_SMALLEST + (BASIN_BIGGEST - BASIN_SMALLEST) * unit(63));
		}

		if (peak) {
			double[] middle = nearMiddle(70, 0.18);
			px = middle[0];
			py = middle[1];
			pz = middle[2];
			foot = r * (PEAK_NARROWEST + (PEAK_WIDEST - PEAK_NARROWEST) * unit(73));
			height = foot * (PEAK_LOWEST + (PEAK_HIGHEST - PEAK_LOWEST) * unit(74));
		}
	}

	private double unit(int which) {
		return GroundDensity.unit(seed, which);
	}

	/** A point of the cube's surface near the middle of one of its faces, no farther from it than this share of the half-width either way. */
	private double[] nearMiddle(int roll, double share) {
		Rot90 toBody = CubeFace.ALL[(int) (unit(roll) * CubeFace.ALL.length)].localToBody();
		double x = share * r * (2 * unit(roll + 1) - 1), z = share * r * (2 * unit(roll + 2) - 1);
		return new double[] {toBody.applyX(x, r, z), toBody.applyY(x, r, z), toBody.applyZ(x, r, z)};
	}

	/** A plane through the world's middle, along which the rift runs: any way round, by its seed. */
	private void placeRift() {
		double z = 2 * unit(50) - 1, turn = 2 * Math.PI * unit(51), flat = Math.sqrt(1 - z * z);
		nx = flat * Math.cos(turn);
		ny = z;
		nz = flat * Math.sin(turn);
		// Two directions in the plane: any one across the normal, turned round it by the seed.
		double ux = Math.abs(nx) < 0.6 ? 0 : -nz, uy = Math.abs(nx) < 0.6 ? -nz : 0, uz = Math.abs(nx) < 0.6 ? ny : nx, length = Math.sqrt(ux * ux + uy * uy + uz * uz);
		ux /= length;
		uy /= length;
		uz /= length;
		double vx = ny * uz - nz * uy, vy = nz * ux - nx * uz, vz = nx * uy - ny * ux, from = 2 * Math.PI * unit(52), c = Math.cos(from), s = Math.sin(from);
		ax = c * ux + s * vx;
		ay = c * uy + s * vy;
		az = c * uz + s * vz;
		bx = c * vx - s * ux;
		by = c * vy - s * uy;
		bz = c * vz - s * uz;
		riftWide = r * (RIFT_NARROWEST + (RIFT_WIDEST - RIFT_NARROWEST) * unit(53));
		riftDeep = amplitude * (RIFT_SHALLOWEST + (RIFT_DEEPEST - RIFT_SHALLOWEST) * unit(54));
		riftLong = RIFT_SHORTEST + (RIFT_LONGEST - RIFT_SHORTEST) * unit(55);
		riftDry = !seas || unit(56) < 0.65;
	}

	/** The highest the land may stand with them, blocks above the nominal surface; 0 if they raise it no higher than any world's. */
	double highest() {
		return peak ? height + 0.7 * amplitude : 0;
	}

	/** Whether the upper part of the great peak may stand over a part of a face, from (x0, z0) to (x1, z1) from its middle. */
	boolean peakIn(CubeFace face, double x0, double z0, double x1, double z1) {
		if (!peak || px * face.normalX() + py * face.normalY() + pz * face.normalZ() < r - 0.5) {
			return false;
		}

		Rot90 toLocal = face.bodyToLocal();
		double x = toLocal.applyX(px, py, pz), z = toLocal.applyZ(px, py, pz);
		double dx = Math.max(0, Math.max(x0 - x, x - x1)), dz = Math.max(0, Math.max(z0 - z, z - z1));
		// (A column leans outward from the face's middle: high up it holds ground of nearer it.)
		return Math.sqrt(dx * dx + dz * dz) < PEAK_TOP * foot;
	}

	/** Within this share of its foot the great peak may stand over the usual limit of ground, with room to spare for how columns lean. */
	private static final double PEAK_TOP = 0.75;

	/** The land's height with the landforms, at a point of the cube's surface where it is this high without them: exactly that where none of them is. */
	double over(double sx, double sy, double sz, double land) {
		return small(sx, sy, sz, big(sx, sy, sz, land));
	}

	/** {@link #over} with only the biggest of them: those that make land of sea, sea of land, and mountains of either. */
	double big(double sx, double sy, double sz, double land) {
		double h = land;

		if (basin) {
			h = basin(sx, sy, sz, h);
		}

		if (rift) {
			h = rift(sx, sy, sz, h);
		}

		return peak ? peak(sx, sy, sz, h) : h;
	}

	/** The rest of them, over the land with the biggest. */
	private double small(double sx, double sy, double sz, double land) {
		double h = land;

		if (terraces) {
			h = terraced(h);
		}

		if (labyrinth) {
			h = labyrinth(sx, sy, sz, h);
		}

		if (yardangs) {
			h = yardangs(sx, sy, sz, h);
		}

		if (iceCells) {
			h = iceCells(sx, sy, sz, h);
		}

		if (crevasses) {
			h = h - crack(sx, sy, sz, h) * CRACK_DEPTH * amplitude;
		}

		if (columns) {
			h = columns(sx, sy, sz, h);
		}

		if (karst) {
			h = karst(sx, sy, sz, h);
		}

		if (atolls) {
			h = atoll(sx, sy, sz, h);
		}

		return h;
	}

	/** Whether any of them has ground of its own ({@link #groundAt}). */
	boolean hasGrounds() {
		return crevasses || iceCells || columns || karst || atolls;
	}

	/** What the ground is made of at a point of the cube's surface where the land without the landforms is this high: {@link Ground#PLAIN} but for their own. */
	Ground groundAt(double sx, double sy, double sz, double before) {
		double land = big(sx, sy, sz, before);

		if (columns && columns(sx, sy, sz, land) != land) {
			return Ground.BASALT;
		}

		if (atolls && atoll(sx, sy, sz, land) > Math.max(land, SEA - LAGOON - 1)) {
			return Ground.SAND;
		}

		if (iceCells) {
			double plain = icePlain(sx, sy, sz, land);

			if (plain > 0.6 && between(cells, sx, sy, sz) < 0.1 * ICE_CELL * size) {
				return Ground.BLUE_ICE;
			}
		}

		if (crevasses && crack(sx, sy, sz, land) > 0.25) {
			return Ground.BLUE_ICE;
		}

		return karst && tower(sx, sy, sz, land) > 0.25 ? Ground.LIMESTONE : Ground.PLAIN;
	}

	// ---- Seen from space ----

	/** The scar of one great impact: a round plain, or a round sea, in a ring of mountains, with a peak in its middle. */
	private double basin(double sx, double sy, double sz, double h) {
		double d = distance(sx, sy, sz, cx, cy, cz);

		if (d >= 1.75 * ringRadius) {
			return h;
		}

		double f = 1 / (30 * scale), rough = detail.fbm(sx * f, sy * f, sz * f, 3), q = d / ringRadius * (1 + 0.07 * wander.sample(sx / (0.5 * r), sy / (0.5 * r), sz / (0.5 * r)));
		double inside = 1 - smoothstep(0.76, 0.97, q), floor = seas ? SEA - BASIN_LAKE * amplitude : -BASIN_DEEP * amplitude;
		h += inside * (floor + 0.22 * h - h);
		// Lower away from the middle of the face, as every range is (see PlanetTerrain's RANGE_STEEPEST).
		double ring = Math.exp(-(q - 1) * (q - 1) / (0.13 * 0.13)), broken = Math.clamp(0.72 + 1.1 * rough, 0.15, 1.15);
		h += BASIN_RING * amplitude * room(sx, sy, sz) * ring * broken;
		h += 0.35 * amplitude * smoothstep(0.85, 1, q) * (1 - smoothstep(1, 1.6, q));
		double middle = 1 - smoothstep(0, 0.19, q);
		return h + BASIN_PEAK * amplitude * middle * (0.85 + 0.5 * rough);
	}

	/** One great rift, its walls in steps, tapering toward its ends. */
	private double rift(double sx, double sy, double sz, double h) {
		double side = sx * nx + sy * ny + sz * nz, most = (riftDry && seas ? SWELL_WIDTH : 1.7) * riftWide;

		if (Math.abs(side) >= most + RIFT_WANDER * r) {
			return h;
		}

		double fw = 1 / (0.7 * r), across = Math.abs(side + RIFT_WANDER * r * wander.fbm(sx * fw, sy * fw + 4.4, sz * fw, 2));

		if (across >= most) {
			return h;
		}

		double along = Math.abs(Math.atan2(sx * bx + sy * by + sz * bz, sx * ax + sy * ay + sz * az)), there = 1 - smoothstep(0.72 * riftLong, riftLong, along);

		if (there <= 0) {
			return h;
		}

		double f = 1 / (24 * scale), wide = riftWide * (0.4 + 0.6 * there) * (1 + 0.5 * detail.fbm(sx * f, sy * f, sz * f, 2));

		if (riftDry && seas) {
			// Land lifted either side, high enough over the sea for a rift to be dry.
			h += there * (1 - smoothstep(wide, most, across)) * Math.max(0, RIFT_SWELL * amplitude - 0.5 * Math.max(0, h));
		} else {
			h += 0.3 * amplitude * there * smoothstep(0.8 * wide, wide, across) * (1 - smoothstep(wide, 1.7 * riftWide, across));
		}

		double cut = steps(1 - Math.clamp((across - 0.32 * wide) / (0.68 * wide), 0, 1), 4);

		if (cut <= 0) {
			return h;
		}

		double floor = Math.max(h - riftDeep * (0.35 + 0.65 * there), riftDry && seas ? SEA + 2 : 0.4 * h - 0.95 * deepest);
		return h - cut * Math.max(0, h - floor) * smoothstep(0, 0.2, there);
	}

	/** One mountain over all others: gentle at its foot, a low cliff round it, steeper toward its top, and a hollow there. */
	private double peak(double sx, double sy, double sz, double h) {
		double d = distance(sx, sy, sz, px, py, pz);

		if (d >= 1.12 * foot) {
			return h;
		}

		double fw = 1 / (0.35 * r), slope = 1 - d / foot * (1 + 0.1 * wander.sample(sx * fw, sy * fw, sz * fw));

		if (slope <= 0) {
			return h;
		}

		// Gullies down its sides.
		double f = 1 / (22 * scale), gully = 1 - 0.5 * slope * (1 - slope) * Math.abs(detail.fbm(sx * f, sy * f, sz * f, 2)) * 2;
		double cone = 0.4 * slope + 0.6 * slope * slope * slope, crater = 1 - smoothstep(0.045, 0.1, 1 - slope);
		h *= 1 - 0.7 * smoothstep(0, 0.4, slope);
		return h + height * cone * gully + 0.25 * amplitude * smoothstep(0, 0.05, slope) - 0.55 * amplitude * crater;
	}

	/** Land in broad steps over the sea. */
	private double terraced(double h) {
		double from = seas ? SEA + 1 : -deepest, step = Math.max(4, STEP * amplitude);

		if (h <= from) {
			return h;
		}

		double t = (h - from) / step, k = Math.floor(t);
		return h + 0.92 * (from + step * (k + smoothstep(0.64, 1, t - k)) - h);
	}

	// ---- Places to walk through ----

	/** Tablelands cut up by a maze of narrow valleys, whose floors are the land as it was. */
	private double labyrinth(double sx, double sy, double sz, double h) {
		if (seas && h < SEA + 1) {
			return h;
		}

		double where = place(sx, sy, sz, 230, 0, -0.1, 0.02);

		if (where <= 0) {
			return h;
		}

		double f = 1 / (13 * size), bend = 2.6 * size * detail.sample(sx * f, sy * f, sz * f), wide = VALLEY * size;
		double wall = steps(smoothstep(0.5 * wide, 2.1 * wide, between(blocks, sx, sy, sz) + bend), 3);
		// (Its tops flatter than the land they rise from; no cliff where the sea begins.)
		double top = 0.45 * h + BLOCK_HEIGHT * amplitude * (seas ? smoothstep(1, 6, h - SEA) : 1);
		return h + where * wall * Math.max(0, top - h);
	}

	/** Long low ridges side by side the way the wind blows, round the planet's axis, on open plains. */
	private double yardangs(double sx, double sy, double sz, double h) {
		if (seas && h < SEA + 2 || h > 1.2 * amplitude) {
			return h;
		}

		double where = place(sx, sy, sz, 150, 7.7, -0.05, 0.12) * (1 - smoothstep(0.7 * amplitude, 1.2 * amplitude, h));

		if (where <= 0) {
			return h;
		}

		double along = (sx + sy + sz) * AXIS, qx = sx - along * AXIS, qy = sy - along * AXIS, qz = sz - along * AXIS, out = Math.sqrt(qx * qx + qy * qy + qz * qz);

		if (out < 1) {
			return h;
		}

		// Noise drawn out the way the wind blows breaks the ridges into lengths; a slow one bends them.
		double k = r / (RIDGE_LENGTH * size) / out, apart = RIDGES * size, f = 1 / (70 * size);
		double length = detail.sample(qx * k + along * AXIS / (1.6 * apart), qy * k + along * AXIS / (1.6 * apart), qz * k + along * AXIS / (1.6 * apart));
		double wave = 0.5 + 0.5 * Math.sin(2 * Math.PI * along / apart + 3 * wander.sample(sx * f, sy * f, sz * f));
		return h + Math.max(RIDGE_LOWEST, RIDGE_HEIGHT * amplitude) * where * smoothstep(0.38, 0.68, wave) * smoothstep(-0.3, 0, length);
	}

	/** How much a place is in the middle of a crack in the ice, 0 to 1: in fields of them, most running one way. */
	private double crack(double sx, double sy, double sz, double h) {
		if (seas && h < SEA + 2) {
			return 0;
		}

		double where = place(sx, sy, sz, 170, 3.3, -0.06, 0.05);

		if (where <= 0) {
			return 0;
		}

		// Drawn out one way, so the cracks run beside each other.
		double along = 0.62 * (sx * dx + sy * dy + sz * dz), f = 1 / (CRACKS * size);
		double here = Math.abs(cracks.fbm((sx - along * dx) * f, (sy - along * dy) * f, (sz - along * dz) * f, 2));
		return where * (1 - smoothstep(0.3 * CRACK_WIDTH, CRACK_WIDTH, here));
	}

	/** How much a place is on a plain of ice in cells, 0 to 1: low ground, in parts of the world. */
	private double icePlain(double sx, double sy, double sz, double h) {
		if (seas && h < SEA + 1 || h > 1.2 * amplitude) {
			return 0;
		}

		return place(sx, sy, sz, 190, 5.1, -0.12, 0) * (1 - smoothstep(0.7 * amplitude, 1.2 * amplitude, h));
	}

	/** Plains of ice in many-sided cells, each a low dome with a trough round it. */
	private double iceCells(double sx, double sy, double sz, double h) {
		double plain = icePlain(sx, sy, sz, h);

		if (plain <= 0) {
			return h;
		}

		double border = between(cells, sx, sy, sz) / size, level = seas ? Math.max(SEA + 4, 0.3 * h) : 0.3 * h - 0.1 * amplitude;
		double form = ICE_DOME * smoothstep(0, 0.42 * ICE_CELL, border) - ICE_TROUGH * (1 - smoothstep(0.7, 3.2, border));
		return h + plain * (level + form * size - h);
	}

	/** Ground in many-sided columns, some a step or a few higher than the next, their fields ending in cliffs of them. */
	private double columns(double sx, double sy, double sz, double h) {
		if (seas && h < SEA || place(sx, sy, sz, 120, 9.9, -0.05, 0) <= 0) {
			return h;
		}

		// (Asked at the middle of the place's own column, so that each stands or doesn't as a whole.)
		double[] points = new double[3 * SurfaceCells.MOST];
		long[] hashes = new long[SurfaceCells.MOST];
		int own = nearest(pillars.near(sx, sy, sz, points, hashes), points, sx, sy, sz);
		double field = place(points[3 * own], points[3 * own + 1], points[3 * own + 2], 120, 9.9, 0.02, 0.12);

		if (field <= 0) {
			return h;
		}

		// (Higher toward a field's middle, in steps of whole columns.)
		return h + COLUMN_FIELD * amplitude * (0.35 + 0.65 * field) + Math.floor(COLUMN_STEPS * GroundDensity.unit(hashes[own], 3)) - 2;
	}

	/** How tall a tower of rock stands at a place, as a share of the hills' height. */
	private double tower(double sx, double sy, double sz, double h) {
		if (seas && h < SEA - 7) {
			return 0;
		}

		double where = place(sx, sy, sz, 160, 1.9, -0.08, 0.08);

		if (where <= 0) {
			return 0;
		}

		double[] points = new double[3 * SurfaceCells.MOST];
		long[] hashes = new long[SurfaceCells.MOST];
		int count = towers.near(sx, sy, sz, points, hashes);
		double f = 1 / (8 * size), rough = 1 + 0.3 * detail.sample(sx * f, sy * f, sz * f), most = 0;

		for (int i = 0; i < count; i++) {
			if (GroundDensity.unit(hashes[i], 3) >= TOWER_CHANCE * where) {
				continue;
			}

			double wide = size * (TOWER_NARROWEST + (TOWER_WIDEST - TOWER_NARROWEST) * GroundDensity.unit(hashes[i], 4));
			double q = distance(sx, sy, sz, points[3 * i], points[3 * i + 1], points[3 * i + 2]) / wide * rough;

			if (q < 1.8) {
				double tall = TOWER_LOWEST + (TOWER_TALLEST - TOWER_LOWEST) * GroundDensity.unit(hashes[i], 5);
				most = Math.max(most, tall * (0.9 * (1 - smoothstep(0.72, 1, q)) * (1 - 0.14 * q * q) + 0.1 * (1 - smoothstep(1, 1.8, q))));
			}
		}

		return most;
	}

	/** Steep towers of rock with rounded tops, on land and standing out of shallow sea. */
	private double karst(double sx, double sy, double sz, double h) {
		double tower = tower(sx, sy, sz, h);
		return tower <= 0 ? h : h + tower * amplitude;
	}

	/** Rings of sand in open sea, broken here and there, a shallow lagoon in each. */
	private double atoll(double sx, double sy, double sz, double h) {
		if (h > SEA - 6) {
			return h;
		}

		double[] points = new double[3 * SurfaceCells.MOST];
		long[] hashes = new long[SurfaceCells.MOST];
		int count = rings.near(sx, sy, sz, points, hashes);
		double most = h;

		for (int i = 0; i < count; i++) {
			if (GroundDensity.unit(hashes[i], 3) >= ATOLL_CHANCE) {
				continue;
			}

			double wide = size * (ATOLL_SMALLEST + (ATOLL_BIGGEST - ATOLL_SMALLEST) * GroundDensity.unit(hashes[i], 4));
			double d = distance(sx, sy, sz, points[3 * i], points[3 * i + 1], points[3 * i + 2]);

			if (d >= 2.4 * wide) {
				continue;
			}

			double f = 1 / (17 * size), rough = detail.fbm(sx * f, sy * f, sz * f, 2), q = d / wide * (1 + 0.35 * rough);
			// The ring's top a little over the sea, under it where it is broken; steep down to the sea's floor outside.
			double ring = SEA + 2.4 + 7 * Math.min(0, rough + 0.12), edge = Math.min(1, 4.5 * Math.abs(q - 1));
			double here = q < 1 ? ring + (SEA - LAGOON - ring) * smoothstep(0.35, 1, edge) : ring + (h - ring) * smoothstep(1.05, 2, q);
			most = Math.max(most, here);
		}

		return most;
	}

	// ---- ----

	/**
	 * How much a place is in one of the parts of the world a landform is in, 0 to 1: where a slow noise is above {@code from}, wholly
	 * from {@code full}. The parts are about this far apart at 1x, or nearer on small worlds, so each has some of it.
	 */
	private double place(double sx, double sy, double sz, double apart, double shift, double from, double full) {
		double f = 1 / Math.min(apart * scale, 0.8 * r);
		return smoothstep(from, full, places.fbm(sx * f + shift, sy * f, sz * f - shift, 2));
	}

	/** Which of these points is the nearest. */
	private static int nearest(int count, double[] points, double sx, double sy, double sz) {
		int nearest = 0;
		double least = Double.POSITIVE_INFINITY;

		for (int i = 0; i < count; i++) {
			double dx = sx - points[3 * i], dy = sy - points[3 * i + 1], dz = sz - points[3 * i + 2], d = dx * dx + dy * dy + dz * dz;

			if (d < least) {
				least = d;
				nearest = i;
			}
		}

		return nearest;
	}

	/** How far a place is from the border of its cell with the next, blocks: each cell being all that is nearer its point than any other's. */
	private static double between(SurfaceCells cells, double sx, double sy, double sz) {
		double[] points = new double[3 * SurfaceCells.MOST];
		int count = cells.near(sx, sy, sz, points, new long[SurfaceCells.MOST]), own = nearest(count, points, sx, sy, sz);
		double ox = points[3 * own], oy = points[3 * own + 1], oz = points[3 * own + 2], least = Double.POSITIVE_INFINITY;
		double mine = (sx - ox) * (sx - ox) + (sy - oy) * (sy - oy) + (sz - oz) * (sz - oz);

		for (int i = 0; i < count; i++) {
			if (i != own) {
				double x = points[3 * i], y = points[3 * i + 1], z = points[3 * i + 2];
				double theirs = (sx - x) * (sx - x) + (sy - y) * (sy - y) + (sz - z) * (sz - z);
				least = Math.min(least, (theirs - mine) / (2 * Math.max(1e-6, distance(ox, oy, oz, x, y, z))));
			}
		}

		return least;
	}

	/** How high mountains may be here, 0 to 1: lower away from the middle of a face, where steep ground would hang over (see {@link PlanetTerrain}). */
	private double room(double sx, double sy, double sz) {
		return Math.min(1, r / (PlanetTerrain.RANGE_STEEPEST * Math.sqrt(Math.max(1e-9, sx * sx + sy * sy + sz * sz - (double) r * r))));
	}

	/** A slope from 0 to 1 in this many steps: flat treads, steep risers. */
	private static double steps(double t, int count) {
		double at = t * count, k = Math.floor(at);
		return t >= 1 ? 1 : (k + smoothstep(0.5, 1, at - k)) / count;
	}

	private static double distance(double ax, double ay, double az, double bx, double by, double bz) {
		return Math.sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by) + (az - bz) * (az - bz));
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.clamp((x - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}
}
