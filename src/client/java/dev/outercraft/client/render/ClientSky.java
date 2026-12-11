package dev.outercraft.client.render;

import org.joml.Matrix3d;
import org.joml.Matrix3f;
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
 * Where things in the game's own sky belong in the universe: the sunrise glow and the haze toward
 * the sun lean toward the real star, and the stars stay fixed in space, so they wheel overhead as the
 * body turns, instead of following the world clock.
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
		return dev.outercraft.client.ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
	}

	/** The universe's time this frame, between ticks. */
	private static double time(ClientLevel level) {
		return UniverseClock.time(level) + Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
	}

	/** Which way the star is from the camera's body, in the camera's map axes; null outside the universe or at the star. */
	public static @Nullable Vector3f starDirection() {
		Frame frame = cameraFrame();
		Minecraft minecraft = Minecraft.getInstance();

		if (frame == null || minecraft.level == null) {
			return null;
		}

		double t = time(minecraft.level);
		Vector3d sun = SolarTime.sunDirection(dev.outercraft.client.ClientSystem.current(), frame.body(), t, new Vector3d());

		if (sun.lengthSquared() == 0) {
			return null;
		}

		frame.directionFromSpace(sun, t, sun);
		return new Vector3f((float) sun.x, (float) sun.y, (float) sun.z);
	}

	/** Turns the game's star field so that it stays put in space; null outside the universe. */
	public static @Nullable Matrix4f starRotation() {
		Frame frame = cameraFrame();
		Minecraft minecraft = Minecraft.getInstance();

		// Out between the stars the camera's map has space's own axes.
		if (frame == null && minecraft.level != null && dev.outercraft.client.ClientSystem.interstellarAt(minecraft.gameRenderer.mainCamera().position())) {
			return new Matrix4f();
		}

		if (frame == null || minecraft.level == null) {
			return null;
		}

		return new Matrix4f().set(toFloat(frame.fromSpace(time(minecraft.level), new Matrix3d())));
	}

	/** A turn worked out in doubles, for drawing. */
	public static Matrix3f toFloat(Matrix3d m) {
		return new Matrix3f((float) m.m00, (float) m.m01, (float) m.m02, (float) m.m10, (float) m.m11, (float) m.m12, (float) m.m20, (float) m.m21, (float) m.m22);
	}
}
