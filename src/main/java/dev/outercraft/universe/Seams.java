package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;

/**
 * Small questions about the seams between the frames of one body (its six face maps and the space
 * around it), asked in plain world ("plot")
 * coordinates so that mixins can stay one-liners.
 */
public final class Seams {
	private Seams() {
	}

	/**
	 * Whether a block may exist in this cell. Every planet cell is stored in exactly one face's map;
	 * the same cell in the other maps must stay empty, and so must anything too high above the planet
	 * (see {@link BodySpec#buildRadius()}); an orbiting plot's cells only near its middle
	 * ({@link OrbitingPlot#buildRadius()}). Cells anywhere else are not restricted.
	 */
	public static boolean ownsCell(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			OrbitingPlot plot = Universe.layout().plotAt(x, z);

			if (plot == null) {
				return true;
			}

			// An orbiting plot holds blocks only well inside its reach, leaving room to come and go.
			FaceTransform middle = plot.transform();
			double dx = x + 0.5 - middle.originX(), dy = y + 0.5 - middle.originY(), dz = z + 0.5 - middle.originZ();
			return dx * dx + dy * dy + dz * dz < (double) plot.buildRadius() * plot.buildRadius();
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(x));

		if (!map.ownsPlotCell(x, y, z)) {
			return false;
		}

		double dx = x + 0.5 - map.originX(), dy = y + 0.5 - map.originY(), dz = z + 0.5 - map.originZ();
		return dx * dx + dy * dy + dz * dz < body.buildRadius() * body.buildRadius();
	}

	/**
	 * Whether a block may be in this cell, counting cells shared by two faces' maps (those exactly on a
	 * boundary, see {@link #shared}) as each one's: as {@link #ownsCell} otherwise.
	 */
	public static boolean holdsCell(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return ownsCell(x, y, z);
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(x));

		if (!map.holdsPlotCell(x, y, z)) {
			return false;
		}

		double dx = x + 0.5 - map.originX(), dy = y + 0.5 - map.originY(), dz = z + 0.5 - map.originZ();
		return dx * dx + dy * dy + dz * dz < body.buildRadius() * body.buildRadius();
	}

	/**
	 * The same cell in the other faces' maps that hold it, if it lies exactly on a boundary and so is
	 * kept in more than one (empty otherwise), each with the turn from this map's terms to that one's.
	 * The first of them, or this map if none is, is the cell's owner ({@link CubeFace#owner}).
	 */
	public static List<Copy> copiesOf(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return List.of();
		}

		CubeFace here = body.geometry().faceAt(x);
		FaceTransform map = body.faceTransform(here);
		Vector3i cell = map.plotCellToBody(x, y, z, new Vector3i());
		double bx = cell.x + 0.5, by = cell.y + 0.5, bz = cell.z + 0.5;

		if (!CubeFace.holds(here, bx, by, bz)) {
			return List.of();
		}

		CubeFace owner = CubeFace.owner(bx, by, bz);
		List<Copy> copies = new ArrayList<>(2);

		for (CubeFace face : CubeFace.ALL) {
			if (face != here && CubeFace.holds(face, bx, by, bz)) {
				FaceTransform there = body.faceTransform(face);
				Vector3i at = there.bodyCellToPlot(cell.x, cell.y, cell.z, new Vector3i());
				Copy copy = new Copy(new BlockPos(at.x, at.y, at.z), map.rotationTo(there), face == owner);

				if (copy.owner()) {
					copies.addFirst(copy);
				} else {
					copies.add(copy);
				}
			}
		}

		return copies;
	}

	/**
	 * Whether a block in this cell rests on the seam between two faces: the cell under it in its map is the seam's
	 * (kept in both maps, see {@link #shared}) or past it, the next face's ground, which this map holds as nothing. Each
	 * face's ground is made apart, so across the seam the two need not agree (sand over the next face's cave, kelp over
	 * its water): what rests on the seam is held up as by the ground across it. Without that, as chunks along a seam
	 * first ticked, sand fell through into the nothing past it by the hundred, to lie about as items with uprooted kelp
	 * (the performance pass, 2026-12-19: 850 items near Cradle's edge a few seconds after arriving).
	 */
	public static boolean restsOnSeam(int x, int y, int z) {
		return Universe.layout().bodyAt(x, z) != null && (!holdsCell(x, y - 1, z) || shared(x, y - 1, z));
	}

	/**
	 * Whether a cell is a copy: kept in this map because it lies exactly on a boundary, but owned by
	 * another face's map (see {@code SharedCells}). A copy only mirrors its owner's cell.
	 */
	public static boolean isCopy(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return false;
		}

		CubeFace here = body.geometry().faceAt(x);
		Vector3i cell = body.faceTransform(here).plotCellToBody(x, y, z, new Vector3i());
		double bx = cell.x + 0.5, by = cell.y + 0.5, bz = cell.z + 0.5;
		return CubeFace.holds(here, bx, by, bz) && CubeFace.owner(bx, by, bz) != here;
	}

	/** Whether a cell lies exactly on a boundary between faces, so is kept in more than one map. */
	public static boolean shared(int x, int y, int z) {
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return false;
		}

		CubeFace here = body.geometry().faceAt(x);
		Vector3i cell = body.faceTransform(here).plotCellToBody(x, y, z, new Vector3i());
		double bx = cell.x + 0.5, by = cell.y + 0.5, bz = cell.z + 0.5;

		if (!CubeFace.holds(here, bx, by, bz)) {
			return false;
		}

		for (CubeFace face : CubeFace.ALL) {
			if (face != here && CubeFace.holds(face, bx, by, bz)) {
				return true;
			}
		}

		return false;
	}

	/** A shared cell's place in another map, the turn from the first map's terms to its, and whether that map owns it. */
	public record Copy(BlockPos pos, Rot90 rotation, boolean owner) {
	}

	/** The two frames' maps involved when something at {@code from} deals with something at {@code to}. */
	public record Pair(BodySpec body, FaceTransform from, FaceTransform to) {
		public Vec3 map(Vec3 position) {
			Vector3d v = from.plotToPlot(to, new Vector3d(position.x, position.y, position.z), new Vector3d());
			return new Vec3(v.x, v.y, v.z);
		}

		public Vec3 rotate(Vec3 direction) {
			Vector3d v = rotation().apply(new Vector3d(direction.x, direction.y, direction.z), new Vector3d());
			return new Vec3(v.x, v.y, v.z);
		}

		public Rot90 rotation() {
			return from.rotationTo(to);
		}

		/** Whether both are faces' maps. */
		public boolean isOfFaces() {
			return isFaces(from) && isFaces(to);
		}

		/** (Space's map, and an orbiting plot's, calls itself a face's too, but lies elsewhere.) */
		private boolean isFaces(FaceTransform map) {
			FaceTransform faces = body.faceTransform(map.face());
			return map.originX() == faces.originX() && map.originZ() == faces.originZ();
		}
	}

	/**
	 * The pair of maps for two places, or null unless they are in <em>different</em> frames (two faces, or a face and
	 * space) of the <em>same</em> body. In every other case nothing needs converting.
	 */
	public static @Nullable Pair between(double fromX, double fromY, double fromZ, double toX, double toY, double toZ) {
		Frame from = Universe.layout().frameAt(fromX, fromY, fromZ);

		if (from == null) {
			return null;
		}

		Frame to = Universe.layout().frameAt(toX, toY, toZ);

		if (to == null || to.body() != from.body() || to.id() == from.id()) {
			return null;
		}

		return new Pair(from.body(), from.transform(), to.transform());
	}

	public static @Nullable Pair between(Vec3 from, Vec3 to) {
		return between(from.x, from.y, from.z, to.x, to.y, to.z);
	}

	/**
	 * {@code position} as seen from the frame that holds {@code target}, at the level's time: between
	 * two faces of a body, turned from one map to the other; between a face (which turns with its body)
	 * and the space above it (which does not), or an orbiting plot (which moves), through space at that
	 * time. Unchanged if they share a frame, or are of different bodies.
	 */
	public static Vec3 mapInto(Level level, Vec3 position, double targetX, double targetY, double targetZ) {
		Frame from = Universe.layout().frameAt(position.x, position.y, position.z), to = Universe.layout().frameAt(targetX, targetY, targetZ);

		if (from == null || to == null || to.body() != from.body() || to.id() == from.id()) {
			return position;
		}

		if (from.isFace() && to.isFace()) {
			Vector3d v = from.transform().plotToPlot(to.transform(), new Vector3d(position.x, position.y, position.z), new Vector3d());
			return new Vec3(v.x, v.y, v.z);
		}

		double t = UniverseClock.time(level);
		Vector3d v = to.spaceToPlot(from.plotToSpace(new Vector3d(position.x, position.y, position.z), t, new Vector3d()), t, new Vector3d());
		return new Vec3(v.x, v.y, v.z);
	}

	/**
	 * {@code position} as seen from the map that holds {@code target}, by the maps' layout alone (right
	 * between faces; between a face and space only as if the body had not turned: see the other).
	 */
	public static Vec3 mapInto(Vec3 position, double targetX, double targetY, double targetZ) {
		Pair pair = between(position.x, position.y, position.z, targetX, targetY, targetZ);
		return pair == null ? position : pair.map(position);
	}

	/**
	 * A box (an entity's) as seen from the map that holds {@code viewer}, by the maps' layout alone, as
	 * {@link #mapInto(Vec3, double, double, double)}: a quarter turn takes a box's corners to a box's corners.
	 */
	public static AABB mapBoxInto(AABB box, Vec3 viewer) {
		Vec3 middle = box.getCenter();
		Pair pair = between(middle.x, middle.y, middle.z, viewer.x, viewer.y, viewer.z);
		return pair == null ? box : new AABB(pair.map(box.getMinPosition()), pair.map(box.getMaxPosition()));
	}
}
