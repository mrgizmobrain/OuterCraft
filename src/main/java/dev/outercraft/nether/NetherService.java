package dev.outercraft.nether;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongToDoubleFunction;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.mixin.ChunkMapInvoker;
import dev.outercraft.nether.NetherLayers.Layer;
import dev.outercraft.universe.Universe;

/**
 * The server's side of the Nether's layers ({@link NetherLayers}): which of the other layers' chunks each
 * player is sent, players' moves between layers checked, and everything else moved between them.
 */
public final class NetherService {
	/** How far a client's claimed place may be from where the server works it out (its idea of the player lags a few ticks). */
	private static final double TOLERANCE = 6.0, LAG_TICKS = 3;
	/** How often (ticks) each player's chunks are worked out again, as the layers slide under them. */
	private static final int RETRACK_EVERY = 20;

	private NetherService() {
	}

	/** Game time now on a level, as the layers' slide counts it. */
	public static double ticks(Level level) {
		return level.getGameTime();
	}

	/**
	 * The other two layers' chunks a player there is sent, as far round where they are in each as the
	 * player's own view reaches, but no farther than {@link NetherLayers#OTHER_LAYERS_VIEW}; and one more round those, as
	 * the game sends its own (what it draws has its neighbors).
	 */
	public static LongSet otherLayersChunks(ServerPlayer player, int playersView) {
		int viewDistance = Math.min(playersView, NetherLayers.OTHER_LAYERS_VIEW);
		LongSet chunks = new LongOpenHashSet();
		Layer own = NetherLayers.layerAt(player.getZ());
		double ticks = ticks(player.level());
		Vector3d there = new Vector3d();

		for (Layer layer : Layer.values()) {
			if (layer == own) {
				continue;
			}

			NetherLayers.between(own, layer, player.getX(), player.getY(), player.getZ(), ticks, there);
			int cx = (int) Math.floor(there.x) >> 4, cz = (int) Math.floor(there.z) >> 4;

			for (int dx = -viewDistance - 1; dx <= viewDistance + 1; dx++) {
				for (int dz = -viewDistance - 1; dz <= viewDistance + 1; dz++) {
					if (ChunkTrackingView.isWithinDistance(0, 0, viewDistance, dx, dz, true)) {
						chunks.add(ChunkPos.pack(cx + dx, cz + dz));
					}
				}
			}
		}

		return chunks;
	}

	/** How far, in blocks across, a chunk of another layer (packed) is from where the player is in it. */
	public static LongToDoubleFunction otherLayersDistance(ServerPlayer player) {
		Layer own = NetherLayers.layerAt(player.getZ());
		double ticks = ticks(player.level());
		List<Vector3d> there = new ArrayList<>();

		for (Layer layer : Layer.values()) {
			if (layer != own) {
				there.add(NetherLayers.between(own, layer, player.getX(), player.getY(), player.getZ(), ticks, new Vector3d()));
			}
		}

		// (The layers are far apart: the nearer of the two is the one it is of.)
		return chunk -> there.stream().mapToDouble(at -> Math.hypot(ChunkPos.getX(chunk) * 16 + 8 - at.x, ChunkPos.getZ(chunk) * 16 + 8 - at.z)).min().orElse(0);
	}

	/** A player's client says it has moved into another layer: accepted if about right, otherwise put back. */
	public static void onPlayerCross(ServerPlayer player, NetherCrossPayload payload) {
		ServerLevel level = player.level();

		if (!NetherLayers.is(level) || payload.to() < 0 || payload.to() >= Layer.values().length || player.isPassenger()) {
			return;
		}

		Layer from = NetherLayers.layerAt(player.getZ()), to = Layer.values()[payload.to()];

		if (from != to) {
			Vector3d expected = NetherLayers.between(from, to, player.getX(), player.getY(), player.getZ(), ticks(level), new Vector3d());
			double dx = expected.x - payload.x(), dy = expected.y - payload.y(), dz = expected.z - payload.z();
			double speed = Math.max(new Vec3(payload.vx(), payload.vy(), payload.vz()).length(), player.getKnownMovement().length());
			double tolerance = TOLERANCE + LAG_TICKS * speed;

			if (dx * dx + dy * dy + dz * dz <= tolerance * tolerance && NetherLayers.layerAt(payload.z()) == to) {
				player.absSnapTo(payload.x(), payload.y(), payload.z(), payload.yaw(), payload.pitch());
				player.setYHeadRot(payload.yaw());
				player.setDeltaMovement(payload.vx(), payload.vy(), payload.vz());
				player.resetFallDistance();
				player.connection.resetPosition();
				return;
			}
		}

		OuterCraft.LOGGER.warn("Rejected Nether layer crossing from {}: claimed {} {} {}", player.getPlainTextName(), payload.x(), payload.y(), payload.z());
		player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
	}

	/** Once a tick: players' chunks worked out again now and then, and everything but players moved between layers. */
	public static void tick(ServerLevel level) {
		if (!NetherLayers.is(level)) {
			return;
		}

		if (level.getGameTime() % RETRACK_EVERY == 0) {
			for (ServerPlayer player : level.players()) {
				((ChunkMapInvoker) level.getChunkSource().chunkMap).outercraft$updateChunkTracking(player);
			}
		}

		double ticks = ticks(level);
		List<Runnable> moves = null;
		Universe galaxy = Galaxies.universeOf(level);
		NetherGateways gateways = galaxy == null ? null : NetherGateways.of(galaxy);
		Vector3d place = new Vector3d();

		// A copy, so that nothing joining or leaving the level as it is gone through can upset it.
		List<Entity> all = new ArrayList<>();
		level.getAllEntities().forEach(all::add);

		Vector3dc hole = gateways == null ? null : gateways.blackHole();
		List<Entity> swallowed = null;
		// Where it is in each layer's map, as the floor and roof have slid under it now.
		Vector3d[] holeIn = new Vector3d[Layer.values().length];

		if (hole != null) {
			for (Layer layer : Layer.values()) {
				holeIn[layer.ordinal()] = NetherLayers.toMap(layer, hole.x(), hole.y(), hole.z(), ticks, new Vector3d());
			}

			BlackHole.tick(level, hole, ticks);
		}

		for (Entity entity : all) {
			if (entity == null || entity.isRemoved()) {
				continue;
			}

			// One that has gone on to another level (Phase 7f: several Nethers) is not this one's.
			if (entity.level() != level) {
				OuterCraft.LOGGER.warn("{} is listed in {} but is in {}", entity, level.dimension().identifier(), entity.level().dimension().identifier());
				continue;
			}

			// The black hole: everything pulled toward it (players in the band pull themselves, see BandMovement; on the
			// ground of the floor and roof the game's gravity mostly holds them, but what it tears up flies to it), and
			// past its horizon gone.
			Layer in = NetherLayers.layerAt(entity.getZ());
			Vector3d holeHere = hole == null ? null : holeIn[in.ordinal()];

			if (holeHere != null && !entity.isPassenger() && Math.abs(entity.getX() - holeHere.x) < BlackHole.REACH && Math.abs(entity.getZ() - holeHere.z) < BlackHole.REACH) {
				if (in == Layer.BAND && BlackHole.swallows(entity, hole)) {
					if (swallowed == null) {
						swallowed = new ArrayList<>();
					}

					swallowed.add(entity);
					continue;
				}

				// Players and the blocks it tears up are pulled as they move themselves, on both sides (see BlackHole.pullHere).
				if (!(entity instanceof Player) && !(entity instanceof FallingBlockEntity)) {
					BlackHole.pull(entity, holeHere);
				}

				// Its jets burn whatever is in them, in the band or down in the trenches they cut.
				if (BlackHole.inJet(entity, hole, in, ticks)) {
					BlackHole.scorch(level, entity);
				}
			}

			// Into a gateway, in the band: out onto its star.
			if (gateways != null && !entity.isPassenger() && NetherLayers.layerAt(entity.getZ()) == Layer.BAND) {
				double cx = entity.getX(), cy = entity.getY() + entity.getBbHeight() / 2, cz = entity.getZ();
				int[] into = {-1};
				gateways.near(cx, cz, NetherGateways.BIGGEST + 2, system -> {
					if (gateways.place(system, place).distance(cx, cy, cz) < gateways.radius(system) + 0.5) {
						into[0] = system;
					}
				});

				if (into[0] >= 0) {
					if (moves == null) {
						moves = new ArrayList<>();
					}

					int system = into[0];
					moves.add(() -> StarCrossings.toStar(entity, system));
					continue;
				}
			}

			// Players move themselves (see onPlayerCross); riders follow whatever they ride.
			if (entity instanceof Player || entity.isPassenger() || entity.isVehicle()) {
				continue;
			}

			Layer to = NetherLayers.leftFor(entity.getX(), entity.getY(), entity.getZ());

			if (to == null) {
				continue;
			}

			Layer from = NetherLayers.layerAt(entity.getZ());
			Vector3d at = NetherLayers.between(from, to, entity.getX(), entity.getY(), entity.getZ(), ticks, new Vector3d());
			Vec3 v = entity.getDeltaMovement();
			Vector3d velocity = NetherLayers.velocityBetween(from, to, v.x, v.y, v.z, new Vector3d());
			float yaw = NetherLayers.yawBetween(from, to, entity.getYRot()), pitch = NetherLayers.pitchBetween(from, to, entity.getXRot());

			if (moves == null) {
				moves = new ArrayList<>();
			}

			// Applied after the loop: moving an entity while going through the level's entities is not safe.
			moves.add(() -> {
				entity.snapTo(at.x, at.y, at.z, yaw, pitch);
				entity.setYHeadRot(yaw);
				entity.setDeltaMovement(velocity.x, velocity.y, velocity.z);
				entity.resetFallDistance();
			});
		}

		if (moves != null) {
			moves.forEach(Runnable::run);
		}

		if (swallowed != null) {
			swallowed.forEach(entity -> BlackHole.swallow(level, entity));
		}
	}
}
