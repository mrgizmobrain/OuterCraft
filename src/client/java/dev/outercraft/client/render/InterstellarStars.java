package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.text.Words;
import dev.outercraft.universe.GalacticCenter;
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

	/** For tests: what the readout says (empty when not shown). */
	public static volatile String readout = "";
	/** The tick and the way of looking the readout was last worked out for, and how little a turn is enough to work it out again (a fifth of a degree). */
	private static long readoutTick = Long.MIN_VALUE;
	private static @Nullable Vec3 readoutLook;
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

		if (rho > 1e-6 && (rho < GalacticCenter.ZONE
				|| toHole.dot(look.x, look.y, look.z) / (rho * look.length()) > Math.cos(SIGHTS))) {
			double closing = (velocity.x * toHole.x + velocity.y * toHole.y + velocity.z * toHole.z) / rho;
			// Within its horizon: how far to its singularity.
			if (rho < GalacticCenter.HORIZON) {
				return Component.translatable("outercraft.readout.singularity", Words.blocks(Math.max(0, rho - GalacticCenter.SINGULARITY))).getString();
			}

			double left = Math.max(0, rho - GalacticCenter.HORIZON);
			return withTime(Component.translatable("outercraft.readout.black_hole", Words.blocks(left)), left, closing).getString();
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
		return withTime(Component.translatable(ahead ? "outercraft.readout.star" : "outercraft.readout.nearest_star", map.galaxy().name(target), Words.star(star.kind()),
				Words.blocks(left), Words.number("%,.1f", d / map.blocksPerParsec() * Galaxy.LIGHT_YEARS_PER_PARSEC)), left, closing).getString();
	}

	/** A readout, with how long the way left takes when closing in at so many blocks a tick: "1h 05m", "4m 10s", "35s". */
	private static Component withTime(Component readout, double left, double closing) {
		if (closing <= 0.05 || left <= 0) {
			return readout;
		}

		long s = Math.round(left / closing / 20);
		Component time = s >= 3600 ? Component.translatable("outercraft.time.clock.hours", s / 3600, Words.number("%02d", s / 60 % 60))
				: s >= 60 ? Component.translatable("outercraft.time.clock.minutes", s / 60, Words.number("%02d", s % 60))
				: Component.translatable("outercraft.time.clock.seconds", s);
		return Component.translatable("outercraft.readout.away", readout, time);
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
