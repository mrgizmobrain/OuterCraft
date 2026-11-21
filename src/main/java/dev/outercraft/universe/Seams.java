package dev.outercraft.universe;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.phys.Vec3;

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

		FaceTransform map = body.faceTransform(PlotLayout.faceAt(x));

		if (!map.ownsPlotCell(x, y, z)) {
			return false;
		}

		double dx = x + 0.5 - map.originX(), dy = y + 0.5 - map.originY(), dz = z + 0.5 - map.originZ();
		return dx * dx + dy * dy + dz * dz < body.buildRadius() * body.buildRadius();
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
	}

	/**
	 * The pair of maps for two block columns, or null unless they are in <em>different</em> frames
	 * (two faces, or a face and space) of the <em>same</em> body. In every other case nothing needs
	 * converting.
	 */
	public static @Nullable Pair between(int fromX, int fromZ, int toX, int toZ) {
		Frame from = Universe.layout().frameAt(fromX, fromZ);

		if (from == null) {
			return null;
		}

		Frame to = Universe.layout().frameAt(toX, toZ);

		if (to == null || to.body() != from.body() || to.id() == from.id()) {
			return null;
		}

		return new Pair(from.body(), from.transform(), to.transform());
	}

	public static @Nullable Pair between(Vec3 from, Vec3 to) {
		return between((int) Math.floor(from.x), (int) Math.floor(from.z), (int) Math.floor(to.x), (int) Math.floor(to.z));
	}

	/** {@code position} as seen from the map that holds {@code target}; unchanged if they share a map. */
	public static Vec3 mapInto(Vec3 position, double targetX, double targetZ) {
		Pair pair = between((int) Math.floor(position.x), (int) Math.floor(position.z), (int) Math.floor(targetX), (int) Math.floor(targetZ));
		return pair == null ? position : pair.map(position);
	}
}
