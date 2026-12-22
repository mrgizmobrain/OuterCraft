package dev.outercraft.universe;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * The way to the End, since strongholds are not made here: an End portal frame floating in the hollow
 * core of the home planet's moon, a ring of twelve frame blocks lying flat on the top face's side of
 * the chamber's middle, a few of them with eyes already in (as in a stronghold). Eyes of Ender thrown
 * anywhere in the system fly toward it ({@link #eyeTarget}).
 */
public final class EndPortalCore {
	/** How many of the frame's twelve blocks have an eye in already. */
	public static final int EYES_IN = 4;
	/** How far toward the frame an Eye of Ender is sent at a time. */
	public static final double EYE_REACH = 10;

	private EndPortalCore() {
	}

	/** Whether a body is the one with the frame in its core. */
	public static boolean holdsIt(BodySpec body) {
		return body.isPebble();
	}

	/**
	 * How high above the core's middle (on the top face's side) the frame lies: low enough in the round core (since
	 * 2026-12-21) that its ring and two blocks over it are inside the ball, so it can be stood on and gone through.
	 */
	public static int height(BodySpec body) {
		return Math.max(2, body.coreHalfWidth() / 3);
	}

	/**
	 * The frame block at a cell of the top face's map of the body that has it (face-local coordinates,
	 * ly the height above the center), or null if the cell is none of it. Its ring of 5 by 5, corners
	 * left out, each block facing in.
	 */
	public static @Nullable BlockState frameAt(BodySpec body, CubeFace face, int lx, int ly, int lz) {
		if (face != CubeFace.POS_Y || !holdsIt(body) || ly != height(body)) {
			return null;
		}

		Direction facing;

		if (lz == -2 && Math.abs(lx) <= 1) {
			facing = Direction.SOUTH;
		} else if (lz == 2 && Math.abs(lx) <= 1) {
			facing = Direction.NORTH;
		} else if (lx == -2 && Math.abs(lz) <= 1) {
			facing = Direction.EAST;
		} else if (lx == 2 && Math.abs(lz) <= 1) {
			facing = Direction.WEST;
		} else {
			return null;
		}

		return Blocks.END_PORTAL_FRAME.defaultBlockState().setValue(EndPortalFrameBlock.FACING, facing).setValue(EndPortalFrameBlock.HAS_EYE, hasEye(body, lx, lz));
	}

	/**
	 * The Orrery: what fills the home moon's hollow core around the frame, laid out in the body's own
	 * coordinates (so the six faces' maps each build their share of it, and it meets itself across
	 * them), round the middle of the block next to the body's middle (its cell 0, 0, 0), as the frame is, each
	 * part an odd number of blocks wide: a heart of crying obsidian there; three great rings round it, one in each of
	 * the body's planes (purpur, end stone bricks, obsidian), set with froglights; six spokes of purpur
	 * pillar from the heart out to the chamber's wall, all but the upward one footed in a collar of end stone bricks on the
	 * curve of the wall, so whichever way one comes in there is something to take hold of; and shards of
	 * end stone and obsidian hanging in the space between, as nothing pulls on them. The frame floats in a
	 * clear space of its own on the top face's side, the upward spoke stopping under it, with no collar
	 * over it: the way in from the top face is open. Since 2026-12-21 the chamber is a
	 * ball, and the Orrery is laid out to fit it. Only its cells inside the ball are built
	 * ({@link dev.outercraft.worldgen.PlanetTerrain#inCore}). Null for open space. Blocks are in the
	 * body's terms (its +y as up) and must be turned to a map's.
	 */
	public static @Nullable BlockState roomAt(BodySpec body, int bx, int by, int bz) {
		BlockState frame = frameAt(body, CubeFace.POS_Y, bx, by, bz);

		if (frame != null) {
			return frame;
		}

		// Laid out round the middle of the block at the body's (0, 0, 0), as the frame is (its 3 by 3 middle round it), not
		// round the corner the body's middle is at (until 2026-12-22): odd widths, the middle block one's own. The wall is the
		// ball's, round the corner, so the collars and the shards' clearance go by the distance from that.
		int core = body.coreHalfWidth(), h = height(body);
		double x = bx, y = by, z = bz;
		double wall = Math.sqrt((bx + 0.5) * (bx + 0.5) + (by + 0.5) * (by + 0.5) + (bz + 0.5) * (bz + 0.5));

		// The frame's own clear space: nothing else there, so its middle can open and be reached.
		if (by >= h && by <= h + 3 && Math.abs(x) <= 3 && Math.abs(z) <= 3) {
			return null;
		}

		double far = Math.sqrt(x * x + y * y + z * z);

		// The heart.
		if (far < HEART) {
			return Blocks.CRYING_OBSIDIAN.defaultBlockState();
		}

		// The spokes, three by three, along each axis from the heart to the walls (the upward one short of the frame).
		double[] c = {x, y, z};

		for (int axis = 0; axis < 3; axis++) {
			double along = c[axis], a = c[(axis + 1) % 3], b = c[(axis + 2) % 3];

			// (The upward one only up to the frame: over it the way in from the top face is open.)
			boolean frameWay = axis == 1 && along > 0;

			if (Math.abs(a) <= 1 && Math.abs(b) <= 1 && Math.abs(along) >= HEART - 0.5 && !(frameWay && by >= h)) {
				return Blocks.PURPUR_PILLAR.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.VALUES[axis]);
			}

			// Its collar on the wall: the ball's last block and a half, two blocks round the spoke's foot.
			double across = Math.max(Math.abs(a), Math.abs(b));

			if (wall > core - 1.5 && Math.abs(along) > across && across >= 2 && across <= 3 && !frameWay) {
				return Blocks.END_STONE_BRICKS.defaultBlockState();
			}
		}

		// The three rings, each three thick across its plane.
		double ring = Math.max(HEART + 2, core - 3);
		BlockState[] rings = {Blocks.PURPUR_BLOCK.defaultBlockState(), Blocks.END_STONE_BRICKS.defaultBlockState(), Blocks.OBSIDIAN.defaultBlockState()};

		for (int axis = 0; axis < 3; axis++) {
			double a = c[(axis + 1) % 3], b = c[(axis + 2) % 3];

			if (Math.abs(c[axis]) <= 1 && Math.abs(Math.sqrt(a * a + b * b) - ring) < 0.75) {
				// Froglights where it is crossed by no spoke, half way between them.
				boolean light = Math.abs(Math.abs(a) - Math.abs(b)) < 1;
				return light ? Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState() : rings[axis];
			}
		}

		// Shards hanging in the open, clear of everything else and of the walls.
		if (far > HEART + 2 && Math.abs(far - ring) > 2 && wall < core - 2 && Math.min(Math.abs(x), Math.min(Math.abs(y), Math.abs(z))) > 2) {
			double roll = PlanetUnderground.unit(PlanetUnderground.hash(body.seed() ^ 0x6f72726572L, bx, by, bz));

			if (roll < SHARDS) {
				return roll < SHARDS / 3 ? Blocks.OBSIDIAN.defaultBlockState() : Blocks.END_STONE.defaultBlockState();
			}
		}

		return null;
	}

	/** The heart's radius, and the share of the open space shards hang in. */
	private static final double HEART = 2.5, SHARDS = 0.012;

	/** Whether a frame block has its eye in: {@link #EYES_IN} of the twelve, by the body's seed. */
	static boolean hasEye(BodySpec body, int lx, int lz) {
		// Rank the twelve by a hash of the seed; the lowest few have eyes.
		long own = PlanetUnderground.hash(body.seed(), lx, 0x656e64, lz);
		int lower = 0;

		for (int x = -2; x <= 2; x++) {
			for (int z = -2; z <= 2; z++) {
				boolean ring = Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1;

				if (ring && Long.compareUnsigned(PlanetUnderground.hash(body.seed(), x, 0x656e64, z), own) < 0) {
					lower++;
				}
			}
		}

		return lower < EYES_IN;
	}

	/** The middle of the frame, in the body's own coordinates. */
	public static Vector3d middle(BodySpec body) {
		return new Vector3d(0.5, height(body) + 0.5, 0.5);
	}

	/**
	 * Where an Eye of Ender thrown from a place should fly to, in that place's own map: {@link #EYE_REACH}
	 * blocks (or less, if the frame is nearer) the way the frame really is, wherever in the system the
	 * thrower is and wherever the moon is on its orbit. Null outside the universe's frames.
	 */
	public static @Nullable BlockPos eyeTarget(Level level, double x, double y, double z) {
		// Its own galaxy's frame (Phase 7f).
		Universe universe = Galaxies.universeOf(level);

		if (universe == null) {
			return null;
		}

		Frame frame = universe.frameAt(x, y, z);
		BodySpec moon = universe.bodies().stream().filter(EndPortalCore::holdsIt).findFirst().orElse(null);

		if (frame == null || moon == null) {
			return null;
		}

		double t = UniverseClock.time(level);
		// Both as offsets from the thrower's body's center, in space's axes.
		Vector3d from = frame.plotToSpace(new Vector3d(x, y, z), t, new Vector3d());
		Vector3d to = new Vector3d();
		universe.relativeState(moon, frame.body(), t, to, null);
		to.add(moon.spin().toSpace(middle(moon), t, new Vector3d()));
		Vector3d way = to.sub(from);
		double distance = way.length();

		if (distance < 1e-6) {
			return BlockPos.containing(x, y, z);
		}

		way.mul(Math.min(EYE_REACH, distance) / distance);
		frame.directionFromSpace(way, t, way);
		return BlockPos.containing(x + way.x, y + way.y, z + way.z);
	}
}
