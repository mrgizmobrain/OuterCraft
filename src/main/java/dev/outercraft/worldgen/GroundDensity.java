package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;


import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;

/**
 * A planet's ground in 3D (Phase 8b), as the game's own is made: a density, positive in the ground and negative in the
 * air, rather than one height per column, so the ground can lean out over itself (overhangs, undercut cliffs, arches).
 *
 * <p>The density is the game's own "sloped cheese": how far a point is below the land's height there, scaled by how
 * sharply the land gives way to air ({@link VanillaShape}'s offset, factor and jaggedness, from its climate noises
 * round the cube), plus 3D noise that bends it. Heights are measured the cube's way ({@link CubeFace#height}): a point's
 * height is its distance out along its face's axis. The land's height over a point is read straight below it on its
 * face's square, as the game's columns stand, clamped to the square ({@link #surfacePoint}): so over an edge it is
 * read at the edge, whichever face asks, and the land of two faces meets there as a cube's corner, with no seam. (Read
 * along the line from the center instead, every column would lean out toward the edges, and every steep slope facing
 * an edge would overhang.) The 3D noise is sampled at that surface point, moved out along its direction by the point's
 * height, so it too runs on over the edges with no seam.
 *
 * <p>As in the game, the density is worked out on a coarse lattice (every {@value #STEP} blocks across a face and
 * {@value #STEP_Y} up) and blended between, so it costs about what the game's own does. Each face blends on its own
 * lattice; a cell is ground by its owning face's ({@link #isGround}), which is what that face makes it, so every face
 * agrees about every cell. The land's height and climate are themselves read from a lattice over each face's surface
 * ({@value #SURFACE_STEP} blocks apart), whose points on an edge are the same points on both faces.
 *
 * <p>A column's ground is a few runs of solid cells (usually one; more under an overhang or a floating rock). Its top,
 * as everything that stands on the ground asks it ({@link #groundOffset}), is the top of the highest run at least
 * {@value #SUPPORT} cells thick: not a thin ledge or a floating rock over it.
 *
 * <p>A world of its own land (not the game's: {@link TerrainRecipe.Source#OWN}) gives its land's height from
 * {@link PlanetTerrain}'s own continents and ranges, the 3D noise bending it the same way. A recipe's 3D landforms
 * (Phase 8d) are terms of the density: arches hollowed through the ground along coasts, sinkholes dropping from the
 * surface, rocks floating over the land (which a column's top skips, as it does a thin ledge).
 *
 * <p>Pure math, safe from any thread.
 */
public final class GroundDensity {
	/** A planet's own land's height (blocks above the nominal surface) at a point of the cube's surface, eased in under its limits. */
	@FunctionalInterface
	public interface Heights {
		double at(double sx, double sy, double sz);
	}

	/** The 3D lattice: across a face and up it (the game blends over 4 and 8 of its blocks; a planet's land is about half the game's size, so finer up). */
	static final int STEP = 4, STEP_Y = 4;
	/** Columns are worked out in square patches this wide, each from its own piece of the lattice. */
	static final int PATCH = 16;
	/** The surface lattice: about this many blocks apart, a whole number of them across each face. */
	static final double SURFACE_STEP = 4;
	/** The surface lattice is worked out in square tiles of this many points a side. */
	static final int TILE = 16;
	/** A run of ground at least this thick holds up what stands on it. */
	static final int SUPPORT = 4;
	/** A planet's hills' height ({@link BodySpec#terrainAmplitude}) per unit of fit: at a 1.5x world, Cradle's land is half the game's height. */
	static final double AMPLITUDE_PER_FIT = 60;
	/** How far above the land's height, and below it, the 3D noise still reaches (blocks), fading to nothing. */
	static final double TAPER_ABOVE = 28, TAPER_BELOW = 14;
	/** The 3D noise: its strength (in the game's density units) and its scale, across and up (the game's blocks). */
	static final double BASE_STRENGTH = 0.6, BASE_ACROSS = 72, BASE_UP = 56;
	static final int BASE_OCTAVES = 3;
	/** The land's top eases in this far under the build limit, and its share of the room under the peak limit. */
	static final double CEILING_ROOM = 8, EASED_SHARE = 0.25;
	/** The game's lowest offset (its deepest ocean floors, by its offset spline), below sea level, for how deep the ground can go. */
	static final double LOWEST_OFFSET = 0.75;

	/** Cradle's spawn, at the middle of its top face: inland between these heights (blocks above the nominal surface), the ground round it land. */
	static final double SPAWN_LOW = 2, SPAWN_HIGH = 24, SPAWN_AREA = 0.12;
	static final int SPAWN_TRIES = 64;

	/** How sharply a world of its own land gives way to air (the game's factor, as in its hills). */
	static final float OWN_FACTOR = 3;
	/** The sea's top (blocks above the nominal surface), as {@link PlanetTerrain}'s water. */
	static final double SEA = PlanetTerrain.SEA_LEVEL_OFFSET;
	/** Arches: how far from the sea's level land is hollowed, the noise's scale (blocks), how near zero it is hollowed, and how hard. */
	static final double ARCH_COAST = 10, ARCH_SCALE = 22, ARCH_WIDTH = 0.16, ARCH_CUT = 4;
	/** Sinkholes: the cells they are in (blocks), the share of cells with one, and how wide and deep. */
	static final double SINK_CELL = 60, SINK_CHANCE = 0.3, SINK_NARROWEST = 3, SINK_WIDEST = 7, SINK_SHALLOWEST = 16, SINK_DEEPEST = 40;
	/** Floating rocks: their cells (blocks), the share with one, how high over the land, how wide; and how far over the land a run's bottom must be to be one. */
	static final double FLOAT_CELL = 44, FLOAT_CHANCE = 0.45, FLOAT_LOW = 14, FLOAT_HIGH = 34, FLOAT_NARROWEST = 4, FLOAT_WIDEST = 9, FLOAT_GAP = 6;

	/** No floating rock over a column ({@link #rockOver}). */
	public static final long NO_ROCK = Long.MIN_VALUE;

	/** The surface lattice's fields. */
	static final int CONTINENTS = 0, EROSION = 1, RIDGES = 2, TEMPERATURE = 3, VEGETATION = 4, HEIGHT = 5, FACTOR = 6, PLAIN = 7, FIELDS = 8;

	private final int r;
	/** The game's land, for a world of it; else null. */
	private final @Nullable VanillaShape shape;
	/** A world of its own land's heights; else null. */
	private final @Nullable Heights own;
	/** Landforms laid over the game's land (a world of its own land has them in its heights); else null. The land without them is kept in {@link #PLAIN}. */
	private final @Nullable Landforms over;
	/** The hills' height the landforms go by. */
	private final double amplitude;
	/** Its 3D landforms. */
	private final boolean arches, sinkholes, floating;
	private final Noise3 archA, archB;
	private final long seedSalt;
	/** Blocks of the planet per block of the game's, across and up. */
	private final double fitAcross, fitUp;
	private final Noise3 base;
	private final double strength;
	private final double reach, riseLimit;
	/** The surface lattice's cells across a face, and its tiles. */
	private final int n, tiles;
	private final AtomicReferenceArray<float[]> surface;
	/** The lowest and highest lattice levels: every cell below the lowest is ground, every one above the highest air. */
	private final int lowLevel, highLevel;
	/** The most the ground rises above the nominal surface anywhere, and falls below it. */
	final int maxRise, maxDepth;
	/** How far over the land the 3D noise and landforms reach, blocks. */
	final double above;
	/** Patches worked out lately, each in the one place its number gives it: a face of a world of the default size fits, and threads never wait for each other. */
	private final AtomicReferenceArray<Patch> patches = new AtomicReferenceArray<>(KEPT * KEPT);
	private static final int KEPT = 32;

	/** A patch's columns' runs of ground ({@link #column}), by x, then z. */
	private record Patch(long key, int[][] columns) {
	}

	/**
	 * @param reach     how far from the center the top of the ground may reach (as {@link PlanetTerrain}'s)
	 * @param riseLimit the highest the land may rise anywhere, eased in under
	 */
	public GroundDensity(BodySpec body, TerrainRecipe recipe, double reach, double riseLimit) {
		this(body, recipe, reach, riseLimit, null, 0, null);
	}

	/**
	 * @param own      a world of its own land's heights ({@link TerrainRecipe.Source#OWN}); null for the game's land
	 * @param ownDepth how far below the nominal surface its own land goes, at most
	 * @param forms    landforms, for the game's land (its own land's heights have them already); null for none
	 */
	GroundDensity(BodySpec body, TerrainRecipe recipe, double reach, double riseLimit, @Nullable Heights own, int ownDepth, @Nullable Landforms forms) {
		this.r = body.halfWidth();
		this.own = recipe.source() == TerrainRecipe.Source.OWN ? own : null;
		this.over = this.own == null ? forms : null;
		this.amplitude = Math.max(1, body.terrainAmplitude());
		this.arches = recipe.has(TerrainRecipe.Landform.ARCHES);
		this.sinkholes = recipe.has(TerrainRecipe.Landform.SINKHOLES);
		this.floating = recipe.has(TerrainRecipe.Landform.FLOATING_ROCKS);
		this.archA = new Noise3(body.seed() ^ 0x0A2C_4E5L);
		this.archB = new Noise3(body.seed() ^ 0x0A2C_4E6L);
		this.seedSalt = body.seed();
		this.fitUp = Math.max(1, body.terrainAmplitude()) / AMPLITUDE_PER_FIT;
		this.fitAcross = fitUp * recipe.stretch();
		this.strength = BASE_STRENGTH * recipe.strength();
		this.base = new Noise3(body.seed() ^ 0x3D5E_17A9_C0FF_EEL);
		this.reach = reach;
		this.riseLimit = riseLimit;
		this.n = Math.max(4, (int) Math.round(2 * r / SURFACE_STEP));
		this.tiles = (n + TILE) / TILE;
		this.surface = new AtomicReferenceArray<>(6 * tiles * tiles);
		this.shape = this.own != null ? null : body.isCradle() ? onLand(body, recipe) : new VanillaShape(body.seed(), recipe.broad(), recipe.climate(), recipe.continents(), recipe.variety());

		// The deepest the land goes below the sea (the game's ocean floors, fitted, or its own); and the 3D noise's and landforms' reach round the land.
		double deepest = this.own != null ? ownDepth : 1 + fitUp * (128 * LOWEST_OFFSET - 65);
		double below = Math.max(TAPER_BELOW, sinkholes ? SINK_DEEPEST : 0);
		this.above = Math.max(TAPER_ABOVE, floating ? FLOAT_HIGH + 2 * FLOAT_WIDEST : 0);
		this.maxDepth = (int) Math.min(Math.ceil(deepest + below + 2), r - body.coreHalfWidth() - 8);
		this.maxRise = (int) Math.min(Math.ceil(riseLimit + above), Math.floor(reach - r));
		this.lowLevel = Math.floorDiv(r - maxDepth - 1, STEP_Y);
		this.highLevel = -Math.floorDiv(-(r + maxRise + 1), STEP_Y);
	}

	/** Cradle's land: the first of a fixed sequence of the game's shapes that puts its spawn inland, else the best of them. */
	private VanillaShape onLand(BodySpec body, TerrainRecipe recipe) {
		VanillaShape best = null;
		double bestScore = Double.NEGATIVE_INFINITY;

		for (int attempt = 0; attempt < SPAWN_TRIES; attempt++) {
			VanillaShape candidate = new VanillaShape(body.seed() + attempt * 0x9E37_79B9_7F4A_7C15L, recipe.broad(), recipe.climate());
			double middle = rawHeight(candidate, 0, r, 0), score = Math.min(middle - SPAWN_LOW, SPAWN_HIGH - middle), around = SPAWN_AREA * r;

			for (int i = 0; i < 8 && score > bestScore; i++) {
				double angle = i * Math.PI / 4;
				score = Math.min(score, rawHeight(candidate, around * Math.cos(angle), r, around * Math.sin(angle)) - 1);
			}

			if (score >= 0) {
				return candidate;
			}

			if (score > bestScore) {
				bestScore = score;
				best = candidate;
			}
		}

		return best;
	}

	/** The land's height in the direction of a point of the cube's surface, before easing under the limits (blocks above the nominal surface). */
	private double rawHeight(VanillaShape shape, double sx, double sy, double sz) {
		VanillaShape.Sample sample = shape.sample(sx / fitAcross, sy / fitAcross, sz / fitAcross);
		double jag = sample.jaggedness() * shape.jagged(sx / fitAcross, sy / fitAcross, sz / fitAcross);
		// The game's land stands where its depth is 0: y = 128 + 128 (offset + jag), its sea level at 63 (here one below the nominal surface).
		return -1 + fitUp * (65 + 128 * (sample.offset() + jag));
	}

	/** The room above the nominal surface under the build limit, in the direction of a surface point this far from the center. */
	private double ceiling(double distance) {
		return reach * r / distance - r;
	}

	/** The land's height, eased in under the peak limit and the build limit. */
	private double eased(double height, double distance) {
		double most = Math.min(ceiling(distance) - CEILING_ROOM, riseLimit);
		double easeFrom = most * (1 - EASED_SHARE);

		if (height <= easeFrom) {
			return height;
		}

		double room = most - easeFrom;
		return most - room * Math.exp(-(height - easeFrom) / room);
	}

	// ---- The surface lattice ----

	/** The surface lattice's fields at a point of the cube's surface (body coordinates), blended from its four nearest points. */
	private void surfaceAt(double sx, double sy, double sz, float[] out, int fields) {
		CubeFace face = CubeFace.owner(sx, sy, sz);
		Rot90 toLocal = face.bodyToLocal();
		double scale = n / (2.0 * r);
		double gi = Math.clamp((toLocal.applyX(sx, sy, sz) + r) * scale, 0, n), gj = Math.clamp((toLocal.applyZ(sx, sy, sz) + r) * scale, 0, n);
		int i0 = Math.min((int) gi, n - 1), j0 = Math.min((int) gj, n - 1);
		double fi = gi - i0, fj = gj - j0;
		float[] a = tile(face, i0, j0), b = tile(face, i0 + 1, j0), c = tile(face, i0, j0 + 1), d = tile(face, i0 + 1, j0 + 1);
		int ia = at(i0, j0), ib = at(i0 + 1, j0), ic = at(i0, j0 + 1), id = at(i0 + 1, j0 + 1);

		for (int f = 0; f < fields; f++) {
			double top = a[ia + f] + (b[ib + f] - a[ia + f]) * fi, bottom = c[ic + f] + (d[id + f] - c[ic + f]) * fi;
			out[f] = (float) (top + (bottom - top) * fj);
		}
	}

	/** Where a surface lattice point's fields start in its tile. */
	private static int at(int i, int j) {
		return ((i % TILE) * TILE + j % TILE) * FIELDS;
	}

	/** The tile holding a surface lattice point, worked out the first time it is asked for. */
	private float[] tile(CubeFace face, int i, int j) {
		int ti = i / TILE, tj = j / TILE, index = (face.ordinal() * tiles + ti) * tiles + tj;
		float[] tile = surface.get(index);

		if (tile == null) {
			tile = makeTile(face, ti, tj);
			// (Two threads may both make it; they make the same, and the first one in is kept.)
			surface.compareAndSet(index, null, tile);
			tile = surface.get(index);
		}

		return tile;
	}

	private float[] makeTile(CubeFace face, int ti, int tj) {
		float[] tile = new float[TILE * TILE * FIELDS];
		Rot90 toBody = face.localToBody();

		for (int a = 0; a < TILE; a++) {
			for (int b = 0; b < TILE; b++) {
				int i = ti * TILE + a, j = tj * TILE + b;

				if (i > n || j > n) {
					continue;
				}

				// Exactly the same point for both faces of an edge: (2i - n) r / n is exact at the ends, and negates exactly.
				double u = (2 * i - n) * (double) r / n, v = (2 * j - n) * (double) r / n;
				double sx = toBody.applyX(u, r, v), sy = toBody.applyY(u, r, v), sz = toBody.applyZ(u, r, v);
				int at = (a * TILE + b) * FIELDS;

				if (own != null) {
					// Its own land: only its height (already eased in under its limits), and the game's factor in hills.
					tile[at + HEIGHT] = (float) own.at(sx, sy, sz);
					tile[at + FACTOR] = OWN_FACTOR;
					continue;
				}

				VanillaShape.Sample sample = shape.sample(sx / fitAcross, sy / fitAcross, sz / fitAcross);
				double jag = sample.jaggedness() * shape.jagged(sx / fitAcross, sy / fitAcross, sz / fitAcross);
				double height = -1 + fitUp * (65 + 128 * (sample.offset() + jag));
				tile[at + CONTINENTS] = sample.continents();
				tile[at + EROSION] = sample.erosion();
				tile[at + RIDGES] = sample.ridges();
				tile[at + TEMPERATURE] = sample.temperature();
				tile[at + VEGETATION] = sample.vegetation();
				tile[at + PLAIN] = (float) height;
				height = over == null ? height : formed(sx, sy, sz, height, tile, at);
				tile[at + HEIGHT] = (float) eased(height, Math.sqrt(sx * sx + sy * sy + sz * sz));
				tile[at + FACTOR] = sample.factor();
			}
		}

		return tile;
	}

	/**
	 * The game's land with the landforms over it, its climate put right for them: where they make sea of land it is the sea's, and the
	 * other way round, and what they raise high has the game's mountains' climate (worn down little, near a ridge, colder).
	 */
	private double formed(double sx, double sy, double sz, double plain, float[] tile, int at) {
		double big = over.big(sx, sy, sz, plain), raised = (big - plain) / amplitude;

		if (big < SEA && plain >= SEA) {
			tile[at + CONTINENTS] = (float) (tile[at + CONTINENTS] + smoothstep(0, 8, SEA - big) * (Math.min(tile[at + CONTINENTS], SEA_CLIMATE) - tile[at + CONTINENTS]));
		} else if (big >= SEA && plain < SEA) {
			tile[at + CONTINENTS] = Math.max(tile[at + CONTINENTS], (float) (COAST_CLIMATE + 0.25 * smoothstep(0, 12, big - SEA)));
		}

		if (raised > 0.5) {
			float high = (float) smoothstep(0.5, 2.2, raised);
			tile[at + EROSION] += high * (Math.min(tile[at + EROSION], -0.85f) - tile[at + EROSION]);
			tile[at + RIDGES] += high * (0.62f - tile[at + RIDGES]);
			tile[at + CONTINENTS] = Math.max(tile[at + CONTINENTS], 0.3f * high);
			tile[at + TEMPERATURE] -= 0.45f * high;
		}

		return over.over(sx, sy, sz, plain);
	}

	/** The game's continentalness for a sea a landform has made, and for a coast one has. */
	private static final double SEA_CLIMATE = -0.3, COAST_CLIMATE = -0.12;

	/** The game's land's height at a point of the cube's surface before any landforms over it, not eased in (blocks above the nominal surface). */
	double plainAt(double sx, double sy, double sz) {
		float[] out = new float[FIELDS];
		surfaceAt(sx, sy, sz, out, FIELDS);
		return out[PLAIN];
	}

	/** The land's height (blocks above the nominal surface) in the direction of a point of the cube's surface: where the ground would be without the 3D noise. */
	public double heightAt(double sx, double sy, double sz) {
		float[] out = new float[FIELDS];
		surfaceAt(sx, sy, sz, out, FIELDS);
		return out[HEIGHT];
	}

	/** The game's climate (continentalness, erosion, ridges, temperature, vegetation) at a point of the cube's surface. */
	public float[] climateAt(double sx, double sy, double sz) {
		float[] out = new float[FIELDS];
		surfaceAt(sx, sy, sz, out, FIELDS);
		return out;
	}

	// ---- The density ----

	/**
	 * The point of the cube's surface whose land a point (body coordinates, this far out along its face's axis) is over:
	 * above the nominal surface, straight below it on its face's square, clamped to the square (every coordinate kept
	 * within the half-width: the same rule for every face, so continuous over the edges and corners); below it, along the
	 * line from the center (which is the same at the surface, and keeps the faces agreeing deep under an edge, where the
	 * clamp would not).
	 */
	double[] surfacePoint(double x, double y, double z, double c) {
		if (c >= r) {
			return new double[] {Math.clamp(x, -r, r), Math.clamp(y, -r, r), Math.clamp(z, -r, r)};
		}

		double k = r / c;
		return new double[] {x * k, y * k, z * k};
	}

	/** The density at a point (body coordinates): positive in the ground, negative in the air, before caves. */
	public double density(double x, double y, double z) {
		return density(x, y, z, new float[FIELDS]);
	}

	private double density(double x, double y, double z, float[] scratch) {
		double c = CubeFace.height(x, y, z);
		double[] s = surfacePoint(x, y, z, c);
		double sx = s[0], sy = s[1], sz = s[2], distance = Math.sqrt(sx * sx + sy * sy + sz * sz);
		double h = c - r, top = ceiling(distance);

		// Never past the build limit.
		if (h >= top) {
			return -1 - (h - top);
		}

		surfaceAt(sx, sy, sz, scratch, FACTOR + 1);
		return densityOver(sx, sy, sz, distance, h, scratch);
	}

	/** The density this high over a point of the cube's surface (this far from the center), of the land there ({@link #surfaceAt}); under the build limit. */
	private double densityOver(double sx, double sy, double sz, double distance, double h, float[] surface) {
		double land = surface[HEIGHT], factor = surface[FACTOR];
		// The game's sloped cheese: its depth below the land (128 of its blocks to a unit) times the factor, four times as steep below as above.
		double d = (land - h) / (128 * fitUp) * factor;
		d = d > 0 ? 4 * d : d;
		double over = h - land, taper = over > 0 ? 1 - over / TAPER_ABOVE : 1 + over / TAPER_BELOW;

		if (taper > 0 && strength > 0) {
			// Across along the surface, up along the point's direction: continuous over the edges.
			double across = 1 / (fitAcross * BASE_ACROSS), up = h / (fitUp * BASE_UP) / distance, m = across + up;
			d += strength * taper * base.fbm(sx * m, sy * m, sz * m, BASE_OCTAVES);
		}

		return d;
	}

	/** Whether its land is the game's own ({@link VanillaShape}), with the game's climate and biomes; else the planet's own. */
	public boolean isVanilla() {
		return shape != null;
	}

	// ---- Landforms in 3D (Phase 8d) ----

	/**
	 * The 3D landforms over one column, worked out once for all its cells and applied to each cell's blended density
	 * ({@link #patch}): sharper than the lattice could hold, so exact to the block. Arches and stacks are ground near the
	 * sea hollowed through where two 3D noises are both near zero (as the game's noodle caves are made); sinkholes round
	 * shafts dropping from the surface; floating rocks hanging over the land. Each is by cells of the cube's surface,
	 * straight up and down the column.
	 */
	private final class ColumnForms {
		/** The land's exact height here, and how far it is above the lattice's (a world of its own land: its spires', terraces' and canyons' detail). */
		final double land, shift;
		final double coast;
		final double[] sinks = new double[16], rocks = new double[24];
		int sinkCount, rockCount;
		/** The lowest and the highest that {@link #apply} changes anything here, blocks over the nominal surface. */
		double lowest = Double.POSITIVE_INFINITY, highest = Double.NEGATIVE_INFINITY;

		ColumnForms(double land, double shift, double coast) {
			this.land = land;
			this.shift = shift;
			this.coast = coast;
		}

		boolean empty() {
			return shift == 0 && coast <= 0 && sinkCount == 0 && rockCount == 0;
		}

		/** Works out {@link #lowest} and {@link #highest}, once all that is over the column is known. */
		void reach() {
			if (coast > 0) {
				reach(SEA - 3, land + 2);
			}

			for (int i = 0; i < sinkCount; i += 2) {
				reach(land - sinks[i], land + 2);
			}

			for (int i = 0; i < rockCount; i += 3) {
				reach(rocks[i] - 2.2 * ROCK_ENDS * 0.6 * rocks[i + 1], rocks[i] + ROCK_ENDS * 0.6 * rocks[i + 1]);
			}
		}

		private void reach(double from, double to) {
			lowest = Math.min(lowest, from);
			highest = Math.max(highest, to);
		}

		/** A cell's density (this high over the nominal surface, its middle at this body point) with the landforms. */
		double apply(double d, double h, double bx, double by, double bz) {
			if (coast > 0 && h >= SEA - 3 && h <= land + 2) {
				double tunnel = Math.abs(archA.sample(bx / ARCH_SCALE, by / ARCH_SCALE, bz / ARCH_SCALE)) + Math.abs(archB.sample(bx / ARCH_SCALE, by / ARCH_SCALE, bz / ARCH_SCALE));

				if (tunnel < ARCH_WIDTH) {
					d -= coast * ARCH_CUT * (1 - tunnel / ARCH_WIDTH);
				}
			}

			for (int i = 0; i < sinkCount; i += 2) {
				if (h > land - sinks[i] && h <= land + 2) {
					d = Math.min(d, -0.2 - 2 * (1 - sinks[i + 1]));
				}
			}

			for (int i = 0; i < rockCount; i += 3) {
				double high = rocks[i], wide = rocks[i + 1], across = rocks[i + 2], tall = 0.6 * wide;
				// Rounded on top, a long point underneath.
				double up = h - high, vertical = up >= 0 ? up / tall : up / (2.2 * tall);
				double inside = 1 - (across / wide) * (across / wide) - vertical * vertical;

				if (inside > -0.5) {
					d = Math.max(d, inside + 0.35 * base.sample(bx / 7, by / 7, bz / 7));
				}
			}

			return d;
		}
	}

	/** The landforms over a column (face-local x and z of its middle), or null if none touch it. */
	private @Nullable ColumnForms formsAt(CubeFace face, double x, double z) {
		if (own == null && over == null && !arches && !sinkholes && !floating) {
			return null;
		}

		Rot90 toBody = face.localToBody();
		double cx = Math.clamp(x, -r, r), cz = Math.clamp(z, -r, r);
		double sx = toBody.applyX(cx, r, cz), sy = toBody.applyY(cx, r, cz), sz = toBody.applyZ(cx, r, cz);
		float[] fields = new float[FIELDS];
		surfaceAt(sx, sy, sz, fields, FIELDS);
		double lattice = fields[HEIGHT], land = own != null ? own.at(sx, sy, sz) : lattice;

		if (over != null) {
			double plain = fields[PLAIN], formed = over.over(sx, sy, sz, plain), exact = eased(formed, Math.sqrt(sx * sx + sy * sy + sz * sz));
			// (Away from any landform the lattice is right, but for a little where it is eased in.)
			land = formed != plain || Math.abs(exact - lattice) > 0.5 ? exact : lattice;
		}

		ColumnForms forms = new ColumnForms(land, land - lattice, arches ? 1 - smoothstep(0, ARCH_COAST, Math.abs(land - SEA)) : 0);

		if (sinkholes) {
			for (long cell : nearCells(sx, sy, sz, SINK_CELL)) {
				long hash = mix(cell ^ seedSalt ^ 0x51_4B40_1E5L);

				if (unit(hash, 0) >= SINK_CHANCE || forms.sinkCount >= forms.sinks.length) {
					continue;
				}

				double[] c = cellPoint(cell, hash, SINK_CELL);
				double radius = SINK_NARROWEST + (SINK_WIDEST - SINK_NARROWEST) * unit(hash, 4), depth = SINK_SHALLOWEST + (SINK_DEEPEST - SINK_SHALLOWEST) * unit(hash, 5);
				double across = Math.sqrt((sx - c[0]) * (sx - c[0]) + (sy - c[1]) * (sy - c[1]) + (sz - c[2]) * (sz - c[2]));

				if (across < radius) {
					forms.sinks[forms.sinkCount++] = depth;
					forms.sinks[forms.sinkCount++] = across / radius;
				}
			}
		}

		if (floating) {
			forms.rockCount = rocksAt(sx, sy, sz, forms.rocks);
		}

		if (forms.empty()) {
			return null;
		}

		forms.reach();
		return forms;
	}

	/** How far a floating rock may reach up and down, of its half heights: a little over the square root of 1.5, past which {@link ColumnForms#apply} leaves a cell as it is. */
	private static final double ROCK_ENDS = 1.23;

	/** The floating rocks over a point of the cube's surface: for each, how high its middle is, how wide it is, and how far the point is from its middle; how many numbers that is. */
	private int rocksAt(double sx, double sy, double sz, double[] rocks) {
		int count = 0;

		for (long cell : nearCells(sx, sy, sz, FLOAT_CELL)) {
			long hash = mix(cell ^ seedSalt ^ 0x0F_10A7L);

			if (unit(hash, 0) >= FLOAT_CHANCE || count >= rocks.length) {
				continue;
			}

			double[] c = cellPoint(cell, hash, FLOAT_CELL);
			double wide = FLOAT_NARROWEST + (FLOAT_WIDEST - FLOAT_NARROWEST) * unit(hash, 5);
			double across = Math.sqrt((sx - c[0]) * (sx - c[0]) + (sy - c[1]) * (sy - c[1]) + (sz - c[2]) * (sz - c[2]));

			if (across < 1.25 * wide) {
				double under = landAt(c[0], c[1], c[2]);
				rocks[count++] = under + FLOAT_LOW + (FLOAT_HIGH - FLOAT_LOW) * unit(hash, 4);
				rocks[count++] = wide;
				rocks[count++] = across;
			}
		}

		return count;
	}

	/**
	 * The floating rock over a column (the highest of them), for ground drawn from afar: where it begins and ends in blocks above the
	 * nominal surface, about as its cells have it ({@link ColumnForms#apply}), as {@code bottom << 32 | top}; {@link #NO_ROCK} for none.
	 */
	public long rockOver(CubeFace face, int lx, int lz) {
		if (!floating) {
			return NO_ROCK;
		}

		Rot90 toBody = face.localToBody();
		double x = lx + 0.5, z = lz + 0.5, cx = Math.clamp(x, -r, r), cz = Math.clamp(z, -r, r);
		double[] rocks = new double[24];
		int count = rocksAt(toBody.applyX(cx, r, cz), toBody.applyY(cx, r, cz), toBody.applyZ(cx, r, cz), rocks), highest = Integer.MIN_VALUE, lowest = 0;

		for (int i = 0; i < count; i += 3) {
			double high = rocks[i], tall = 0.6 * rocks[i + 1], inside = 1 - (rocks[i + 2] / rocks[i + 1]) * (rocks[i + 2] / rocks[i + 1]);
			// (A cell is ground where its middle is in the rock.)
			int top = (int) Math.floor(high + tall * rockEnd(toBody, x, z, high, tall, inside) + 0.5), bottom = (int) Math.ceil(high - 2.2 * tall * rockEnd(toBody, x, z, high, -2.2 * tall, inside) - 0.5);

			if (top > bottom && top > highest) {
				highest = top;
				lowest = bottom;
			}
		}

		return highest == Integer.MIN_VALUE ? NO_ROCK : (long) lowest << 32 | highest & 0xFFFF_FFFFL;
	}

	/** How far up (or down) a floating rock reaches over a column, of the most it could, with its noise about as it is there. */
	private double rockEnd(Rot90 toBody, double x, double z, double high, double tall, double inside) {
		double y = r + high + tall * Math.sqrt(Math.max(0, inside));
		double noise = base.sample(toBody.applyX(x, y, z) / 7, toBody.applyY(x, y, z) / 7, toBody.applyZ(x, y, z) / 7);
		return Math.sqrt(Math.max(0, inside + 0.35 * noise));
	}

	/**
	 * The exact density of a cell (face-local, its minimum corner), as its column has it: the 3D noise's, unblended, with
	 * the landforms. (For tests: where this is clearly ground or air, the blended column agrees.)
	 */
	public double exact(CubeFace face, int lx, int ly, int lz) {
		Rot90 toBody = face.localToBody();
		double x = lx + 0.5, y = ly + 0.5, z = lz + 0.5;
		double bx = toBody.applyX(x, y, z), by = toBody.applyY(x, y, z), bz = toBody.applyZ(x, y, z);
		ColumnForms forms = formsAt(face, x, z);
		double shifted = forms == null ? y : y - forms.shift;
		double d = density(toBody.applyX(x, shifted, z), toBody.applyY(x, shifted, z), toBody.applyZ(x, shifted, z));
		return forms == null ? d : forms.apply(d, y - r, bx, by, bz);
	}

	/** The land's height at a point of the cube's surface: a world of its own land's exactly, else as the lattice has it. */
	private double landAt(double sx, double sy, double sz) {
		return own != null ? own.at(sx, sy, sz) : heightAt(sx, sy, sz);
	}

	/** The run bottom above which a column's ground is a floating rock, not its ground (face-local cells); none on worlds without them. */
	int floatingAbove(double land) {
		return floating ? (int) Math.floor(r + land + FLOAT_GAP) : Integer.MAX_VALUE;
	}

	/** The cells (of this size, in body space) whose points might be near a surface point: the eight round it. */
	static long[] nearCells(double sx, double sy, double sz, double size) {
		long ix = (long) Math.floor(sx / size - 0.5), iy = (long) Math.floor(sy / size - 0.5), iz = (long) Math.floor(sz / size - 0.5);
		long[] cells = new long[8];

		for (int k = 0; k < 8; k++) {
			cells[k] = pack(ix + (k & 1), iy + (k >> 1 & 1), iz + (k >> 2 & 1));
		}

		return cells;
	}

	private static long pack(long x, long y, long z) {
		return (x & 0x1F_FFFFL) << 42 | (y & 0x1F_FFFFL) << 21 | (z & 0x1F_FFFFL);
	}

	private double[] cellPoint(long cell, long hash, double size) {
		return cellPoint(cell, hash, size, r);
	}

	/** A cell's point, somewhere in it by its hash, moved onto the cube's surface (this half-width) along its direction. */
	static double[] cellPoint(long cell, long hash, double size, int r) {
		double x = (unpack(cell >>> 42) + 0.15 + 0.7 * unit(hash, 1)) * size, y = (unpack(cell >>> 21) + 0.15 + 0.7 * unit(hash, 2)) * size,
				z = (unpack(cell) + 0.15 + 0.7 * unit(hash, 3)) * size;
		double k = r / Math.max(1e-9, CubeFace.height(x, y, z));
		return new double[] {x * k, y * k, z * k};
	}

	private static long unpack(long bits) {
		return (bits & 0x1F_FFFFL) << 43 >> 43;
	}

	static long mix(long v) {
		long z = v * 0x9E37_79B9_7F4A_7C15L;
		z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
		return z ^ (z >>> 31);
	}

	static double unit(long hash, int which) {
		return (mix(hash + which * 0x632B_E59B_D9B4_E019L) >>> 11) * 0x1.0p-53;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.clamp((x - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}


	// ---- Columns ----

	/**
	 * A column's runs of ground, from the top down, as pairs of face-local cells: the top and bottom of each run. The
	 * last run reaches down through the core ({@link Integer#MIN_VALUE}).
	 */
	public int[] column(CubeFace face, int lx, int lz) {
		int px = Math.floorDiv(lx, PATCH), pz = Math.floorDiv(lz, PATCH);
		long key = (long) face.ordinal() << 56 | (px & 0x0FFF_FFFFL) << 28 | pz & 0x0FFF_FFFFL;
		// (Each face's start at another place, so that two faces' patches beside their edge are not after the same ones.)
		int place = (px + 11 * face.ordinal() & KEPT - 1) * KEPT + (pz + 5 * face.ordinal() & KEPT - 1);
		Patch patch = patches.get(place);

		if (patch == null || patch.key != key) {
			patch = new Patch(key, patch(face, px, pz));
			patches.set(place, patch);
		}

		return patch.columns[(lx - px * PATCH) * PATCH + lz - pz * PATCH];
	}

	/** Whether a cell of a column is ground. */
	public static boolean solid(int[] runs, int ly) {
		for (int i = 0; i < runs.length; i += 2) {
			if (ly > runs[i]) {
				return false;
			}

			if (ly >= runs[i + 1]) {
				return true;
			}
		}

		return false;
	}

	/** The top cell of the run of ground holding a cell of a column (which must be ground). */
	public static int runTop(int[] runs, int ly) {
		for (int i = 0; i < runs.length; i += 2) {
			if (ly >= runs[i + 1]) {
				return runs[i];
			}
		}

		return runs[runs.length - 2];
	}

	/**
	 * The top cell of a column's ground: of its highest run that is at least {@value #SUPPORT} thick, or has none of the
	 * cells the column's face holds under it (from {@code held} up: below, they are a neighboring face's, and the face's
	 * own lattice only guesses at them). So a thin floating rock or ledge over the ground is not its top. Below
	 * {@code held} the first run's top, a guess.
	 */
	public static int supportedTop(int[] runs, int held) {
		return supportedTop(runs, held, Integer.MAX_VALUE);
	}

	/** {@link #supportedTop(int[], int)}, skipping too the runs whose bottoms are above {@code floating}: floating rocks ({@link #floatingAbove}). */
	public static int supportedTop(int[] runs, int held, int floating) {
		for (int i = 0; i < runs.length; i += 2) {
			int top = runs[i], bottom = runs[i + 1];

			if (bottom > floating) {
				continue;
			}

			if (top < held || bottom == Integer.MIN_VALUE || top - bottom + 1 >= SUPPORT || runs[i + 2] < held) {
				return top;
			}
		}

		return runs[runs.length - 2];
	}

	/**
	 * The top of the ground in a column of a face, as {@link PlanetTerrain#groundOffset}: relative to the nominal
	 * surface, the column's top ground cell being {@code halfWidth + offset - 1} above the center.
	 */
	public int groundOffset(CubeFace face, int lx, int lz) {
		double out = Math.max(Math.abs(lx + 0.5), Math.abs(lz + 0.5));

		if (out > r + maxRise) {
			return PlanetTerrain.NO_GROUND;
		}

		int held = PlanetTerrain.lowestHeld(lx, lz), top;

		if (floating) {
			Rot90 toBody = face.localToBody();
			double x = Math.clamp(lx + 0.5, -r, r), z = Math.clamp(lz + 0.5, -r, r);
			top = supportedTop(column(face, lx, lz), held, floatingAbove(landAt(toBody.applyX(x, r, z), toBody.applyY(x, r, z), toBody.applyZ(x, r, z))));
		} else {
			top = supportedTop(column(face, lx, lz), held);
		}

		return offsetOf(face, lx, lz, top, held);
	}

	/** A column's ground's offset ({@link #groundOffset}), its top ground cell being this one, and the lowest its face holds that one. */
	private int offsetOf(CubeFace face, int lx, int lz, int top, int held) {
		double out = Math.max(Math.abs(lx + 0.5), Math.abs(lz + 0.5));

		// Past the edge a column holds only cells at least as high as it is far out.
		if (out > r && top + 0.5 < out) {
			return PlanetTerrain.NO_GROUND;
		}

		// Holding none of its ground (a sea or valley over an edge, its ground the neighboring face's): as high as the land is there, under the cells it holds.
		if (top < held) {
			Rot90 toBody = face.localToBody();
			double x = lx + 0.5, z = lz + 0.5, k = r / Math.max(r, out);
			return Math.min(held - r, (int) Math.round(heightAt(toBody.applyX(x * k, r, z * k), toBody.applyY(x * k, r, z * k), toBody.applyZ(x * k, r, z * k))));
		}

		return top - r + 1;
	}

	/** The 3D noise's most, about, as a share of its strength: how far over the land's height it is worth looking for ground. */
	private static final double MOST_NOISE = 0.75;

	/**
	 * About what {@link #groundOffset} is, for ground drawn from far off in columns several blocks wide: what it would be right at the
	 * lattice's nearest column (up to two blocks away), from the few densities round its ground, without working out the
	 * whole patch of columns it is in (some thousand densities, of which such a column would use one in sixteen, or in two hundred).
	 */
	public int roughOffset(CubeFace face, int lx, int lz) {
		double x = lx + 0.5, z = lz + 0.5, out = Math.max(Math.abs(x), Math.abs(z));

		if (out > r + maxRise) {
			return PlanetTerrain.NO_GROUND;
		}

		return offsetOf(face, lx, lz, latticeTop(face, Math.round(x / STEP) * STEP, Math.round(z / STEP) * STEP), PlanetTerrain.lowestHeld(lx, lz));
	}

	/** The top ground cell in a column of the lattice's own (face-local x and z), as {@link #supportedTop} would have it, but for floating rocks. */
	private int latticeTop(CubeFace face, double x, double z) {
		Rot90 toBody = face.localToBody();
		float[] fields = new float[FIELDS];
		double cx = Math.clamp(x, -r, r), cz = Math.clamp(z, -r, r);
		double sx = toBody.applyX(cx, r, cz), sy = toBody.applyY(cx, r, cz), sz = toBody.applyZ(cx, r, cz);
		surfaceAt(sx, sy, sz, fields, FACTOR + 1);
		double land = fields[HEIGHT], slope = fields[FACTOR] / (128 * fitUp), distance = Math.sqrt(sx * sx + sy * sy + sz * sz);
		ColumnForms forms = formsAt(face, x, z);
		double shift = forms == null ? 0 : forms.shift, most = Math.min(ceiling(distance), land + MOST_NOISE * strength / (slope + strength / TAPER_ABOVE));
		boolean shaped = forms != null && (forms.sinkCount > 0 || forms.coast > 0);
		// Down from the lattice's first level the noise could raise the ground to, blended between levels as a patch's columns are: the top of the first stretch of ground thick enough to stand on.
		int level = Math.min(highLevel - 1, Math.floorDiv(r + (int) Math.floor(most), STEP_Y)), ground = Integer.MIN_VALUE;
		double above = latticeDensity(toBody, x, z, level + 1, sx, sy, sz, distance, fields);

		for (; level >= lowLevel; level--) {
			double here = latticeDensity(toBody, x, z, level, sx, sy, sz, distance, fields);

			if (!shaped && here <= 0 && above <= 0) {
				ground = Integer.MIN_VALUE;
				above = here;
				continue;
			}

			for (int cell = STEP_Y - 1; cell >= 0; cell--) {
				double value = here + (above - here) * ((cell + 0.5) / STEP_Y);
				int ly = level * STEP_Y + cell;

				if (shaped) {
					double y = ly + 0.5 + shift;
					value = forms.apply(value, y - r, toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z));
				}

				if (value <= 0) {
					ground = Integer.MIN_VALUE;
				} else if (ground == Integer.MIN_VALUE) {
					ground = ly;
				} else if (ground - ly + 1 >= SUPPORT) {
					return (int) Math.round(ground + shift);
				}
			}

			above = here;
		}

		return (int) Math.round((ground == Integer.MIN_VALUE ? lowLevel * STEP_Y - 1 : ground) + shift);
	}

	/** The density at a level of one of the lattice's columns (face-local x and z), over this point of the cube's surface from the nominal surface up. */
	private double latticeDensity(Rot90 toBody, double x, double z, int level, double sx, double sy, double sz, double distance, float[] surface) {
		double y = level * (double) STEP_Y;

		if (y < r) {
			return density(toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z));
		}

		double h = Math.max(y, Math.max(Math.abs(x), Math.abs(z))) - r, top = ceiling(distance);
		return h >= top ? -1 - (h - top) : densityOver(sx, sy, sz, distance, h, surface);
	}

	/** Whether the block cell with this minimum corner (body coordinates) is ground: as its owning face makes it. */
	public boolean isGround(int bx, int by, int bz) {
		CubeFace face = CubeFace.ownerOfCell(bx, by, bz);
		Vector3i local = face.bodyToLocal().applyCell(bx, by, bz, new Vector3i());
		return solid(column(face, local.x, local.z), local.y);
	}

	/**
	 * A patch of columns: their runs of ground, blended from the lattice round them. By the rule {@link #plainColumn} has written out
	 * plainly, worked out only where it is not known beforehand: a cell is ground where the lattice's points round it are, and air
	 * where they are, so only cells between the two are blended (until 2026-12-23 all were, at some five times the cost).
	 */
	private int[][] patch(CubeFace face, int px, int pz) {
		int x0 = px * PATCH, z0 = pz * PATCH, side = PATCH / STEP + 1, levels = highLevel - lowLevel + 1;
		double[] lattice = new double[side * side * levels];
		float[] surface = new float[FIELDS];

		for (int i = 0; i < side; i++) {
			for (int k = 0; k < side; k++) {
				latticeColumn(face, x0 + i * STEP, z0 + k * STEP, lattice, (i * side + k) * levels, surface);
			}
		}

		int[][] columns = new int[PATCH * PATCH][];
		Blend blend = new Blend(lattice, levels);

		for (int i = 0; i < side - 1; i++) {
			for (int k = 0; k < side - 1; k++) {
				blend.between((i * side + k) * levels, ((i + 1) * side + k) * levels, (i * side + k + 1) * levels, ((i + 1) * side + k + 1) * levels);

				for (int dx = 0; dx < STEP; dx++) {
					for (int dz = 0; dz < STEP; dz++) {
						int x = i * STEP + dx, z = k * STEP + dz;
						blend.at((dx + 0.5) / STEP, (dz + 0.5) / STEP);
						ColumnForms forms = formsAt(face, x0 + x + 0.5, z0 + z + 0.5);
						columns[x * PATCH + z] = forms == null ? blend.runs(lowLevel * STEP_Y) : formed(blend, forms, face, x0 + x + 0.5, z0 + z + 0.5);
					}
				}
			}
		}

		return columns;
	}

	/** The density at each level of one of the lattice's columns (face-local x and z), put into {@code out} from {@code at}. */
	private void latticeColumn(CubeFace face, double x, double z, double[] out, int at, float[] surface) {
		Rot90 toBody = face.localToBody();
		int level = lowLevel;

		for (; level <= highLevel && level * STEP_Y < r; level++) {
			double y = level * (double) STEP_Y;
			out[at + level - lowLevel] = density(toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z), surface);
		}

		// From the nominal surface up, all over the same point of the cube's surface.
		double cx = Math.clamp(x, -r, r), cz = Math.clamp(z, -r, r);
		double sx = toBody.applyX(cx, r, cz), sy = toBody.applyY(cx, r, cz), sz = toBody.applyZ(cx, r, cz);
		double distance = Math.sqrt(sx * sx + sy * sy + sz * sz);
		surfaceAt(sx, sy, sz, surface, FACTOR + 1);

		for (; level <= highLevel; level++) {
			out[at + level - lowLevel] = latticeDensity(toBody, x, z, level, sx, sy, sz, distance, surface);
		}
	}

	/** The columns between four of the lattice's: their densities blended from the four, and where they are ground. */
	private static final class Blend {
		private final double[] lattice;
		private final int levels;
		/** At each level, whether all four are ground (1), none is (-1), or some (0). */
		private final byte[] all;
		/** Stretches of cells from the top down: each from the interval over this level, of ground (1), air (-1), or that interval alone, to be blended (0). */
		private final int[] from;
		private final byte[] kind;
		private int stretches;
		private int a, b, c, d;
		private double fx, fz;
		private final int[] runs;

		Blend(double[] lattice, int levels) {
			this.lattice = lattice;
			this.levels = levels;
			all = new byte[levels];
			from = new int[levels];
			kind = new byte[levels];
			runs = new int[2 * (levels * STEP_Y / 2 + 2)];
		}

		void between(int a, int b, int c, int d) {
			this.a = a;
			this.b = b;
			this.c = c;
			this.d = d;
			stretches = 0;

			for (int j = 0; j < levels; j++) {
				int count = (lattice[a + j] > 0 ? 1 : 0) + (lattice[b + j] > 0 ? 1 : 0) + (lattice[c + j] > 0 ? 1 : 0) + (lattice[d + j] > 0 ? 1 : 0);
				all[j] = (byte) (count == 4 ? 1 : count == 0 ? -1 : 0);
			}

			for (int j = levels - 2; j >= 0; j--) {
				byte is = all[j] == all[j + 1] ? all[j] : 0;

				if (is == 0 || stretches == 0 || kind[stretches - 1] != is) {
					from[stretches] = j;
					kind[stretches++] = is;
				}
			}
		}

		/** Which column between the four: how far along each way, 0 to 1. */
		void at(double fx, double fz) {
			this.fx = fx;
			this.fz = fz;
		}

		/** The column's density at a level. */
		double level(int j) {
			double near = lattice[a + j] + (lattice[b + j] - lattice[a + j]) * fx, far = lattice[c + j] + (lattice[d + j] - lattice[c + j]) * fx;
			return near + (far - near) * fz;
		}

		/** The column's runs of ground, the lattice's lowest level at {@code bottom}. */
		int[] runs(int bottom) {
			int count = 0;
			boolean inRun = false;

			for (int s = 0; s < stretches; s++) {
				int j = from[s];

				if (kind[s] != 0) {
					if (kind[s] > 0 != inRun) {
						runs[count++] = bottom + (j + 1) * STEP_Y - (inRun ? 0 : 1);
						inRun = !inRun;
					}

					continue;
				}

				double low = level(j), high = level(j + 1);

				for (int cell = STEP_Y - 1; cell >= 0; cell--) {
					if (low + (high - low) * ((cell + 0.5) / STEP_Y) > 0 != inRun) {
						runs[count++] = bottom + j * STEP_Y + cell + (inRun ? 1 : 0);
						inRun = !inRun;
					}
				}
			}

			return closed(count, inRun, bottom);
		}

		/** Below the band all is ground: the lowest run reaches down through the core. */
		private int[] closed(int count, boolean inRun, int bottom) {
			if (!inRun) {
				runs[count++] = bottom - 1;
			}

			runs[count++] = Integer.MIN_VALUE;
			return Arrays.copyOf(runs, count);
		}
	}

	/** A column's runs of ground with the landforms on it (face-local x and z of its middle), cell by cell: they are exact to the block. */
	private int[] formed(Blend blend, ColumnForms forms, CubeFace face, double x, double z) {
		Rot90 toBody = face.localToBody();
		int bottom = lowLevel * STEP_Y, levels = highLevel - lowLevel + 1, count = 0, between = -1;
		boolean inRun = false;
		double low = 0, high = 0;

		for (int ly = highLevel * STEP_Y - 1; ly >= bottom; ly--) {
			// (Shifted by the land's detail the lattice misses: the column's shape moved up or down with it.)
			double t = Math.clamp((ly + 0.5 - forms.shift - bottom) / STEP_Y, 0, levels - 1);
			int j = Math.min((int) t, levels - 2);
			double y = ly + 0.5;
			boolean ground, shaped = y - r >= forms.lowest && y - r <= forms.highest;

			if (!shaped && blend.all[j] != 0 && blend.all[j] == blend.all[j + 1]) {
				ground = blend.all[j] > 0;
			} else {
				if (j != between) {
					between = j;
					low = blend.level(j);
					high = blend.level(j + 1);
				}

				double value = low + (high - low) * (t - j);
				ground = (shaped ? forms.apply(value, y - r, toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z)) : value) > 0;
			}

			if (ground != inRun) {
				blend.runs[count++] = inRun ? ly + 1 : ly;
				inRun = ground;
			}
		}

		return blend.closed(count, inRun, bottom);
	}

	/**
	 * What {@link #column} is, by the rule as it is written: the density at the lattice's points round the column, blended to the middle of
	 * each of its cells, with the landforms over it (for tests: a {@link #patch} takes what short ways it can to the same).
	 */
	int[] plainColumn(CubeFace face, int lx, int lz) {
		Rot90 toBody = face.localToBody();
		int x0 = Math.floorDiv(lx, STEP) * STEP, z0 = Math.floorDiv(lz, STEP) * STEP, bottom = lowLevel * STEP_Y, levels = highLevel - lowLevel + 1;
		double x = lx + 0.5, z = lz + 0.5, fx = (x - x0) / STEP, fz = (z - z0) / STEP;
		double[] profile = new double[levels];

		for (int j = 0; j < levels; j++) {
			double[] corners = new double[4];

			for (int k = 0; k < 4; k++) {
				double cx = x0 + (k & 1) * STEP, y = bottom + j * STEP_Y, cz = z0 + (k >> 1) * STEP;
				corners[k] = density(toBody.applyX(cx, y, cz), toBody.applyY(cx, y, cz), toBody.applyZ(cx, y, cz));
			}

			double near = corners[0] + (corners[1] - corners[0]) * fx, far = corners[2] + (corners[3] - corners[2]) * fx;
			profile[j] = near + (far - near) * fz;
		}

		ColumnForms forms = formsAt(face, x, z);
		int[] runs = new int[levels * STEP_Y + 4];
		int count = 0;

		for (int ly = highLevel * STEP_Y - 1; ly >= bottom; ly--) {
			double y = ly + 0.5, t = Math.clamp((y - (forms == null ? 0 : forms.shift) - bottom) / STEP_Y, 0, levels - 1);
			int j = Math.min((int) t, levels - 2);
			double value = profile[j] + (profile[j + 1] - profile[j]) * (t - j);
			boolean ground = (forms == null ? value : forms.apply(value, y - r, toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z))) > 0;

			if (ground != (count % 2 == 1)) {
				runs[count++] = ground ? ly : ly + 1;
			}
		}

		if (count % 2 == 0) {
			runs[count++] = bottom - 1;
		}

		runs[count++] = Integer.MIN_VALUE;
		return Arrays.copyOf(runs, count);
	}
}
