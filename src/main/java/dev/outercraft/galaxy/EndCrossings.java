package dev.outercraft.galaxy;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.joml.Vector3d;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;

/**
 * Flying between galaxies in the End (Phase 7f). Home's End is the space between them ({@link GalaxyPlaces}): flown into
 * a galaxy's glow, once the ways are open ({@link GalaxyGate}), one comes out in that galaxy's own End, {@link #ARRIVE}
 * blocks out from its island, on the side one came in by, going the way one was going (so on toward its island), view
 * and speed kept. Flown out of a galaxy's End past {@link GalaxyPlaces#LEAVE}, one comes back out of its glow, on that
 * side, going on away from it. Each galaxy's End is its own dimension, made the first time it is reached.
 */
public final class EndCrossings {
	/** How far from a galaxy's End's middle one comes out, flying in from its glow. */
	public static final double ARRIVE = 400;
	/** How far out of a glow's zone one comes out, flying out of a galaxy's End. */
	static final double OUT = 60;
	/** How often (ticks) those in home's End are told of the galaxies round them. */
	private static final int TELL_EVERY = 40;
	/** Galaxies being opened after this tick. */
	private static final java.util.Set<Integer> OPENING = java.util.concurrent.ConcurrentHashMap.newKeySet();

	private EndCrossings() {
	}

	/** Each tick of an End: whoever is flying into a glow, or out of a galaxy's End, crosses. */
	public static void tick(ServerLevel level) {
		Galaxies.Place place = Galaxies.place(level.dimension());

		if (place == null || place.part() != Galaxies.Part.END || !dev.outercraft.universe.UniverseDimension.is(level.getServer().overworld())) {
			return;
		}

		List<Runnable> crossings = new ArrayList<>(0);

		if (place.galaxy() == 0) {
			long seed = Galaxies.shapeSeed(level.getServer().overworld().getSeed());
			boolean open = GalaxyGate.open(level.getServer());

			// What the glows are, to those here, every few seconds (and as they come).
			if (level.getGameTime() % TELL_EVERY == 0) {
				GalaxyGatePayload told = new GalaxyGatePayload(seed, open);
				level.players().forEach(player -> net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, told));
			}

			if (!open) {
				return;
			}

			for (ServerPlayer player : level.players()) {
				int galaxy = GalaxyPlaces.within(seed, player.getX(), player.getY(), player.getZ());

				if (galaxy > 0 && !player.isSpectator()) {
					crossings.add(() -> into(player, seed, galaxy));
				}
			}
		} else {
			for (ServerPlayer player : level.players()) {
				if (Math.hypot(player.getX(), player.getZ()) > GalaxyPlaces.LEAVE && !player.isSpectator()) {
					crossings.add(() -> out(player, place.galaxy()));
				}
			}
		}

		crossings.forEach(Runnable::run);
	}

	/** Into galaxy {@code galaxy}'s End from its glow in home's. */
	private static void into(ServerPlayer player, long seed, int galaxy) {
		net.minecraft.server.MinecraftServer server = player.level().getServer();

		// Made (or opened) after this tick, not in the middle of the server's going through its levels; crossed next tick.
		if (!GalaxyWorlds.isOpen(galaxy)) {
			if (OPENING.add(galaxy)) {
				// (Queued: execute would run it now, on this thread.)
				server.schedule(server.wrapRunnable(() -> {
					GalaxyWorlds.level(server, galaxy, Galaxies.Part.END);
					OPENING.remove(galaxy);
				}));
			}

			return;
		}

		ServerLevel end = GalaxyWorlds.level(server, galaxy, Galaxies.Part.END);

		if (end == null) {
			return;
		}

		Vector3d glow = GalaxyPlaces.place(seed, galaxy, new Vector3d());
		double dx = player.getX() - glow.x, dz = player.getZ() - glow.z, across = Math.hypot(dx, dz);

		if (across < 1e-6) {
			dx = 1;
			across = 1;
		}

		double y = Math.clamp(GalaxyPlaces.HEIGHT + (player.getY() - glow.y), 40, 200);
		Vec3 at = new Vec3(dx / across * ARRIVE, y, dz / across * ARRIVE);
		cross(player, end, at);
		OuterCraft.LOGGER.debug("{} flew into galaxy {}'s glow, into its End", player.getName().getString(), galaxy);
	}

	/** Out of galaxy {@code galaxy}'s End, back out of its glow in home's. */
	private static void out(ServerPlayer player, int galaxy) {
		ServerLevel home = player.level().getServer().getLevel(Galaxies.key(0, Galaxies.Part.END));

		if (home == null) {
			return;
		}

		long seed = Galaxies.shapeSeed(player.level().getServer().overworld().getSeed());
		Vector3d glow = GalaxyPlaces.place(seed, galaxy, new Vector3d());
		double across = Math.hypot(player.getX(), player.getZ());
		double out = GalaxyPlaces.ZONE + OUT;
		Vec3 at = new Vec3(glow.x + player.getX() / across * out, Math.clamp(glow.y + (player.getY() - GalaxyPlaces.HEIGHT), 10, 240), glow.z + player.getZ() / across * out);
		cross(player, home, at);
		OuterCraft.LOGGER.debug("{} flew out of galaxy {}'s End, back between the galaxies", player.getName().getString(), galaxy);
	}

	/** Come into home's End: told of the galaxies round it at once. */
	public static void cameInto(ServerPlayer player) {
		if (Galaxies.place(player.level().dimension()) instanceof Galaxies.Place place && place.galaxy() == 0 && place.part() == Galaxies.Part.END
				&& dev.outercraft.universe.UniverseDimension.is(player.level().getServer().overworld())) {
			net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
					new GalaxyGatePayload(Galaxies.shapeSeed(player.level().getServer().overworld().getSeed()), GalaxyGate.open(player.level().getServer())));
		}
	}

	private static void cross(Entity entity, ServerLevel to, Vec3 at) {
		Vec3 going = entity.getDeltaMovement();
		entity.teleport(new TeleportTransition(to, at, going, entity.getYRot(), entity.getXRot(), Set.<Relative>of(), TeleportTransition.DO_NOTHING));
	}
}
