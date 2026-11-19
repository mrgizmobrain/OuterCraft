package dev.outercraft.environment;

import java.util.Set;
import java.util.function.ToLongFunction;

import com.google.common.collect.Sets;

import net.minecraft.core.Holder;
import net.minecraft.util.KeyframeTrackSampler;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.WeatherAttributes;
import net.minecraft.world.attribute.modifier.AttributeModifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.MoonPhase;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.AttributeTrack;
import net.minecraft.world.timeline.Timeline;

import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.UniverseClock;

/**
 * Makes the game's day depend on where you are. Everything the game ties to the time of day is an
 * "environment attribute" (sky colour, sky light, star brightness, whether monsters burn, villagers'
 * routine, ...), driven by timelines that follow one world clock. In the universe, every timeline
 * that repeats daily is instead read at the local time of day of the place asked about; the values,
 * curves and timings are the game's own. Weather likewise only applies where there is weather.
 *
 * <p>The moon timeline is read at the phase the moon really shows from the body (see
 * {@link LocalMoon}); bodies with no moon, and the early-game timer, keep following the world clock.
 */
public final class DayLayers {
	private DayLayers() {
	}

	/** Installs the universe's time-dependent layers in place of the game's own ones. */
	public static void install(EnvironmentAttributeSystem.Builder builder, Level level) {
		for (Holder<Timeline> holder : level.dimensionType().timelines()) {
			Timeline timeline = holder.value();

			if (timeline.periodTicks().orElse(0) == SolarTime.DAY) {
				for (EnvironmentAttribute<?> attribute : timeline.attributes()) {
					addSampled(builder, timeline, attribute, pos -> (long) LocalDay.at(pos.x, pos.y, pos.z, UniverseClock.time(level)));
				}
			} else if (timeline.attributes().contains(EnvironmentAttributes.MOON_PHASE)) {
				// The moon timeline steps through the phases one day each; read it at the real phase.
				for (EnvironmentAttribute<?> attribute : timeline.attributes()) {
					addSampled(builder, timeline, attribute, pos -> {
						int phase = LocalMoon.phaseAt(pos.x, pos.z, UniverseClock.time(level));
						return phase >= 0 ? phase * (long) MoonPhase.PHASE_LENGTH + 1 : timeline.getTotalTicks(level.clockManager());
					});
				}
			} else {
				builder.addTimelineLayer(holder, level.clockManager());
			}
		}

		if (level.canHaveWeather()) {
			Set<EnvironmentAttribute<?>> weathered = Sets.union(WeatherAttributes.RAIN.keySet(), WeatherAttributes.THUNDER.keySet());

			for (EnvironmentAttribute<?> attribute : weathered) {
				addWeather(builder, attribute, level);
			}
		}
	}

	/** One of a timeline's tracks, read at a time that depends on the place asked about. */
	@SuppressWarnings("unchecked")
	private static <Value, Argument> void addSampled(EnvironmentAttributeSystem.Builder builder, Timeline timeline, EnvironmentAttribute<Value> attribute,
			ToLongFunction<Vec3> ticksAt) {
		AttributeTrack<Value, Argument> track = (AttributeTrack<Value, Argument>) timeline.tracks.get(attribute);
		AttributeModifier<Value, Argument> modifier = track.modifier();
		KeyframeTrackSampler<Argument> sampler = track.argumentTrack().bakeSampler(timeline.periodTicks(), modifier.argumentKeyframeLerp(attribute));

		builder.addPositionalLayer(attribute, (value, pos, biomes) -> modifier.apply(value, sampler.sample(ticksAt.applyAsLong(pos))));
	}

	/** The game's own weather layer, applied only where there is weather. */
	private static <Value> void addWeather(EnvironmentAttributeSystem.Builder builder, EnvironmentAttribute<Value> attribute, Level level) {
		EnvironmentAttributeMap.Entry<Value, ?> rain = WeatherAttributes.RAIN.get(attribute);
		EnvironmentAttributeMap.Entry<Value, ?> thunder = WeatherAttributes.THUNDER.get(attribute);

		builder.addPositionalLayer(attribute, (value, pos, biomes) -> {
			if (!LocalWeather.hasWeather(pos.x, pos.z)) {
				return value;
			}

			float thunderLevel = level.getThunderLevel(1.0F);
			float rainLevel = level.getRainLevel(1.0F) - thunderLevel;
			Value result = value;

			if (rain != null && rainLevel > 0) {
				result = attribute.type().stateChangeLerp().apply(rainLevel, result, rain.applyModifier(result));
			}

			if (thunder != null && thunderLevel > 0) {
				result = attribute.type().stateChangeLerp().apply(thunderLevel, result, thunder.applyModifier(result));
			}

			return result;
		});
	}
}
