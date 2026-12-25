package dev.outercraft.command;

import java.util.Locale;
import java.util.Map;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.text.Words;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;

/** {@code /oc time} and {@code /oc eclipse}: what time it is where one is, the next eclipse, and moving the whole system on to either. */
final class TimeCommands {
	/** Times of day {@code /oc time until} knows, in the game's day ticks. */
	static final Map<String, Integer> MOMENTS = Map.of(
			"sunrise", SolarTime.SUNRISE, "noon", SolarTime.NOON, "sunset", SolarTime.SUNSET, "midnight", SolarTime.MIDNIGHT);

	/** Where in an eclipse {@code /oc eclipse until} goes to. */
	enum EclipseMoment {
		START, PEAK
	}

	private TimeCommands() {
	}

	/** The ground of a body a source is on, and where on the body it is. */
	private record Ground(BodySpec body, CubeFace face, Vector3d at) {
		/** That of the source, or null in space and in a cluster, where it is always day. */
		static @Nullable Ground of(CommandSourceStack source) {
			Vec3 at = source.getPosition();
			Frame frame = Here.system(source).frameAt(at.x, at.y, at.z);
			return frame == null || !frame.isFace() || !frame.body().hasSurface() ? null
					: new Ground(frame.body(), frame.face(), frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d()));
		}
	}

	// --- The time of day -----------------------------------------------------------------------------

	/** The time of day where the command is run, and when it next changes between day and night. */
	static int time(CommandSourceStack source) {
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Universe universe = Here.system(source);
		long t = UniverseClock.time(level);
		Ground ground = Ground.of(source);
		Component clock = Words.command("time.clock", t, UniverseClock.skipped());

		if (ground == null) {
			source.sendSuccess(() -> Words.sentences(Words.command("time.space"), clock), false);
			return 1;
		}

		BodySpec body = ground.body();
		Vector3d p = ground.at();
		double now = SolarTime.dayTicks(universe, body, ground.face(), p.x, p.y, p.z, t);
		boolean day = SolarTime.isDay(now);
		double change = SolarTime.ticksUntil(universe, body, ground.face(), p.x, p.y, p.z, t, day ? SolarTime.SUNSET : SolarTime.SUNRISE);
		double dayLength = SolarTime.dayLength(universe, body);
		Component here = Words.command(day ? "time.day" : "time.night", body.name(), Words.face(ground.face()), SolarTime.clock(now));
		// A world locked to its star (Phase 8f): its day never ends, nor its night.
		Component next = Double.isFinite(dayLength) && Double.isFinite(change)
				? Words.command(day ? "time.sets" : "time.rises", Words.time(change), Words.time(dayLength))
				: Words.command(day ? "time.never_sets" : "time.never_rises", body.name());
		source.sendSuccess(() -> Words.sentences(here, next, clock), false);
		return (int) now;
	}

	/** Moves the whole solar system forward in time. */
	static int skip(CommandSourceStack source, long ticks) {
		if (Here.level(source) == null) {
			return 0;
		}

		UniverseClock.skip(source.getServer(), ticks);
		source.sendSuccess(() -> Words.command("time.skip", ticks, Words.time(ticks)), true);
		time(source);
		return 1;
	}

	/** Moves the whole solar system forward until it is the given time of day where the command is run. */
	static int until(CommandSourceStack source, String moment) {
		ServerLevel level = Here.level(source);
		Integer target = MOMENTS.get(moment.toLowerCase(Locale.ROOT));

		if (level == null) {
			return 0;
		}

		if (target == null) {
			source.sendFailure(Words.command("time.no_moment", moment));
			return 0;
		}

		Ground ground = Ground.of(source);

		if (ground == null) {
			source.sendFailure(Words.command("time.only_on_the_ground"));
			return 0;
		}

		Vector3d p = ground.at();
		double wait = SolarTime.ticksUntil(Here.system(source), ground.body(), ground.face(), p.x, p.y, p.z, UniverseClock.time(level), target);

		if (!Double.isFinite(wait)) {
			source.sendFailure(Words.command("time.never_changes", ground.body().name()));
			return 0;
		}

		return skip(source, (long) Math.ceil(wait) + 1);
	}

	// --- Eclipses ------------------------------------------------------------------------------------

	/**
	 * Tells the next eclipse seen from where the command is run (or the one under way), and with a
	 * moment given, moves the solar system forward to its start or its peak.
	 */
	static int eclipse(CommandSourceStack source, @Nullable EclipseMoment skipTo) {
		ServerLevel level = Here.level(source);

		if (level == null) {
			return 0;
		}

		Universe universe = Here.system(source);
		Ground ground = Ground.of(source);

		if (ground == null) {
			source.sendFailure(Words.command("eclipse.only_on_the_ground"));
			return 0;
		}

		BodySpec body = ground.body();
		long now = UniverseClock.time(level);
		BodySpec planet = universe.aroundStar(body);
		// Twin planets' eclipses come in two seasons every year, so if there are none in one, there are none.
		double within = (body.isTwin() ? 1 : 2) * planet.orbit().period(GravityField.mu(universe.parent(planet)));
		Eclipses.Eclipse found = Eclipses.next(universe, body, ground.face(), ground.at(), now, within);

		if (found == null) {
			source.sendSuccess(() -> Words.command("eclipse.none", Words.time(within)), false);
			return 0;
		}

		source.sendSuccess(() -> Words.sentences(what(found), when(found, now)), false);

		if (skipTo == null) {
			return 1;
		}

		double target = skipTo == EclipseMoment.START ? found.start() : found.peak();

		if (target <= now) {
			source.sendFailure(Words.command(skipTo == EclipseMoment.START ? "eclipse.started" : "eclipse.past_peak"));
			return 0;
		}

		return skip(source, (long) Math.ceil(target - now));
	}

	/** What an eclipse is: what covers what, or goes through whose shadow, and how much of it. */
	private static Component what(Eclipses.Eclipse e) {
		String share = Words.number("%.0f", 100 * e.greatest());

		if (e.kind() == Eclipses.Kind.SOLAR) {
			return e.total() ? Words.command("eclipse.solar.total", e.by().name(), e.of().name())
					: Words.command("eclipse.solar.partial", e.by().name(), share, e.of().name());
		}

		return e.total() ? Words.command("eclipse.lunar.total", e.of().name(), e.by().name())
				: Words.command("eclipse.lunar.partial", e.of().name(), share, e.by().name());
	}

	/** When an eclipse is, counted from now: its start, its total part or its peak, and its end. */
	private static Component when(Eclipses.Eclipse e, long now) {
		Component end = Words.timeLeft(e.end() - now);

		if (e.total()) {
			Component from = Words.timeLeft(e.totalFrom() - now), to = Words.timeLeft(e.totalTo() - now);
			return e.underWay() ? Words.command("eclipse.under_way.total", from, to, end) : Words.command("eclipse.starts.total", Words.timeLeft(e.start() - now), from, to, end);
		}

		if (e.peak() < now) {
			return Words.command("eclipse.under_way.past_peak", end);
		}

		Component peak = Words.timeLeft(e.peak() - now);
		return e.underWay() ? Words.command("eclipse.under_way.partial", peak, end) : Words.command("eclipse.starts.partial", Words.timeLeft(e.start() - now), peak, end);
	}
}
