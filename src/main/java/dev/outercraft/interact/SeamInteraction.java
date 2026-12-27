package dev.outercraft.interact;

import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Pointing at, using and placing blocks across a cube edge, and pointing at mobs and players there.
 * Shared by client and server so both reach the same answer.
 */
public final class SeamInteraction {
	private SeamInteraction() {
	}

	/**
	 * Extends a look-ray into the neighboring faces' maps. Returns {@code nearest} unless a block on
	 * another face is hit sooner, in which case the result is expressed in that face's coordinates.
	 *
	 * @param nearestDistanceSq how far away {@code nearest} is (the full range squared for a miss)
	 */
	public static HitResult pick(Player viewer, Vec3 from, Vec3 direction, double range, HitResult nearest, double nearestDistanceSq) {
		Level level = viewer.level();

		if (!UniverseDimension.is(level)) {
			return nearest;
		}

		int x = (int) Math.floor(from.x), z = (int) Math.floor(from.z);
		BodySpec body = Universe.layout().bodyAt(x, z);

		if (body == null) {
			return nearest;
		}

		CubeFace hereFace = body.geometry().faceAt(x);
		FaceTransform here = body.faceTransform(hereFace);
		Vec3 to = from.add(direction.scale(range));
		Vector3d a = new Vector3d(), b = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			if (face == hereFace || face == hereFace.opposite()) {
				continue;
			}

			FaceTransform there = body.faceTransform(face);
			here.plotToPlot(there, a.set(from.x, from.y, from.z), a);
			here.plotToPlot(there, b.set(to.x, to.y, to.z), b);
			Vec3 mappedFrom = new Vec3(a.x, a.y, a.z), mappedTo = new Vec3(b.x, b.y, b.z);
			BlockHitResult hit = level.clip(new ClipContext(mappedFrom, mappedTo, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, viewer));

			if (hit.getType() != HitResult.Type.MISS) {
				double distanceSq = hit.getLocation().distanceToSqr(mappedFrom);

				if (distanceSq < nearestDistanceSq) {
					nearest = hit;
					nearestDistanceSq = distanceSq;
				}
			}

			// Mobs, animals and other players standing on that face, within the reach for them.
			EntityHitResult entity = entityOn(viewer, mappedFrom, mappedTo.subtract(mappedFrom).normalize(), Math.min(range, viewer.entityInteractionRange()), nearestDistanceSq);

			if (entity != null) {
				nearest = entity;
				nearestDistanceSq = entity.getLocation().distanceToSqr(mappedFrom);
			}
		}

		return toOwner(nearest);
	}

	/**
	 * The nearest entity along a look-ray in another face's map (where the ray has been turned into that
	 * map's terms) that is closer than {@code nearestDistanceSq}, or null. Only one whose middle is on that
	 * face counts: the map also holds the ray's start, on the face it came from.
	 */
	private static @Nullable EntityHitResult entityOn(Player viewer, Vec3 from, Vec3 direction, double reach, double nearestDistanceSq) {
		Vec3 to = from.add(direction.scale(reach));
		AABB around = new AABB(from, to).inflate(1);
		EntityHitResult hit = ProjectileUtil.getEntityHitResult(viewer, from, to, around,
				e -> EntitySelector.CAN_BE_PICKED.test(e) && Seams.between(from, e.position()) == null, reach * reach);

		if (hit == null) {
			return null;
		}

		double distanceSq = hit.getLocation().distanceToSqr(from);
		return distanceSq < nearestDistanceSq && distanceSq <= reach * reach ? hit : null;
	}

	/**
	 * A hit on a copy of a cell kept in more than one face's map (see {@code SharedCells}) as the same
	 * hit on the cell in its owner's map, so what is done to it is done there (and copied back), and
	 * what the block keeps (a chest's contents) is the owner's. Anything else as it is.
	 */
	public static HitResult toOwner(HitResult hit) {
		if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) {
			return hit;
		}

		BlockPos pos = block.getBlockPos();
		List<Seams.Copy> copies = Seams.copiesOf(pos.getX(), pos.getY(), pos.getZ());

		if (copies.isEmpty() || !copies.getFirst().owner()) {
			return hit;
		}

		Seams.Pair pair = Seams.between(pos.getX(), pos.getY(), pos.getZ(), copies.getFirst().pos().getX(), copies.getFirst().pos().getY(), copies.getFirst().pos().getZ());

		if (pair == null) {
			return hit;
		}

		Vec3 normal = pair.rotate(Vec3.atLowerCornerOf(block.getDirection().getUnitVec3i()));
		return new BlockHitResult(pair.map(block.getLocation()), Direction.getApproximateNearest(normal.x, normal.y, normal.z), copies.getFirst().pos(), block.isInside());
	}

	/**
	 * Runs vanilla's "use item on block". Two things differ near an edge:
	 * <ul>
	 * <li>while the block is on another face, the player's view direction is expressed in that face's
	 * terms, so stairs, furnaces and the like end up facing the way they look;</li>
	 * <li>if a block would have been placed in a cell the clicked face does not own, the placement is
	 * retried in the face that does own it. This is what lets a bridge continue around an edge.</li>
	 * </ul>
	 */
	public static InteractionResult useItemOn(Player player, Level level, BlockHitResult hit, Function<BlockHitResult, InteractionResult> vanilla) {
		if (!UniverseDimension.is(level)) {
			return vanilla.apply(hit);
		}

		// Something set into a copy of a cell on a boundary is set into its owner's cell instead (the copy only mirrors it); and with the
		// planet drawn as a ball what is set over an edge is set on the next face, not into the room between the two.
		BlockPos target = hit.getBlockPos().relative(hit.getDirection());
		BlockHitResult over = RoundReach.overTheEdge(player, hit);
		KeptEmpty kept = over != null || Seams.isCopy(target.getX(), target.getY(), target.getZ()) ? new KeptEmpty(target) : null;
		InteractionResult result;
		KEPT_EMPTY.set(kept);

		try {
			result = seenFrom(player, hit.getBlockPos(), () -> vanilla.apply(hit));
		} finally {
			KEPT_EMPTY.remove();
		}

		if (result.consumesAction() && (kept == null || !kept.wanted)) {
			return result;
		}

		BlockHitResult redirected = over != null ? over : redirect(level, hit);

		if (redirected == null) {
			return result;
		}

		InteractionResult second = seenFrom(player, redirected.getBlockPos(), () -> vanilla.apply(redirected));
		return second.consumesAction() ? second : result;
	}

	/** While a block is being used: the cell beside it, if what would be set there goes elsewhere, and whether anything would have been. */
	private static final class KeptEmpty {
		private final BlockPos cell;
		private boolean wanted;

		private KeptEmpty(BlockPos cell) {
			this.cell = cell;
		}
	}

	private static final ThreadLocal<@Nullable KeptEmpty> KEPT_EMPTY = new ThreadLocal<>();

	/** Whether a block that is about to be set into a cell is not to be, as it goes elsewhere. */
	public static boolean goesElsewhere(BlockPos pos) {
		KeptEmpty kept = KEPT_EMPTY.get();

		if (kept == null || !kept.cell.equals(pos)) {
			return false;
		}

		kept.wanted = true;
		return true;
	}

	/**
	 * If the cell in front of the clicked side belongs to another face, a hit that makes vanilla place
	 * into that cell of the owning face's map; otherwise null.
	 */
	public static @Nullable BlockHitResult redirect(Level level, BlockHitResult hit) {
		BlockPos target = hit.getBlockPos().relative(hit.getDirection());

		if (Seams.ownsCell(target.getX(), target.getY(), target.getZ())) {
			return null;
		}

		BodySpec body = Universe.layout().bodyAt(target.getX(), target.getZ());
		FaceTransform here = body.faceTransform(body.geometry().faceAt(target.getX()));
		Vector3i cell = here.plotCellToBody(target.getX(), target.getY(), target.getZ(), new Vector3i());
		FaceTransform there = body.faceTransform(CubeFace.ownerOfCell(cell.x, cell.y, cell.z));
		there.bodyCellToPlot(cell.x, cell.y, cell.z, cell);
		BlockPos mappedTarget = new BlockPos(cell.x, cell.y, cell.z);

		if (level.isOutsideBuildHeight(mappedTarget) || level.getChunkSource().getChunkNow(mappedTarget.getX() >> 4, mappedTarget.getZ() >> 4) == null
				|| !level.getBlockState(mappedTarget).isAir()) {
			return null;
		}

		Seams.Pair pair = new Seams.Pair(body, here, there);
		Vec3 normal = pair.rotate(Vec3.atLowerCornerOf(hit.getDirection().getUnitVec3i()));
		// The target cell is empty, so vanilla treats it as "replace the clicked block" and places right there.
		return new BlockHitResult(pair.map(hit.getLocation()), Direction.getApproximateNearest(normal.x, normal.y, normal.z), mappedTarget, false);
	}

	/**
	 * Runs {@code action} with the player's view direction expressed in the map that holds {@code pos} (so a hit there knocks the way they
	 * look as seen there): turned as the maps are, or for who has the planet drawn as a ball as level over the edge as it was.
	 */
	public static <T> T seenFrom(Player player, BlockPos pos, Supplier<T> action) {
		Seams.Pair pair = Seams.between(player.getBlockX(), player.getBlockY(), player.getBlockZ(), pos.getX(), pos.getY(), pos.getZ());

		if (pair == null) {
			return action.get();
		}

		float yaw = player.getYRot(), pitch = player.getXRot(), head = player.getYHeadRot();
		Vector3d look = Handoff.lookVector(yaw, pitch);

		if (RoundPlayers.has(player) && pair.isOfFaces()) {
			pair.from().face().foldTo(pair.to().face(), look, look);
		} else {
			pair.rotation().apply(look, look);
		}

		try {
			player.setYRot(Handoff.yawOf(look));
			player.setXRot(Handoff.pitchOf(look));
			player.setYHeadRot(player.getYRot());
			return action.get();
		} finally {
			player.setYRot(yaw);
			player.setXRot(pitch);
			player.setYHeadRot(head);
		}
	}
}
