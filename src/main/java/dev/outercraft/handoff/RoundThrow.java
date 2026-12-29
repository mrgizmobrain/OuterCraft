package dev.outercraft.handoff;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TraceableEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.Frame;

/**
 * What a player who has planets drawn as balls (Phase 10) has shot or thrown goes over a planet's edges as it looks to them: on as level
 * as it was, and through the room over the edge as fast as that is drawn small. By the world's maps it would seem to hang there while
 * it falls. For the server, and for that player's client, which goes ahead of it.
 */
public final class RoundThrow {
	/** So far before a block that is come to on the way it is left, to hit that by itself. */
	private static final double BEFORE = 0.1;

	private RoundThrow() {
	}

	/** Whether something goes so. */
	public static boolean is(Entity entity) {
		return entity instanceof TraceableEntity thrown && RoundPlayers.any(entity.level()) && RoundPlayers.has(thrown.getOwner());
	}

	/**
	 * Where such a thing that has just been moved is as it looks, how fast it goes on there, and which way it points.
	 *
	 * @return null where that is just as the game has it
	 */
	public static Handoff.@Nullable Result after(Frame frame, Entity entity) {
		Vec3 now = entity.position(), velocity = entity.getDeltaMovement();

		if (!frame.isFace() || velocity.lengthSqr() < 1e-8 || !is(entity) || entity.level().tickRateManager().isEntityFrozen(entity)) {
			return null;
		}

		FaceTransform map = frame.transform();
		CubeFace face = frame.face();
		Vector3d before = local(map, new Vec3(entity.xo, entity.yo, entity.zo)), at = local(map, now), inBody = face.localToBody().apply(at, new Vector3d());
		RoundShape.Spot spot = RoundPictures.spot(frame.body(), face, at);

		// (Far up all is drawn on its way to where it truly is.)
		if (spot.high() > 0 || GravityField.blend(frame.body(), inBody.x, inBody.y, inBody.z) > 0) {
			return null;
		}

		FlatFaces faces = new FlatFaces(face, spot.width());

		if (Math.min(faces.inside(before), faces.inside(at)) >= faces.band(at.y)) {
			return null;
		}

		// As far as it has gone, on the faces as they lie flat.
		Vector3d from = faces.toFlat(before, new Vector3d()), to = new Vector3d(at).sub(before).add(from);
		CubeFace next = faces.past(to, 0);

		if (next == null) {
			Vec3 there = inMap(map, faces.fromFlat(to, to));

			if (there.distanceToSqr(now) < 1e-8) {
				return null;
			}

			there = upTo(entity, now, there);
			return new Handoff.Result(frame, there.x, there.y, there.z, velocity.x, velocity.y, velocity.z, entity.getYRot(), entity.getXRot());
		}

		// Over the edge: up to it in this map, and on from it in the next one's.
		Frame over = frame.body().frame(next);
		double out = faces.inside(from), gone = out - faces.inside(to);
		Vector3d edge = from.lerp(to, gone < 1e-9 ? 0 : Math.clamp(out / gone, 0, 1), new Vector3d());
		Vec3 edgeHere = inMap(map, faces.fromFlat(edge, new Vector3d())), stopped = Math.max(Math.abs(at.x), Math.abs(at.z)) >= Math.max(Math.abs(edgeHere.x - map.originX()), Math.abs(edgeHere.z - map.originZ())) ? edgeHere : upTo(entity, now, edgeHere);

		if (stopped != edgeHere) {
			return new Handoff.Result(frame, stopped.x, stopped.y, stopped.z, velocity.x, velocity.y, velocity.z, entity.getYRot(), entity.getXRot());
		}

		FlatFaces there = faces.from(next);
		Vec3 begin = inMap(over.transform(), there.fromFlat(faces.over(next, edge, edge), edge));
		Vec3 end = upTo(entity, begin, inMap(over.transform(), there.fromFlat(faces.over(next, to, to), to)));
		Vector3d v = face.foldTo(next, new Vector3d(velocity.x, velocity.y, velocity.z), new Vector3d());
		// (Pointing the way it goes, as the game has what is thrown.)
		return new Handoff.Result(over, end.x, end.y, end.z, v.x, v.y, v.z, (float) Math.toDegrees(Mth.atan2(v.x, v.z)), (float) Math.toDegrees(Mth.atan2(v.y, Math.hypot(v.x, v.z))));
	}

	/** Where something comes to on its way from one place in a map to another: the end itself, or before the first block. */
	private static Vec3 upTo(Entity entity, Vec3 from, Vec3 to) {
		BlockHitResult hit = entity.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, entity));
		return hit.getType() == HitResult.Type.MISS ? to : hit.getLocation().subtract(to.subtract(from).normalize().scale(BEFORE));
	}

	private static Vector3d local(FaceTransform map, Vec3 at) {
		return new Vector3d(at.x - map.originX(), at.y - map.originY(), at.z - map.originZ());
	}

	private static Vec3 inMap(FaceTransform map, Vector3d local) {
		return new Vec3(local.x + map.originX(), local.y + map.originY(), local.z + map.originZ());
	}
}
