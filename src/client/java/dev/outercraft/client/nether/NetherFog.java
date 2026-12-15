package dev.outercraft.client.nether;

import org.joml.Vector4f;

import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.material.FogType;

import dev.outercraft.nether.NetherLayers;

/**
 * The Nether's fog color, eased over a second or two instead of changing at once (Phase 7d). Crossing into
 * another layer puts the camera in another part of the map, under another biome, whose fog color the game
 * would show at once; within a layer the game already blends biomes' colors by place.
 */
public final class NetherFog {
	/** How quickly the shown color catches up, seconds to close about two thirds of the gap. */
	private static final double EASE_SECONDS = 0.8;

	private static final Vector4f shown = new Vector4f();
	private static boolean has;
	private static long lastNanos;

	private NetherFog() {
	}

	/** Eases {@code color}, the fog color the game worked out this frame, from the color shown before. */
	public static void ease(ClientLevel level, Camera camera, Vector4f color) {
		long now = System.nanoTime();

		if (!NetherLayers.is(level) || camera.getFluidInCamera() != FogType.NONE) {
			has = false;
			return;
		}

		if (!has) {
			shown.set(color);
			has = true;
			lastNanos = now;
			return;
		}

		double seconds = Math.min(Math.max(now - lastNanos, 0) / 1e9, 0.5);
		lastNanos = now;
		float toward = (float) (1 - Math.exp(-seconds / EASE_SECONDS));
		shown.lerp(color, toward);
		color.set(shown.x, shown.y, shown.z, color.w);
	}
}
