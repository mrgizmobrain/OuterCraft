package dev.outercraft.environment;

import java.util.function.BooleanSupplier;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/**
 * Where weather happens: on the faces of planets, and of moons once they have been given air
 * ({@link Terraforming}). Other moons have no air to rain from, and nothing falls in space. All
 * share the world's one weather cycle; on desert worlds it brings dust storms instead of rain or snow
 * (see {@link #precipitates}), until they are terraformed far enough for rain, which then falls on any
 * terraformed world even where its ground's own climate never has any (see {@link #rainsAnyway}).
 */
public final class LocalWeather {
	/** On the client: whether the camera is somewhere with weather. Set by the client when it starts. */
	public static volatile BooleanSupplier viewerHasWeather = () -> true;

	private LocalWeather() {
	}

	public static boolean hasWeather(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);
		return frame != null && hasWeather(frame);
	}

	private static boolean hasWeather(Frame frame) {
		return frame.isFace() && (frame.body().kind() == BodySpec.Kind.PLANET || LocalAir.hasAir(frame.body()));
	}

	/**
	 * Whether rain or snow falls here when the weather turns: anywhere with weather but a desert world,
	 * whose air is too dry for either, even over its seas and polar caps (its storms are dust), until it
	 * is terraformed far enough for rain.
	 */
	public static boolean precipitates(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);

		if (frame == null || !hasWeather(frame)) {
			return false;
		}

		PlanetTraits world = PlanetTraits.of(frame.body());
		return world == null || !world.dry() || Terraforming.wet(world, Terraforming.progress(frame.body()));
	}

	/**
	 * Whether rain falls here when the weather turns even if the ground's own climate (its biome) never
	 * has any: on a world terraformed far enough for rain.
	 */
	public static boolean rainsAnyway(double x, double z) {
		Frame frame = Universe.layout().groundFrameAt(x, z);
		return frame != null && hasWeather(frame) && Terraforming.wet(PlanetTraits.of(frame.body()), Terraforming.progress(frame.body()));
	}

	/**
	 * What falls at a place by its biome's own climate, or rain (snow where it is that cold) where the
	 * biome has none but the world is terraformed far enough ({@link #rainsAnyway}).
	 */
	public static Biome.Precipitation precipitation(Biome biome, BlockPos pos, int seaLevel, Biome.Precipitation own) {
		if (own != Biome.Precipitation.NONE || !rainsAnyway(pos.getX() + 0.5, pos.getZ() + 0.5)) {
			return own;
		}

		return biome.coldEnoughToSnow(pos, seaLevel) ? Biome.Precipitation.SNOW : Biome.Precipitation.RAIN;
	}
}
