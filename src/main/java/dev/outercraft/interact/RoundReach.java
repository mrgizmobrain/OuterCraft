package dev.outercraft.interact;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Reaching and building over a planet's edges for a player who has it drawn as a ball (Phase 10), the same on both sides: to them the
 * next face lies on level behind the edge ({@link FlatFaces}), with none of the room between the two that the world's maps have there.
 */
public final class RoundReach {
	private RoundReach() {
	}

	/** Where a place is on a face, and the faces round it as they lie flat. */
	private record Place(Frame frame, Vector3d at, FlatFaces faces) {
		static @Nullable Place of(Universe universe, Vec3 where) {
			Frame frame = universe.frameAt(where.x, where.y, where.z);

			if (frame == null || !frame.isFace()) {
				return null;
			}

			Vector3d at = local(frame.transform(), where);
			return new Place(frame, at, RoundPictures.flat(frame.body(), frame.face(), at));
		}
	}

	private static @Nullable Universe universe(Player player) {
		return RoundPlayers.has(player) ? UniverseDimension.of(player.level()) : null;
	}

	static Vector3d local(FaceTransform map, Vec3 at) {
		return new Vector3d(at.x - map.originX(), at.y - map.originY(), at.z - map.originZ());
	}

	static Vec3 inMap(FaceTransform map, Vector3dc local) {
		return new Vec3(local.x() + map.originX(), local.y() + map.originY(), local.z() + map.originZ());
	}

	/**
	 * Where a player's eye would be in the map that holds a place, for that to be as far from it there as it is to them.
	 *
	 * @return null for who has the planet drawn as the cube it is, and for what is not on theirs: there the maps themselves tell
	 */
	public static @Nullable Vec3 eyeBy(Player player, Vec3 eye, Vec3 place) {
		Universe universe = universe(player);
		Place from = universe == null ? null : Place.of(universe, eye);
		Frame to = from == null ? null : universe.frameAt(place.x, place.y, place.z);

		if (to == null || !to.isFace() || to.body() != from.frame().body() || to.face() == from.frame().face().opposite()) {
			return null;
		}

		Vector3d at = from.faces().toFlat(from.at(), new Vector3d());

		if (to.face() != from.frame().face()) {
			from.faces().over(to.face(), at, at);
		}

		Vector3d off = at.sub(from.faces().from(to.face()).toFlat(local(to.transform(), place), new Vector3d()));
		return place.add(off.x, off.y, off.z);
	}

	/** Whether such a player is where the next face may have something standing out over theirs, or right by the edge: they may stand on what is drawn under them, but is not there in their map. */
	public static boolean isByAnEdge(Player player) {
		Universe universe = universe(player);
		Place at = universe == null ? null : Place.of(universe, player.position());
		return at != null && at.faces().inside(at.at()) < at.faces().standsOut(at.at().y()) + 1;
	}

	/**
	 * What is set beside a block that stands at an edge, on the side away from its face, would come to be in the room over the edge,
	 * where it is drawn all but closed: to such a player the next face's first cell as high is beside it there.
	 *
	 * @return a hit that has the game set it into that cell, or null if it is not so
	 */
	static @Nullable BlockHitResult overTheEdge(Player player, BlockHitResult hit) {
		Direction side = hit.getDirection();
		Universe universe = side.getAxis().isVertical() ? null : universe(player);
		Place target = universe == null ? null : Place.of(universe, Vec3.atCenterOf(hit.getBlockPos().relative(side)));

		if (target == null || !target.frame().body().hasGround()) {
			return null;
		}

		// The last cells of each face are those the edge runs through, or up to: they are beside each other.
		CubeFace face = target.frame().face();
		FlatFaces faces = new FlatFaces(face, Math.ceil(target.faces().width() - 1e-3));
		Vector3d middle = target.at(), way = new Vector3d(side.getStepX(), 0, side.getStepZ());

		if (Math.floor(middle.dot(way)) != faces.width()) {
			return null;
		}

		Vector3d toward = face.localToBody().apply(way, new Vector3d());
		CubeFace next = CubeFace.owner(toward.x, toward.y, toward.z);
		FaceTransform here = target.frame().transform(), there = target.frame().body().faceTransform(next);
		BlockPos cell = BlockPos.containing(inMap(there, faces.over(next, middle, new Vector3d())));
		Level level = player.level();

		if (level.isOutsideBuildHeight(cell) || level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4) == null || !level.getBlockState(cell).isAir()) {
			return null;
		}

		face.foldTo(next, way, way);
		return new BlockHitResult(inMap(there, faces.over(next, local(here, hit.getLocation()), new Vector3d())), Direction.getApproximateNearest(way.x, way.y, way.z), cell, false);
	}

	/** The same for what the game sets beside whatever block it hit, not into an empty cell it hit: the hit as on the cell before that one. */
	public static BlockHitResult besideOverTheEdge(Player player, BlockHitResult hit) {
		BlockHitResult over = hit.getType() == BlockHitResult.Type.MISS ? null : overTheEdge(player, hit);
		return over == null ? hit : over.withPosition(over.getBlockPos().relative(over.getDirection().getOpposite()));
	}
}
