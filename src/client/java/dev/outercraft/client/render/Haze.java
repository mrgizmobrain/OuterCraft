package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Air thick enough to see: a hothouse's toxic haze, always there, and the dust storms of desert worlds,
 * which come with the weather (with sand blowing past in them, see {@link DustStorm}). Near the ground (and in caves) the world fades into it within a few
 * hundred blocks or less; it thins with height over the ground, as real air does, by a factor of e every
 * {@link #SCALE_HEIGHT} blocks, and is gone in space. A hothouse's haze takes the biome's fog color; dust
 * is laid over the fog color here ({@link #tint}). This sets how far the game's fog reaches, how much of
 * the far-off ground's model (drawn beyond the loaded chunks) it hides, and how far off clouds fade.
 */
public final class Haze {
	/** At a hothouse's ground, the haze starts this far off and hides everything from the second distance on. */
	public static final float START = 8, END = 176;
	/** In a desert world's worst dust storm (in a thunderstorm), the same; in rain the dust is lighter (see {@link #storm}). */
	public static final float DUST_START = 1, DUST_END = 28;
	/** How much of a storm rain alone raises, and thunder on top of it. */
	private static final float RAIN_DUST = 0.3f, THUNDER_DUST = 0.7f;
	/** Dust's color in a warm desert (sand) and a cold one (rust), at full daylight. */
	private static final Vector3f SAND_DUST = new Vector3f(0.80f, 0.65f, 0.45f), RUST_DUST = new Vector3f(0.70f, 0.42f, 0.28f);
	/** The haze is e times thinner every this many blocks up. */
	public static final double SCALE_HEIGHT = 80;
	/** Never thinner than this (so the distances stay finite). */
	private static final double THINNEST = 0.002;

	private Haze() {
	}

	/** The haze's start and end distances where the camera is, or null where there is none. */
	public static float @Nullable [] distances(ClientLevel level, Camera camera) {
		Frame frame = face(level, camera);

		if (frame == null) {
			return null;
		}

		float start, end, storm = 1;

		if (LocalAir.air(frame.body()) == PlanetType.Air.TOXIC) {
			start = START;
			end = END;
		} else if (PlanetType.of(frame.body()) == PlanetType.DESERT && (storm = storm(level, camera)) > 0) {
			start = DUST_START;
			end = DUST_END;
		} else {
			return null;
		}

		Vec3 at = camera.position();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double altitude = Math.max(0, aboveGround(frame.body(), p));
		double thickness = Math.max(storm * Math.exp(-altitude / SCALE_HEIGHT) * (1 - DistantBodies.spaceness(level, camera)), THINNEST);
		return new float[] {(float) (start / thickness), (float) (end / thickness)};
	}

	/**
	 * How much of a dust storm is blowing round the camera on a desert world, 0 to 1: a little in rain, a
	 * full storm in a thunderstorm; less under cover, and none out of sight of the sky (as the game's own
	 * rain fog).
	 */
	public static float storm(ClientLevel level, Camera camera) {
		float weather = weather(level);

		if (weather <= 0) {
			return 0;
		}

		int sky = level.getBrightness(net.minecraft.world.level.LightLayer.SKY, net.minecraft.core.BlockPos.containing(camera.position()));
		return weather * Math.clamp((sky - 8) / 7f, 0, 1);
	}

	/** How much of a dust storm the weather raises on a desert world, under the open sky, 0 to 1 (see {@link #storm}). */
	static float weather(ClientLevel level) {
		return Math.min(1, RAIN_DUST * level.getRainLevel(1) + THUNDER_DUST * level.getThunderLevel(1));
	}

	/** The desert world whose face the camera is on, or null anywhere else. */
	static @Nullable BodySpec desert(ClientLevel level, Camera camera) {
		Frame frame = face(level, camera);
		return frame == null || PlanetType.of(frame.body()) != PlanetType.DESERT ? null : frame.body();
	}

	/** A desert world's dust at full daylight, as a fresh vector: rust on a cold world, sand on a warm one. */
	static Vector3f dustColor(BodySpec body) {
		return new Vector3f(cold(body) ? RUST_DUST : SAND_DUST);
	}

	/**
	 * Lays a dust storm's color over the fog color the game worked out (which the sky fades into at the
	 * horizon), as much as the storm is blowing.
	 */
	public static void tint(ClientLevel level, Camera camera, Vector3f fog) {
		dust(level, camera, fog, FOG_DUST);
	}

	/** Veils the sky overhead in a dust storm's color, as much as it is blowing (see {@link #tint}). */
	public static void tintSky(ClientLevel level, Camera camera, Vector3f sky) {
		dust(level, camera, sky, SKY_DUST);
	}

	/** How much of the fog's color, and of the sky's, a full dust storm takes over. */
	private static final float FOG_DUST = 0.95f, SKY_DUST = 0.9f;

	/**
	 * Lays dust's color over a color, by {@code share} of a full storm, as bright as the daylight is: the
	 * color's own brightness, less the darkening the weather has already given it (a dust storm comes
	 * with the game's thunderstorms, which darken everything).
	 */
	private static void dust(ClientLevel level, Camera camera, Vector3f color, float share) {
		BodySpec body = desert(level, camera);

		if (body == null) {
			return;
		}

		float storm = storm(level, camera);

		if (storm <= 0) {
			return;
		}

		float weather = (1 - 0.5f * level.getRainLevel(1)) * (1 - 0.5f * level.getThunderLevel(1));
		float light = Math.min(1, Math.max(color.x, Math.max(color.y, color.z)) / Math.max(weather, 0.1f));
		color.lerp(dustColor(body).mul(light), share * storm);
	}

	/** How much a dust storm hides the stars and space's black that thin air shows by day, 0 to 1. */
	public static float veil(ClientLevel level, Camera camera) {
		return desert(level, camera) == null ? 0 : storm(level, camera);
	}

	/** How high a point (body coordinates) is over the ground under it, or the sea over the ground. */
	private static double aboveGround(BodySpec body, Vector3d p) {
		double height = CubeFace.height(p.x, p.y, p.z), k = body.halfWidth() / Math.max(height, 1e-9);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int ground = terrain.heightAt(p.x * k, p.y * k, p.z * k);
		return height - body.halfWidth() - (terrain.hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground);
	}

	/** Whether a desert world is a cold, rusty one (most are), whose dust is red. */
	private static boolean cold(BodySpec body) {
		return PlanetClimate.of(Universe.layout(), body).baseTemperature() < 0;
	}

	/** The planet's face the camera is on, or null anywhere else. */
	private static @Nullable Frame face(ClientLevel level, Camera camera) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		Vec3 at = camera.position();
		Frame frame = Universe.layout().frameAt(at.x, at.z);
		return frame != null && frame.isFace() ? frame : null;
	}

	/** How much of what is this far from the camera the haze hides, 0 to 1. */
	public static float over(ClientLevel level, Camera camera, double distance) {
		float[] haze = distances(level, camera);
		return haze == null ? 0 : (float) Math.clamp((distance - haze[0]) / (haze[1] - haze[0]), 0, 1);
	}
}
