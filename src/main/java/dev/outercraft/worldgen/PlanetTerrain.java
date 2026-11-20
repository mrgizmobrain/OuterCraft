package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;

/**
 * The shape of one planet's ground, as pure math (no Minecraft types).
 *
 * <p>Each face is a heightfield: for every block column of the face there is one ground height. The
 * heights come from 3D noise sampled at the column's point on the cube's surface, so the pattern
 * flows continuously over the cube's edges.
 *
 * <p>Near an edge the terrain is faded to perfectly flat. That guarantees two things: neighboring
 * faces meet at exactly the same level, and no valley ever digs down to the 45-degree boundary
 * where the block underneath belongs to the neighboring face.
 */
public final class PlanetTerrain {
	/** Column is outside the face (in the flared region above a neighboring face): no ground at all. */
	public static final int NO_GROUND = Integer.MIN_VALUE;

	/** Water fills empty space below this many blocks relative to the nominal surface. */
	public static final int SEA_LEVEL_OFFSET = -1;

	/** How fine the hills are at 1x; in bigger worlds they are wider in proportion, so a planet looks the same, only bigger. */
	private static final double BASE_FREQUENCY = 1.0 / 72.0;
	private static final int OCTAVES = 4;
	/** Lifts the average ground slightly so most of a face is land rather than lake. */
	private static final double LAND_BIAS = 0.18;

	private static final Map<BodySpec, PlanetTerrain> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final Noise3 noise;
	private final double fadeWidth;
	private final double frequency;

	/** Shared, thread-safe terrain for a body. World generation calls this from worker threads. */
	public static PlanetTerrain of(BodySpec body) {
		return CACHE.computeIfAbsent(body, PlanetTerrain::new);
	}

	public PlanetTerrain(BodySpec body) {
		this.body = body;
		this.noise = new Noise3(body.seed());
		// Wide enough that a faded valley is always shallower than its distance from the edge, so the
		// valley floor is made of this face's own blocks. See PlanetTerrainTest.
		this.fadeWidth = Math.max(24, 2.0 * body.terrainAmplitude());
		this.frequency = BASE_FREQUENCY / body.scale();
	}

	public BodySpec body() {
		return body;
	}

	/**
	 * Ground height for one block column of a face, in blocks relative to the nominal surface
	 * (0 = flat cube, positive = hill, negative = valley), or {@link #NO_GROUND}.
	 *
	 * @param lx face-local block x of the column (the planet's center is at 0)
	 * @param lz face-local block z of the column
	 */
	public int groundOffset(CubeFace face, int lx, int lz) {
		int r = body.halfWidth();
		double cx = lx + 0.5, cz = lz + 0.5;
		double edgeDistance = r - Math.max(Math.abs(cx), Math.abs(cz));

		if (edgeDistance <= 0) {
			return NO_GROUND;
		}

		// The column's point on the cube surface, in body coordinates, is where the noise is sampled.
		Rot90 rot = face.localToBody();
		double qx = rot.applyX(cx, r, cz) * frequency;
		double qy = rot.applyY(cx, r, cz) * frequency;
		double qz = rot.applyZ(cx, r, cz) * frequency;

		double shape = noise.fbm(qx, qy, qz, OCTAVES) + LAND_BIAS;
		double height = body.terrainAmplitude() * Math.max(-1, Math.min(1, shape)) * edgeFade(edgeDistance);
		return (int) Math.round(height);
	}

	/** 0 at the edge of a face rising smoothly to 1 at {@code fadeWidth} blocks in. */
	private double edgeFade(double edgeDistance) {
		double t = Math.min(1, edgeDistance / fadeWidth);
		return t * t * (3 - 2 * t);
	}

	/**
	 * What fills the block cell at the given face-local position. The caller must already know the
	 * face owns this cell.
	 *
	 * @param ly face-local block y: height above the planet's center (the nominal surface is at {@code halfWidth})
	 * @param groundOffset result of {@link #groundOffset} for this column
	 */
	public Material materialAt(int lx, int ly, int lz, int groundOffset) {
		int core = body.coreHalfWidth();

		// The core is a cube around the center. This face only ever sees the slice of it that it owns.
		if (ly < core) {
			return Material.CORE;
		}

		if (groundOffset == NO_GROUND) {
			return Material.AIR;
		}

		int r = body.halfWidth();
		int top = r + groundOffset - 1; // highest solid cell of this column
		int seaTop = r + SEA_LEVEL_OFFSET - 1; // highest water cell

		if (ly > top) {
			return ly <= seaTop ? Material.WATER : Material.AIR;
		}

		boolean underwater = top < seaTop;

		if (ly == top) {
			return underwater || top == seaTop ? Material.SHORE : Material.TOP;
		}

		if (ly >= top - 3) {
			return underwater ? Material.SHORE : Material.FILLER;
		}

		return Material.ROCK;
	}

	/** Abstract block kinds; the chunk generator maps these to real blocks. */
	public enum Material {
		AIR,
		WATER,
		/** The surface block of dry land (grass). */
		TOP,
		/** The few blocks under the surface (dirt). */
		FILLER,
		/** Lake beds and waterline (sand). */
		SHORE,
		/** Everything deeper (stone). */
		ROCK,
		/** The indestructible center (bedrock). */
		CORE
	}
}
