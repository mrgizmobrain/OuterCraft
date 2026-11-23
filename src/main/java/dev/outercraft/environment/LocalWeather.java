package dev.outercraft.environment;

import java.util.function.BooleanSupplier;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/**
 * Where weather happens: on the faces of planets only. Moons have no air to rain from, and nothing
 * falls in space. All planets share the world's one weather cycle; on desert worlds it brings dust
 * storms instead of rain or snow (see {@link #precipitates}).
 */
public final class LocalWeather {
	/** On the client: whether the camera is somewhere with weather. Set by the client when it starts. */
	public static volatile BooleanSupplier viewerHasWeather = () -> true;

	private LocalWeather() {
	}

	public static boolean hasWeather(double x, double z) {
		Frame frame = Universe.layout().frameAt(x, z);
		return frame != null && frame.isFace() && frame.body().kind() == BodySpec.Kind.PLANET;
	}

	/**
	 * Whether rain or snow falls here when the weather turns: anywhere with weather but a desert world,
	 * whose air is too dry for either, even over its seas and polar caps. Its storms are dust.
	 */
	public static boolean precipitates(double x, double z) {
		Frame frame = Universe.layout().frameAt(x, z);
		return frame != null && frame.isFace() && frame.body().kind() == BodySpec.Kind.PLANET && PlanetType.of(frame.body()) != PlanetType.DESERT;
	}
}
