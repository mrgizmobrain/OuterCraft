package dev.outercraft.client.render;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Where things in the game's own sky belong in the universe: the sunrise glow and the haze towards
 * the sun lean towards the real star, and the stars stay fixed against the bodies' axes (bodies do not
 * spin) instead of wheeling round with the world clock.
 */
public final class ClientSky {
	private ClientSky() {
	}

	private static @Nullable Frame cameraFrame() {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return null;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		return Universe.layout().frameAt(camera.x, camera.z);
	}

	/** Which way the star is from the camera's body, in the camera's map axes; null outside the universe or at the star. */
	public static @Nullable Vector3f starDirection() {
		Frame frame = cameraFrame();
		Minecraft minecraft = Minecraft.getInstance();

		if (frame == null || minecraft.level == null) {
			return null;
		}

		double t = UniverseClock.time(minecraft.level) + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vector3d sun = SolarTime.sunDirection(Universe.layout(), frame.body(), t, new Vector3d());

		if (sun.lengthSquared() == 0) {
			return null;
		}

		frame.transform().directionToPlot(sun, sun);
		return new Vector3f((float) sun.x, (float) sun.y, (float) sun.z);
	}

	/** Turns the game's star field so that it stays put against the bodies' axes; null outside the universe. */
	public static @Nullable Matrix4f starRotation() {
		Frame frame = cameraFrame();

		if (frame == null) {
			return null;
		}

		float[] m = frame.transform().face().bodyToLocal().toColumnMajor3x3();
		return new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1);
	}
}
