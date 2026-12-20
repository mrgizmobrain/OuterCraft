package dev.outercraft.client.debug;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.joml.Vector3d;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.InterstellarStars;
import dev.outercraft.environment.LocalMoon;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Lines for the F3 screen that say where you are in terms that mean something. The game's own XYZ
 * are positions in the hidden maps (every face of every body is a separate patch of one big world),
 * so they tell you little. On a body: which body and face, and your position on that face (0, 0 is
 * the middle of the face; height is the game's usual, the sea at 63 on every face). In space: your
 * position with the star at 0, 0, 0, along the universe's fixed axes. Plus local time and moon phase.
 */
public final class PositionReadout {
	private static final String[] PHASES = {"full", "waning gibbous", "third quarter", "waning crescent", "new", "waxing crescent", "first quarter", "waxing gibbous"};

	private PositionReadout() {
	}

	public static List<String> lines() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;
		Entity entity = minecraft.getCameraEntity();
		List<String> lines = new ArrayList<>();

		if (level == null || entity == null || !UniverseDimension.is(level)) {
			return lines;
		}

		Universe universe = ClientSystem.current();
		Frame frame = universe.frameAt(entity.getX(), entity.getY(), entity.getZ());

		if (frame == null && Interstellar.isIn(entity.getX(), entity.getY(), entity.getZ())) {
			Vector3d place = ClientSystem.inGalaxy(entity.position(), new Vector3d());
			lines.add(String.format(Locale.ROOT, "OuterCraft: between the stars, moving %.1f blocks a second", entity.getDeltaMovement().length() * 20));
			lines.add(String.format(Locale.ROOT, "Galaxy: X %.2f  Y %.2f  Z %.2f  parsecs from its center, %,.0f out", place.x, place.y, place.z, Math.hypot(place.x, place.z)));
			String readout = InterstellarStars.readout(entity.getEyePosition(), entity.getLookAngle(), entity.getDeltaMovement());

			if (!readout.isEmpty()) {
				lines.add(readout);
			}

			return lines;
		}

		if (frame == null) {
			lines.add("OuterCraft: empty space between maps");
			return lines;
		}

		BodySpec body = frame.body();
		FaceTransform transform = frame.transform();
		long t = UniverseClock.time(level);
		double speed = entity.getDeltaMovement().length() * 20;

		if (frame.isPlot()) {
			Vector3d fromMiddle = new Vector3d(entity.getX() - transform.originX(), entity.getY() - transform.originY(), entity.getZ() - transform.originZ());
			Vector3d fromStar = new Vector3d();
			universe.stateOf(frame.plot(), t, fromStar, null);
			fromStar.add(fromMiddle);
			lines.add(String.format(Locale.ROOT, "%s (weightless): X %.1f  Y %.1f  Z %.1f  from its middle, %.0f blocks out (reach %d), moving %.1f blocks a second",
					frame.plot().name(), fromMiddle.x, fromMiddle.y, fromMiddle.z, fromMiddle.length(), frame.plot().reach(), speed));
			lines.add(String.format(Locale.ROOT, "Space: X %.0f  Y %.0f  Z %.0f  from %s (the star is 0, 0, 0)", fromStar.x, fromStar.y, fromStar.z,
					universe.star().name()));
			return lines;
		}

		if (frame.isFace()) {
			double x = entity.getX() - transform.originX(), z = entity.getZ() - transform.originZ();
			lines.add(String.format(Locale.ROOT, "%s, %s face: X %.1f  Y %.1f  Z %.1f  (face center is 0, 0; the face runs to ±%d)",
					body.name(), frame.face().friendlyName(), x, entity.getY(), z, body.halfWidth()));
			Vector3d p = transform.plotToBody(new Vector3d(entity.getX(), entity.getY(), entity.getZ()), new Vector3d());
			double day = SolarTime.dayTicks(universe, body, frame.face(), p.x, p.y, p.z, t);
			int phase = LocalMoon.phaseAt(entity.getX(), entity.getZ(), t);
			lines.add(String.format(Locale.ROOT, "Local time %s (%s)%s", SolarTime.clock(day), SolarTime.isDay(day) ? "day" : "night",
					phase < 0 ? "" : ", moon " + PHASES[phase]));
			return lines;
		}

		// In space the frame's axes are the universe's own; add where the body is relative to the star.
		Vector3d fromBody = new Vector3d(entity.getX() - transform.originX(), entity.getY() - transform.originY(), entity.getZ() - transform.originZ());
		Vector3d fromStar = new Vector3d();
		universe.stateOf(body, t, fromStar, null);
		fromStar.add(fromBody);
		lines.add(String.format(Locale.ROOT, "Space: X %.0f  Y %.0f  Z %.0f  from %s (the star is 0, 0, 0), %.0f blocks away",
				fromStar.x, fromStar.y, fromStar.z, universe.star().name(), fromStar.length()));

		if (!body.isStar()) {
			lines.add(String.format(Locale.ROOT, "Near %s: %.0f blocks from its center (ceiling %.0f, reach %.0f), moving %.1f blocks a second",
					body.name(), fromBody.length(), body.ceilingRadius(), Universe.influenceRadius(body), speed));
		} else {
			lines.add(String.format(Locale.ROOT, "Moving %.1f blocks a second", speed));
		}

		return lines;
	}
}
