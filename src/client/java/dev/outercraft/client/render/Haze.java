package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * A hothouse's thick toxic haze: near its ground (and in its caves) the world fades into the haze's
 * color within a couple of hundred blocks; the haze thins with height, as real air does, by a factor
 * of e every {@link #SCALE_HEIGHT} blocks, and is gone in space. Its color is the hothouse biome's
 * fog color; this sets how far the game's fog reaches, and how much of the far-off ground's model
 * (drawn beyond the loaded chunks) it hides.
 */
public final class Haze {
	/** At the ground, the haze starts this far off and hides everything from the second distance on. */
	public static final float START = 8, END = 176;
	/** The haze is e times thinner every this many blocks up. */
	public static final double SCALE_HEIGHT = 80;
	/** Never thinner than this (so the distances stay finite). */
	private static final double THINNEST = 0.002;

	private Haze() {
	}

	/** The haze's start and end distances where the camera is, or null where there is none. */
	public static float @Nullable [] distances(ClientLevel level, Camera camera) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		Vec3 at = camera.position();
		Frame frame = Universe.layout().frameAt(at.x, at.z);

		if (frame == null || !frame.isFace() || LocalAir.air(frame.body()) != PlanetType.Air.TOXIC) {
			return null;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double altitude = Math.max(0, GravityField.altitude(frame.body(), p.x, p.y, p.z));
		double thickness = Math.max(Math.exp(-altitude / SCALE_HEIGHT) * (1 - DistantBodies.spaceness(level, camera)), THINNEST);
		return new float[] {(float) (START / thickness), (float) (END / thickness)};
	}

	/** How much of what is this far from the camera the haze hides, 0 to 1. */
	public static float over(ClientLevel level, Camera camera, double distance) {
		float[] haze = distances(level, camera);
		return haze == null ? 0 : (float) Math.clamp((distance - haze[0]) / (haze[1] - haze[0]), 0, 1);
	}
}
