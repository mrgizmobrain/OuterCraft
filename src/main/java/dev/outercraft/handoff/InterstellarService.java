package dev.outercraft.handoff;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.SystemsSent;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * The server's side of crossing between a star system and interstellar space (Phase 7c): a client says its player has
 * moved itself ({@link InterstellarPayload}); the server works out where it would have gone from where it has the
 * player, and if the claim is near enough, moves them there; otherwise puts them back.
 */
public final class InterstellarService {
	/** How far a claimed place may be from where the server works out, in blocks, besides what lag adds. */
	private static final double TOLERANCE = 24;
	/** Ticks of lag allowed for: the server's idea of where a fast player is lags behind. */
	private static final double LAG_TICKS = 3;
	/** How far apart (radians) the way the client and the server have the player leave or come in may be. */
	private static final double ANGLE = Math.toRadians(5);

	private InterstellarService() {
	}

	public static void onCrossing(ServerPlayer player, InterstellarPayload payload) {
		ServerLevel level = player.level();

		if (!UniverseDimension.is(level) || player.isPassenger()) {
			return;
		}

		Universe home = UniverseDimension.universe(level);
		Interstellar map = Interstellar.of(home);
		double speed = Math.max(new Vec3(payload.vx(), payload.vy(), payload.vz()).length(), player.getKnownMovement().length());
		double slack = TOLERANCE + LAG_TICKS * speed;
		Vector3d claimed = new Vector3d(payload.x(), payload.y(), payload.z());
		String notice = payload.toSystem() == InterstellarPayload.OUT ? leaving(home, map, player, claimed, slack) : coming(home, map, player, payload.toSystem(), claimed, slack);

		if (notice == null) {
			OuterCraft.LOGGER.warn("Rejected interstellar crossing from {}: claimed {} {} {} to system {}", player.getPlainTextName(), payload.x(), payload.y(), payload.z(),
					payload.toSystem());
			player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
			return;
		}

		player.absSnapTo(payload.x(), payload.y(), payload.z(), player.getYRot(), player.getXRot());
		player.setDeltaMovement(payload.vx(), payload.vy(), payload.vz());
		player.resetFallDistance();
		level.getChunkSource().move(player);
		player.connection.resetPosition();
		player.sendOverlayMessage(Component.literal(notice).withStyle(ChatFormatting.AQUA));
	}

	/** Leaving a system: the claim checked, what the player is told; null if it does not hold. */
	private static @Nullable String leaving(Universe home, Interstellar map, ServerPlayer player, Vector3d claimed, double slack) {
		Frame frame = home.frameAt(player.getX(), player.getZ());

		if (frame == null || !frame.isSpace() || !frame.body().isStar()) {
			return null;
		}

		Vector3d out = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());

		if (out.length() < dev.outercraft.universe.PlotLayout.geometry().spaceRadius() - slack) {
			return null;
		}

		// Where the server has the player, a tick or two behind the client: as far again, out here.
		int system = frame.body().system();
		Vector3d place = map.place(system, new Vector3d()), expected = map.outOf(system, out, new Vector3d());
		double edge = dev.outercraft.universe.PlotLayout.geometry().spaceRadius();

		if (claimed.distance(expected) > slack + 4 || claimed.sub(place, new Vector3d()).angle(expected.sub(place)) > ANGLE + slack / edge) {
			return null;
		}

		return "Leaving " + frame.body().name() + "'s system: between the stars";
	}

	/** Coming into a system: the claim checked, what the player is told; null if it does not hold. */
	private static @Nullable String coming(Universe home, Interstellar map, ServerPlayer player, int system, Vector3d claimed, double slack) {
		if (system < 0 || !map.reachable(system) || !Interstellar.isIn(player.getX(), player.getZ())) {
			return null;
		}

		Vector3d place = map.place(system, new Vector3d());
		Vector3d from = new Vector3d(player.getX(), player.getY(), player.getZ()).sub(place);

		if (from.length() > map.edge() + slack) {
			return null;
		}

		Universe there = home.systemFor(system);

		if (there == null) {
			return null;
		}

		BodySpec star = there.star();
		Vector3d expected = Interstellar.into(star, from, new Vector3d());
		Vector3d middle = star.spaceTransform().bodyToPlot(new Vector3d(), new Vector3d());

		// Where the server has the player, a tick or two behind the client: as far again, in there.
		if (claimed.distance(expected) > slack + 4 || claimed.sub(middle, new Vector3d()).angle(expected.sub(middle)) > ANGLE + slack / map.edge()) {
			return null;
		}

		SystemsSent.tell(player, there);
		return "Into " + star.name() + "'s system";
	}
}
