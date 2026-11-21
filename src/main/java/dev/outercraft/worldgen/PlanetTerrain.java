package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3i;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;

/**
 * The shape of one planet's ground, as pure math (no Minecraft types).
 *
 * <p>The ground is one solid, measured from the planet's center. For every point of the cube's
 * surface there is a height ({@link #heightAt}): how far the ground stands above the nominal surface
 * in that direction, or below it. A block cell is ground when its height above the center, measured
 * the cube's way (its largest coordinate, see {@link CubeFace#height}), is less than the nominal
 * surface plus the height in its own direction ({@link #isGround}). Water fills what is not ground up
 * to one block under the nominal surface, measured the same way. Each face holds only the cells it
 * owns, and asks the same question of the same function, so neighboring faces always agree: a hill
 * that reaches an edge carries on over it as a locally bigger cube, with a crisp corner on top, and a
 * valley or lake as a locally smaller one.
 *
 * <p>The heights come from 3D noise sampled at the point on the cube's surface, so the pattern runs
 * on over the edges with no seam. Toward the cube's corners, which reach farthest from the center,
 * they are eased in under the build limit with room to spare.
 *
 * <p>Within one face's map the ground is kept as a heightfield: {@link #groundOffset} gives the top
 * of each column. Columns past the edge of the face's square, whose cells lean out over the
 * neighboring face, have ground only where a hill reaches over the edge.
 */
public final class PlanetTerrain {
	/** The column holds no ground at all: it is past the face's edge, where no hill reaches. */
	public static final int NO_GROUND = Integer.MIN_VALUE;

	/** Water fills empty space below this many blocks relative to the nominal surface. */
	public static final int SEA_LEVEL_OFFSET = -1;

	/** How fine the hills are at 1x; in bigger worlds they are wider in proportion, so a planet looks the same, only bigger. */
	private static final double BASE_FREQUENCY = 1.0 / 72.0;
	private static final int OCTAVES = 4;
	/** Lifts the average ground slightly so most of a face is land rather than lake. */
	private static final double LAND_BIAS = 0.18;

	/** The ground stays at least this far inside the build limit, even at the cube's corners. */
	static final double BUILD_MARGIN = 16;
	/** Over the top quarter of the room up to that, heights are eased in rather than cut off. */
	private static final double EASED_SHARE = 0.25;

	private static final Map<BodySpec, PlanetTerrain> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final Noise3 noise;
	private final double frequency;
	private final int r;
	/** How far from the center the top of the ground may reach. */
	private final double reach;
	/** The most the ground rises above the nominal surface anywhere, and falls below it. */
	private final int maxRise, maxDepth;

	/** Shared, thread-safe terrain for a body. World generation calls this from worker threads. */
	public static PlanetTerrain of(BodySpec body) {
		return CACHE.computeIfAbsent(body, PlanetTerrain::new);
	}

	public PlanetTerrain(BodySpec body) {
		this.body = body;
		this.noise = new Noise3(body.seed());
		this.frequency = BASE_FREQUENCY / body.scale();
		this.r = body.halfWidth();
		this.reach = body.buildRadius() - BUILD_MARGIN;
		this.maxRise = (int) Math.min(body.terrainAmplitude(), Math.ceil(reach - r));
		this.maxDepth = body.terrainAmplitude();
	}

	public BodySpec body() {
		return body;
	}

	/** The most the ground rises above the nominal surface anywhere, so also the farthest a hill reaches past an edge. */
	public int maxRise() {
		return maxRise;
	}

	/** The most the ground falls below the nominal surface anywhere. */
	public int maxDepth() {
		return maxDepth;
	}

	/**
	 * Height of the ground above the nominal surface (negative below it), in whole blocks, in the
	 * direction of the point (sx, sy, sz) on the cube's surface, in body coordinates.
	 */
	public int heightAt(double sx, double sy, double sz) {
		double shape = noise.fbm(sx * frequency, sy * frequency, sz * frequency, OCTAVES) + LAND_BIAS;
		double height = body.terrainAmplitude() * Math.max(-1, Math.min(1, shape));
		return (int) Math.round(eased(height, Math.sqrt(sx * sx + sy * sy + sz * sz)));
	}

	/**
	 * A height, eased in under the most the ground may rise at a point of the cube's surface this far
	 * from the center: the top of the ground there is {@code distance * (r + height) / r} from the
	 * center, and must stay within {@link #reach}.
	 */
	private double eased(double height, double distance) {
		double most = reach * r / distance - r;
		double easeFrom = most * (1 - EASED_SHARE);

		if (height <= easeFrom) {
			return height;
		}

		double room = most - easeFrom;
		return most - room * Math.exp(-(height - easeFrom) / room);
	}

	/**
	 * Whether the block cell with this minimum corner (body coordinates) is ground: the one definition
	 * of the ground, which every face follows for the cells it holds.
	 */
	public boolean isGround(int bx, int by, int bz) {
		// Asked through the owning face's column, exactly as the face's map is made.
		CubeFace face = CubeFace.ownerOfCell(bx, by, bz);
		Vector3i local = face.bodyToLocal().applyCell(bx, by, bz, new Vector3i());
		return groundInColumn(face.localToBody(), local.x + 0.5, local.y, local.z + 0.5);
	}

	/** Whether the block cell with this minimum corner (body coordinates) is water: not ground, and below the sea's level. */
	public boolean isWater(int bx, int by, int bz) {
		return CubeFace.height(bx + 0.5, by + 0.5, bz + 0.5) < r + SEA_LEVEL_OFFSET && !isGround(bx, by, bz);
	}

	/**
	 * The top of the ground in one block column of a face, in blocks relative to the nominal surface:
	 * the column's cells up to {@code halfWidth + offset - 1} above the center are ground, those above
	 * not. {@link #NO_GROUND} for a column past the face's edge that holds no ground. Only the cells
	 * the face owns count; in a valley or lake that runs over an edge, a column near the edge may hold
	 * none of its own, its top being below the cells it owns.
	 *
	 * @param lx face-local block x of the column (the planet's center is at 0)
	 * @param lz face-local block z of the column
	 */
	public int groundOffset(CubeFace face, int lx, int lz) {
		double cx = lx + 0.5, cz = lz + 0.5;
		double out = Math.max(Math.abs(cx), Math.abs(cz));

		if (out > r + maxRise) {
			return NO_GROUND;
		}

		int top = topCell(face.localToBody(), cx, cz, lowestHeld(lx, lz));

		// Past the edge a column holds only cells at least as high as it is far out.
		if (out > r && top + 0.5 < out) {
			return NO_GROUND;
		}

		return top - r + 1;
	}

	/**
	 * The highest ground cell of a column: the top cell is ground and the one above it is not. Which
	 * direction a cell is in changes a little with its height (columns are not rays from the center),
	 * so this starts from the ground's height straight above the column's foot and follows it, then
	 * steps to the exact boundary. Below {@code lowestHeld} the cells are another face's and the
	 * column is only an estimate there, so ground in the cells the face holds wins.
	 */
	private int topCell(Rot90 toBody, double cx, double cz, int lowestHeld) {
		int top = r - 1 + heightInColumn(toBody, cx, r - 0.5, cz);

		for (int i = 0; i < 4; i++) {
			int next = r - 1 + heightInColumn(toBody, cx, top + 0.5, cz);

			if (next == top) {
				break;
			}

			top = next;
		}

		int lowest = r - maxDepth - 2, highest = r + maxRise + 2;

		while (top > lowest && !groundInColumn(toBody, cx, top, cz)) {
			top--;
		}

		if (top < lowestHeld && groundInColumn(toBody, cx, lowestHeld, cz)) {
			top = lowestHeld;
		}

		while (top < highest && groundInColumn(toBody, cx, top + 1, cz)) {
			top++;
		}

		return top;
	}

	/**
	 * Whether cell {@code ly} of a column is ground, judged as if the column's face held it (which it
	 * does from {@link #lowestHeld} up).
	 */
	private boolean groundInColumn(Rot90 toBody, double cx, int ly, double cz) {
		return ly <= r + heightInColumn(toBody, cx, ly + 0.5, cz) - 1;
	}

	/** The ground's height in the direction of the point {@code y} above the center in a column, seen from the column's face. */
	private int heightInColumn(Rot90 toBody, double cx, double y, double cz) {
		// Along the line from the center through the point, out (or in) to the face's plane.
		double k = r / y;
		double x = cx * k, z = cz * k;
		return heightAt(toBody.applyX(x, r, z), toBody.applyY(x, r, z), toBody.applyZ(x, r, z));
	}

	/**
	 * The point on the cube's surface (body coordinates) in the direction of a column's top cell:
	 * where the climate of its surface is read.
	 */
	public Vector3d surfacePoint(CubeFace face, int lx, int lz, int groundOffset, Vector3d out) {
		double cx = lx + 0.5, cz = lz + 0.5, cy = r + (groundOffset == NO_GROUND ? 0 : groundOffset) - 0.5;
		double k = r / Math.max(cy, Math.max(Math.abs(cx), Math.abs(cz)));
		return face.localToBody().apply(out.set(cx * k, cy * k, cz * k), out);
	}

	/**
	 * The lowest cell of a column (face-local block coordinates) that its face can hold; below it the
	 * column's cells are a neighboring face's. (Where a face loses the tie for cells exactly on a
	 * boundary, it holds only from the next cell up.)
	 */
	public static int lowestHeld(int lx, int lz) {
		return Math.max(lx >= 0 ? lx : -lx - 1, lz >= 0 ? lz : -lz - 1);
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
