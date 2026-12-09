package dev.outercraft.api;

import org.joml.Matrix3dc;
import org.joml.Vector3d;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Where a place given in one face's map really is, when it lies past that face's edge: on the
 * neighboring face, in that face's own map, and how directions turn on the way (always by a whole
 * number of quarter turns). A face's map holds only its own face; past its edge, its coordinates go
 * on as if the ground did, and this says where that ground actually is.
 *
 * @param position the place in the map of the face that holds it
 * @param face the face that holds it (see {@link Place#face()})
 * @param crossed whether it is on another face than the one whose map it was given in; if not,
 *     {@code position} is the place unchanged and nothing turns
 * @param turn takes directions in the first map to directions in the second (a quarter-turn rotation)
 */
public record Crossing(Vec3 position, Direction face, boolean crossed, Matrix3dc turn) {
	/** A direction (a velocity, a facing) given in the first map, in the map of the face that holds the place. */
	public Vec3 turn(Vec3 direction) {
		Vector3d v = turn.transform(new Vector3d(direction.x, direction.y, direction.z));
		return new Vec3(v.x, v.y, v.z);
	}

	/** A block side or facing given in the first map, in the map of the face that holds the place. */
	public Direction turn(Direction direction) {
		Vec3 v = turn(new Vec3(direction.getStepX(), direction.getStepY(), direction.getStepZ()));
		return Direction.getApproximateNearest(v.x, v.y, v.z);
	}

	/** The block holding {@link #position()}. */
	public BlockPos blockPos() {
		return BlockPos.containing(position);
	}
}
