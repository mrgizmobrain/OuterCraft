package dev.outercraft.environment;

import org.joml.Vector3d;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;

/**
 * Sleeping through the night. Night on a face ends when its body has turned far enough toward the star,
 * so the whole solar system is fast-forwarded until the star rises over every sleeper's face. All
 * sleepers were in the dark to fall asleep; nights on different faces overlap by at least half, so
 * waiting for the last sunrise still wakes everyone in daylight.
 */
public final class NightSkip {
	private NightSkip() {
	}

	/** Universe ticks until the star has risen over every sleeping player; 0 if nobody needs to wait. */
	public static long ticksToMorning(ServerLevel level) {
		Universe universe = Universe.layout();
		long t = UniverseClock.time(level);
		double wait = 0;

		for (ServerPlayer player : level.players()) {
			if (!player.isSleeping()) {
				continue;
			}

			Vec3 at = player.getSleepingPos().map(Vec3::atCenterOf).orElse(player.position());
			Frame frame = universe.frameAt(at.x, at.y, at.z);

			if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
				continue;
			}

			Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
			double until = SolarTime.ticksUntil(universe, frame.body(), frame.face(), p.x, p.y, p.z, t, SolarTime.SUNRISE);

			if (Double.isFinite(until)) {
				wait = Math.max(wait, until);
			}
		}

		// One more tick, so that rounding never leaves anyone a moment before sunrise.
		return wait > 0 ? (long) Math.ceil(wait) + 1 : 0;
	}

	/**
	 * Whether a player could be asleep now: on a planet's face (or a moon's) where it is dark. Only
	 * these count toward enough players asleep to skip the night: each face has its own time of day, so
	 * in a world with several players someone is often in daylight, or in space, where nobody can sleep,
	 * and counted as awake they would keep the night from ever being skipped for the others.
	 */
	public static boolean couldSleep(ServerLevel level, ServerPlayer player) {
		if (player.isSleeping()) {
			return true;
		}

		Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
		return frame != null && frame.isFace() && frame.body().hasSurface() && LocalSky.darkenAt(level, player.position()) >= DARK;
	}

	/** How dark the sky must be to sleep, as the game has it: not bright outside. */
	private static final int DARK = 4;

	/** Called instead of the game's own jump to morning, when enough players are asleep. */
	public static void run(ServerLevel level) {
		UniverseClock.skip(level.getServer(), ticksToMorning(level));
	}
}
