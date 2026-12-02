package dev.outercraft.environment;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

/**
 * The rush of air out of a sealed room broken open (asked for on 2026-12-01): while it still has air
 * leaking out (see {@link SealedRooms}), everything loose in it (players, mobs, dropped items) is pulled
 * toward the break, gently across the room and harder and harder close to it, and once at it thrown out
 * through it, hard; outside, the air pouring out blows away from the break whatever is in front of it. All
 * of it the stronger the more air is left. A player pulled into a hole only a block across is squeezed
 * through it crawling, as if swimming, for a moment.
 *
 * <p>Players move themselves, so their pull is sent to their client ({@link Payload}) and added there
 * (or, thrown out, their speed set); everything else is pushed on the server.
 */
public final class RoomPull {
	/**
	 * The pull toward the break with the room's air all there, blocks per tick²: {@link #PULL_FAR} anywhere
	 * in the room, and {@link #PULL_NEAR} more at the break, falling off with the square of the distance.
	 */
	static final double PULL_FAR = 0.03, PULL_NEAR = 0.5;
	/** Nothing is pulled toward the break faster than this, blocks per tick. */
	static final double TOP_SPEED = 1.2;
	/** Within this of the break, things are thrown out through it at {@link #EJECT_SPEED} (blocks per tick) with all the air there. */
	static final double EJECT_NEAR = 1.2, EJECT_SPEED = 1.6;
	/** Outside, the blast from the break reaches this far out, pushing at most {@link #BLAST} blocks per tick² at the break. */
	static final double BLAST_REACH = 8, BLAST = 0.2;
	/** How near the break a player is squeezed through a hole a block across, and for how long, in ticks. */
	static final double SQUEEZE_NEAR = 2.5;
	static final int SQUEEZE_TICKS = 20;
	/**
	 * Within {@link #LINE_UP_NEAR} of the break, things are also steered onto the line straight out through it,
	 * by {@link #LINE_UP} of how far off it they are each tick; thrown out, put on it at once. At most
	 * {@link #MOST_ASIDE} blocks a tick either way; within {@link #ON_LINE} of it they are on it.
	 */
	static final double LINE_UP_NEAR = 3.5, LINE_UP = 0.35, MOST_ASIDE = 0.8, ON_LINE = 0.15;

	/** Who is being squeezed through a small hole, until what game time; the client's and the server's own record. */
	private static final Map<UUID, Long> SQUEEZED_CLIENT = new ConcurrentHashMap<>(), SQUEEZED_SERVER = new ConcurrentHashMap<>();

	private RoomPull() {
	}

	/**
	 * The way out through a break: from the room's cell beside it toward it, or null if no cell of the
	 * room is beside it (it is then straight toward the break).
	 */
	static @Nullable Direction out(SealedRooms.Room room, BlockPos breach) {
		for (Direction side : Direction.values()) {
			if (room.shape.open().contains(breach.relative(side).asLong())) {
				return side.getOpposite();
			}
		}

		return null;
	}

	/** Whether a break is a hole a block across: nothing open round it across the way out. */
	static boolean small(ServerLevel level, BlockPos breach, @Nullable Direction out) {
		if (out == null) {
			return false;
		}

		for (Direction side : Direction.values()) {
			if (side.getAxis() != out.getAxis() && level.getBlockState(breach.relative(side)).getCollisionShape(level, breach.relative(side)).isEmpty()) {
				return false;
			}
		}

		return true;
	}

	/** How hard the air pulls toward the break at this distance from it, with the room's air all there, blocks per tick². */
	static double pullAt(double far) {
		return PULL_FAR + PULL_NEAR / (1 + far * far);
	}

	/** A vector no longer than {@code most}. */
	private static Vec3 capped(Vec3 v, double most) {
		double length = v.length();
		return length > most ? v.scale(most / length) : v;
	}

	/** One tick of pull for a room leaking with air still in it. */
	static void tick(ServerLevel level, SealedRooms.Room room) {
		BlockPos breach = room.breach;

		if (breach == null || room.made <= 0) {
			return;
		}

		Direction out = out(room, breach);
		Vec3 outward = out == null ? null : Vec3.atLowerCornerOf(out.getUnitVec3i());
		boolean small = small(level, breach, out);
		Vec3 hole = Vec3.atCenterOf(breach);
		double pressure = Math.min(1, room.made / Math.max(0.05, room.target) * 1.5);
		AABB box = room.bounds().inflate(BLAST_REACH + 1);

		for (Entity entity : level.getEntities((Entity) null, box, e -> !e.isSpectator() && !e.isPassenger() && !e.noPhysics)) {
			if (entity instanceof Player player && player.getAbilities().flying) {
				continue;
			}

			Vec3 middle = entity.getBoundingBox().getCenter();
			BlockPos cell = BlockPos.containing(middle);
			Vec3 fromHole = middle.subtract(hole);
			double far = fromHole.length();
			boolean inside = room.shape.open().contains(cell.asLong()), atHole = cell.equals(breach) || far < EJECT_NEAR;
			Vec3 v = entity.getDeltaMovement(), push;
			// How far off the line straight out through the break the entity's middle is: what would catch it on
			// the blocks round the break (found on 2026-12-02), so it is steered onto the line as it nears it.
			Vec3 aside = outward == null ? Vec3.ZERO : fromHole.subtract(outward.scale(fromHole.dot(outward)));
			boolean set = false;

			if (atHole && outward != null) {
				// At the break: thrown out through it, and onto its line at once so as to go through, not against its side.
				double speed = EJECT_SPEED * Math.max(0.5, pressure);

				if (v.dot(outward) >= 0.9 * speed && aside.length() < ON_LINE) {
					continue;
				}

				push = outward.scale(speed).subtract(capped(aside, MOST_ASIDE));
				set = true;
			} else if (inside) {
				// In the room: toward the break, harder the nearer; near it, onto its line too.
				Vec3 way = hole.subtract(middle).normalize();

				if (v.dot(way) > TOP_SPEED && aside.length() < ON_LINE) {
					continue;
				}

				push = way.scale(pullAt(far) * pressure);

				if (far < LINE_UP_NEAR) {
					push = push.subtract(capped(aside, MOST_ASIDE).scale(LINE_UP));
				}
			} else if (outward != null) {
				// Outside, in front of the break: blown away from it.
				double along = fromHole.dot(outward), off = aside.length();

				if (along <= 0 || along > BLAST_REACH || off > 1.5 + along * 0.5) {
					continue;
				}

				push = outward.scale(BLAST * pressure / (1 + along * 0.5));
			} else {
				continue;
			}

			boolean squeeze = small && entity instanceof Player && far < SQUEEZE_NEAR;

			if (entity instanceof ServerPlayer player) {
				if (squeeze) {
					squeeze(player, level.getGameTime());
				}

				ServerPlayNetworking.send(player, new Payload(push.x, push.y, push.z, squeeze, set));
			} else if (set) {
				entity.setDeltaMovement(push);
				entity.needsSync = true;
			} else {
				entity.push(push);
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

	/** A pull to add to the client's own player this tick (or, thrown out, the speed to set), and whether they are squeezed through a small hole. */
	public record Payload(double x, double y, double z, boolean squeeze, boolean set) implements CustomPacketPayload {
		public static final Type<Payload> TYPE = new Type<>(OuterCraft.id("room_pull"));

		public static final StreamCodec<FriendlyByteBuf, Payload> CODEC = StreamCodec.of((buf, p) -> {
			buf.writeDouble(p.x);
			buf.writeDouble(p.y);
			buf.writeDouble(p.z);
			buf.writeBoolean(p.squeeze);
			buf.writeBoolean(p.set);
		}, buf -> new Payload(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readBoolean(), buf.readBoolean()));

		@Override
		public Type<Payload> type() {
			return TYPE;
		}
	}
}
