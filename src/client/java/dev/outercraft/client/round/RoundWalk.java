package dev.outercraft.client.round;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.handoff.RoundThrow;
import dev.outercraft.interact.RoundAim;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.CrossFrameCollision;
import dev.outercraft.physics.GravityField;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPicture;
import dev.outercraft.round.RoundShape;
import dev.outercraft.universe.Frame;

/**
 * Going about on a planet drawn as a ball (Phase 10), for the player who has it so, on their own feet or steering something: over its
 * edges as if there were none. The world is the cube it is, but near an edge they are moved, and run into things, as the faces lie there
 * flat beside each other ({@link FlatFaces}), which is how they are drawn: walls by an edge are where they are seen, hills run on over it,
 * and one jumps and flies over it as anywhere. Where that leaves them in the world's maps is all the server hears of.
 */
public final class RoundWalk {
	/** So many blocks a tick at most in the world's maps, where the room over an edge is gone through as fast as it is drawn small. */
	private static final double MOST = 8;
	/** How far past an edge one is on the next face, so that who stands on it does not go to and fro. */
	private static final double PAST = 0.05;
	/** What stands so high over their feet (blocks) is in the way of who goes about. */
	private static final double TALL = 2;

	/** While something is being moved: that, the faces round it as they lie flat, the face whose map it is in, and how high its feet are over the body's middle. */
	private static @Nullable Entity moving;
	private static FlatFaces flat;
	private static Frame in;
	private static double feet;
	/** How far down it fits between the walls by the edge, if not all the way it goes; else not a number. */
	private static double ledge = Double.NaN;
	/** Where something was last moved to near an edge. */
	private static Vec3 movedTo = Vec3.ZERO;

	private RoundWalk() {
	}

	public static void init() {
		CrossFrameCollision.flat = RoundWalk::blocks;
	}

	/** Each tick: what the player has shot or thrown goes over the planet's edges as it looks ({@link RoundThrow}), as the server will have it too. */
	public static void tick(Minecraft minecraft) {
		if (RoundView.now() == null || minecraft.level == null || minecraft.isPaused()) {
			return;
		}

		for (Entity entity : minecraft.level.entitiesForRendering()) {
			Frame frame = RoundThrow.is(entity) ? ClientSystem.current().frameAt(entity.getX(), entity.getY(), entity.getZ()) : null;
			Handoff.Result to = frame == null ? null : RoundThrow.after(frame, entity);

			if (to == null) {
				continue;
			}

			if (to.to().equals(frame)) {
				entity.setPos(to.x(), to.y(), to.z());
			} else {
				entity.snapTo(to.x(), to.y(), to.z(), to.yaw(), to.pitch());
				entity.setDeltaMovement(to.vx(), to.vy(), to.vz());
			}
		}
	}

	/** What the player points at, looking through something's eyes (their own, mostly); null where the world's maps tell. */
	public static @Nullable RoundAim aim(LocalPlayer player, Entity through, float partialTicks) {
		if (!RoundView.isOn()) {
			return null;
		}

		// (As the picture is laid: see RoundView.update.)
		Vec3 feet = between(through, partialTicks), eye = through.getEyePosition(partialTicks).subtract(through.getPosition(partialTicks)).add(feet);
		return RoundAim.of(player, feet, eye, through.getViewVector(partialTicks));
	}

	/**
	 * How far the camera may hang from the player's eyes, out of the blocks that are drawn there: by an edge that is the next face's
	 * ground too, where there is nothing in the map the player is in.
	 *
	 * @return from 0, not at all, to 1, all the way; less than 0 where the world's maps tell
	 */
	public static double hangs(Entity through, Vec3 from, Vec3 to, float partialTicks) {
		Frame frame = on(through);
		double far = from.distanceTo(to);

		if (frame == null || !Place.of(frame, through.position()).byEdge(far + 1, 0)) {
			return -1;
		}

		RoundAim line = RoundAim.of(Minecraft.getInstance().player, between(through, partialTicks), from, to.subtract(from));
		return line == null ? -1 : line.until(far, ClipContext.Block.VISUAL) / far;
	}

	/** The face something is on that goes about so; null for all that does not. */
	public static @Nullable Frame on(Entity entity) {
		RoundView view = RoundView.now();
		LocalPlayer player = Minecraft.getInstance().player;

		if (view == null || player == null || RoundDeep.is() || entity != player && (entity != player.getRootVehicle() || entity.getControllingPassenger() != player)) {
			return null;
		}

		Frame frame = ClientSystem.current().frameAt(entity.getBlockX(), entity.getBlockY(), entity.getBlockZ());
		return frame != null && frame.isFace() && frame.body() == view.body() ? frame : null;
	}

	/** Where something is: in its map from the body's middle, how that is drawn, and the faces round it as they lie flat. */
	private record Place(Frame frame, Vector3d at, Vector3d inBody, RoundPicture picture, RoundShape.Spot spot, FlatFaces faces) {
		static Place of(Frame frame, Vec3 where) {
			Vector3d at = local(frame, where), inBody = frame.face().localToBody().apply(at, new Vector3d());
			RoundPicture picture = RoundView.now().picture();
			RoundShape.Spot spot = picture.shape().findPast(frame.face(), inBody.x, inBody.y, inBody.z, new RoundShape.Spot());
			return new Place(frame, at, inBody, picture, spot, new FlatFaces(frame.face(), spot.width()));
		}

		/** Whether an edge matters to something that goes so far from here: also for what the next face has standing out over this one. */
		boolean byEdge(double far, double down) {
			double near = Math.max(Math.max(faces.band(at.y), faces.band(at.y + down)), faces.standsOut(Math.max(at.y, at.y + down) + TALL));
			return faces.inside(faces.toFlat(at, new Vector3d())) < near + far;
		}

		/** How far, 0 to 1, up has turned there from the map's to straight away from the body's middle. */
		double turned() {
			return GravityField.blend(frame.body(), inBody.x, inBody.y, inBody.z);
		}
	}

	private static Vector3d local(Frame frame, Vec3 where) {
		FaceTransform map = frame.transform();
		return new Vector3d(where.x - map.originX(), where.y - map.originY(), where.z - map.originZ());
	}

	private static Vec3 inMap(Frame frame, Vector3dc local) {
		FaceTransform map = frame.transform();
		return new Vec3(local.x() + map.originX(), local.y() + map.originY(), local.z() + map.originZ());
	}

	/** Moves something as the game does, which is given the way to go: near an edge as the faces lie flat there. */
	public static void move(Entity entity, Vec3 way, Consumer<Vec3> move) {
		// (Who rides goes where what they ride does; what the game moves them by themselves counts for nothing.)
		Frame frame = moving == null && !entity.isPassenger() ? on(entity) : null;

		if (frame == null) {
			move.accept(way);
			return;
		}

		Place start = Place.of(frame, entity.position());
		double turned = start.turned();

		if (turned > 0 || start.spot.high() > 0) {
			move.accept(high(start, way, turned));
			return;
		}

		if (!start.byEdge(way.horizontalDistance() + entity.getBbWidth() / 2 + 1, way.y)) {
			move.accept(way);
			return;
		}

		ledge = way.y < 0 ? ledge(entity, start, way.y) : Double.NaN;

		if (RoundDeep.is()) {
			move.accept(way);
			return;
		}

		FlatFaces faces = start.faces;
		Vector3d from = faces.toFlat(start.at, new Vector3d());
		Vec3 began = inMap(frame, from);
		entity.setPos(began);
		widen(entity, faces, from);
		moving = entity;
		flat = faces;
		in = frame;
		feet = from.y;

		try {
			Vec3 out = outOfWhatItIsIn(entity);

			if (out != Vec3.ZERO) {
				AABB box = entity.getBoundingBox().move(out);
				began = began.add(out);
				from.add(out.x, 0, out.z);
				entity.setPos(began);
				entity.setBoundingBox(box);
			}

			move.accept(way);
		} finally {
			moving = null;
			ledge = Double.NaN;
		}

		if (entity.position().distanceTo(began) > way.length() + 4) {
			return; // (Taken somewhere else by what it ran into.)
		}

		Vector3d end = local(frame, entity.position()), to = faces.fromFlat(end, new Vector3d());

		if (from.y < faces.width() && end.y < faces.width()) {
			// Under the height the picture goes by columns lean, by an edge: who falls down a shaft stays in it.
			to.set(besideTheEdge(faces.fromFlat(end.x, from.y), from.y, end.y), end.y, besideTheEdge(faces.fromFlat(end.z, from.y), from.y, end.y));
		}

		double far = to.distance(start.at), most = Math.max(MOST, way.length());

		if (far > most) {
			faces.fromFlat(from.lerp(end, most / far), to);
		}

		intoTheClear(entity, start, to);

		movedTo = inMap(frame, to);
		entity.setPos(movedTo);
	}

	/** So near the plane between two faces, in blocks, who falls stays beside it: down in the ground that goes in under them, and they would be on the one face and the other by turns. */
	private static final double BESIDE = 0.45;

	/** How far out along one way of the map someone is who comes from one height over the body's middle to another, straight down but for that. */
	private static double besideTheEdge(double along, double from, double to) {
		return Math.copySign(Math.min(Math.abs(along), to - Math.min(from - Math.abs(along), BESIDE)), along);
	}

	/** Into how many steps a fall by an edge is divided, and by how much, in blocks, the walls may push one aside on the way. */
	private static final int FALL_STEPS = 8;
	private static final double ASIDE = 0.5;

	/**
	 * How far down something fits that falls by an edge. On a ball the ground gets smaller the deeper it lies: in a hole dug there the walls come
	 * together. They push one aside, if there is room; between two of them one stands, as on a ledge. (Not under the ground: {@link RoundDeep}.)
	 *
	 * @return the height over the body's middle, or not a number if it fits all the way, or comes to a floor
	 */
	private static double ledge(Entity entity, Place start, double down) {
		if (start.at.y - Math.max(Math.abs(start.at.x), Math.abs(start.at.z)) > 1.5 - down) {
			return Double.NaN;
		}

		double last = start.at.y;

		for (int i = 1; i <= FALL_STEPS; i++) {
			Vector3d at = new Vector3d(start.at.x, start.at.y + down * i / FALL_STEPS, start.at.z), fits = fits(entity, start, at, last, true);

			if (fits == FLOOR || !at.equals(fits) && RoundDeep.begins(start.frame, at)) {
				return Double.NaN;
			}

			if (fits == null) {
				return last;
			}

			last = at.y;
		}

		return Double.NaN;
	}

	/**
	 * Come to a place by an edge: pushed aside by the walls there. Over the ground it is run into as it is drawn anyway, on the way: there only what
	 * its map has says more. And where the walls are drawn too near each other for it, but are not: in a shaft dug where the ground is lower than along
	 * the edge, one hung in the air (found on 2026-12-28). Who is in a block already, by sand that fell on them, say, goes by the map alone: that lets
	 * them out of it, as anywhere.
	 */
	private static void intoTheClear(Entity entity, Place start, Vector3d at) {
		boolean drawn = at.y < start.faces.width() && !isInOne(entity, start);
		Vector3d fits = fits(entity, start, at, at.y, drawn);

		if (fits == null) {
			// Straight down at least, or up.
			at.set(start.at.x, at.y, start.at.z);
			fits = fits(entity, start, at, at.y, drawn);
		}

		if (fits == null && drawn) {
			RoundDeep.begins(start.frame, at);
			fits = fits(entity, start, at, at.y, false);
		}

		if (fits != FLOOR) {
			at.set(fits == null ? start.at : fits);
		}
	}

	/**
	 * The nearest place, at that height, where something fits between the walls by an edge: both as they are drawn, and in its map, by which
	 * the server judges it. That put a player back time and again who fell into a hole there, or down beside a fence: they hung in the air
	 * trembling, by a wall that is drawn a hair farther off (found on 2026-12-27).
	 *
	 * @param above what reaches no higher than this over the body's middle is a {@link #FLOOR}
	 * @param asDrawn whether to go by how they are drawn, too
	 * @return null if there is none within {@link #ASIDE}
	 */
	private static @Nullable Vector3d fits(Entity entity, Place start, Vector3d at, double above, boolean asDrawn) {
		Vector3d place = new Vector3d(at);

		for (int i = 0; i < 3; i++) {
			Vector3d inMap = asideInMap(entity, start, place);

			if (inMap == null) {
				return null;
			}

			place.add(inMap);

			if (!asDrawn) {
				return place;
			}

			moving = entity;
			in = start.frame;
			Vector3d drawn;

			try {
				drawn = aside(entity, start, place, above);

				if (drawn != null && drawn != FLOOR && drawn != CLEAR) {
					flat.fromFlat(flat.toFlat(place, new Vector3d()).add(drawn), place);
				}
			} finally {
				moving = null;
			}

			if (drawn == null || drawn == FLOOR) {
				return drawn;
			}

			if (drawn == CLEAR) {
				return place.distance(at) > ASIDE ? null : place;
			}
		}

		return null;
	}

	/** How far something has to go aside to be clear of the walls in its own map, but for those it is in already; null if it doesn't fit between them. */
	private static @Nullable Vector3d asideInMap(Entity entity, Place start, Vector3d at) {
		AABB box = entity.getDimensions(entity.getPose()).makeBoundingBox(inMap(start.frame, at)), was = box.move(start.at.x - at.x, start.at.y - at.y, start.at.z - at.z);
		Push push = new Push(box);
		newInMap(entity, box, was).forEach(push::by);
		Vector3d out = push.out();
		return out == null || out != CLEAR && !newInMap(entity, box.move(out.x, 0, out.z), was).isEmpty() ? null : out;
	}

	/** Whether something is in a block of its own map, by more than a {@link #HAIR}. */
	private static boolean isInOne(Entity entity, Place start) {
		AABB box = entity.getDimensions(entity.getPose()).makeBoundingBox(inMap(start.frame, start.at)).deflate(HAIR);

		for (VoxelShape shape : entity.level().getBlockCollisions(entity, box)) {
			if (shape.toAabbs().stream().anyMatch(box::intersects)) {
				return true;
			}
		}

		return false;
	}

	/** The blocks of its own map that something would be in there, and was not in before. */
	private static List<AABB> newInMap(Entity entity, AABB box, AABB was) {
		AABB in = box.deflate(TOUCH), before = was.deflate(TOUCH);
		List<AABB> parts = new ArrayList<>();

		for (VoxelShape shape : entity.level().getBlockCollisions(entity, in)) {
			for (AABB part : shape.toAabbs()) {
				if (part.intersects(in) && !part.intersects(before)) {
					parts.add(part);
				}
			}
		}

		return parts;
	}

	/** Walls this near, in blocks, are only touched. */
	private static final double TOUCH = 1e-4;

	/** Nothing in the way; and a floor. */
	private static final Vector3d CLEAR = new Vector3d(), FLOOR = new Vector3d();

	/**
	 * How far something has to go aside, as the faces lie flat for that height, to be at a place clear of the walls by an edge.
	 *
	 * @param above blocks that reach no higher than this over the body's middle are a {@link #FLOOR}
	 * @return null if it doesn't fit between them
	 */
	private static @Nullable Vector3d aside(Entity entity, Place start, Vector3d at, double above) {
		Vector3d on = start.frame.face().localToBody().apply(at, new Vector3d());
		flat = new FlatFaces(start.frame.face(), start.picture.shape().findPast(start.frame.face(), on.x, on.y, on.z, new RoundShape.Spot()).width());
		feet = at.y;
		Vector3d lies = flat.toFlat(at, new Vector3d());
		double half = entity.getBbWidth() / 2, x = half * flat.wider(lies.x, at.y), z = half * flat.wider(lies.z, at.y);
		Vec3 foot = inMap(start.frame, lies);
		AABB box = new AABB(foot.x - x, foot.y, foot.z - z, foot.x + x, foot.y + entity.getBbHeight(), foot.z + z), tight = box.deflate(TOUCH);
		Push push = new Push(box);
		double floor = above + start.frame.transform().originY() + 1e-6;

		for (VoxelShape shape : blocks(entity, box)) {
			AABB part = shape.bounds();

			if (!part.intersects(tight)) {
				continue;
			}

			if (part.maxY <= floor) {
				return FLOOR;
			}

			push.by(part);
		}

		Vector3d out = push.out();
		return out == null || out != CLEAR && !isFree(entity, tight.move(out.x, 0, out.z)) ? null : out;
	}

	/** What pushes something aside: each block it is in the shorter way out. */
	private static final class Push {
		private final AABB box;
		private double west, east, north, south;

		Push(AABB box) {
			this.box = box;
		}

		void by(AABB part) {
			double toWest = box.maxX - part.minX, toEast = part.maxX - box.minX, toNorth = box.maxZ - part.minZ, toSouth = part.maxZ - box.minZ;

			if (Math.min(toWest, toEast) <= Math.min(toNorth, toSouth)) {
				west = toWest <= toEast ? Math.max(west, toWest) : west;
				east = toWest <= toEast ? east : Math.max(east, toEast);
			} else {
				north = toNorth <= toSouth ? Math.max(north, toNorth) : north;
				south = toNorth <= toSouth ? south : Math.max(south, toSouth);
			}
		}

		/** How far, all told; null between two of them, or if it is too far. */
		@Nullable Vector3d out() {
			if (west == 0 && east == 0 && north == 0 && south == 0) {
				return CLEAR;
			}

			boolean between = west > 0 && east > 0 || north > 0 && south > 0 || Math.max(Math.max(west, east), Math.max(north, south)) > ASIDE;
			return between ? null : new Vector3d(east - west, 0, south - north);
		}
	}

	/** Blocks something is in by no more than this (in blocks) push it out. */
	private static final double HAIR = 0.1;

	/**
	 * The way out of blocks that something is in by a hair. The faces lie a little otherwise from each place, as the ground along the
	 * edge is higher or lower there: a wall one stood against may have come closer by as much, and what one is in already does not stop one.
	 */
	private static Vec3 outOfWhatItIsIn(Entity entity) {
		AABB box = entity.getBoundingBox();
		double x = 0, z = 0;

		for (VoxelShape shape : blocks(entity, box)) {
			AABB part = shape.bounds();

			if (!part.intersects(box.deflate(1e-7))) {
				continue;
			}

			double west = part.minX - box.maxX, east = part.maxX - box.minX, north = part.minZ - box.maxZ, south = part.maxZ - box.minZ;
			double alongX = -west < east ? west : east, alongZ = -north < south ? north : south;

			if (Math.min(Math.abs(alongX), Math.abs(alongZ)) > HAIR) {
				continue;
			}

			if (Math.abs(alongX) < Math.abs(alongZ)) {
				x = Math.abs(alongX) > Math.abs(x) ? alongX : x;
			} else {
				z = Math.abs(alongZ) > Math.abs(z) ? alongZ : z;
			}
		}

		return x == 0 && z == 0 ? Vec3.ZERO : new Vec3(x, 0, z);
	}

	/** Under the ground's height the map lies stretched by an edge: there one is as much wider, to be as far from a wall as in the map. */
	private static void widen(Entity entity, FlatFaces faces, Vector3d at) {
		double x = faces.wider(at.x, at.y) - 1, z = faces.wider(at.z, at.y) - 1;

		if (x > 0 || z > 0) {
			entity.setBoundingBox(entity.getBoundingBox().inflate(x * entity.getBbWidth() / 2, 0, z * entity.getBbWidth() / 2));
		}
	}

	/** High up there is nothing to run into, and up is on its way to where it points in space: as far as is seen of what one passes. */
	private static Vec3 high(Place start, Vec3 way, double turned) {
		Vector3d asIs = start.frame.face().localToBody().apply(new Vector3d(way.x, way.y, way.z), new Vector3d());
		Vector3d drawn = start.picture.slope(start.inBody, new Matrix3d()).invert().transform(asIs, new Vector3d()).lerp(asIs, turned);
		double most = Math.max(MOST, way.length());

		if (!drawn.isFinite()) {
			return way;
		}

		if (drawn.length() > most) {
			drawn.normalize(most);
		}

		start.frame.face().bodyToLocal().apply(drawn, drawn);
		return new Vec3(drawn.x, drawn.y, drawn.z);
	}

	/** What something that is being moved so may run into within a box, as it lies flat; null for anything else, which has it where it is. */
	private static @Nullable List<VoxelShape> blocks(@Nullable Entity entity, AABB box) {
		if (entity == null || entity != moving) {
			return null;
		}

		List<VoxelShape> out = new ArrayList<>();
		CubeFace own = flat.face();
		Vector3d low = local(in, new Vec3(box.minX, box.minY, box.minZ)), high = local(in, new Vec3(box.maxX, box.maxY, box.maxZ));

		for (CubeFace face : CubeFace.ALL) {
			if (face == own) {
				blocks(entity, flat, low, high, out);
			} else if (face != own.opposite()) {
				Vector3d a = flat.over(face, low, new Vector3d()), b = flat.over(face, high, new Vector3d());
				blocks(entity, flat.from(face), a.min(b, new Vector3d()), a.max(b, new Vector3d()), out);
			}
		}

		if (!Double.isNaN(ledge)) {
			AABB stands = entity.getBoundingBox();
			double top = ledge + in.transform().originY();
			out.add(Shapes.create(stands.minX, top - 0.5, stands.minZ, stands.maxX, top, stands.maxZ));
		}

		return out;
	}

	/**
	 * Those of one of the faces, by the box as that has it.
	 *
	 * <p>What the next face has at the ground's height or over it is where it is drawn, by how high the ground is at the edges there. By how high it is
	 * where they are, those blocks would shift a little with every step: one crept to a drop, stood there and fell (found on 2026-12-28).
	 *
	 * <p>Under the height the ground has at an edge columns lean as they are drawn, but one falls straight down in the map, and stands so. There all of
	 * them are taken as they lie at the height of the feet, whatever their own: so a shaft is as wide to who is in it as it was dug, all the way.
	 */
	private static void blocks(Entity entity, FlatFaces faces, Vector3d low, Vector3d high, List<VoxelShape> out) {
		if (faces.inside(new Vector3d(Mth.clamp(0, low.x, high.x), 0, Mth.clamp(0, low.z, high.z))) <= -faces.standsOut(high.y)) {
			return;
		}

		Level level = entity.level();
		FaceTransform map = in.body().faceTransform(faces.face());
		boolean own = faces.face() == flat.face();
		CollisionContext context = own ? CollisionContext.of(entity) : CollisionContext.empty();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		LevelChunk chunk = null;

		for (int y = Mth.floor(low.y); y <= Mth.floor(high.y); y++) {
			double at = feet < faces.width() ? feet : Mth.clamp(feet, y, y + 1);
			// (A block kept in two faces' maps stands out over an edge from its own only.)
			boolean over = y + 1 > faces.width();
			int more = !own && at >= faces.width() ? 1 : 0, maxX = cell(faces, high.x, at, y) + more, maxZ = cell(faces, high.z, at, y) + more;

			for (int x = cell(faces, low.x, at, y) - more; x <= maxX; x++) {
				for (int z = cell(faces, low.z, at, y) - more; z <= maxZ; z++) {
					pos.set(x + map.originX(), y + map.originY(), z + map.originZ());

					if (level.isOutsideBuildHeight(pos) || !(over ? map.ownsPlotCell(pos.getX(), pos.getY(), pos.getZ()) : map.holdsPlotCell(pos.getX(), pos.getY(), pos.getZ()))) {
						continue;
					}

					if (chunk == null || chunk.getPos().x() != pos.getX() >> 4 || chunk.getPos().z() != pos.getZ() >> 4) {
						chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);

						if (chunk == null) {
							continue;
						}
					}

					BlockState state = chunk.getBlockState(pos);

					if (!state.isAir()) {
						for (AABB part : state.getCollisionShape(level, pos, context).toAabbs()) {
							block(faces, part.move(x, y, z), y + 1, own, out);
						}
					}
				}
			}
		}
	}

	/** Which of a face's cells, in this layer of them, what lies flat here at that height is in: down in the ground the last there is, at the most. */
	private static int cell(FlatFaces faces, double along, double at, int y) {
		double there = faces.fromFlat(along, at);
		return Mth.floor(feet < faces.width() ? Mth.clamp(there, -y - 0.5, y + 0.5) : there);
	}

	/** A part of a block, given in its face's map, as it lies flat: over the ground's height at the edge by the height of the feet, or as near to it as it comes. */
	private static void block(FlatFaces faces, AABB part, int top, boolean own, List<VoxelShape> out) {
		double at = feet < faces.width() ? feet : Mth.clamp(feet, part.minY, part.maxY);

		if (!own && at >= faces.width()) {
			RoundShape shape = RoundView.now().picture().shape();
			Vector3d a = FlatFaces.drawnThere(shape, faces.face(), new Vector3d(part.minX, at, part.minZ), flat.face(), new Vector3d());
			Vector3d b = FlatFaces.drawnThere(shape, faces.face(), new Vector3d(part.maxX, at, part.maxZ), flat.face(), new Vector3d());
			flat.toFlat(a, a).y = part.minY;
			flat.toFlat(b, b).y = part.maxY;
			add(a, b, out);
			return;
		}

		Vector3d a = new Vector3d(side(faces, part.minX, at, top), part.minY, side(faces, part.minZ, at, top));
		Vector3d b = new Vector3d(side(faces, part.maxX, at, top), part.maxY, side(faces, part.maxZ, at, top));

		if (b.x - a.x < 1e-6 || b.z - a.z < 1e-6) {
			return; // (All of it past an edge: there it is the next face's.)
		}

		if (!own) {
			faces.over(flat.face(), a, a);
			faces.over(flat.face(), b, b);
		}

		add(a, b, out);
	}

	private static void add(Vector3d a, Vector3d b, List<VoxelShape> out) {
		Vec3 low = inMap(in, a.min(b, new Vector3d())), high = inMap(in, a.max(b, new Vector3d()));
		out.add(Shapes.create(low.x, low.y, low.z, high.x, high.y, high.z));
	}

	/** Where a block's side lies flat: that of the last one in its layer, which reaches up to there, at the edge, also from farther up. */
	private static double side(FlatFaces faces, double along, double at, int top) {
		return feet < faces.width() && Math.abs(along) >= top ? Math.copySign(faces.width(), along) : faces.sideToFlat(along, at);
	}

	/** Whether something is being moved so right now. */
	public static boolean isMoving(Entity entity) {
		return entity == moving;
	}

	/** Whether there is nothing in a box, for what is being moved so. */
	public static boolean isFree(Entity entity, AABB box) {
		List<VoxelShape> there = blocks(entity, box);
		return there == null || there.stream().noneMatch(shape -> shape.bounds().intersects(box));
	}

	/**
	 * Gone over an edge.
	 *
	 * @param at where that is in the other face's map, and {@code from} where in it the tick began: past the edge from there
	 * @param turn turns what is in the axes of the one map, a view or a speed, to the same in the other's
	 * @param level whether that is only a turn about the vertical
	 * @param walked whether it was a step there; if not (the planet has only just come to be drawn as a ball, say) they may not fit there
	 */
	public record Over(Frame to, Vec3 at, Vec3 from, Matrix3d turn, boolean level, boolean walked) {
	}

	/** Whether something on a planet drawn as a ball is past an edge, and what it is on the face there. */
	public static @Nullable Over over(Entity entity, Frame frame) {
		Place here = Place.of(frame, entity.position());
		CubeFace next = here.faces.past(here.faces.toFlat(here.at, new Vector3d()), PAST);

		if (next == null) {
			return null;
		}

		Frame to = frame.body().frame(next);
		double turned = here.turned(), amount = here.picture.amount(), real = Math.max(here.spot.high(), 1 - amount);
		boolean level = turned == 0 && real == 0, walked = entity.position().equals(movedTo) || !level;
		Vec3 at = over(here, to, here.at, walked ? real : 1), from = walked ? over(here, to, local(frame, new Vec3(entity.xo, entity.yo, entity.zo)), real) : at;
		Matrix3d turn = new Matrix3d();

		if (level) {
			for (int axis = 0; axis < 3; axis++) {
				turn.setColumn(axis, frame.face().foldTo(next, new Vector3d().setComponent(axis, 1), new Vector3d()));
			}
		} else {
			Vector3d there = next.localToBody().apply(local(to, at), new Vector3d());
			Matrix3d was = laid(here.picture, here.inBody, frame.face(), turned), is = laid(here.picture, there, next, GravityField.blend(frame.body(), there.x, there.y, there.z));
			axes(next).transpose(turn).mul(is).mul(was.transpose()).mul(axes(frame.face()));
		}

		return new Over(to, at, from, turn, level, walked);
	}

	/** A place of one face's map in the next one's: as it lies flat, or as much as it is {@code real}, where it is. */
	private static Vec3 over(Place here, Frame to, Vector3d place, double real) {
		Vector3d flatThere = here.faces.over(to.face(), here.faces.toFlat(place, new Vector3d()), new Vector3d());
		Vector3d there = here.faces.from(to.face()).fromFlat(flatThere, new Vector3d());

		if (real > 0) {
			there.lerp(to.face().bodyToLocal().apply(here.frame.face().localToBody().apply(place, new Vector3d()), new Vector3d()), real);
		}

		return inMap(to, there);
	}

	/** How all that is drawn is turned, in the body's axes, for who is at a place in a face's map. */
	private static Matrix3d laid(RoundPicture as, Vector3d place, CubeFace face, double turned) {
		RoundPicture picture = new RoundPicture(as.shape(), place, face, turned, 1);
		return new Matrix3d().rotation(new Quaterniond().slerp(new Quaterniond().setFromNormalized(picture.turn()), as.amount()));
	}

	/** Turns a face's map's axes to the body's. */
	private static Matrix3d axes(CubeFace face) {
		Matrix3d out = new Matrix3d();

		for (int axis = 0; axis < 3; axis++) {
			out.setColumn(axis, face.localToBody().apply(new Vector3d().setComponent(axis, 1), new Vector3d()));
		}

		return out;
	}

	/**
	 * Where something is seen between two ticks: by an edge on its way as the faces lie flat there, not straight across the map, where it
	 * is anything but as far in half the time as in all of it.
	 */
	public static Vec3 between(Entity entity, float partialTicks) {
		Vec3 plain = entity.getPosition(partialTicks);
		Vec3 to = entity.position(), from = new Vec3(entity.xo, entity.yo, entity.zo);
		double far = from.distanceTo(to);

		if (far < 1e-4 || far > 2 * MOST || partialTicks >= 1) {
			return plain;
		}

		Frame frame = on(entity);
		Place there = frame == null ? null : Place.of(frame, to);

		if (there == null || there.spot.high() > 0 || !there.byEdge(far + 1, from.y - to.y)) {
			return plain;
		}

		Vector3d began = there.faces.toFlat(local(frame, from), new Vector3d()), ends = there.faces.toFlat(there.at, new Vector3d());
		return inMap(frame, there.faces.fromFlat(began.lerp(ends, partialTicks), new Vector3d()));
	}

	/** Turns a direction in a map's axes. */
	public static Vec3 turn(Matrix3d turn, Vec3 way) {
		Vector3d out = turn.transform(new Vector3d(way.x, way.y, way.z));
		return new Vec3(out.x, out.y, out.z);
	}

	/** The same turn for a view. */
	public static Quaternionf forView(Matrix3d turn) {
		return new Quaternionf().setFromNormalized(turn);
	}
}
