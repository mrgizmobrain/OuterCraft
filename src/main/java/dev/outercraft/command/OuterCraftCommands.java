package dev.outercraft.command;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.ColumnPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.debug.Costs;
import dev.outercraft.environment.Impacts;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.SealedRooms;
import dev.outercraft.environment.Terraforming;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyArrival;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.Belt;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Eclipses;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.GalacticCenter;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlanetDescription;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.SystemsSent;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * The {@code /oc} command family: tools for getting around and inspecting the universe while the
 * mod is being built.
 *
 * <ul>
 *   <li>{@code /oc where} — which body and frame you are in, your position relative to the body, and how orbital the physics is there</li>
 *   <li>{@code /oc system} — every body: what it circles, how far out, how long a lap takes, how far it is from you</li>
 *   <li>{@code /oc tp <body> [face [x z]|space]} — teleport to a face (its middle, or face coordinates as F3 shows them), or to just above the ceiling (operators only)</li>
 *   <li>{@code /oc tp <cluster|station|satellite> [space]} — teleport into a cluster of the asteroid belt, a space station or a satellite, near its edge, or to space just outside it, moving with it (operators only)</li>
 *   <li>{@code /oc orbit <body> [height]} — put yourself in a circular orbit that many blocks above the ceiling (operators only)</li>
 *   <li>{@code /oc time} — the time of day where you are; {@code /oc time skip <ticks>} and {@code /oc time until <sunrise|noon|sunset|midnight>} move the whole solar system forward (operators only)</li>
 *   <li>{@code /oc eclipse} — the next eclipse seen from where you are; {@code /oc eclipse until <start|peak>} moves the solar system forward to it (operators only)</li>
 *   <li>{@code /oc impact} — calls a meteor down somewhere round you (away from players and bases); {@code /oc impact at <x> <z>} onto that column (operators only)</li>
 *   <li>{@code /oc structures} — lays out OuterCraft's own structures over the player for editing, each with a structure block
 *       set to save it (operators only; see {@link dev.outercraft.worldgen.EditableStructures})</li>
 *   <li>{@code /oc terraform [body]} — how far life grown on a world (the one the player is on, if none is named) has taken it toward breathable air, in
 *       numbers; {@code /oc terraform <body> <percent>} sets it (operators only)</li>
 * </ul>
 */
public final class OuterCraftCommands {
	private static final String SPACE = "space";
	private static final String HOME = "home";

	/** How far outside a cluster's reach {@code /oc tp <cluster> space} puts you, in blocks. */
	private static final int SPACE_GAP = 16;

	/** Default height above the ceiling for {@code /oc orbit}. */
	private static final double DEFAULT_ORBIT_HEIGHT = 32;

	private static final SuggestionProvider<CommandSourceStack> BODY_NAMES = (context, builder) ->
			SharedSuggestionProvider.suggest(Stream.concat(universe(context.getSource()).bodies().stream().map(b -> b.name().toLowerCase(Locale.ROOT)),
					universe(context.getSource()).plots().stream().map(p -> p.name().toLowerCase(Locale.ROOT))), builder);

	/** The stars whose systems can be gone to ({@link Galaxy#reachable}), and home. */
	private static final SuggestionProvider<CommandSourceStack> STAR_NAMES = (context, builder) -> {
		Galaxy galaxy = Galaxy.of(home(context.getSource()));
		return SharedSuggestionProvider.suggest(Stream.concat(Stream.of(HOME), galaxy.names().subList(0, galaxy.reachable()).stream().map(n -> n.toLowerCase(Locale.ROOT))),
				builder);
	};

	private static final SuggestionProvider<CommandSourceStack> FACE_NAMES = (context, builder) ->
			SharedSuggestionProvider.suggest(Stream.concat(Arrays.stream(CubeFace.ALL).map(CubeFace::friendlyName), Stream.of(SPACE)), builder);

	private OuterCraftCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("oc")
				.then(Commands.literal("where").executes(context -> where(context.getSource())))
				.then(Commands.literal("perf")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(context -> perf(context.getSource()))
						.then(Commands.literal("reset").executes(context -> {
							Costs.reset();
							context.getSource().sendSuccess(() -> Component.literal("Counting OuterCraft's costs from now."), false);
							return 1;
						})))
				.then(Commands.literal("system").executes(context -> system(context.getSource())))
				.then(Commands.literal("planet")
						.then(Commands.literal("traits")
								.then(Commands.argument("body", StringArgumentType.word())
										.suggests(BODY_NAMES)
										.executes(OuterCraftCommands::traits))))
				.then(Commands.literal("stars").executes(context -> stars(context.getSource())))
				.then(Commands.literal("go")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("star", StringArgumentType.word())
								.suggests(STAR_NAMES)
								.executes(context -> go(context.getSource(), StringArgumentType.getString(context, "star")))
								.then(Commands.literal("outside").executes(context -> outside(context.getSource(), StringArgumentType.getString(context, "star"))))))
				.then(GalaxyCommands.tree())
				.then(Commands.literal("blackhole")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(context -> blackHole(context.getSource(), 250))
						.then(Commands.argument("distance", DoubleArgumentType.doubleArg(10, 4000))
								.executes(context -> blackHole(context.getSource(), DoubleArgumentType.getDouble(context, "distance"))))
						.then(Commands.literal("space")
								.executes(context -> blackHoleInSpace(context.getSource(), 200_000))
								.then(Commands.argument("distance", DoubleArgumentType.doubleArg(GalacticCenter.HORIZON + 500, 29_000_000))
										.executes(context -> blackHoleInSpace(context.getSource(), DoubleArgumentType.getDouble(context, "distance"))))))
				.then(Commands.literal("tp")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("body", StringArgumentType.word())
								.suggests(BODY_NAMES)
								.executes(context -> teleport(context, CubeFace.POS_Y.friendlyName(), 0, 0))
								.then(Commands.argument("face", StringArgumentType.word())
										.suggests(FACE_NAMES)
										.executes(context -> teleport(context, StringArgumentType.getString(context, "face"), 0, 0))
										.then(Commands.argument("x", IntegerArgumentType.integer())
												.then(Commands.argument("z", IntegerArgumentType.integer())
														.executes(context -> teleport(context, StringArgumentType.getString(context, "face"),
																IntegerArgumentType.getInteger(context, "x"), IntegerArgumentType.getInteger(context, "z"))))))))
				.then(Commands.literal("orbit")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.argument("body", StringArgumentType.word())
								.suggests(BODY_NAMES)
								.executes(context -> orbit(context, DEFAULT_ORBIT_HEIGHT))
								.then(Commands.argument("height", DoubleArgumentType.doubleArg(2, 50000))
										.executes(context -> orbit(context, DoubleArgumentType.getDouble(context, "height"))))))
				.then(Commands.literal("time")
						.executes(context -> time(context.getSource()))
						.then(Commands.literal("skip")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.argument("ticks", IntegerArgumentType.integer(1))
										.executes(context -> skip(context.getSource(), IntegerArgumentType.getInteger(context, "ticks")))))
						.then(Commands.literal("until")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.argument("moment", StringArgumentType.word())
										.suggests((context, builder) -> SharedSuggestionProvider.suggest(MOMENTS.keySet(), builder))
										.executes(context -> until(context.getSource(), StringArgumentType.getString(context, "moment"))))))
				.then(Commands.literal("eclipse")
						.executes(context -> eclipse(context.getSource(), null))
						.then(Commands.literal("until")
								.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
								.then(Commands.literal("start").executes(context -> eclipse(context.getSource(), EclipseMoment.START)))
								.then(Commands.literal("peak").executes(context -> eclipse(context.getSource(), EclipseMoment.PEAK)))))
				.then(Commands.literal("impact")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(context -> impact(context.getSource(), null))
						.then(Commands.literal("at")
								.then(Commands.argument("column", ColumnPosArgument.columnPos())
										.executes(context -> impact(context.getSource(),
												ColumnPosArgument.getColumnPos(context, "column"))))))
				.then(Commands.literal("terraform")
						.executes(context -> terraformHere(context.getSource()))
						.then(Commands.argument("body", StringArgumentType.word())
								.suggests(BODY_NAMES)
								.executes(context -> terraform(context, -1))
								.then(Commands.argument("percent", DoubleArgumentType.doubleArg(0, 100))
										.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
										.executes(context -> terraform(context, DoubleArgumentType.getDouble(context, "percent"))))))
				.then(Commands.literal("room")
						.executes(context -> room(context.getSource())))
				.then(Commands.literal("structures")
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.executes(context -> structures(context.getSource()))));
	}

	/** Lays out OuterCraft's own structures for editing, 30 blocks over the source, along +x. */
	private static int structures(CommandSourceStack source) {
		BlockPos start = BlockPos.containing(source.getPosition()).above(30);
		List<Component> lines = dev.outercraft.worldgen.EditableStructures.layOut(source.getLevel(), start);
		source.sendSuccess(() -> Component.literal("OuterCraft's structures, laid out for editing along +x. Edit one, then press SAVE on the structure block under its corner;"
				+ " this world builds it as saved from then on. Keep within the box; structure void leaves the ground as it is, air cuts into it."), true);
		lines.forEach(line -> source.sendSuccess(() -> line, false));
		return lines.size();
	}

	/** Says what sealed room the player is in, if any (see {@link dev.outercraft.environment.SealedRooms}): its size, plants and air. */
	private static int room(CommandSourceStack source) {
		ServerLevel level = universeLevel(source);
		Entity entity = source.getEntity();

		if (level == null || entity == null) {
			return 0;
		}

		source.sendSuccess(() -> Component.literal(SealedRooms.describe(
				SealedRooms.roomAt(level, BlockPos.containing(entity.getEyePosition())))), false);
		return 1;
	}

	/** Says how far the world the source is on (or over) has been terraformed. */
	private static int terraformHere(CommandSourceStack source) {
		Universe universe = universe(source);
		Frame here = universeLevel(source) == null ? null : universe.frameAt(source.getPosition().x, source.getPosition().y, source.getPosition().z);

		if (here == null || here.isPlot()) {
			source.sendFailure(Component.literal("Not on or over a world: name one, as /oc terraform <body>."));
			return 0;
		}

		return terraform(source, here.body(), -1);
	}

	/** Says how far a world has been terraformed, after setting it to {@code percent} if that is not negative. */
	private static int terraform(CommandContext<CommandSourceStack> context, double percent) {
		CommandSourceStack source = context.getSource();
		ServerLevel level = universeLevel(source);
		BodySpec body = level == null ? null : bodyArgument(context);
		return body == null ? 0 : terraform(source, body, percent);
	}

	private static int terraform(CommandSourceStack source, BodySpec body, double percent) {
		PlanetTraits world = universe(source).traits(body);

		if (!Terraforming.terraformable(world)) {
			source.sendFailure(Component.literal(world == null ? body.name() + " is the star." : world.giant()
					? body.name() + " is a gas giant, with no ground to grow anything on." : body.name() + "'s air is already good to breathe."));
			return 0;
		}

		if (percent >= 0) {
			Terraforming.set(source.getServer(), body, percent / 100);
		}

		source.sendSuccess(() -> Component.literal(terraformed(body)), percent >= 0);
		return 1;
	}

	/** How far life grown on a world has taken it toward breathable air, what its air is now, and what comes next. */
	static String terraformed(BodySpec body) {
		double progress = Terraforming.progress(body), need = Terraforming.treesNeeded(body);
		PlanetTraits world = PlanetTraits.of(body);
		String next = progress >= 1 ? "" : world != null && world.air() != PlanetType.Air.THIN && progress < Terraforming.THIN_AT
				? String.format(Locale.ROOT, "\nThin air at %d%%, %.1f trees' worth more.", Math.round(100 * Terraforming.THIN_AT), (Terraforming.THIN_AT - progress) * need)
				: progress < Terraforming.WET_AT && world != null && !Terraforming.wet(world, progress)
						? String.format(Locale.ROOT, "\nRain from %d%%, %.1f trees' worth more.", Math.round(100 * Terraforming.WET_AT), (Terraforming.WET_AT - progress) * need)
						: String.format(Locale.ROOT, "\nBreathable air at 100%%, %.1f trees' worth more.", (1 - progress) * need);
		return String.format(Locale.ROOT, "%s is %.1f%% terraformed: %.1f of the %.1f grown trees' worth it needs.\n%s%s", body.name(),
				Math.floor(1000 * progress) / 10, Terraforming.grown(body), need, LocalAir.air(body).description(), next);
	}

	/**
	 * Calls a meteor down: somewhere round the player, where a natural one could come down (away from
	 * players and, while the game rule says so, bases), or onto a given column.
	 */
	private static int impact(CommandSourceStack source, net.minecraft.server.level.@Nullable ColumnPos column) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		BlockPos site;

		if (column == null) {
			ServerPlayer player = source.getPlayer();

			if (player == null) {
				source.sendFailure(Component.literal("Give a place: /oc impact at <x> <z>."));
				return 0;
			}

			site = Impacts.pickSite(level, player, level.getRandom());

			if (site == null) {
				source.sendFailure(Component.literal("There is nowhere round here for a meteor to come down: no dry ground on this face away from players and bases."));
				return 0;
			}
		} else {
			site = Impacts.ground(level, column.x(), column.z());

			if (site == null) {
				source.sendFailure(Component.literal("There is no dry ground there for a meteor to come down on."));
				return 0;
			}
		}

		if (!Impacts.start(level, site, level.getRandom())) {
			source.sendFailure(Component.literal("Meteors only come down on the faces of bodies."));
			return 0;
		}

		int distance = (int) Math.round(source.getPosition().distanceTo(Vec3.atCenterOf(site)));
		source.sendSuccess(() -> Component.literal("A meteor is coming down " + distance + " blocks away, at " + site.getX() + ", " + site.getY() + ", " + site.getZ() + "."), true);
		return 1;
	}

	private enum EclipseMoment {
		START, PEAK
	}

	/**
	 * Tells the next eclipse seen from where the command is run (or the one under way), and with a
	 * moment given, moves the solar system forward to its start or its peak.
	 */
	private static int eclipse(CommandSourceStack source, @Nullable EclipseMoment skipTo) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.y, at.z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendFailure(Component.literal("Eclipses are looked for from the ground of a body; in space it is always day."));
			return 0;
		}

		BodySpec body = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		long now = UniverseClock.time(level);
		BodySpec planet = universe.aroundStar(body);
		// Twin planets' eclipses come in two seasons every year, so if there are none in one, there are none.
		double within = (body.isTwin() ? 1 : 2) * planet.orbit().period(GravityField.mu(universe.parent(planet)));
		Eclipses.Eclipse found = Eclipses.next(universe, body, frame.face(), p, now, within);

		if (found == null) {
			source.sendSuccess(() -> Component.literal("No eclipse can be seen from here in the next " + duration(within) + "."), false);
			return 0;
		}

		source.sendSuccess(() -> Component.literal(describe(found, now)), false);

		if (skipTo == null) {
			return 1;
		}

		double target = skipTo == EclipseMoment.START ? found.start() : found.peak();

		if (target <= now) {
			source.sendFailure(Component.literal(skipTo == EclipseMoment.START ? "It has already started." : "It is already past its peak."));
			return 0;
		}

		return skip(source, (long) Math.ceil(target - now));
	}

	/** An eclipse in words, with its times counted from now. */
	private static String describe(Eclipses.Eclipse e, long now) {
		boolean solar = e.kind() == Eclipses.Kind.SOLAR;
		String kind = (e.total() ? "A total " : "A partial ") + (solar ? "solar" : "lunar") + " eclipse: ";
		String what = solar
				? e.by().name() + (e.total() ? " covers all of " : String.format(Locale.ROOT, " covers up to %.0f%% of ", 100 * e.greatest())) + e.of().name() + "."
				: e.of().name() + (e.total() ? " passes right through " : String.format(Locale.ROOT, " goes up to %.0f%% dark in ", 100 * e.greatest()))
						+ e.by().name() + "'s shadow.";
		String when = e.underWay() ? " It is under way" : " It starts in " + soon(e.start() - now);
		String peak = e.total()
				? String.format(Locale.ROOT, ", total from %s to %s from now", soon(e.totalFrom() - now), soon(e.totalTo() - now))
				: e.peak() >= now ? ", at its deepest in " + soon(e.peak() - now) : ", past its deepest";
		return kind + what + when + peak + ", and is over in " + soon(e.end() - now) + ".";
	}

	/** A short wait in words: seconds under two minutes, else as {@link #duration}. */
	private static String soon(double ticks) {
		double seconds = Math.max(0, ticks) / 20;
		return seconds < 120 ? String.format(Locale.ROOT, "%.0f seconds", seconds) : duration(ticks);
	}

	/** Times of day {@code /oc time until} knows, in the game's day ticks. */
	private static final Map<String, Integer> MOMENTS = Map.of(
			"sunrise", SolarTime.SUNRISE, "noon", SolarTime.NOON, "sunset", SolarTime.SUNSET, "midnight", SolarTime.MIDNIGHT);

	/** The time of day where the command is run, and when it next changes between day and night. */
	private static int time(CommandSourceStack source) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		long t = UniverseClock.time(level);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.y, at.z);
		String clock = String.format(Locale.ROOT, " Universe time %d (%d of it skipped by sleeping or commands).", t, UniverseClock.skipped());

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendSuccess(() -> Component.literal("In space it is always day: nothing stands between you and the star." + clock), false);
			return 1;
		}

		BodySpec body = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double now = SolarTime.dayTicks(universe, body, frame.face(), p.x, p.y, p.z, t);
		boolean day = SolarTime.isDay(now);
		double change = SolarTime.ticksUntil(universe, body, frame.face(), p.x, p.y, p.z, t, day ? SolarTime.SUNSET : SolarTime.SUNRISE);
		double dayLength = SolarTime.dayLength(universe, body);
		// A world locked to its star (Phase 8f): its day never ends, nor its night.
		String message = Double.isFinite(dayLength) && Double.isFinite(change)
				? String.format(Locale.ROOT, "%s, %s face: %s, %s. The star %s in %.1f minutes; a whole day here lasts %.1f minutes.%s",
						body.name(), frame.face().friendlyName(), SolarTime.clock(now), day ? "day" : "night", day ? "sets" : "rises", change / 20 / 60, dayLength / 20 / 60, clock)
				: String.format(Locale.ROOT, "%s, %s face: %s, %s. The star never %s here: %s is locked to it, one side always toward it.%s",
						body.name(), frame.face().friendlyName(), SolarTime.clock(now), day ? "day" : "night", day ? "sets" : "rises", body.name(), clock);
		source.sendSuccess(() -> Component.literal(message), false);
		return (int) now;
	}

	/** Moves the whole solar system forward in time. */
	private static int skip(CommandSourceStack source, long ticks) {
		if (universeLevel(source) == null) {
			return 0;
		}

		UniverseClock.skip(source.getServer(), ticks);
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Moved the solar system %d ticks (%.1f minutes) forward.", ticks, ticks / 20.0 / 60)), true);
		time(source);
		return 1;
	}

	/** Moves the whole solar system forward until it is the given time of day where the command is run. */
	private static int until(CommandSourceStack source, String moment) {
		ServerLevel level = universeLevel(source);
		Integer target = MOMENTS.get(moment.toLowerCase(Locale.ROOT));

		if (level == null) {
			return 0;
		}

		if (target == null) {
			source.sendFailure(Component.literal("Unknown time '" + moment + "'. Use sunrise, noon, sunset or midnight."));
			return 0;
		}

		Universe universe = universe(source);
		Vec3 at = source.getPosition();
		Frame frame = universe.frameAt(at.x, at.y, at.z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			source.sendFailure(Component.literal("The time of day only changes on the ground; in space it is always day."));
			return 0;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		double wait = SolarTime.ticksUntil(universe, frame.body(), frame.face(), p.x, p.y, p.z, UniverseClock.time(level), target);

		if (!Double.isFinite(wait)) {
			source.sendFailure(Component.literal("The time of day never changes here: " + frame.body().name() + " is locked to its star, one side always toward it."));
			return 0;
		}

		return skip(source, (long) Math.ceil(wait) + 1);
	}

	/** The star system the command's source is in (home's if it is in none). */
	private static Universe universe(CommandSourceStack source) {
		Universe home = home(source);
		Frame frame = home.frameAt(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		return frame == null ? home : home.own(frame.body());
	}

	/** The home system of the galaxy the command's source is in (Phase 7f). */
	private static Universe home(CommandSourceStack source) {
		ServerLevel level = galaxyLevel(source);
		return UniverseDimension.universe(level != null ? level : source.getServer().overworld());
	}

	/** The universe level of the galaxy the command's source is in, or null in a world not OuterCraft's. */
	private static @Nullable ServerLevel galaxyLevel(CommandSourceStack source) {
		return GalaxyWorlds.level(source.getServer(), Galaxies.number(source.getLevel()),
				Galaxies.Part.UNIVERSE);
	}

	/** Takes the player to another star's system (by its star's name), or home: to the top of its most temperate planet. */
	/** To the Nether's band, so far from the black hole toward home's gateway, facing it. */
	static int blackHole(CommandSourceStack source, double distance) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		int galaxy = Galaxies.number(source.getLevel());
		ServerLevel nether = GalaxyWorlds.level(source.getServer(), galaxy, Galaxies.Part.NETHER);
		ServerLevel stars = galaxyLevel(source);

		if (nether == null || stars == null || !UniverseDimension.is(stars)) {
			source.sendFailure(Component.literal("There is no Nether in this world."));
			return 0;
		}

		NetherGateways gateways = NetherGateways.of(UniverseDimension.universe(stars));
		Vector3dc hole = gateways.blackHole();
		Vector3d home = gateways.place(0, new Vector3d());
		Vector3d back = new Vector3d(home.x - hole.x(), 0, home.z - hole.z()).normalize();
		double x = hole.x() + back.x * distance, z = hole.z() + back.z * distance;
		float yaw = (float) Math.toDegrees(Math.atan2(back.x, -back.z));
		player.teleportTo(nether, x, hole.y(), z, Set.of(), yaw, 0, true);
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%.0f blocks from the black hole, %.0f from home's gateway", distance, Math.hypot(x - home.x, z - home.z))), false);
		return 1;
	}

	/**
	 * Out between the stars, so far from the galaxy's black hole (see GalacticCenter), toward home's star, facing it, at
	 * rest.
	 */
	private static int blackHoleInSpace(CommandSourceStack source, double distance) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Interstellar map = Interstellar.of(UniverseDimension.universe(level));
		Vector3dc hole = map.blackHole();
		Vector3d back = map.place(0, new Vector3d()).sub(hole).normalize();
		double rho = distance;
		double x = hole.x() + back.x * rho, y = hole.y() + back.y * rho, z = hole.z() + back.z * rho;
		float yaw = (float) Math.toDegrees(Math.atan2(back.x, -back.z)), pitch = (float) Math.toDegrees(Math.asin(back.y));
		player.teleportTo(level, x, y - player.getBbHeight() / 2, z, Set.of(), yaw, pitch, true);
		player.setDeltaMovement(Vec3.ZERO);
		player.connection.send(new ClientboundSetEntityMotionPacket(player));
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%,.0f blocks from the black hole", distance)), false);
		return 1;
	}

	static int go(CommandSourceStack source, String name) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe home = home(source), system;

		if (name.equalsIgnoreCase(HOME)) {
			system = home;
		} else {
			Galaxy galaxy = Galaxy.of(home);
			int number = galaxy.byName(name);

			if (number < 0) {
				source.sendFailure(Component.literal("No star is called '" + name + "'. /oc stars lists the nearest."));
				return 0;
			}

			system = home.systemFor(number);

			if (system == null) {
				source.sendFailure(Component.literal(galaxy.name(number) + " is only in the sky: just the stars round home, those that can be flown to, are systems to go to."));
				return 0;
			}
		}

		// Its client is told what the system is before it gets there.
		SystemsSent.tell(player, system);
		BodySpec arrival = system.body(SystemGenerator.arrival(system));
		String star = system.star().name();

		if (arrival.isStar()) {
			spaceAbove(source, player, level, arrival);
		} else {
			int[] dry = dryLanding(arrival);
			land(source, player, level, arrival, CubeFace.POS_Y, dry[0], dry[1]);
		}

		if (!system.isHome()) {
			Galaxy.StarSystem catalog = system.starSystem();
			source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "%s: %s, %.0f light-years from home. Its edge is %s blocks out from it; /oc go home to come back.",
					star, kindName(catalog.kind()), lightYears(Galaxy.of(home).home(), catalog), blocks(home.geometry().spaceRadius()))), false);
		}

		// Where it has come down, in a sentence from its traits.
		if (!arrival.isStar() && generated(system, arrival, system.traits(arrival))) {
			PlanetTraits world = system.traits(arrival);
			BodySpec twin = system.twin(arrival);
			source.sendSuccess(() -> Component.literal(arrival.name() + " is " + PlanetDescription.phrase(world) + ". "
					+ PlanetDescription.sentence(world) + (twin == null ? "" : " Its twin, " + twin.name() + ", never sets on this side of it.")), false);
		}

		return 1;
	}

	/**
	 * Where on a body's top face to arrive: its middle if that is dry land, otherwise the nearest dry spot found
	 * going outward from it (the middle if there is none).
	 */
	private static int[] dryLanding(BodySpec body) {
		return GalaxyArrival.dryLanding(body);
	}

	/**
	 * Puts the player out between the stars (Phase 7c), just outside a star's sphere (the way into its system), at rest
	 * and facing it: on the side toward home, or for home's own star, toward the galaxy's center.
	 */
	private static int outside(CommandSourceStack source, String name) throws CommandSyntaxException {
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe home = home(source);
		Interstellar map = Interstellar.of(home);
		int number = name.equalsIgnoreCase(HOME) ? 0 : map.galaxy().byName(name);

		if (number < 0) {
			source.sendFailure(Component.literal("No star is called '" + name + "'. /oc stars lists the nearest."));
			return 0;
		}

		if (!map.reachable(number)) {
			source.sendFailure(Component.literal(map.galaxy().name(number) + " is only in the sky: just the stars round home can be flown to."));
			return 0;
		}

		Vector3d place = map.place(number, new Vector3d());
		Vector3d toward = number == 0 ? map.toWorld(new Vector3d(), new Vector3d()) : map.place(0, new Vector3d());
		Vector3d out = toward.sub(place).normalize();
		Vector3d at = new Vector3d(place).fma(map.edge() + 64, out);
		float yaw = (float) Math.toDegrees(Math.atan2(out.x, -out.z)), pitch = (float) Math.toDegrees(Math.asin(out.y));
		player.teleportTo(level, at.x, at.y, at.z, Set.of(), yaw, pitch, true);
		player.setDeltaMovement(Vec3.ZERO);
		player.connection.send(new ClientboundSetEntityMotionPacket(player));
		String star = map.galaxy().name(number);
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Between the stars, %d blocks outside %s's sphere; fly into it to go into its system.", 64, star)),
				true);
		return 1;
	}

	/** Where the command's source is in the galaxy (parsecs, its axes): out between the stars, its place; in a system, its star's. */
	private static Vector3d galaxyPlace(CommandSourceStack source) {
		Vec3 at = source.getPosition();

		if (Interstellar.isIn(at.x, at.y, at.z)) {
			return Interstellar.of(home(source)).galaxyAt(at.x, at.y, at.z, new Vector3d());
		}

		return universe(source).starSystem().position(new Vector3d());
	}

	/** Lists the stars nearest the system the player is in: their kind, how far, and whether they can be gone to. */
	private static int stars(CommandSourceStack source) {
		if (universeLevel(source) == null) {
			return 0;
		}

		Universe here = universe(source), home = home(source);
		Galaxy galaxy = Galaxy.of(home);
		Interstellar map = Interstellar.of(home);
		Vec3 position = source.getPosition();
		boolean between = Interstellar.isIn(position.x, position.y, position.z) && map.within(position.x, position.y, position.z) < 0;
		Vector3d at = galaxyPlace(source);
		int own = between ? -1 : here.starSystem().index();
		List<Galaxy.StarSystem> nearest = galaxy.systems().stream().filter(s -> s.index() != own)
				.sorted(Comparator.comparingDouble(s -> s.position(new Vector3d()).distance(at))).limit(12).toList();
		String where = between ? "you" : here.star().name();
		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "The stars nearest %s (of %,d; /oc go <star> to go):", where, galaxy.systems().size()))
				.withStyle(ChatFormatting.GRAY), false);

		for (Galaxy.StarSystem star : nearest) {
			Universe system = map.reachable(star.index()) ? home.systemFor(star.index()) : null;
			String planets = system == null ? "only in the sky" : system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count() + " planets"
					+ (system.bodies().stream().anyMatch(BodySpec::isTwin) ? " (two of them twins)" : "");
			double parsecs = star.position(new Vector3d()).distance(at);
			String reach = map.reachable(star.index()) ? String.format(Locale.ROOT, ", %,.0f blocks to its system", Math.max(0, parsecs * map.blocksPerParsec() - map.edge()))
					: "";
			String line = String.format(Locale.ROOT, "%s: %s, %.1f light-years, %s%s", galaxy.name(star.index()), kindName(star.kind()), 3.2616 * parsecs, planets,
					reach);
			source.sendSuccess(() -> Component.literal(line).withStyle(system == null ? ChatFormatting.DARK_GRAY : ChatFormatting.WHITE), false);
		}

		return nearest.size();
	}

	private static double lightYears(Galaxy.StarSystem a, Galaxy.StarSystem b) {
		return 3.2616 * a.position(new Vector3d()).distance(b.position(new Vector3d()));
	}

	private static String kindName(Galaxy.Kind kind) {
		return kind.withArticle();
	}

	/** The universe dimension, or {@code null} (after telling the player) if this world is not an OuterCraft one. */
	static ServerLevel universeLevel(CommandSourceStack source) {
		ServerLevel overworld = source.getServer().overworld();

		if (!(overworld.getChunkSource().getGenerator() instanceof UniverseChunkGenerator)) {
			source.sendFailure(Component.literal("This world was not created with the OuterCraft Universe world type."));
			return null;
		}

		// The galaxy's the source is in (Phase 7f).
		ServerLevel own = galaxyLevel(source);
		return own != null ? own : overworld;
	}

	/** The body named by the command's "body" argument, or {@code null} after telling the player it does not exist. */
	private static BodySpec bodyArgument(CommandContext<CommandSourceStack> context) {
		String name = StringArgumentType.getString(context, "body");
		BodySpec body = universe(context.getSource()).byName(name).orElse(null);

		if (body == null) {
			context.getSource().sendFailure(Component.literal("Unknown body '" + name + "'."));
		}

		return body;
	}

	private static int teleport(CommandContext<CommandSourceStack> context, String faceName, int x, int z) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);
		OrbitingPlot cluster = level == null ? null : universe(source).plotByName(StringArgumentType.getString(context, "body")).orElse(null);

		if (cluster != null && faceName.equalsIgnoreCase(SPACE)) {
			// In the space of the body it goes round, a little outside its reach, moving with it, facing its middle.
			BodySpec parent = universe(source).body(cluster.parent());
			double t = UniverseClock.time(level);
			Vector3d where = cluster.offset(parent, t, new Vector3d()).add(-(cluster.reach() + SPACE_GAP), 0, 0);
			Vector3d speed = cluster.velocity(parent, t, new Vector3d());
			parent.spaceTransform().bodyToPlot(where, where);
			player.teleportTo(level, where.x, where.y, where.z, Set.of(), -90, 0, true);
			player.setDeltaMovement(speed.x, speed.y, speed.z);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
			source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Teleported to space %d blocks from %s's reach, moving with it at %.2f blocks a tick.",
					SPACE_GAP, cluster.name(), speed.length())), true);
			return 1;
		}

		if (cluster != null) {
			// Just inside its reach, at rest beside it, facing its middle.
			FaceTransform middle = cluster.transform();
			double out = (cluster.buildRadius() + cluster.reach()) / 2.0;
			player.teleportTo(level, middle.originX() - out + 0.5, middle.originY() + 0.5, middle.originZ() + 0.5, Set.of(), -90, 0, true);
			player.setDeltaMovement(Vec3.ZERO);
			player.connection.send(new ClientboundSetEntityMotionPacket(player));
			source.sendSuccess(() -> Component.literal("Teleported to " + cluster.name() + (cluster.built() ? " (weightless)." : ", a cluster of the asteroid belt (weightless).")), true);
			return 1;
		}

		BodySpec body = level == null ? null : bodyArgument(context);

		if (body == null) {
			return 0;
		}

		if (faceName.equalsIgnoreCase(SPACE) || body.isStar()) {
			return spaceAbove(source, player, level, body);
		}

		CubeFace face = CubeFace.parse(faceName);

		if (face == null) {
			source.sendFailure(Component.literal("Unknown face '" + faceName + "'. Use top, bottom, east, west, south, north or space."));
			return 0;
		}

		return land(source, player, level, body, face, x, z);
	}

	/**
	 * Straight above the middle of a body's top face, a little outside the ceiling (or, for a star, well clear of its
	 * heat). From here you fall back slowly.
	 */
	private static int spaceAbove(CommandSourceStack source, ServerPlayer player, ServerLevel level, BodySpec body) {
		FaceTransform space = body.spaceTransform();
		double height = body.isStar() ? body.scorchRadius() * 2 : body.ceilingRadius() + 16;
		player.teleportTo(level, space.originX() + 0.5, space.originY() + height, space.originZ() + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
		player.setDeltaMovement(Vec3.ZERO);
		player.connection.send(new ClientboundSetEntityMotionPacket(player));
		source.sendSuccess(() -> Component.literal("Teleported to space above " + body.name() + "."), true);
		return 1;
	}

	/** On a body's face, at face coordinates x, z (the middle is 0, 0). */
	private static int land(CommandSourceStack source, ServerPlayer player, ServerLevel level, BodySpec body, CubeFace face, int x, int z) {
		// Face coordinates: the middle of the face is (0, 0), the same as the F3 screen shows.
		if (Math.abs(x) >= body.halfWidth() || Math.abs(z) >= body.halfWidth()) {
			source.sendFailure(Component.literal(body.name() + "'s faces run from -" + body.halfWidth() + " to " + (body.halfWidth() - 1) + "."));
			return 0;
		}

		// Stand on the ground, or on the water if it is a lake (moons hold none).
		FaceTransform transform = body.faceTransform(face);
		int ground = PlanetTerrain.of(body).groundOffset(face, x, z);
		int y = PlotLayout.SURFACE_Y + (PlanetTerrain.of(body).hasSeas() ? Math.max(ground, PlanetTerrain.SEA_LEVEL_OFFSET) : ground);
		int px = transform.originX() + x, pz = transform.originZ() + z;

		// A tree (or anything else) standing there: land on top of it instead of inside it.
		if (!level.getBlockState(new BlockPos(px, y, pz)).canBeReplaced() || !level.getBlockState(new BlockPos(px, y + 1, pz)).canBeReplaced()) {
			y = level.getHeight(Heightmap.Types.MOTION_BLOCKING, px, pz);
		}

		player.teleportTo(level, px + 0.5, y, pz + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);

		String where = x == 0 && z == 0 ? "" : " at " + x + ", " + z;
		source.sendSuccess(() -> Component.literal("Teleported to " + body.name() + ", " + face.friendlyName() + " face" + where + "."), true);
		return 1;
	}

	/**
	 * Puts the player on the body's east side, above the ceiling, moving south at exactly the speed
	 * that keeps a circle: an orbit around the body's vertical axis, facing the way they are going.
	 */
	private static int orbit(CommandContext<CommandSourceStack> context, double height) throws CommandSyntaxException {
		CommandSourceStack source = context.getSource();
		ServerPlayer player = source.getPlayerOrException();
		ServerLevel level = universeLevel(source);
		BodySpec body = level == null ? null : bodyArgument(context);

		if (body == null) {
			return 0;
		}

		// Round the star, the height counts from where its heat stops, not from its (meaningless) ceiling.
		double radius = (body.isStar() ? body.scorchRadius() : body.ceilingRadius()) + height;

		if (radius > Universe.influenceRadius(body) - 16) {
			source.sendFailure(Component.literal("That is outside " + body.name() + "'s reach (" + Math.round(Universe.influenceRadius(body)) + " blocks from its center)."));
			return 0;
		}
		double speed = GravityField.circularSpeed(body, radius);
		FaceTransform space = body.spaceTransform();

		// Creative flight ignores gravity, so an orbit needs it switched off.
		if (player.getAbilities().flying) {
			player.getAbilities().flying = false;
			player.onUpdateAbilities();
		}

		player.teleportTo(level, space.originX() + radius, space.originY(), space.originZ(), Set.of(), 0, 0, true);
		player.setDeltaMovement(0, 0, speed);
		// Players move themselves; the speed has to be sent to the client to take effect.
		player.connection.send(new ClientboundSetEntityMotionPacket(player));

		String message = String.format(Locale.ROOT, "Orbiting %s %.0f blocks from its center at %.1f blocks a second; one lap takes %.0f seconds.",
				body.name(), radius, speed * 20, GravityField.period(body, radius) / 20);
		source.sendSuccess(() -> Component.literal(message), true);
		return 1;
	}

	/**
	 * The system, a block per body: its name (hover over it for the details), then a line of short
	 * facts. Planets come in order out from the star, each with its moons under it, and the belts last.
	 * Chat's letters are not all the same width, so the facts are a list rather than columns.
	 */
	private static int system(CommandSourceStack source) {
		ServerLevel level = universeLevel(source);

		if (level == null) {
			return 0;
		}

		Universe universe = universe(source);
		double t = UniverseClock.time(level);
		Frame here = universe.frameAt(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		Vector3d you = new Vector3d();

		if (here != null) {
			Vector3d p = here.plotToSpace(new Vector3d(source.getPosition().x, source.getPosition().y, source.getPosition().z), t, new Vector3d());
			universe.stateOf(here.body(), t, you, null);
			you.add(p);
		}

		source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "World size %sx: orbits, trips and years take about %.1fx as long as at 1x. Hover over a name for more.",
				new BigDecimal(universe.scale()).stripTrailingZeros().toPlainString(), WorldScale.speed(universe.scale()))).withStyle(ChatFormatting.GRAY), false);
		Vector3d from = here == null ? null : you;
		BodySpec star = universe.star();
		sendBody(source, universe, star, here, from, t);
		Comparator<BodySpec> outward = Comparator.comparingDouble(b -> b.orbit().semiMajorAxis());
		// Twin planets go round the star as one, so stand together, the first first.
		Comparator<BodySpec> byYear = Comparator.<BodySpec, BodySpec>comparing(universe::aroundStar, outward).thenComparing(BodySpec::isSecondTwin);

		for (BodySpec planet : universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).sorted(byYear).toList()) {
			if (!planet.isSecondTwin()) {
				source.sendSuccess(Component::empty, false);
			}

			sendBody(source, universe, planet, here, from, t);

			for (BodySpec moon : universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.MOON && planet.equals(universe.parent(b))).sorted(outward).toList()) {
				sendBody(source, universe, moon, here, from, t);
			}
		}

		for (Belt belt : universe.belts()) {
			source.sendSuccess(Component::empty, false);
			BodySpec around = universe.body(belt.parent());
			List<OrbitingPlot> clusters = universe.plots().stream().filter(p -> p.name().startsWith(belt.name() + "-")).toList();
			OrbitingPlot nearest = null;
			double nearestDistance = Double.POSITIVE_INFINITY;

			for (OrbitingPlot cluster : clusters) {
				Vector3d where = new Vector3d();
				universe.stateOf(cluster, t, where, null);

				if (here != null && where.distance(you) < nearestDistance) {
					nearestDistance = where.distance(you);
					nearest = cluster;
				}
			}

			boolean inIt = here != null && here.isPlot() && clusters.contains(here.plot());
			String lap = duration(2 * Math.PI * Math.sqrt(Math.pow(belt.radius(), 3) / GravityField.mu(around)));
			Component details = Component.literal(String.format(Locale.ROOT, "Asteroids round %s, %s blocks out, a lap every %s.%nIts clusters are weightless rock with richer ore, ice and geodes;%nreach one with /oc tp <cluster>.",
					around.name(), blocks(belt.radius()), lap));
			String toNearest = nearest == null || !mayTeleport(source) ? null : "/oc tp " + nearest.name();
			source.sendSuccess(() -> nameLine(belt.name() + " Belt", ChatFormatting.YELLOW, details, inIt, 0, toNearest), false);
			List<String> what = List.of("asteroid belt", clusters.size() + " clusters in " + belt.lanes() + (belt.lanes() == 1 ? " lane" : " lanes"));
			List<String> where = List.of(blocks(belt.radius()) + " out", "lap " + shortDuration(2 * Math.PI * Math.sqrt(Math.pow(belt.radius(), 3) / GravityField.mu(around))));
			source.sendSuccess(() -> factsLine(what, 0), false);
			source.sendSuccess(() -> factsLine(where, 0), false);

			if (nearest != null) {
				String closest = "nearest " + nearest.name() + ", " + blocks(nearestDistance) + " from you";
				source.sendSuccess(() -> factsLine(List.of(closest), 0), false);
			}
		}

		return universe.bodies().size();
	}

	/**
	 * One body's lines: its name (with the details on hover), then two short lines of facts: what it is
	 * (kind, size, gravity, day), and where (how far out, its year or month, how far from you); for one of
	 * twin planets a third, about the pair. Short enough not to wrap in chat at its usual width.
	 */
	private static void sendBody(CommandSourceStack source, Universe universe, BodySpec body, @Nullable Frame here, @Nullable Vector3d you, double t) {
		Vector3d where = new Vector3d();
		universe.stateOf(body, t, where, null);
		int indent = body.kind() == BodySpec.Kind.MOON ? 1 : 0;
		boolean yours = here != null && !here.isPlot() && here.body().equals(body);
		List<String> facts = new ArrayList<>(), place = new ArrayList<>(), pair = new ArrayList<>();
		StringBuilder details = new StringBuilder();
		String across = String.format(Locale.ROOT, "%,d across", 2 * body.halfWidth());

		if (body.isStar()) {
			facts.add("star");
			facts.add(across);
			facts.add("turns every " + shortDuration(body.spin().period()));
			details.append(String.format(Locale.ROOT, "%s, the star, %,d blocks across. It turns once every %s.%nIt scorches within %s blocks of its center and burns within %s.",
					body.name(), 2 * body.halfWidth(), duration(body.spin().period()), blocks(body.scorchRadius()), blocks(body.burnRadius())));
		} else {
			boolean moon = body.kind() == BodySpec.Kind.MOON;
			// What goes round the star: a planet, or of twins the pair, on its first's orbit.
			BodySpec round = moon ? body : universe.aroundStar(body), parent = universe.parent(round), twin = universe.twin(body);
			double gravity = BodyGravity.factor(body);
			double lapTicks = round.orbit().period(GravityField.mu(parent));
			String lap = duration(lapTicks);
			PlanetTraits world = universe.traits(body);
			PlanetType type = world.type();
			double terraformed = Terraforming.progress(body);
			facts.add(type.friendlyName() + ", " + LocalAir.air(body).shortName());

			if (terraformed > 0) {
				facts.add((int) Math.floor(100 * terraformed) + "% terraformed");
			}

			// A desert's weather, until life grown there makes enough air for rain.
			String weather = Terraforming.wet(world, terraformed) ? "now it rains." : "never rain or snow, but dust storms.";

			facts.add(String.format(Locale.ROOT, "gravity %.2f g", gravity));
			double dayLength = SolarTime.dayLength(universe, body);
			facts.add(moon ? "faces " + parent.name() : Double.isFinite(dayLength) ? "day " + shortDuration(dayLength) : "faces " + parent.name());
			place.add(across);
			place.add(blocks(round.orbit().semiMajorAxis()) + " out");
			place.add((moon ? "month " : "year ") + shortDuration(lapTicks));
			// A world made by the generator (Phase 8) is told by its traits; the named types' own worlds as before.
			boolean generated = generated(universe, body, world);
			String what = generated ? PlanetDescription.phrase(world)
					: ("aeiou".indexOf(type.friendlyName().charAt(0)) >= 0 ? "an " : "a ") + type.friendlyName();
			String life = generated ? " " + PlanetDescription.sentence(world) : world.livesBelow() ? " Nothing lives on its surface, freezing cold and swept by blizzards; deep below are warm,\ngreen caverns and a buried sea, with sunken treasure and an ocean monument."
					: type == PlanetType.GAS_GIANT
							? " Its clouds are powder snow, which only leather boots walk on; under them is a deep sky\nwhere squid swim in the gas, with islands rich in ore (netherite deep down), the deepest rooted\nthrough a sea of lava in a core rich in metal, with caves of lava."
					: type == PlanetType.HOTHOUSE
							? " Nothing lives on its surface, a red waste with seas of lava under a thick haze,\nand volcanoes with lakes of lava that erupt now and then; deep below are sulfur caves,\nwhere monsters breathe the fumes."
					: type == PlanetType.ICY_MOON
							? " Young ice crossed by brown cracks, over a hidden ocean with warm vents, prismarine\nand ore on its floor and glow squid in the dark; geysers on the cracks erupt now and then,\nthrowing whatever is over them off the moon."
					: type == PlanetType.VOLCANIC_MOON
							? " Plains of sulfur in every shade, and volcanoes with lakes of lava that erupt now and\nthen, throwing bombs of magma; gold and obsidian on their slopes, ancient debris deep\nunder the biggest."
					: type == PlanetType.SCORCHED
							? " Nothing lives there. Its star has baked it bare, and craters cover it;\nit is rich in metal, with ancient debris deep down."
					: type == PlanetType.DESERT
							? (PlanetClimate.of(universe, body).baseTemperature() < 0
									? " Dry and cold, mostly rusty ground; sand and dunes where it is warmest,\nice caps at its poles; " + weather + " Rich in gold and iron."
									: " Dry and hot: sand, dunes and badlands, ice caps at its poles;\n" + weather + " Rich in gold and iron.")
					: type == PlanetType.OCEAN
							? " Nearly all deep sea, its land in archipelagos; frozen seas at its poles,\nwarm ones round its equator, ore nodules on the deep sea floor, and flooded caves."
					: world.lifeless() ? " Nothing lives there." : "";
			details.append(String.format(Locale.ROOT, "%s, %s round %s, %,d blocks across.%n%s%s%nGravity %.2f times the game's own.%n", body.name(), what,
					parent.name(), 2 * body.halfWidth(), LocalAir.air(body).description(), life, gravity));

			if (terraformed > 0) {
				details.append(String.format(Locale.ROOT, "Life grown there has taken it %d%% of the way to breathable air.\n", (int) Math.floor(100 * terraformed)));
			}

			if (twin != null) {
				BodySpec second = body.isSecondTwin() ? body : twin;
				double apart = second.orbit().semiMajorAxis();
				pair.add("twin of " + twin.name());
				pair.add(blocks(apart) + " apart");
				pair.add("always face to face");
				details.append(String.format(Locale.ROOT, "It and its twin %s circle each other, %s blocks apart, once every %s,%neach always showing the other the same side.%n", twin.name(),
						blocks(apart), duration(second.orbit().period(universe.orbitMu(second)))));
				details.append(String.format(Locale.ROOT, "%s's pull is felt here too: now %.2f g in the middle of the side under it, %.2f g on the far side.%n", twin.name(),
						gravity - BodyGravity.lift(universe, body, new Vector3d(0, body.halfWidth(), 0), CubeFace.POS_Y, t),
						gravity - BodyGravity.lift(universe, body, new Vector3d(0, -body.halfWidth(), 0), CubeFace.NEG_Y, t)));
			}

			details.append(String.format(Locale.ROOT, "%s %s blocks from %s (%s to %s), a lap every %s.%n", twin == null ? "Orbits" : "Together they orbit",
					blocks(round.orbit().semiMajorAxis()), parent.name(), blocks(round.orbit().periapsis()), blocks(round.orbit().apoapsis()), lap));
			details.append(moon ? "It keeps the same face toward " + parent.name() + ", so its day is its month.\n"
					: Double.isFinite(SolarTime.dayLength(universe, body)) ? "A day lasts " + duration(SolarTime.dayLength(universe, body)) + ".\n"
					: "It keeps the same face toward " + parent.name() + ": endless day on one side, endless night on the other.\n");
			details.append(String.format(Locale.ROOT, "Its gravity rules within %s blocks of its center;%na low orbit, just above its ceiling %s out, goes %.1f blocks a second.",
					blocks(Universe.influenceRadius(body)), blocks(body.ceilingRadius()), GravityField.lowOrbitSpeed(body) * 20));
		}

		if (you != null) {
			place.add(blocks(where.distance(you)) + " from you");
		}

		Component hover = Component.literal(details.toString());
		ChatFormatting color = body.isStar() ? ChatFormatting.GOLD : body.kind() == BodySpec.Kind.MOON ? ChatFormatting.GRAY : ChatFormatting.AQUA;
		source.sendSuccess(() -> nameLine(body.name(), color, hover, yours, indent, mayTeleport(source) ? "/oc tp " + body.name() : null), false);
		source.sendSuccess(() -> factsLine(facts, indent), false);

		if (!place.isEmpty()) {
			source.sendSuccess(() -> factsLine(place, indent), false);
		}

		if (!pair.isEmpty()) {
			source.sendSuccess(() -> factsLine(pair, indent), false);
		}
	}

	/** Whether a body is told by its traits ({@link dev.outercraft.universe.PlanetDescription}): a planet the generator made, not a giant or Cradle. */
	private static boolean generated(Universe universe, BodySpec body, PlanetTraits world) {
		return universe.rules() >= SystemGenerator.RULES_TRAITS && body.kind() == BodySpec.Kind.PLANET && !body.isCradle() && !world.giant();
	}

	/** {@code /oc planet traits <body>}: a world's traits, one to a line (for testing the generator). */
	private static int traits(CommandContext<CommandSourceStack> context) {
		BodySpec body = bodyArgument(context);

		if (body == null) {
			return 0;
		}

		Universe universe = universe(context.getSource());

		if (body.isStar()) {
			context.getSource().sendFailure(Component.literal(body.name() + " is the star; only planets and moons have traits."));
			return 0;
		}

		PlanetTraits world = universe.traits(body);
		context.getSource().sendSuccess(() -> Component.literal(body.name() + ":").withStyle(ChatFormatting.AQUA), false);

		for (String line : PlanetDescription.lines(world)) {
			context.getSource().sendSuccess(() -> Component.literal("  " + line), false);
		}

		return 1;
	}

	/** A number of game ticks briefly: minutes ("12.3 min"), or hours once more than two ("15.2 h"). */
	private static String shortDuration(double ticks) {
		double minutes = ticks / 20 / 60;

		if (!Double.isFinite(minutes)) {
			return "never";
		}

		return minutes < 120 ? String.format(Locale.ROOT, "%.1f min", minutes) : String.format(Locale.ROOT, "%.1f h", minutes / 60);
	}

	/** A body's name in its color, with its details on hover, and a marker if you are there. */
	/**
	 * A name in {@code /oc system}'s list, its details on hover; with {@code teleport} (for those who may use {@code /oc tp}:
	 * asked for on 2026-12-21), clicked it runs that command, taking them there.
	 */
	private static Component nameLine(String name, ChatFormatting color, Component details, boolean youAreHere, int indent, @Nullable String teleport) {
		Component hover = teleport == null ? details : Component.empty().append(details).append(Component.literal("\nClick to teleport there.").withStyle(ChatFormatting.GREEN));
		MutableComponent line = Component.literal("   ".repeat(indent))
				.append(Component.literal(name).withStyle(style -> {
					style = style.withColor(color).withBold(true).withHoverEvent(new HoverEvent.ShowText(hover));
					return teleport == null ? style : style.withClickEvent(new ClickEvent.RunCommand(teleport));
				}));

		if (youAreHere) {
			line.append(Component.literal("  ← you are here").withStyle(ChatFormatting.GREEN));
		}

		return line;
	}

	/** Whether the source may teleport by {@code /oc tp} (cheats on, or an operator). */
	private static boolean mayTeleport(CommandSourceStack source) {
		return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source);
	}

	/** A body's short facts, indented under its name and set apart by dots. */
	private static Component factsLine(List<String> facts, int indent) {
		MutableComponent line = Component.literal("   ".repeat(indent + 1));

		for (int i = 0; i < facts.size(); i++) {
			if (i > 0) {
				line.append(Component.literal("  ·  ").withStyle(ChatFormatting.DARK_GRAY));
			}

			line.append(Component.literal(facts.get(i)).withStyle(ChatFormatting.WHITE));
		}

		return line;
	}

	/** A distance in blocks, with thousands set apart. */
	private static String blocks(double distance) {
		return String.format(Locale.ROOT, "%,.0f", distance);
	}

	/** A number of game ticks as minutes, or hours once it is more than two. */
	private static String duration(double ticks) {
		double minutes = ticks / 20 / 60;

		if (!Double.isFinite(minutes)) {
			return "never";
		}

		return minutes < 120 ? String.format(Locale.ROOT, "%.1f minutes", minutes) : String.format(Locale.ROOT, "%.1f hours", minutes / 60);
	}

	/**
	 * The server's load (the performance pass, 2026-12-19): its tick time, and since the last {@code /oc perf reset}
	 * OuterCraft's hooks' share of it and the traffic each way (only to a real connection: a single-player game's own
	 * is not sent as bytes). Also written to the log.
	 */
	private static int perf(CommandSourceStack source) {
		MinecraftServer server = source.getServer();
		String text = perfReport(server);
		OuterCraft.LOGGER.info("{}", text);
		source.sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	/** The server's load as {@code /oc perf} reports it. */
	public static String perfReport(MinecraftServer server) {
		long[] ticks = server.getTickTimesNanos();
		long worst = 0;

		for (long tick : ticks) {
			worst = Math.max(worst, tick);
		}

		// The entities in each level, most of a kind first (a pile of items or falling blocks is a load of its own).
		StringBuilder entities = new StringBuilder();

		for (ServerLevel level : server.getAllLevels()) {
			Map<String, Integer> kinds = new HashMap<>();
			int all = 0;

			for (Entity entity : level.getAllEntities()) {
				kinds.merge(EntityType.getKey(entity.getType()).getPath(), 1, Integer::sum);
				all++;
			}

			if (all > 0) {
				entities.append(String.format(Locale.ROOT, "%n    %s: %d", level.dimension().identifier(), all));
				kinds.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
						.forEach(kind -> entities.append(", ").append(kind.getValue()).append(' ').append(kind.getKey()));
			}
		}

		return String.format(Locale.ROOT, "Server: %.2f ms a tick on average, %.2f ms at worst over the last %d ticks; over %.0f s, OuterCraft's hooks:%s%nEntities:%s%nTraffic:%s",
				server.getAverageTickTimeNanos() / 1e6, worst / 1e6, ticks.length, Costs.seconds(), Costs.report("server"),
				entities, Costs.traffic("server"));
	}

	private static int where(CommandSourceStack source) {
		if (universeLevel(source) == null) {
			return 0;
		}

		Vector3d plot = new Vector3d(source.getPosition().x, source.getPosition().y, source.getPosition().z);
		Frame frame = universe(source).frameAt(plot.x, plot.y, plot.z);

		if (frame == null && Interstellar.isIn(plot.x, plot.y, plot.z)) {
			Interstellar map = Interstellar.of(home(source));
			Vector3d at = map.galaxyAt(plot.x, plot.y, plot.z, new Vector3d());
			int near = map.nearest(plot.x, plot.y, plot.z);
			String nearest = near < 0 ? "" : String.format(Locale.ROOT, " The nearest star you can go to is %s, %s, %,.0f blocks off.", map.galaxy().name(near),
					map.galaxy().systems().get(near).kind().withArticle(), map.place(near, new Vector3d()).distance(plot) - map.edge());
			String message = String.format(Locale.ROOT, "Between the stars, %,.0f parsecs from the galaxy's center (home is %,.0f).%s", Math.hypot(at.x, at.z),
					Math.hypot(map.galaxy().home().x(), map.galaxy().home().z()), nearest);
			source.sendSuccess(() -> Component.literal(message), false);
			return 1;
		}

		if (frame == null) {
			source.sendSuccess(() -> Component.literal("You are in empty space (no body's plot here)."), false);
			return 1;
		}

		Universe system = universe(source);

		if (!system.isHome()) {
			source.sendSuccess(() -> Component.literal("In the system of " + system.star().name() + ", another star's (/oc go home to come back):").withStyle(ChatFormatting.GRAY), false);
		}

		if (frame.isPlot()) {
			Vector3d fromMiddle = frame.transform().plotToBody(plot, new Vector3d());
			String message = String.format(Locale.ROOT, "%s, a cluster of rock in the asteroid belt round %s: weightless. Position %.1f %.1f %.1f from its middle, %.0f blocks out (its reach ends at %d).",
					frame.plot().name(), frame.body().name(), fromMiddle.x, fromMiddle.y, fromMiddle.z, fromMiddle.length(), frame.plot().reach());
			source.sendSuccess(() -> Component.literal(message), false);
			return 1;
		}

		BodySpec body = frame.body();
		Vector3d inBody = frame.transform().plotToBody(plot, new Vector3d());
		double distance = inBody.length();
		String physics = String.format(Locale.ROOT, " %.0f blocks from the center (ceiling at %.0f); physics %.0f%% orbital.",
				distance, body.ceilingRadius(), 100 * GravityField.blend(body, inBody.x, inBody.y, inBody.z));

		if (frame.isSpace()) {
			String reach = body.isStar() ? "" : String.format(Locale.ROOT, " %s's reach ends %.0f blocks out.", body.name(), Universe.influenceRadius(body));
			String message = String.format(Locale.ROOT, "%s, in space. Position %.1f %.1f %.1f,%s A circular orbit here needs %.1f blocks a second.%s",
					body.name(), inBody.x, inBody.y, inBody.z, physics, GravityField.circularSpeed(body, distance) * 20, reach);
			source.sendSuccess(() -> Component.literal(message), false);
			return 1;
		}

		CubeFace face = frame.face();
		CubeFace owner = CubeFace.owner(inBody.x, inBody.y, inBody.z);
		String message = String.format(Locale.ROOT,
				"%s, %s face (%s). Planet position %.1f %.1f %.1f, altitude %.1f,%s%s",
				body.name(), face.friendlyName(), face.axisLabel(), inBody.x, inBody.y, inBody.z, GravityField.altitude(body, inBody.x, inBody.y, inBody.z), physics,
				owner == face ? "" : " You are past this face's edge: this spot belongs to the " + owner.friendlyName() + " face.");
		source.sendSuccess(() -> Component.literal(message), false);
		return 1;
	}
}
