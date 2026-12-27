package dev.outercraft.environment;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;

import com.google.common.collect.Sets;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.KeyframeTrackSampler;
import net.minecraft.world.attribute.AmbientSounds;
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

import dev.outercraft.OuterCraftSounds;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;

/**
 * Makes the game's day depend on where you are. Everything the game ties to the time of day is an
 * "environment attribute" (sky color, sky light, star brightness, whether monsters burn, villagers'
 * routine, ...), driven by timelines that follow one world clock. In the universe, every timeline
 * that repeats daily is instead read at the local time of day of the place asked about; the values,
 * curves and timings are the game's own. During an eclipse, daylight itself turns toward night's as
 * the star is hidden. Weather likewise only applies where there is weather.
 *
 * <p>The moon timeline is read at the phase the moon really shows from the body (see
 * {@link LocalMoon}); bodies with no moon, and the early-game timer, keep following the world clock.
 */
public final class DayLayers {
	/**
	 * What daylight itself is made of, and so what an eclipse dims and what mixes near an edge (see
	 * {@link FaceBlend}): the light, the sky, fog and cloud colors, the sunrise glow, the stars coming
	 * out, and monsters burning. Routines (villagers, bees, flowers) keep to the clock of the place's own
	 * face.
	 */
	private static final Set<EnvironmentAttribute<?>> DAYLIGHT = Set.of(EnvironmentAttributes.SKY_LIGHT_LEVEL, EnvironmentAttributes.SKY_LIGHT_FACTOR,
			EnvironmentAttributes.SKY_LIGHT_COLOR, EnvironmentAttributes.SKY_COLOR, EnvironmentAttributes.FOG_COLOR, EnvironmentAttributes.CLOUD_COLOR,
			EnvironmentAttributes.STAR_BRIGHTNESS, EnvironmentAttributes.MONSTERS_BURN, EnvironmentAttributes.SUNRISE_SUNSET_COLOR);

	/** Where the sun and the moon stand: by the clock of the place's own face, unless asked for at another time ({@link #atTime}). */
	private static final Set<EnvironmentAttribute<?>> ANGLES = Set.of(EnvironmentAttributes.SUN_ANGLE, EnvironmentAttributes.MOON_ANGLE);

	/** What a hothouse's haze colors, which clear toward the universe's own (Cradle's) as it is terraformed. */
	private static final List<EnvironmentAttribute<?>> CLEARING = List.of(EnvironmentAttributes.SKY_COLOR, EnvironmentAttributes.FOG_COLOR,
			EnvironmentAttributes.CLOUD_COLOR);

	/** While set (on this thread), daylight and the sun's and moon's angles are read at this time of day wherever they are asked about (see {@link #atTime}). */
	private static final ThreadLocal<Long> FORCED = new ThreadLocal<>();

	/**
	 * On the client: what time of day (ticks from sunrise) it looks like at a place, where its picture has it otherwise than the game's
	 * rules do (planets drawn as balls, see its RoundView); NaN where it hasn't. Only daylight itself goes by it.
	 */
	public static volatile ToDoubleFunction<Vec3> pictured = place -> Double.NaN;

	/** While true (on this thread), daylight is read as if no eclipse dimmed it (see {@link #withoutEclipse}). */
	private static final ThreadLocal<Boolean> UNECLIPSED = ThreadLocal.withInitial(() -> false);

	private DayLayers() {
	}

	/**
	 * Asks something of the game's attributes as they would be at a time of day (in ticks from sunrise),
	 * everything else (the place, its biome, weather, an eclipse) as it is: for the sky drawn by where its air
	 * is, which takes the game's colors through the day (see the client's AtmosphereSky).
	 */
	public static <T> T atTime(long ticks, Supplier<T> query) {
		Long before = FORCED.get();
		FORCED.set(ticks);

		try {
			return query.get();
		} finally {
			FORCED.set(before);
		}
	}

	/** Asks something of the game's attributes as they would be if nothing stood before the star: for shader packs (see the client's EclipseLight). */
	public static <T> T withoutEclipse(Supplier<T> query) {
		UNECLIPSED.set(true);

		try {
			return query.get();
		} finally {
			UNECLIPSED.set(false);
		}
	}

	/**
	 * What one of the things daylight is made of is at a time of day (in ticks from sunrise) in the open under a clear sky,
	 * whatever the place: the universe's own, with no biome's, no weather and no eclipse. For the air of planets seen from
	 * far off (see the client's FarAir). Not quick: to be kept.
	 */
	public static <Value> Value clearDay(Level level, EnvironmentAttribute<Value> attribute, long ticks) {
		Value value = level.dimensionType().attributes().applyModifier(attribute, attribute.defaultValue());

		for (Holder<Timeline> holder : level.dimensionType().timelines()) {
			Timeline timeline = holder.value();

			if (timeline.periodTicks().orElse(0) == SolarTime.DAY && timeline.attributes().contains(attribute)) {
				value = sampled(timeline, attribute, value, ticks);
			}
		}

		return value;
	}

	@SuppressWarnings("unchecked")
	private static <Value, Argument> Value sampled(Timeline timeline, EnvironmentAttribute<Value> attribute, Value value, long ticks) {
		AttributeTrack<Value, Argument> track = (AttributeTrack<Value, Argument>) timeline.tracks.get(attribute);
		AttributeModifier<Value, Argument> modifier = track.modifier();
		return modifier.apply(value, track.argumentTrack().bakeSampler(timeline.periodTicks(), modifier.argumentKeyframeLerp(attribute)).sample(ticks));
	}

	/** Installs the universe's time-dependent layers in place of the game's own ones. */
	public static void install(EnvironmentAttributeSystem.Builder builder, Level level) {
		// First, before daylight works on them: a hothouse's colors clearing as it is terraformed.
		for (EnvironmentAttribute<?> attribute : CLEARING) {
			addClearing(builder, attribute, level);
		}

		for (Holder<Timeline> holder : level.dimensionType().timelines()) {
			Timeline timeline = holder.value();

			if (timeline.periodTicks().orElse(0) == SolarTime.DAY) {
				for (EnvironmentAttribute<?> attribute : timeline.attributes()) {
					if (DAYLIGHT.contains(attribute)) {
						addDaylight(builder, timeline, attribute, level);
					} else {
						boolean angle = ANGLES.contains(attribute);

						addSampled(builder, timeline, attribute, pos -> {
							Long forced = angle ? FORCED.get() : null;
							return forced != null ? forced : (long) LocalDay.at(pos.x, pos.y, pos.z, UniverseClock.time(level));
						});
					}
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

		// Weightless places are open space: water there boils away (buckets pour nothing, broken ice leaves nothing).
		builder.addPositionalLayer(EnvironmentAttributes.WATER_EVAPORATES, (value, pos, biomes) -> value || Weightless.at(level, pos.x, pos.z));

		// Out in space, where nothing else is heard, a faint hum; not in a room with air in it.
		AmbientSounds space = new AmbientSounds(Optional.of(BuiltInRegistries.SOUND_EVENT.wrapAsHolder(OuterCraftSounds.SPACE)), Optional.empty(), List.of());
		builder.addPositionalLayer(EnvironmentAttributes.AMBIENT_SOUNDS, (value, pos, biomes) -> isOpenSpace(level, pos) ? space : value);

		if (level.canHaveWeather()) {
			Set<EnvironmentAttribute<?>> weathered = Sets.union(WeatherAttributes.RAIN.keySet(), WeatherAttributes.THUNDER.keySet());

			for (EnvironmentAttribute<?> attribute : weathered) {
				addWeather(builder, attribute, level);
			}
		}
	}

	/** Whether a place is out in space (round a body, in an asteroid cluster or between the stars) with no air. */
	private static boolean isOpenSpace(Level level, Vec3 pos) {
		Frame frame = Universe.layout().groundFrameAt(pos.x, pos.z);
		return (frame == null ? Interstellar.over(pos.x, pos.z) : !frame.isFace()) && !LocalAir.airAt(level, BlockPos.containing(pos)).any();
	}

	/**
	 * Takes a color its biome gave a place toward the universe's own, as far as a hothouse's haze has
	 * cleared there ({@link Terraforming#cleared}).
	 */
	private static <Value> void addClearing(EnvironmentAttributeSystem.Builder builder, EnvironmentAttribute<Value> attribute, Level level) {
		Value clear = level.dimensionType().attributes().applyModifier(attribute, attribute.defaultValue());

		builder.addPositionalLayer(attribute, (value, pos, biomes) -> {
			double cleared = Terraforming.cleared(pos.x, pos.z);
			return cleared <= 0 ? value : attribute.type().spatialLerp().apply((float) cleared, value, clear);
		});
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

	/**
	 * One of the tracks that are daylight itself, read at the local time and then taken toward its
	 * midnight value as an eclipse hides the star (see {@link Eclipses#darkness}).
	 */
	@SuppressWarnings("unchecked")
	private static <Value, Argument> void addDaylight(EnvironmentAttributeSystem.Builder builder, Timeline timeline, EnvironmentAttribute<Value> attribute, Level level) {
		AttributeTrack<Value, Argument> track = (AttributeTrack<Value, Argument>) timeline.tracks.get(attribute);
		AttributeModifier<Value, Argument> modifier = track.modifier();
		KeyframeTrackSampler<Argument> sampler = track.argumentTrack().bakeSampler(timeline.periodTicks(), modifier.argumentKeyframeLerp(attribute));
		Argument midnight = sampler.sample(SolarTime.MIDNIGHT);

		ThreadLocal<FaceBlend.Weights> scratch = ThreadLocal.withInitial(FaceBlend.Weights::new);

		builder.addPositionalLayer(attribute, (value, pos, biomes) -> {
			long t = UniverseClock.time(level);
			Long forced = FORCED.get();

			if (forced == null && level.isClientSide()) {
				double looks = pictured.applyAsDouble(pos);
				forced = Double.isNaN(looks) ? null : (Long) (long) looks;
			}

			FaceBlend.Weights mix = forced != null ? null : FaceBlend.at(pos.x, pos.y, pos.z, scratch.get());
			Value day;

			if (forced != null) {
				day = modifier.apply(value, sampler.sample(forced));
			} else if (mix == null || mix.body == null) {
				day = modifier.apply(value, sampler.sample((long) LocalDay.at(pos.x, pos.y, pos.z, t)));
			} else {
				// Each face's daylight, mixed by its share (away from edges, only the place's own face).
				Universe universe = Universe.layout();
				day = null;
				double sofar = 0;

				for (int i = 0; i < mix.count; i++) {
					double share = mix.shares[i];

					if (share <= 0) {
						continue;
					}

					Value face = modifier.apply(value,
							sampler.sample((long) LocalDay.onFace(universe, mix.body, mix.faces[i], mix.place.x, mix.place.y, mix.place.z, t)));
					sofar += share;
					day = day == null ? face : attribute.type().spatialLerp().apply((float) (share / sofar), day, face);
				}

				if (day == null) {
					day = modifier.apply(value, sampler.sample((long) LocalDay.at(pos.x, pos.y, pos.z, t)));
				}
			}

			double dark = UNECLIPSED.get() ? 0 : Eclipses.darkness(Eclipses.hiddenAt(Universe.layout(), pos.x, pos.y, pos.z, t));
			return dark <= 0 ? day : attribute.type().spatialLerp().apply((float) dark, day, modifier.apply(value, midnight));
		});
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
