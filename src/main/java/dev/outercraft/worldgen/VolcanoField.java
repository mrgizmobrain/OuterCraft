package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.SplittableRandom;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;

/**
 * A body's volcanoes, as pure math in its own coordinates: a volcanic moon's (kneaded hot by its
 * planet's pull) or a hothouse's. Made once per body from its seed.
 *
 * <p>Most are cones: sides that steepen toward the top, and at the top a crater with a flat floor
 * holding a lake of lava, its surface {@link #LAKE_BELOW_RIM} blocks under the rim. The rim stands at
 * the same height all the way round, so the lake can never spill. On volcanic moons some are paterae
 * instead (as on Io): no cone, a wide pit with a flat floor, a lake of lava in it and a low lip round it.
 * Black flows run down a cone's sides and out over the plain round it, glowing where they are fresh;
 * gold and obsidian lie in its upper slopes, and under the biggest is a chamber of magma, its walls
 * holding ancient debris.
 *
 * <p>Sizes follow the same kind of power law as craters (see {@link CraterField}): many small, a few
 * big. Volcanoes never overlap, and each crater (or pit) is wholly inside one face's map, so its lake
 * is held by that face alone. Each erupts now and then, at its own pace ({@link Volcano#erupting}).
 */
public final class VolcanoField {
	/** The biggest base radius: this share of the half-width, but no more than {@link #LARGEST_BLOCKS} at 1x (√size times that in bigger worlds). */
	static final double LARGEST = 0.3, LARGEST_BLOCKS = 40;
	/** The smallest base radius at 1x, in blocks (√size times that in bigger worlds). */
	static final double SMALLEST = 6;
	/** How crowded they are: volcanoes with a base radius over R number about this times (largest / R)^2. */
	static final double DENSITY = 1.0;
	/** A cone's height, as a share of its base radius. */
	static final double HEIGHT = 0.42;
	/** Its crater's radius, as a share of the base radius; its depth under the rim, as a share of the base radius plus blocks. */
	static final double CRATER = 0.22, CRATER_DEPTH = 0.1, CRATER_DEPTH_BLOCKS = 2;
	/** The lava lake's surface lies this many blocks under the rim (a patera's under the ground round it). */
	static final double LAKE_BELOW_RIM = 2, PATERA_LAKE_BELOW = 1;
	/** A crater this wide (radius, blocks) or more holds a lake. */
	static final double LAKE_FROM = 2.5;
	/** On volcanic moons, this share of them are paterae; a patera's pit is this deep (share of radius plus blocks), its lip this high. */
	static final double PATERAE = 0.3, PIT_DEPTH = 0.08, PIT_DEPTH_BLOCKS = 3, LIP = 1.5;
	/** A patera's pit, out to this share of its radius; its lip slopes away to the second. */
	static final double PIT = 0.9, PATERA_REACH = 1.2;
	/** Flows run out over the plain to this many base radii. */
	public static final double FLOWS_REACH = 1.5;
	/** From this share of the largest radius up, a cone has a chamber of magma deep under it. */
	static final double CHAMBER_FROM = 0.6;
	/** The chamber's radius as a share of the base radius (at least {@link #CHAMBER_LEAST} blocks); its middle this share of the base radius under the ground round the cone. */
	static final double CHAMBER = 0.3, CHAMBER_LEAST = 4, CHAMBER_DOWN = 0.55;
	/** Its walls are this many blocks thick round its lava. */
	public static final double CHAMBER_WALL = 2.5;
	/** Volcanoes erupt every so many ticks, for so many, each its own. */
	static final int PERIOD_LEAST = 2400, PERIOD_MOST = 6000, ERUPTION_LEAST = 300, ERUPTION_MOST = 500;
	/** Where each is tried at most, if it would stand in a sea or on another. */
	private static final int PLACES = 6;
	/** How a cone's sides steepen toward the top (the power of its profile). */
	private static final double STEEPENING = 1.6;

	public enum Kind {
		CONE,
		PATERA
	}

	/** Where on a volcano a point of the cube's surface is. */
	public enum Zone {
		/** Under its lake of lava. */
		LAKE_BED,
		/** Inside its crater (or pit), over the lava. */
		CRATER,
		/** On its rim (or lip). */
		RIM,
		/** On its sides. */
		FLANK,
		/** On the plain round it, where its flows run out. */
		APRON
	}

	/**
	 * One volcano.
	 *
	 * @param x its middle, a point of the cube's surface in body coordinates
	 * @param face the face whose map holds its crater, and its middle there (face-local, a column's middle)
	 * @param radius out to the foot of its cone (or the edge of its lip), in blocks
	 * @param level the ground's height at its middle before it rose (relative to the nominal surface)
	 * @param height how high its cone rises (0 for a patera)
	 * @param crater its crater's (or pit's) radius
	 * @param floor its crater's floor height, rim its rim's, lake its lava's surface (all relative to the nominal surface)
	 */
	public record Volcano(int order, Kind kind, double x, double y, double z, CubeFace face, double lx, double lz, double radius, double level, double height,
			double crater, double floor, double rim, double lake, boolean hasLake, double chamber, double ux, double uy, double uz, double vx, double vy,
			double vz, double[] streaks, int period, int duration, int phase) {
		/** Whether it is erupting at this game time. */
		public boolean erupting(long time) {
			return Math.floorMod(time + phase, period) < duration;
		}

		/** How far into an eruption it is at this game time, 0 to 1, or -1 when it is not erupting. */
		public double eruption(long time) {
			long into = Math.floorMod(time + phase, period);
			return into < duration ? into / (double) duration : -1;
		}

		/** How far its shape reaches from its middle, in blocks. */
		public double reach() {
			return kind == Kind.PATERA ? PATERA_REACH * radius : radius;
		}

		/** The middle of its chamber of magma, in body coordinates (only if it has one). */
		public double[] chamberCenter(int halfWidth) {
			double height = halfWidth + level - CHAMBER_DOWN * radius, k = height / CubeFace.height(x, y, z);
			return new double[] {x * k, y * k, z * k};
		}

		/** A number in [0, 1) of its own, for choices about it. */
		public double roll(int which) {
			return PlanetUnderground.unit(PlanetUnderground.hash(period * 31L + phase, order, which, 0x701CA));
		}
	}

	/** Where a point is on a volcano: which, in which zone, how far out from its middle in radii, and whether a flow runs there. */
	public record Spot(Volcano volcano, Zone zone, double out, boolean flow) {}

	/** Ground heights before the volcanoes, as a function of a point of the cube's surface. */
	interface Ground {
		double at(double sx, double sy, double sz);
	}

	private final BodySpec body;
	private final Volcano[] volcanoes;
	private final double largest;
	/** The middles of the chambers of magma (body coordinates, three to a chamber), and their radii. */
	private final double[] chambers;
	private final double[] chamberRadii;

	/**
	 * @param paterae whether some are paterae (on volcanic moons)
	 * @param lowest volcanoes whose middle's ground is lower than this (relative to the nominal surface) are left out: a hothouse's stand on land, out of its lava seas
	 */
	VolcanoField(BodySpec body, Ground base, boolean paterae, double lowest) {
		this.body = body;
		int r = body.halfWidth();
		double size = Math.sqrt(body.scale());
		this.largest = Math.min(LARGEST * r, LARGEST_BLOCKS * size);
		double smallest = Math.min(largest / 2, SMALLEST * size);
		int count = Math.max(1, (int) Math.round(DENSITY * (largest / smallest) * (largest / smallest)));
		SplittableRandom random = new SplittableRandom(body.seed() ^ 0x701CA_E5L);
		double floor = (smallest / largest) * (smallest / largest);
		List<double[]> made = new ArrayList<>();

		for (int i = 0; i < count; i++) {
			// Every one draws the same numbers whether or not it is kept, so one left out changes no other.
			double u = random.nextDouble(), a = random.nextDouble() * 2 - 1, b = random.nextDouble() * 2 - 1, kind = random.nextDouble(), tall = random.nextDouble();
			int faceIndex = random.nextInt(6);
			double radius = i == 0 ? largest : smallest / Math.sqrt(floor + (1 - floor) * u);
			made.add(new double[] {radius, a, b, faceIndex, kind, tall});
		}

		made.sort((p, q) -> Double.compare(q[0], p[0]));
		List<Volcano> kept = new ArrayList<>();

		for (double[] m : made) {
			double radius = m[0];
			CubeFace face = CubeFace.ALL[(int) m[3]];
			// The biggest is always a cone.
			Kind kind = paterae && !kept.isEmpty() && m[4] < PATERAE ? Kind.PATERA : Kind.CONE;
			double crater = kind == Kind.PATERA ? PIT * radius : Math.max(1.2, CRATER * radius);
			// Its crater (or pit) wholly inside its face's map, down to its floor (the face holds its columns' cells as far out as they are high).
			double inner = r - crater - 4 - body.terrainAmplitude() - (kind == Kind.PATERA ? PIT_DEPTH * radius + PIT_DEPTH_BLOCKS : 0);

			if (inner <= 0) {
				continue;
			}

			// Where it was drawn, else (in a sea, or on another) a few more places of its own.
			SplittableRandom elsewhere = new SplittableRandom(Double.doubleToLongBits(m[1]) ^ Double.doubleToLongBits(m[2]));
			double a = m[1], b = m[2];

			for (int attempt = 0; attempt < PLACES; attempt++) {
				if (attempt > 0) {
					face = CubeFace.ALL[elsewhere.nextInt(6)];
					a = elsewhere.nextDouble() * 2 - 1;
					b = elsewhere.nextDouble() * 2 - 1;
				}

				double lx = Math.floor(a * inner) + 0.5, lz = Math.floor(b * inner) + 0.5;
				Rot90 toBody = face.localToBody();
				double x = toBody.applyX(lx, r, lz), y = toBody.applyY(lx, r, lz), z = toBody.applyZ(lx, r, lz);
				double level = base.at(x, y, z), reach = kind == Kind.PATERA ? PATERA_REACH * radius : radius;

				if (level >= lowest && clear(kept, x, y, z, reach)) {
					kept.add(volcano(kept.size(), kind, face, lx, lz, x, y, z, radius, level, crater, 0.85 + 0.3 * m[5]));
					break;
				}
			}
		}

		this.volcanoes = kept.toArray(new Volcano[0]);
		// Only the few with chambers, as every cell of the body is asked about them.
		List<Volcano> withChambers = kept.stream().filter(v -> v.chamber > 0).toList();
		this.chambers = new double[3 * withChambers.size()];
		this.chamberRadii = new double[withChambers.size()];

		for (int i = 0; i < withChambers.size(); i++) {
			System.arraycopy(withChambers.get(i).chamberCenter(r), 0, chambers, 3 * i, 3);
			chamberRadii[i] = withChambers.get(i).chamber;
		}
	}

	/** Whether a volcano reaching this far from this middle would overlap none of those already kept. */
	private static boolean clear(List<Volcano> kept, double x, double y, double z, double reach) {
		for (Volcano v : kept) {
			double dx = x - v.x, dy = y - v.y, dz = z - v.z, room = reach + v.reach();

			if (dx * dx + dy * dy + dz * dz < room * room) {
				return false;
			}
		}

		return true;
	}

	private Volcano volcano(int order, Kind kind, CubeFace face, double lx, double lz, double x, double y, double z, double radius, double level, double crater,
			double tall) {
		double height, floor, rim, lake;

		if (kind == Kind.CONE) {
			height = HEIGHT * radius * tall;
			rim = level + height;
			floor = rim - Math.min(CRATER_DEPTH * radius + CRATER_DEPTH_BLOCKS, 0.8 * height + 1);
			lake = rim - LAKE_BELOW_RIM;
		} else {
			height = 0;
			rim = level + LIP;
			floor = level - (PIT_DEPTH * radius + PIT_DEPTH_BLOCKS);
			lake = level - PATERA_LAKE_BELOW;
		}

		boolean hasLake = lake > floor + 0.5 && crater >= LAKE_FROM;
		double chamber = kind == Kind.CONE && radius >= CHAMBER_FROM * largest ? Math.max(CHAMBER_LEAST, CHAMBER * radius) : 0;
		// Two directions along the surface at its middle, for which way round it a point is.
		double n = Math.sqrt(x * x + y * y + z * z), nx = x / n, ny = y / n, nz = z / n;
		double ax = Math.abs(nx) < 0.9 ? 1 : 0, ay = ax == 1 ? 0 : 1;
		double ux = ay * nz, uy = -ax * nz, uz = ax * ny - ay * nx, ul = Math.sqrt(ux * ux + uy * uy + uz * uz);
		ux /= ul;
		uy /= ul;
		uz /= ul;
		double vx = ny * uz - nz * uy, vy = nz * ux - nx * uz, vz = nx * uy - ny * ux;
		long h = PlanetUnderground.hash(body.seed() ^ 0x5EA4, order, (int) Math.floor(x), (int) Math.floor(z));
		// Its flows: three waves round it, of a few, several and many lobes, at their own phases.
		double[] streaks = {3 + Math.floor(3 * PlanetUnderground.unit(h)), 7 + Math.floor(3 * PlanetUnderground.unit(h * 3 + 1)), 13 + Math.floor(5 * PlanetUnderground.unit(h * 5 + 2)),
				2 * Math.PI * PlanetUnderground.unit(h * 7 + 3), 2 * Math.PI * PlanetUnderground.unit(h * 11 + 4), 2 * Math.PI * PlanetUnderground.unit(h * 13 + 5),
				2 * Math.PI * PlanetUnderground.unit(h * 17 + 6)};
		int period = PERIOD_LEAST + (int) ((PERIOD_MOST - PERIOD_LEAST) * PlanetUnderground.unit(h * 19 + 7));
		int duration = ERUPTION_LEAST + (int) ((ERUPTION_MOST - ERUPTION_LEAST) * PlanetUnderground.unit(h * 23 + 8));
		int phase = (int) (period * PlanetUnderground.unit(h * 29 + 9));
		return new Volcano(order, kind, x, y, z, face, lx, lz, radius, level, height, crater, floor, rim, lake, hasLake, chamber, ux, uy, uz, vx, vy, vz, streaks,
				period, duration, phase);
	}

	/** Every volcano, biggest first. */
	public List<Volcano> volcanoes() {
		return Collections.unmodifiableList(Arrays.asList(volcanoes));
	}

	/** The most any rises above the ground round it. */
	public double tallest() {
		double most = 0;

		for (Volcano v : volcanoes) {
			most = Math.max(most, v.kind == Kind.PATERA ? LIP : v.height);
		}

		return most;
	}

	/** The deepest any pit falls below the ground round it. */
	public double deepestPit() {
		double most = 0;

		for (Volcano v : volcanoes) {
			most = Math.max(most, v.level - v.floor);
		}

		return most;
	}

	/** The volcano whose shape (or flows) reaches a point of the cube's surface, if any, and how far out it is in radii. */
	private @Nullable Volcano near(double sx, double sy, double sz, double radii, double[] out) {
		Volcano nearest = null;
		out[0] = Double.POSITIVE_INFINITY;

		// The one it is farthest in on: flows run out past the foot of a cone, maybe onto another's.
		for (Volcano v : volcanoes) {
			double dx = sx - v.x, dy = sy - v.y, dz = sz - v.z, reach = radii * v.radius, d2 = dx * dx + dy * dy + dz * dz;

			if (d2 < reach * reach && Math.sqrt(d2) / v.radius < out[0]) {
				out[0] = Math.sqrt(d2) / v.radius;
				nearest = v;
			}
		}

		return nearest;
	}

	/** The ground's height at a point of the cube's surface, given its height there before any volcano. */
	public double heightAt(double sx, double sy, double sz, double before) {
		double[] out = new double[1];
		Volcano v = near(sx, sy, sz, PATERA_REACH, out);
		return v == null ? before : shape(v, out[0], before);
	}

	/** The ground on a volcano this many radii from its middle, where it was {@code h}. */
	static double shape(Volcano v, double x, double h) {
		if (v.kind == Kind.CONE) {
			double c = v.crater / v.radius;

			if (x < c) {
				// The crater: a flat floor, then walls up to the rim.
				return v.floor + (v.rim - v.floor) * smoothstep(0.55, 1, x / c);
			}

			if (x >= 1) {
				return h;
			}

			// The sides, steepening toward the top; lifted where the ground round it is low, so the rim
			// stands at least at the same height all the way round.
			double u = (x - c) / (1 - c);
			return h + v.height * Math.pow(1 - u, STEEPENING) + Math.max(0, v.level - h) * (1 - smoothstep(c, 1, x));
		}

		if (x < 0.75 * PIT / 0.9) {
			return v.floor;
		}

		if (x < PIT) {
			return v.floor + (v.rim - v.floor) * smoothstep(0.75 * PIT / 0.9, PIT, x);
		}

		if (x < PATERA_REACH) {
			return h + Math.max(0, v.rim - h) * (1 - smoothstep(PIT, PATERA_REACH, x));
		}

		return h;
	}

	/**
	 * The surface of the lava lake over a point of the cube's surface (relative to the nominal
	 * surface), or NaN where there is none: in a crater (or pit) holding one.
	 */
	public double lakeAt(double sx, double sy, double sz) {
		double[] out = new double[1];
		Volcano v = near(sx, sy, sz, PIT, out);

		if (v == null || !v.hasLake || out[0] * v.radius >= v.crater) {
			return Double.NaN;
		}

		return v.lake;
	}

	/** The surface of the lava lake in any crater (or pit) within this many blocks of a point of the cube's surface, or NaN where there is none. */
	public double lakeNear(double sx, double sy, double sz, double within) {
		for (Volcano v : volcanoes) {
			double dx = sx - v.x, dy = sy - v.y, dz = sz - v.z, reach = v.crater + within;

			if (v.hasLake && dx * dx + dy * dy + dz * dz < reach * reach) {
				return v.lake;
			}
		}

		return Double.NaN;
	}

	/** Where a point of the cube's surface is on a volcano, given whether lava lies over its ground, or null where none reaches. */
	public @Nullable Spot spotAt(double sx, double sy, double sz, boolean underLava) {
		double[] out = new double[1];
		Volcano v = near(sx, sy, sz, FLOWS_REACH, out);

		if (v == null) {
			return null;
		}

		double x = out[0], c = v.crater / v.radius;
		boolean flow = flow(v, sx, sy, sz, x);
		Zone zone;

		if (x < c) {
			zone = underLava ? Zone.LAKE_BED : Zone.CRATER;
		} else if (x < (v.kind == Kind.PATERA ? PATERA_REACH : c + 0.12)) {
			zone = Zone.RIM;
		} else if (x < 1 && v.kind == Kind.CONE) {
			zone = Zone.FLANK;
		} else if (flow) {
			zone = Zone.APRON;
		} else {
			return null;
		}

		return new Spot(v, zone, x, flow);
	}

	/**
	 * Whether a flow runs over a point this many radii from a volcano's middle: by which way round it
	 * the point is, in lobes that wander as they go down, fewer reaching farther out.
	 */
	private static boolean flow(Volcano v, double sx, double sy, double sz, double x) {
		double dx = sx - v.x, dy = sy - v.y, dz = sz - v.z;
		double a = dx * v.ux + dy * v.uy + dz * v.uz, b = dx * v.vx + dy * v.vy + dz * v.vz;
		double[] s = v.streaks;
		double angle = Math.atan2(b, a) + 0.25 * Math.sin(6 * x + s[6]);
		double wave = 0.55 * Math.sin(s[0] * angle + s[3]) + 0.3 * Math.sin(s[1] * angle + s[4]) + 0.15 * Math.sin(s[2] * angle + s[5]);
		return wave > 0.15 + 0.5 * smoothstep(0.3, FLOWS_REACH, x);
	}

	/** Blocks of a volcano's ground. */
	public enum Block {
		BASALT,
		SMOOTH_BASALT,
		BLACKSTONE,
		MAGMA,
		OBSIDIAN,
		TUFF,
		GRAVEL,
		SULFUR,
		GOLD_ORE,
		ANCIENT_DEBRIS,
		LAVA
	}

	/** In a cone's upper slopes (out to this share of its radius, this many blocks down), gold ore and obsidian, each this share of the cells. */
	static final double RICH_OUT = 0.7, GOLD = 0.025, OBSIDIAN_CLUMPS = 0.1;
	static final int RICH_DOWN = 3;
	/** Its skin of volcanic rock is at least this many blocks thick. */
	static final int SKIN = 4;
	/** In a chamber's walls, these shares of ancient debris and gold. */
	static final double DEBRIS = 0.04, CHAMBER_GOLD = 0.06;

	/**
	 * The block of a volcano's ground {@code depth} blocks under the top of a column on it, at body
	 * cell (bx, by, bz); or null where it is the body's own ground.
	 */
	public @Nullable Block blockAt(Spot spot, int bx, int by, int bz, int depth) {
		Volcano v = spot.volcano();
		double x = spot.out();
		long h = PlanetUnderground.hash(body.seed() ^ 0x5EA5, bx, by, bz);
		double roll = PlanetUnderground.unit(h), clump = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() ^ 0x0B5D, bx >> 1, by >> 1, bz >> 1));
		// How thick the cone's rock is here, over the ground it was built on.
		double cone = v.kind == Kind.CONE && x < 1 ? v.height * Math.pow(1 - Math.max(0, x - v.crater / v.radius) / (1 - v.crater / v.radius), STEEPENING) : 0;

		if (spot.zone() == Zone.APRON) {
			return depth < 2 ? roll < 0.55 ? Block.BASALT : Block.BLACKSTONE : null;
		}

		if (depth >= Math.max(SKIN, cone + 1)) {
			return null;
		}

		if (v.kind == Kind.CONE && x < RICH_OUT && depth <= RICH_DOWN && spot.zone() != Zone.LAKE_BED) {
			if (roll < GOLD) {
				return Block.GOLD_ORE;
			}

			if (clump < OBSIDIAN_CLUMPS) {
				return Block.OBSIDIAN;
			}
		}

		return switch (spot.zone()) {
			case LAKE_BED -> depth == 0 && roll < 0.5 ? Block.MAGMA : roll < 0.75 ? Block.BASALT : Block.BLACKSTONE;
			case CRATER -> roll < 0.4 ? Block.BLACKSTONE : roll < 0.7 ? Block.BASALT : roll < 0.9 ? Block.OBSIDIAN : Block.MAGMA;
			case RIM -> depth > 1 ? Block.BASALT : roll < 0.35 ? Block.SULFUR : roll < 0.6 ? Block.TUFF : roll < 0.85 ? Block.BASALT : Block.OBSIDIAN;
			case FLANK -> {
				if (spot.flow()) {
					// Fresh flows glow near the top.
					yield depth == 0 && x < 0.9 && roll < 0.25 ? Block.MAGMA : roll < 0.6 ? Block.BASALT : Block.BLACKSTONE;
				}

				yield depth > 1 ? clump < 0.5 ? Block.BASALT : Block.TUFF : roll < 0.5 ? Block.TUFF : roll < 0.75 ? Block.BASALT : roll < 0.87 ? Block.GRAVEL : Block.SULFUR;
			}
			case APRON -> null;
		};
	}

	/**
	 * Inside a big cone's chamber of magma (body cell bx, by, bz): its lava, or its walls (with ancient
	 * debris and gold); null outside every chamber.
	 */
	public @Nullable Block chamberAt(int bx, int by, int bz) {
		double x = bx + 0.5, y = by + 0.5, z = bz + 0.5;

		for (int i = 0; i < chamberRadii.length; i++) {
			double radius = chamberRadii[i];

			if (radius <= 0) {
				continue;
			}

			double dx = x - chambers[3 * i], dy = y - chambers[3 * i + 1], dz = z - chambers[3 * i + 2], d2 = dx * dx + dy * dy + dz * dz;

			if (d2 >= radius * radius) {
				continue;
			}

			if (Math.sqrt(d2) < radius - CHAMBER_WALL) {
				return Block.LAVA;
			}

			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() ^ 0xC4A3, bx, by, bz));
			return roll < DEBRIS ? Block.ANCIENT_DEBRIS : roll < DEBRIS + CHAMBER_GOLD ? Block.GOLD_ORE : roll < 0.3 ? Block.MAGMA : roll < 0.65 ? Block.BLACKSTONE : Block.BASALT;
		}

		return null;
	}


	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}
}
