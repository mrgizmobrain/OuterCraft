package dev.outercraft.interact;

import java.util.Optional;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.round.RoundRay;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What a player who has planets drawn as balls (Phase 10) points at: what is drawn under their crosshair. Blocks lean and lie a little
 * elsewhere than on the grid toward a face's corners, and over an edge the next face lies on level, so a straight line through the
 * world's maps would come to something else ({@link RoundRay}). Used by the client for the crosshair, and by both sides where the game
 * looks along a player's sight by itself (a bucket at water).
 */
public final class RoundAim {
	/** How the planet a client's own player is on is drawn, to who has their feet at a place of it. */
	@FunctionalInterface
	public interface Pictures {
		@Nullable RoundPicture of(Frame frame, Vector3dc feet);
	}

	/** On a client: set by it, as it follows its player down under the ground little by little. */
	public static Pictures onClient = (frame, feet) -> null;

	/** Creatures whose boxes a line of sight comes no nearer to than this (in blocks), going by the faces as they lie flat, are not looked at closer. */
	private static final double BESIDE = 1.5;

	private final Player viewer;
	private final Level level;
	private final RoundPicture picture;
	private final BodySpec body;
	private final CubeFace face;
	/** Where it looks from and which way, as it is drawn, in the body's coordinates; and about where that is on the faces as they lie flat. */
	private final Vector3d eye, way, flatEye;
	private final FlatFaces flat;
	/** The first of the ground it comes to, and how far away that is; where it ends if there is nothing. */
	private @Nullable BlockHitResult block;
	private double blockAt = Double.MAX_VALUE;
	private Vec3 end;
	/** How far away the nearest creature is. */
	private double creatureAt;

	private RoundAim(Player viewer, RoundPicture picture, Frame frame, Vector3dc feet, Vec3 from, Vec3 toward) {
		FaceTransform map = frame.transform();
		this.viewer = viewer;
		this.level = viewer.level();
		this.picture = picture;
		this.body = frame.body();
		this.face = frame.face();
		this.end = from;
		this.eye = map.plotToBody(new Vector3d(from.x, from.y, from.z), new Vector3d());
		this.way = map.directionToBody(new Vector3d(toward.x, toward.y, toward.z), new Vector3d()).normalize();
		this.flat = RoundPictures.flat(body, face, feet);
		this.flatEye = flat.toFlat(feet, new Vector3d()).add(RoundReach.local(map, from)).sub(feet);
	}

	/**
	 * A look along someone's sight.
	 *
	 * @param feet where the feet of who is looked through are, {@code eye} where their eye is over those, and {@code way} which way it looks, in the world's maps
	 * @return null where the world's maps themselves tell what is there
	 */
	public static @Nullable RoundAim of(Player viewer, Vec3 feet, Vec3 eye, Vec3 way) {
		Universe universe = RoundPlayers.has(viewer) ? UniverseDimension.of(viewer.level()) : null;
		Frame frame = universe == null ? null : universe.frameAt(feet.x, feet.y, feet.z);

		if (frame == null || !frame.isFace()) {
			return null;
		}

		Vector3d local = RoundReach.local(frame.transform(), feet), inBody = frame.face().localToBody().apply(local, new Vector3d());
		RoundPicture picture = viewer.level().isClientSide() ? onClient.of(frame, inBody) : onServer(frame, local, inBody);
		return picture == null || picture.amount() < 1 ? null : new RoundAim(viewer, picture, frame, local, eye, way);
	}

	private static @Nullable RoundPicture onServer(Frame frame, Vector3dc local, Vector3dc inBody) {
		BodySpec body = frame.body();
		int ground = body.hasSurface() ? PlanetTerrain.of(body).groundOffset(frame.face(), Mth.floor(local.x()), Mth.floor(local.z())) : PlanetTerrain.NO_GROUND;
		return RoundPictures.of(frame, inBody, RoundPictures.under(body, frame.face(), ground, local), 1);
	}

	/**
	 * What is under the crosshair, as the game picks it: the nearest block or creature, if it is within the reach for those.
	 *
	 * @param weapon the reach of what is in hand, if that has one of its own
	 */
	public HitResult pick(double blocks, double creatures, @Nullable AttackRange weapon) {
		double least = weapon == null ? 0 : weapon.effectiveMinRange(viewer);
		double most = weapon == null ? 0 : weapon.effectiveMaxRange(viewer) + Math.max(0, viewer.getKnownMovement().dot(viewer.getLookAngle()));
		double far = Math.max(blocks, creatures);
		look(Math.max(far, most), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE);

		if (weapon != null) {
			EntityHitResult hit = blockAt < least ? null : creature(least, Math.min(most, blockAt), weapon);

			if (hit != null) {
				return hit;
			}

			if (block != null && blockAt <= Math.min(most, blocks)) {
				return SeamInteraction.toOwner(block);
			}
		}

		EntityHitResult creature = creature(0, Math.min(far, blockAt), null);

		if (creature != null) {
			return creatureAt <= creatures ? creature : miss(creature.getLocation());
		}

		return block != null && blockAt <= blocks ? SeamInteraction.toOwner(block) : miss(block != null ? block.getLocation() : end);
	}

	/** The first block, or fluid, that it comes to within a distance; a miss if there is none. */
	public BlockHitResult block(double range, ClipContext.Block shapes, ClipContext.Fluid fluids) {
		look(range, shapes, fluids);
		return block != null ? (BlockHitResult) SeamInteraction.toOwner(block) : miss(end);
	}

	/** How far it goes, up to a distance, before it comes to a block. */
	public double until(double range, ClipContext.Block shapes) {
		look(range, shapes, ClipContext.Fluid.NONE);
		return Math.min(blockAt, range);
	}

	private BlockHitResult miss(Vec3 at) {
		Vector3d toward = face.bodyToLocal().apply(way, new Vector3d());
		return BlockHitResult.miss(at, Direction.getApproximateNearest(toward.x, toward.y, toward.z), BlockPos.containing(at));
	}

	private void look(double range, ClipContext.Block shapes, ClipContext.Fluid fluids) {
		RoundRay.follow(picture, face, eye, way, range, (on, from, to, at, until) -> {
			FaceTransform map = body.faceTransform(on);
			Vec3 a = RoundReach.inMap(map, from), b = RoundReach.inMap(map, to);
			// From a hair before where the last piece ended, for a side that is just there not to be missed between the two.
			BlockHitResult hit = level.clip(new ClipContext(at == 0 ? a : a.lerp(b, -0.02), b, shapes, fluids, viewer));

			if (hit.getType() != HitResult.Type.MISS) {
				block = hit;
				blockAt = at + (until - at) * Math.clamp(hit.getLocation().distanceTo(a) / Math.max(a.distanceTo(b), 1e-9), 0, 1);
				return false;
			}

			end = b;
			return true;
		});
	}

	/** The nearest creature between two distances, each drawn as it stands where it is; for a weapon with a reach of its own, as the game has it for those. */
	private @Nullable EntityHitResult creature(double least, double most, @Nullable AttackRange weapon) {
		double reach = most + 2, margin = weapon == null ? 0 : weapon.hitboxMargin();
		EntityHitResult nearest = null;
		creatureAt = most;

		for (CubeFace on : CubeFace.ALL) {
			if (on == face.opposite()) {
				continue;
			}

			// The eye, and which way it looks, as that face has them, lying flat beside this one.
			FlatFaces there = flat.from(on);
			Vector3d from = on == face ? flatEye : flat.over(on, flatEye, new Vector3d()), toward = face.bodyToLocal().apply(way, new Vector3d());

			if (on != face) {
				if (there.inside(from) < -reach) {
					continue;
				}

				face.foldTo(on, toward, toward);
			}

			FaceTransform map = body.faceTransform(on);

			for (Entity entity : level.getEntities(viewer, around(there, map, from, reach), EntitySelector.CAN_BE_PICKED)) {
				double wide = entity.getBbWidth() + entity.getPickRadius() + margin, high = entity.getBbHeight() / 2;
				Vector3d middle = there.toFlat(RoundReach.local(map, entity.position()).add(0, high, 0), new Vector3d()).sub(from);
				double along = Math.clamp(middle.dot(toward), 0, most);

				if (middle.fma(-along, toward).length() < wide + high + BESIDE) {
					EntityHitResult hit = hit(entity, map, on, least, weapon);
					nearest = hit == null ? nearest : hit;
				}
			}
		}

		return nearest;
	}

	/** All of a face's map that may be drawn within so far of a place by it that is given flat. */
	private static AABB around(FlatFaces faces, FaceTransform map, Vector3dc flat, double reach) {
		double top = flat.y() + reach, bottom = flat.y() - reach, width = faces.width(), down = Mth.clamp(width - bottom, 0, reach);
		double[] ends = new double[4];

		for (int i = 0; i < 2; i++) {
			double at = i == 0 ? flat.x() : flat.z(), low = Mth.clamp(at - reach, -width, width), high = Mth.clamp(at + reach, -width, width);
			ends[i] = Math.min(low, faces.fromFlat(low, top)) - down;
			ends[i + 2] = Math.max(high, faces.fromFlat(high, top)) + down;
		}

		return new AABB(ends[0] + map.originX(), bottom + map.originY(), ends[1] + map.originZ(), ends[2] + map.originX(), top + map.originY(), ends[3] + map.originZ());
	}

	/** Where the line goes into a creature's box, as the game has it but in the creature's own place, if that is nearer than what has been found. */
	private @Nullable EntityHitResult hit(Entity entity, FaceTransform map, CubeFace on, double least, @Nullable AttackRange weapon) {
		Vec3 at = entity.position();
		Vector3d place = map.plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d()), drawn = new Vector3d();
		Quaterniond turned = new Quaterniond();
		double size = picture.thing(place.x, place.y, place.z, turned, drawn);
		Vector3d from = on.bodyToLocal().apply(turned.transformInverse(new Vector3d(eye).sub(drawn)), new Vector3d()).div(size);
		Vector3d toward = on.bodyToLocal().apply(turned.transformInverse(new Vector3d(way)), new Vector3d()).div(size);
		Vec3 begin = at.add(from.x + toward.x * least, from.y + toward.y * least, from.z + toward.z * least);
		Vec3 until = at.add(from.x + toward.x * creatureAt, from.y + toward.y * creatureAt, from.z + toward.z * creatureAt);
		AABB own = entity.getBoundingBox(), box = weapon == null ? own.inflate(entity.getPickRadius()) : own;

		if (box.contains(begin)) {
			if (weapon == null && !entity.canBePickedFromInside()) {
				return null;
			}

			creatureAt = least;
			return new EntityHitResult(entity, begin);
		}

		Optional<Vec3> into = box.clip(begin, until);

		if (into.isEmpty() && weapon != null) {
			into = own.inflate(weapon.hitboxMargin()).clip(begin, until);
		}

		if (into.isEmpty() || weapon == null && entity.getRootVehicle() == viewer.getRootVehicle()) {
			return null;
		}

		creatureAt = least + into.get().distanceTo(begin) * size;
		return new EntityHitResult(entity, into.get());
	}
}
