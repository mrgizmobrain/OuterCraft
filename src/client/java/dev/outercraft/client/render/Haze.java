package dev.outercraft.client.render;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.environment.CloudShell;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.FrozenCaverns;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;
import dev.outercraft.worldgen.WorldLook;

/**
 * Air thick enough to see: a hothouse's toxic haze, always there (until it is terraformed), and the storms of desert and frozen
 * worlds, which come with the weather: dust storms and blizzards (with grains blowing past on the wind,
 * see {@link WindStorm}). Near the ground (and in caves) the world fades into it within a few hundred
 * blocks or less; it thins with height over the ground, as real air does, by a factor of e every
 * {@link #SCALE_HEIGHT} blocks, and is gone in space. A hothouse's haze takes the biome's fog color; a
 * storm's is laid over the fog color here ({@link #tint}). This sets how far the game's fog reaches, how
 * much of the far-off ground's model (drawn beyond the loaded chunks) it hides, and how far off clouds fade.
 */
public final class Haze {
	/** At a hothouse's ground, the haze starts this far off and hides everything from the second distance on. */
	public static final float START = 8, END = 176;
	/** In the worst storm (in a thunderstorm), the same; in rain a storm is lighter (see {@link #storm}). */
	public static final float STORM_START = 1, STORM_END = 28;
	/** How much of a storm rain alone raises, and thunder on top of it. */
	private static final float RAIN_STORM = 0.3f, THUNDER_STORM = 0.7f;
	/** Dust's color in a warm desert (sand) and a cold one (rust), and a blizzard's, at full daylight. */
	private static final Vector3f SAND_DUST = new Vector3f(0.80f, 0.65f, 0.45f), RUST_DUST = new Vector3f(0.70f, 0.42f, 0.28f),
			SNOW = new Vector3f(0.88f, 0.91f, 0.96f);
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

		// Underground: no height over the ground to thin it, and no thin air's space showing through.
		float under = depths(level, camera);
		float[] dark = under > 0 ? new float[] {DEPTHS_START / under, DEPTHS_END / under} : null;
		float start, end, storm = 1;
		// A poisonous world's haze, as much as is left as it is terraformed.
		float toxic = (float) Terraforming.haze(PlanetTraits.of(frame.body()), Terraforming.progress(frame.body()));

		if (toxic > 0) {
			start = START;
			end = END;
			storm = toxic;
		} else if (stormy(frame.body()) && (storm = storm(level, camera)) > 0) {
			start = STORM_START;
			end = STORM_END;
		} else {
			return dark;
		}

		Vec3 at = camera.position();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double altitude = Math.max(0, aboveGround(frame.body(), p));
		double thickness = Math.max(storm * Math.exp(-altitude / SCALE_HEIGHT) * (1 - DistantBodies.spaceness(level, camera)), THINNEST);
		float[] haze = {(float) (start / thickness), (float) (end / thickness)};
		return dark != null && dark[1] < haze[1] ? dark : haze;
	}

	/**
	 * The same for a shader pack's picture, over which the haze is laid once the pack is done ({@link SpaceBackdrop}): packs have fogs of their own, and
	 * know nothing of this one (a hothouse was clear to the horizon, under a blue sky with most, until 2026-12-24). A storm's is left to them: they have
	 * theirs for the rain it comes with, and this would hide the grains on its wind. The third is how high the haze reaches over the camera, in
	 * blocks, if all of it were as thick as there: underground, without end. The fourth, how high over the body's cube its clouds begin, about.
	 * None under water or lava, whose own fog a pack draws.
	 */
	static float @Nullable [] overPack(ClientLevel level, Camera camera) {
		Frame frame = face(level, camera);
		boolean under = depths(level, camera) > 0;
		boolean toxic = !under && frame != null && Terraforming.haze(PlanetTraits.of(frame.body()), Terraforming.progress(frame.body())) > 0;

		if (!toxic && !under || camera.getFluidInCamera() != FogType.NONE) {
			return null;
		}

		float[] reach = distances(level, camera);
		CloudShell clouds = toxic ? CloudShell.of(frame.body()) : null;
		return reach == null ? null : new float[] {reach[0], reach[1], toxic ? (float) SCALE_HEIGHT : 1e9f, clouds == null ? 1e9f : 0.95f * (float) clouds.height()};
	}

	/**
	 * How much of a storm is blowing round the camera on a desert or frozen world, 0 to 1: a little in
	 * rain, a full storm in a thunderstorm; less under cover, and none out of sight of the sky (as the
	 * game's own rain fog).
	 */
	public static float storm(ClientLevel level, Camera camera) {
		float weather = weather(level);

		if (weather <= 0) {
			return 0;
		}

		int sky = level.getBrightness(LightLayer.SKY, BlockPos.containing(camera.position()));
		return weather * Math.clamp((sky - 8) / 7f, 0, 1);
	}

	/** How much of a storm the weather raises on a desert or frozen world, under the open sky, 0 to 1 (see {@link #storm}). */
	static float weather(ClientLevel level) {
		return Math.min(1, RAIN_STORM * level.getRainLevel(1) + THUNDER_STORM * level.getThunderLevel(1));
	}

	/**
	 * Whether a body's weather brings storms: dust on a desert world (until it is terraformed far enough
	 * for rain), blizzards on a frozen one.
	 */
	static boolean stormy(BodySpec body) {
		PlanetTraits world = PlanetTraits.of(body);
		return world != null && (world.dry() && !Terraforming.wet(world, Terraforming.progress(body)) || world.frozen());
	}

	/** Whether a body's storms are blizzards (a frozen world's) rather than dust. */
	static boolean snowy(BodySpec body) {
		return PlanetTraits.is(body, PlanetTraits::frozen);
	}

	/** The desert or frozen world whose face the camera is on, or null anywhere else. */
	static @Nullable BodySpec stormyWorld(ClientLevel level, Camera camera) {
		Frame frame = face(level, camera);
		return frame == null || !stormy(frame.body()) ? null : frame.body();
	}

	/** A storm's color at full daylight, as a fresh vector: a blizzard's white, rust dust on a cold desert, sand on a warm one. */
	static Vector3f stormColor(BodySpec body) {
		return new Vector3f(snowy(body) ? SNOW : cold(body) ? RUST_DUST : SAND_DUST);
	}

	/**
	 * Lays a storm's color over the fog color the game worked out (which the sky fades into at the
	 * horizon), as much as the storm is blowing.
	 */
	public static void tint(ClientLevel level, Camera camera, Vector3f fog) {
		worldTint(level, camera, fog);
		layStorm(level, camera, fog, FOG_STORM);
		float depths = depths(level, camera);

		// In the air: under water the sea's own color stays.
		if (depths > 0 && camera.getFluidInCamera() == FogType.NONE) {
			fog.lerp(DEPTHS, depths);
		}
	}

	/**
	 * Deep in a frozen world, or under a hollow world's crust (where their caverns and buried seas are, so
	 * wide that their far ends lie past the loaded ground), everything fades into a dark haze from this far
	 * off, hidden by the second distance, and the sky is dark: no daylight, sunset or stars show through
	 * where the ground runs out.
	 */
	public static final float DEPTHS_START = 24, DEPTHS_END = 144;
	private static final Vector3f DEPTHS = new Vector3f(0.02f, 0.05f, 0.06f);

	/**
	 * How far into a world's depths the camera is: a frozen world's warm depths (1 a few blocks below where
	 * they start, see {@link FrozenCaverns#warmBelow}), a hollow world's caverns (the same, but under its crust, out of
	 * the sky's light: its valleys may lie deeper than their top), or any planet's deep layers with their caverns (1 a
	 * dozen blocks below {@link dev.outercraft.worldgen.PlanetUnderground#PLAIN_BELOW}); 0 anywhere else.
	 */
	public static float depths(ClientLevel level, Camera camera) {
		Frame frame = face(level, camera);

		if (frame == null || !frame.body().hasSurface()) {
			return 0;
		}

		Vec3 at = camera.position();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double depth = frame.body().halfWidth() - CubeFace.height(p.x, p.y, p.z);
		// Any planet's deep layers, where its huge caverns run on past what is drawn: dark, not the sky's color.
		float deep = (float) Math.clamp((depth - PlanetUnderground.PLAIN_BELOW) / 12, 0, 1);

		boolean hollow = PlanetTraits.is(frame.body(), world -> world.has(PlanetTraits.Feature.HOLLOW));

		if (!hollow && !PlanetTraits.is(frame.body(), PlanetTraits::frozen)) {
			return deep;
		}

		FrozenCaverns caverns = FrozenCaverns.of(frame.body());
		float under = (float) Math.clamp((depth - (hollow ? frame.body().halfWidth() - caverns.highestCell() : caverns.warmBelow()) + 2) / 6, 0, 1);

		if (hollow) {
			under *= (float) Math.clamp((groundOver(frame.body(), p) - FrozenCaverns.ROOF + 2) / 6, 0, 1)
					* Math.clamp(1 - level.getBrightness(LightLayer.SKY, BlockPos.containing(at)) / 8f, 0, 1);
		}

		return Math.max(deep, under);
	}

	/** The ground of the column the camera was last in on a hollow world: it is asked for several times a frame. */
	private record Column(BodySpec body, CubeFace face, int x, int z, int ground) {
	}

	private static @Nullable Column overCamera;

	/** How many blocks of ground are over a point (body coordinates), up its face's column; none over a point above it. */
	private static double groundOver(BodySpec body, Vector3d p) {
		CubeFace face = CubeFace.owner(p.x, p.y, p.z);
		Vector3d local = face.bodyToLocal().apply(p, new Vector3d());
		int x = (int) Math.floor(local.x), z = (int) Math.floor(local.z);
		Column column = overCamera;

		if (column == null || column.x != x || column.z != z || column.face != face || !column.body.equals(body)) {
			column = new Column(body, face, x, z, PlanetTerrain.of(body).groundOffset(face, x, z));
			overCamera = column;
		}

		return column.ground == PlanetTerrain.NO_GROUND ? 0 : Math.max(0, body.halfWidth() + column.ground - local.y);
	}

	/** Darkens the sky in the depths (see {@link #depths}): its color, as much as the camera is down there. */
	public static void darkenSky(ClientLevel level, Camera camera, Vector3f sky) {
		float depths = depths(level, camera);

		if (depths > 0) {
			sky.lerp(DEPTHS, depths);
		}
	}

	/**
	 * The sky's or the fog's color as the camera's world looks (Phase 8e, {@link dev.outercraft.worldgen.WorldLook#sky}): leaned to
	 * its star's light, reddish round a cool star and bluish round a hot one, and hazed yellow-green by toxic air.
	 */
	public static void worldTint(ClientLevel level, Camera camera, Vector3f color) {
		Frame frame = face(level, camera);

		if (frame == null || frame.body().isStar()) {
			return;
		}

		WorldLook look = ClientSystem.current().look(frame.body());

		if (look.skyShare() <= 0) {
			return;
		}

		int rgb = Math.round(Math.clamp(color.x, 0, 1) * 255) << 16 | Math.round(Math.clamp(color.y, 0, 1) * 255) << 8 | Math.round(Math.clamp(color.z, 0, 1) * 255);
		int out = look.sky(rgb);
		color.set((out >> 16 & 0xFF) / 255f, (out >> 8 & 0xFF) / 255f, (out & 0xFF) / 255f);
	}

	/** Veils the sky overhead in a storm's color, as much as it is blowing (see {@link #tint}). */
	public static void tintSky(ClientLevel level, Camera camera, Vector3f sky) {
		layStorm(level, camera, sky, SKY_STORM);
	}

	/** How much of the fog's color, and of the sky's, a full storm takes over. */
	private static final float FOG_STORM = 0.95f, SKY_STORM = 0.9f;

	/**
	 * Lays a storm's color over a color, by {@code share} of a full storm, as bright as the daylight is:
	 * the color's own brightness, less the darkening the weather has already given it (a storm comes with
	 * the game's thunderstorms, which darken everything).
	 */
	private static void layStorm(ClientLevel level, Camera camera, Vector3f color, float share) {
		BodySpec body = stormyWorld(level, camera);

		if (body == null) {
			return;
		}

		float storm = storm(level, camera);

		if (storm <= 0) {
			return;
		}

		float weather = (1 - 0.5f * level.getRainLevel(1)) * (1 - 0.5f * level.getThunderLevel(1));
		float light = Math.min(1, Math.max(color.x, Math.max(color.y, color.z)) / Math.max(weather, 0.1f));
		color.lerp(stormColor(body).mul(light), share * storm);
	}

	/** How much a storm hides the stars and space's black that thin air shows by day, 0 to 1. */
	public static float veil(ClientLevel level, Camera camera) {
		return stormyWorld(level, camera) == null ? 0 : storm(level, camera);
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
		return PlanetClimate.of(ClientSystem.current(), body).baseTemperature() < 0;
	}

	/** The planet's face the camera is on, or null anywhere else. */
	private static @Nullable Frame face(ClientLevel level, Camera camera) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		Vec3 at = camera.position();
		Frame frame = ClientSystem.current().frameAt(at.x, at.y, at.z);
		return frame != null && frame.isFace() ? frame : null;
	}

	/** How much of what is this far from the camera the haze hides, 0 to 1. */
	public static float over(ClientLevel level, Camera camera, double distance) {
		float[] haze = distances(level, camera);
		return haze == null ? 0 : (float) Math.clamp((distance - haze[0]) / (haze[1] - haze[0]), 0, 1);
	}
}
