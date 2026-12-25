package dev.outercraft.environment;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;

/**
 * The rush of air out of a sealed room broken open (asked for on 2026-12-01): while it still has air
 * leaking out (see {@link SealedRooms}), everything loose in it (players, mobs, dropped items) is carried
 * along by the air ({@link AirFlow}): gently across the room, faster and harder the nearer the break,
 * violently through it, and outside blown on away from it, all smoothly (asked for on 2026-12-02), and the
 * stronger the more air is left. A player carried into a hole less than two blocks tall crawls through it
 * for a moment.
 *
 * <p>Players move themselves, so the air's velocity and hold are sent to their client ({@link Payload}) and
 * applied there; everything else is carried on the server.
 */
public final class RoomPull {
	/** Outside, the air reaches at most this far from the break (see {@link AirFlow#JET_ENDS}). */
	static final double BLAST_REACH = AirFlow.JET_ENDS;
	/** How near a hole less than two blocks tall a player crawls (from the nearest point of their body), and for how long after, in ticks. */
	static final double SQUEEZE_NEAR = 3;
	static final int SQUEEZE_TICKS = 20;

	/** Who is being squeezed through a small hole, until what game time; the client's and the server's own record. */
	private static final Map<UUID, Long> SQUEEZED_CLIENT = WorldMemory.ofClient(new ConcurrentHashMap<>()), SQUEEZED_SERVER = WorldMemory.ofPlayers(new ConcurrentHashMap<>());

	private RoomPull() {
	}

	/**
	 * The way out through a break: from the room's cell beside it toward it, or null if no cell of the
	 * room is beside it.
	 */
	static @Nullable Direction out(SealedRooms.Room room, BlockPos breach) {
		for (Direction side : Direction.values()) {
			if (room.shape.open().contains(breach.relative(side).asLong())) {
				return side.getOpposite();
			}
		}

		return null;
	}

	/**
	 * Whether a player goes through a break crawling: one in a wall less than two blocks tall, nothing open
	 * above it or below it. (Through a floor or a roof, a block across is wide enough standing.)
	 */
	static boolean crawlThrough(ServerLevel level, BlockPos breach, @Nullable Direction out) {
		if (out == null || out.getAxis().isVertical()) {
			return false;
		}

		return !open(level, breach.above()) && !open(level, breach.below());
	}

	private static boolean open(ServerLevel level, BlockPos pos) {
		return level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
	}

	/** How far a box is from a point: 0 inside it. */
	private static double distance(AABB box, Vec3 point) {
		double dx = Math.max(0, Math.max(box.minX - point.x, point.x - box.maxX));
		double dy = Math.max(0, Math.max(box.minY - point.y, point.y - box.maxY));
		double dz = Math.max(0, Math.max(box.minZ - point.z, point.z - box.maxZ));
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	/** One tick of the air rushing out of a room leaking with air still in it. */
	static void tick(ServerLevel level, SealedRooms.Room room) {
		BlockPos breach = room.breach;

		if (breach == null || room.made <= 0) {
			return;
		}

		Direction out = out(room, breach);
		Vec3 hole = Vec3.atCenterOf(breach);
		Vector3d outward;

		if (out != null) {
			outward = new Vector3d(out.getStepX(), out.getStepY(), out.getStepZ());
		} else {
			// No cell of the room beside the break: out from the room's middle through it.
			Vec3 middle = room.bounds().getCenter();
			outward = new Vector3d(hole.x - middle.x, hole.y - middle.y, hole.z - middle.z);
			outward = outward.lengthSquared() < 1e-9 ? new Vector3d(0, 1, 0) : outward.normalize();
		}

		boolean crawl = crawlThrough(level, breach, out);
		double pressure = Math.min(1, room.made / Math.max(0.05, room.target) * 1.5);
		AABB box = room.bounds().inflate(BLAST_REACH + 1);
		Vector3d d = new Vector3d(), flow = new Vector3d();

		for (Entity entity : level.getEntities((Entity) null, box, e -> !e.isSpectator() && !e.isPassenger() && !e.noPhysics)) {
			if (entity instanceof Player player && player.getAbilities().flying) {
				continue;
			}

			Vec3 middle = entity.getBoundingBox().getCenter();
			BlockPos cell = BlockPos.containing(middle);
			d.set(middle.x - hole.x, middle.y - hole.y, middle.z - hole.z);

			// Behind the break and not in the room (on the far side of a wall): no air moves there.
			if (d.dot(outward) < 0 && !cell.equals(breach) && !room.shape.open().contains(cell.asLong())) {
				continue;
			}

			double hold = AirFlow.at(d, outward, pressure, flow);

			if (hold <= 0) {
				continue;
			}

			boolean squeeze = crawl && entity instanceof Player && distance(entity.getBoundingBox(), hole) < SQUEEZE_NEAR;

			if (entity instanceof ServerPlayer player) {
				if (squeeze) {
					squeeze(player, level.getGameTime());
				}

				ServerPlayNetworking.send(player, new Payload(flow.x, flow.y, flow.z, hold, squeeze));
			} else {
				Vec3 v = entity.getDeltaMovement();
				Vector3d carried = AirFlow.carry(new Vector3d(v.x, v.y, v.z), flow, hold);
				entity.setDeltaMovement(carried.x, carried.y, carried.z);
				entity.needsSync = true;
			}
		}
	}

	/** Marks a player as squeezed through a small hole for a moment, on whichever side this runs. */
	public static void squeeze(Player player, long now) {
		(player.level().isClientSide() ? SQUEEZED_CLIENT : SQUEEZED_SERVER).put(player.getUUID(), now + SQUEEZE_TICKS);
	}

	/** Whether a player is being squeezed through a small hole: they crawl, so they fit. */
	public static boolean squeezed(Player player) {
		Map<UUID, Long> squeezed = player.level().isClientSide() ? SQUEEZED_CLIENT : SQUEEZED_SERVER;
		Long until = squeezed.get(player.getUUID());

		if (until == null) {
			return false;
		}

		if (player.level().getGameTime() > until) {
			squeezed.remove(player.getUUID());
			return false;
		}

		return true;
	}

	/** For the client's own player this tick: the air's velocity and how strongly it holds them ({@link AirFlow#carry}), and whether they crawl through a small hole. */
	public record Payload(double x, double y, double z, double hold, boolean squeeze) implements CustomPacketPayload {
		public static final Type<Payload> TYPE = new Type<>(OuterCraft.id("room_pull"));

		public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((buf, p) -> {
			buf.writeDouble(p.x);
			buf.writeDouble(p.y);
			buf.writeDouble(p.z);
			buf.writeDouble(p.hold);
			buf.writeBoolean(p.squeeze);
		}, buf -> new Payload(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readBoolean()));

		@Override
		public Type<Payload> type() {
			return TYPE;
		}
	}
}
