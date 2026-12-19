package dev.outercraft.client.render;

import java.util.Locale;

import org.joml.Vector3d;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;

/**
 * Out between the stars (Phase 7c; see {@link Interstellar}): a line at the top of the screen naming the star in one's
 * sights (or the nearest), its kind, and how far to its system's edge and to it. (The near systems themselves are drawn
 * as from inside them: see {@link DistantBodies}.)
 */
public final class InterstellarStars {
	/** How far either side of straight ahead a star is in one's sights. */
	private static final double SIGHTS = Math.toRadians(15);
	private static final double LIGHT_YEARS_PER_PARSEC = 3.2616;

	/** For tests: what the readout says (empty when not shown). */
	public static volatile String readout = "";
	/** The tick and the way of looking the readout was last worked out for, and how little a turn is enough to work it out again (a fifth of a degree). */
	private static long readoutTick = Long.MIN_VALUE;
	private static @org.jspecify.annotations.Nullable Vec3 readoutLook;
	private static final double READOUT_TURN = Math.cos(Math.toRadians(0.2));
	/** For tests: how many times the readout has been worked out. */
	public static volatile int readoutsWorkedOut;

	private InterstellarStars() {
	}

	/**
	 * What the readout says from a place, looking a way and going at a speed (blocks a tick): the star in one's sights, or
	 * else the nearest; and when heading its way, how long it takes to reach its system at that speed.
	 */
	public static String readout(Vec3 at, Vec3 look, Vec3 velocity) {
		Interstellar map = Interstellar.of(Universe.layout());
		Vector3d from = new Vector3d(at.x, at.y, at.z);
		// The galaxy's black hole, when in one's sights or within its zone (Phase 7e): how far.
		Vector3d toHole = new Vector3d(map.blackHole()).sub(from);
		double rho = toHole.length();

		if (rho > 1e-6 && (rho < dev.outercraft.universe.GalacticCenter.ZONE
				|| toHole.dot(look.x, look.y, look.z) / (rho * look.length()) > Math.cos(SIGHTS))) {
			double closing = (velocity.x * toHole.x + velocity.y * toHole.y + velocity.z * toHole.z) / rho;
			// Within its horizon: how far to its singularity.
			if (rho < dev.outercraft.universe.GalacticCenter.HORIZON) {
				return String.format(Locale.ROOT, "Within the galaxy's black hole: %,.0f blocks to its singularity",
						Math.max(0, rho - dev.outercraft.universe.GalacticCenter.SINGULARITY));
			}

			double left = Math.max(0, rho - dev.outercraft.universe.GalacticCenter.HORIZON);
			String when = closing > 0.05 && left > 0 ? ", " + duration(left / closing / 20) + " away" : "";
			return String.format(Locale.ROOT, "The black hole at the galaxy's center: %,.0f blocks to its horizon%s", left, when);
		}

		int target = map.inSights(from, new Vector3d(look.x, look.y, look.z), SIGHTS);
		boolean ahead = target >= 0;

		if (!ahead) {
			target = map.nearest(at.x, at.y, at.z);
		}

		if (target < 0) {
			return "";
		}

		Galaxy.StarSystem star = map.galaxy().systems().get(target);
		Vector3d toward = map.place(target, new Vector3d()).sub(from);
		double d = toward.length(), left = Math.max(0, d - map.edge());
		double closing = d > 0 ? (velocity.x * toward.x + velocity.y * toward.y + velocity.z * toward.z) / d : 0;
		String when = closing > 0.05 && left > 0 ? ", " + duration(left / closing / 20) + " away" : "";
		return String.format(Locale.ROOT, "%s%s, %s: %,.0f blocks to its system (%,.1f ly)%s", ahead ? "" : "Nearest: ", map.galaxy().name(target),
				star.kind().withArticle(), left, d / map.blocksPerParsec() * LIGHT_YEARS_PER_PARSEC, when);
	}

	/** A time in seconds, as hours, minutes and seconds: "1h 05m", "4m 10s", "35s". */
	static String duration(double seconds) {
		long s = Math.round(seconds);

		if (s >= 3600) {
			return String.format(Locale.ROOT, "%dh %02dm", s / 3600, s / 60 % 60);
		}

		return s >= 60 ? String.format(Locale.ROOT, "%dm %02ds", s / 60, s % 60) : s + "s";
	}

	/** The readout on screen, out between the stars. */
	public static void hud(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player == null || !ClientSystem.interstellar()) {
			readout = "";
			return;
		}

		// Worked out again each tick, or as soon as the view turns (searching the galaxy's stars every frame cost a
		// few milliseconds a frame out here; the performance pass, 2026-12-19).
		Vec3 look = minecraft.player.getLookAngle();
		long tick = minecraft.level == null ? 0 : minecraft.level.getGameTime();
		String line;

		// (By the angle between them: a look need not be exactly a unit long.)
		if (tick == readoutTick && readoutLook != null && look.dot(readoutLook) > READOUT_TURN * look.length() * readoutLook.length()) {
			line = readout;
		} else {
			readoutsWorkedOut++;
			line = readout(minecraft.player.getEyePosition(), look, minecraft.player.getDeltaMovement());
			readoutTick = tick;
			readoutLook = look;
		}

		readout = line;

		if (!line.isEmpty()) {
			graphics.centeredText(minecraft.font, line, graphics.guiWidth() / 2, 6, 0xFFDDEEFF);
		}
	}
}
