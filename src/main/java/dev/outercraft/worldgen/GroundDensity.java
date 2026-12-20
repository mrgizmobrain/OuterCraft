package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReferenceArray;

import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;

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

	/** The surface lattice's fields. */
	static final int CONTINENTS = 0, EROSION = 1, RIDGES = 2, TEMPERATURE = 3, VEGETATION = 4, HEIGHT = 5, FACTOR = 6, FIELDS = 7;

	private final int r;
	/** The game's land, for a world of it; else null. */
	private final @Nullable VanillaShape shape;
	/** A world of its own land's heights; else null. */
	private final @Nullable Heights own;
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
	private final LoadingCache<Long, int[][]> patches;

	/**
	 * @param reach     how far from the center the top of the ground may reach (as {@link PlanetTerrain}'s)
	 * @param riseLimit the highest the land may rise anywhere, eased in under
	 */
	public GroundDensity(BodySpec body, TerrainRecipe recipe, double reach, double riseLimit) {
		this(body, recipe, reach, riseLimit, null, 0);
	}

	/**
	 * @param own      a world of its own land's heights ({@link TerrainRecipe.Source#OWN}); null for the game's land
	 * @param ownDepth how far below the nominal surface its own land goes, at most
	 */
	public GroundDensity(BodySpec body, TerrainRecipe recipe, double reach, double riseLimit, @Nullable Heights own, int ownDepth) {
		this.r = body.halfWidth();
		this.own = recipe.source() == TerrainRecipe.Source.OWN ? own : null;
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
		this.shape = this.own != null ? null : body.isCradle() ? onLand(body, recipe) : new VanillaShape(body.seed(), recipe.broad(), recipe.climate(), recipe.continents());

		// The deepest the land goes below the sea (the game's ocean floors, fitted, or its own); and the 3D noise's and landforms' reach round the land.
		double deepest = this.own != null ? ownDepth : 1 + fitUp * (128 * LOWEST_OFFSET - 65);
		double below = Math.max(TAPER_BELOW, sinkholes ? SINK_DEEPEST : 0), above = Math.max(TAPER_ABOVE, floating ? FLOAT_HIGH + 2 * FLOAT_WIDEST : 0);
		this.maxDepth = (int) Math.min(Math.ceil(deepest + below + 2), r - body.coreHalfWidth() - 8);
		this.maxRise = (int) Math.min(Math.ceil(riseLimit + above), Math.floor(reach - r));
		this.lowLevel = Math.floorDiv(r - maxDepth - 1, STEP_Y);
		this.highLevel = -Math.floorDiv(-(r + maxRise + 1), STEP_Y);
		this.patches = CacheBuilder.newBuilder().maximumSize(1024).build(CacheLoader.from(this::patch));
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
				tile[at + HEIGHT] = (float) eased(height, Math.sqrt(sx * sx + sy * sy + sz * sz));
				tile[at + FACTOR] = sample.factor();
			}
		}

		return tile;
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
		double land = scratch[HEIGHT], factor = scratch[FACTOR];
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

		ColumnForms(double land, double shift, double coast) {
			this.land = land;
			this.shift = shift;
			this.coast = coast;
		}

		boolean empty() {
			return shift == 0 && coast <= 0 && sinkCount == 0 && rockCount == 0;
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
		if (own == null && !arches && !sinkholes && !floating) {
			return null;
		}

		Rot90 toBody = face.localToBody();
		double cx = Math.clamp(x, -r, r), cz = Math.clamp(z, -r, r);
		double sx = toBody.applyX(cx, r, cz), sy = toBody.applyY(cx, r, cz), sz = toBody.applyZ(cx, r, cz);
		double lattice = heightAt(sx, sy, sz), land = own != null ? own.at(sx, sy, sz) : lattice;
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
			for (long cell : nearCells(sx, sy, sz, FLOAT_CELL)) {
				long hash = mix(cell ^ seedSalt ^ 0x0F_10A7L);

				if (unit(hash, 0) >= FLOAT_CHANCE || forms.rockCount >= forms.rocks.length) {
					continue;
				}

				double[] c = cellPoint(cell, hash, FLOAT_CELL);
				double wide = FLOAT_NARROWEST + (FLOAT_WIDEST - FLOAT_NARROWEST) * unit(hash, 5);
				double across = Math.sqrt((sx - c[0]) * (sx - c[0]) + (sy - c[1]) * (sy - c[1]) + (sz - c[2]) * (sz - c[2]));

				if (across < 1.25 * wide) {
					double under = landAt(c[0], c[1], c[2]);
					forms.rocks[forms.rockCount++] = under + FLOAT_LOW + (FLOAT_HIGH - FLOAT_LOW) * unit(hash, 4);
					forms.rocks[forms.rockCount++] = wide;
					forms.rocks[forms.rockCount++] = across;
				}
			}
		}

		return forms.empty() ? null : forms;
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
		int[][] patch = patches.getUnchecked(((long) face.ordinal() << 56) | ((px & 0x0FFF_FFFFL) << 28) | (pz & 0x0FFF_FFFFL));
		return patch[(lx - px * PATCH) * PATCH + lz - pz * PATCH];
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

	/** Whether the block cell with this minimum corner (body coordinates) is ground: as its owning face makes it. */
	public boolean isGround(int bx, int by, int bz) {
		CubeFace face = CubeFace.ownerOfCell(bx, by, bz);
		Vector3i local = face.bodyToLocal().applyCell(bx, by, bz, new Vector3i());
		return solid(column(face, local.x, local.z), local.y);
	}

	/** A patch of columns: their runs of ground, blended from the lattice round them. */
	private int[][] patch(long key) {
		CubeFace face = CubeFace.ALL[(int) (key >>> 56)];
		int px = (int) (key << 8 >> 36), pz = (int) (key << 36 >> 36);
		int x0 = px * PATCH, z0 = pz * PATCH, side = PATCH / STEP + 1, levels = highLevel - lowLevel + 1;
		Rot90 toBody = face.localToBody();
		float[] scratch = new float[FIELDS];
		double[] lattice = new double[side * side * levels];

		for (int i = 0; i < side; i++) {
			for (int k = 0; k < side; k++) {
				double x = x0 + i * STEP, z = z0 + k * STEP;

				for (int j = 0; j < levels; j++) {
					double y = (lowLevel + j) * (double) STEP_Y;
					lattice[(i * side + k) * levels + j] = density(toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z), scratch);
				}
			}
		}

		int[][] columns = new int[PATCH * PATCH][];
		double[] profile = new double[levels];
		int[] runs = new int[2 * (levels * STEP_Y / 2 + 2)];
		int bottom = lowLevel * STEP_Y, top = highLevel * STEP_Y;

		for (int dx = 0; dx < PATCH; dx++) {
			for (int dz = 0; dz < PATCH; dz++) {
				int i = dx / STEP, k = dz / STEP;
				double fx = (dx % STEP + 0.5) / STEP, fz = (dz % STEP + 0.5) / STEP;
				double cx = x0 + dx + 0.5, cz = z0 + dz + 0.5;
				ColumnForms forms = formsAt(face, cx, cz);
				int a = (i * side + k) * levels, b = ((i + 1) * side + k) * levels, c = (i * side + k + 1) * levels, d = ((i + 1) * side + k + 1) * levels;

				for (int j = 0; j < levels; j++) {
					double near = lattice[a + j] + (lattice[b + j] - lattice[a + j]) * fx, far = lattice[c + j] + (lattice[d + j] - lattice[c + j]) * fx;
					profile[j] = near + (far - near) * fz;
				}

				// Down the column from the band's top, cell by cell (blended linearly between levels), into runs.
				int count = 0;
				boolean inRun = false;

				for (int ly = top - 1; ly >= bottom; ly--) {
					// (Shifted by the land's detail the lattice misses: the column's shape moved up or down with it.)
					double t = Math.clamp((ly + 0.5 - (forms != null ? forms.shift : 0) - bottom) / STEP_Y, 0, levels - 1);
					int j = Math.min((int) t, levels - 2);
					double value = profile[j] + (profile[j + 1] - profile[j]) * (t - j);

					if (forms != null) {
						double cy = ly + 0.5;
						value = forms.apply(value, cy - r, toBody.applyX(cx, cy, cz), toBody.applyY(cx, cy, cz), toBody.applyZ(cx, cy, cz));
					}

					boolean ground = value > 0;

					if (ground && !inRun) {
						runs[count++] = ly;
						inRun = true;
					} else if (!ground && inRun) {
						runs[count++] = ly + 1;
						inRun = false;
					}
				}

				// Below the band all is ground: the lowest run reaches down through the core.
				if (!inRun) {
					runs[count++] = bottom - 1;
				}

				runs[count++] = Integer.MIN_VALUE;
				columns[dx * PATCH + dz] = Arrays.copyOf(runs, count);
			}
		}

		return columns;
	}
}
