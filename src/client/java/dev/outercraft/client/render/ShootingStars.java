package dev.outercraft.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.joml.Vector3d;
import org.joml.Vector3f;

import com.mojang.blaze3d.pipeline.RenderTarget;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.environment.ImpactRate;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseDimension;

/**
 * Shooting stars: meteors burning up high in a planet's air, quick streaks across the night sky, as
 * often as {@link ImpactRate#shootingStarsPerHour} says for the body the camera stands on (none
 * where there is no air; there they come down instead). Each player sees their own. A streak is a run
 * of soft glows, brightest at its head and fading along its tail.
 */
public final class ShootingStars {
	/** A streak across the sky, from one direction to another (unit vectors in the camera's map axes), over so many ticks. */
	private record Streak(Vector3d from, Vector3d to, long start, int ticks, float brightness) {}

	/** Drawn this far away, as everything in the sky is. */
	private static final double DISTANCE = 100;
	/** Glows along a streak, and how much of its path its tail covers. */
	private static final int GLOWS = 28;
	private static final double TAIL = 0.35;
	private static final Vector3f COLOR = new Vector3f(1.0f, 0.93f, 0.8f);

	private static final List<Streak> STREAKS = new ArrayList<>();
	private static final Random RANDOM = new Random();

	/** For tests: how many to set off at once, at the next tick. */
	public static volatile int launchForTests;

	private ShootingStars() {
	}

	/** How many are crossing the sky now. */
	public static int showing() {
		return STREAKS.size();
	}

	/** At the end of every client tick: forgets finished streaks, and now and then sets one off. */
	public static void tick(Minecraft minecraft) {
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			STREAKS.clear();
			return;
		}

		long now = level.getGameTime();
		STREAKS.removeIf(s -> now > s.start + s.ticks || now < s.start);
		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame frame = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);

		// None seen in the depths, where the sky is dark (see Haze#depths).
		if (frame == null || !frame.isFace() || !LocalAir.hasAir(frame.body()) || Haze.depths(level, minecraft.gameRenderer.mainCamera()) > 0) {
			return;
		}

		double chance = ImpactRate.perTick(ImpactRate.shootingStarsPerHour(BodyGravity.factor(frame.body()), LocalAir.density(frame.body())));

		if (launchForTests > 0) {
			launchForTests--;
			STREAKS.add(streak(now));
		} else if (RANDOM.nextDouble() < chance) {
			STREAKS.add(streak(now));
		}
	}

	/** A new streak: starting somewhere well up in the sky, sliding a short way across it and a little down. */
	private static Streak streak(long now) {
		double elevation = Math.toRadians(30 + RANDOM.nextDouble() * 40), azimuth = RANDOM.nextDouble() * 2 * Math.PI;
		Vector3d from = new Vector3d(Math.cos(elevation) * Math.cos(azimuth), Math.sin(elevation), Math.cos(elevation) * Math.sin(azimuth));
		// Across the sky (sideways to the way up), tipped downward.
		Vector3d across = new Vector3d(-Math.sin(azimuth), 0, Math.cos(azimuth)).mul(RANDOM.nextBoolean() ? 1 : -1);
		Vector3d down = new Vector3d(from).cross(across).normalize().mul(-1);
		Vector3d way = across.mul(Math.cos(0.5)).add(down.mul(Math.sin(0.5)));
		double arc = 0.4 + RANDOM.nextDouble() * 0.35;
		Vector3d to = new Vector3d(from).fma(arc, way).normalize();
		return new Streak(from, to, now, 14 + RANDOM.nextInt(14), 1.4f + RANDOM.nextFloat() * 1.2f);
	}

	/** Draws the streaks crossing now (from the sky's own drawing), as bright as the sky is dark. */
	static void render(RenderTarget target, float dark, float partialTick) {
		ClientLevel level = Minecraft.getInstance().level;

		if (dark < 0.1f || STREAKS.isEmpty() || level == null) {
			return;
		}

		double now = level.getGameTime() + partialTick;
		DistantBodies.beginGlows(target);

		for (Streak s : STREAKS) {
			double u = (now - s.start) / s.ticks;

			if (u < 0 || u > 1) {
				continue;
			}

			// Flares up, then fades out before it reaches its end.
			double fade = smoothstep(0, 0.1, u) * (1 - smoothstep(0.6, 1, u));

			for (int k = 1; k <= GLOWS; k++) {
				double along = k / (double) GLOWS;
				Vector3d at = slerp(s.from, s.to, Math.max(0, u - TAIL * (1 - along))).mul(DISTANCE);
				float strength = (float) (s.brightness * fade * dark * along * along);
				DistantBodies.glow(target, at, DISTANCE * 0.008 * (0.35 + 0.65 * along), strength, 2.5f, new Vector3f(COLOR));
			}
		}

		DistantBodies.endGlows();
	}

	private static Vector3d slerp(Vector3d a, Vector3d b, double t) {
		double angle = a.angle(b);

		if (angle < 1e-6) {
			return new Vector3d(a);
		}

		double sin = Math.sin(angle);
		return new Vector3d(a).mul(Math.sin((1 - t) * angle) / sin).fma(Math.sin(t * angle) / sin, b);
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}
}
